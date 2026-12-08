package org.hibernate.batch.internal;

import org.hibernate.batch.UnbatchableStatementException;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.query.internal.MutationQueryImpl;
import org.hibernate.query.spi.NonSelectQueryPlan;
import org.hibernate.query.spi.QueryParameterBindingTypeResolver;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.internal.AggregatedNonSelectQueryPlanImpl;
import org.hibernate.query.sqm.internal.CacheableSqmInterpretation;
import org.hibernate.query.sqm.internal.SimpleNonSelectQueryPlan;
import org.hibernate.query.sqm.internal.SimpleNonSelectQueryPlan.BatchInterpretation;
import org.hibernate.query.sqm.spi.BaseSemanticQueryWalker;
import org.hibernate.query.sqm.tree.spi.SqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmCastTarget;
import org.hibernate.query.sqm.tree.spi.expression.SqmFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.exec.spi.JdbcOperationQueryInsert;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.type.BasicType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hibernate.query.internal.AbstractSqmQuery.CRITERIA_HQL_STRING;

/// The translation of a statement for execution as a [org.hibernate.Batch],
/// produced, and completely validated, when the batch is created.
///
/// A plan is made up of one or more [units][Unit], each of which contributes
/// one or more JDBC operations. Usually there is exactly one unit with exactly
/// one operation.
///
/// @author Steve Ebersole
final class BatchPlan {
	private final List<Unit> units;
	private final List<JdbcOperationQueryMutation> operations;
	private final boolean[] counted;
	private final Set<String> affectedTableNames;

	private BatchPlan(List<Unit> units) {
		this.units = List.copyOf( units );
		final List<JdbcOperationQueryMutation> operations = new ArrayList<>();
		final List<Boolean> counted = new ArrayList<>();
		final Set<String> affectedTableNames = new HashSet<>();
		for ( var unit : units ) {
			for ( var precedingOperation : unit.interpretation().precedingOperations() ) {
				operations.add( precedingOperation );
				counted.add( false );
			}
			operations.add( unit.mainOperation() );
			counted.add( true );
		}
		for ( var operation : operations ) {
			affectedTableNames.addAll( operation.getAffectedTableNames() );
		}
		this.operations = List.copyOf( operations );
		this.counted = new boolean[counted.size()];
		for ( int i = 0; i < this.counted.length; i++ ) {
			this.counted[i] = counted.get( i );
		}
		this.affectedTableNames = Set.copyOf( affectedTableNames );
	}

	/// The units of this plan, in order of execution.
	List<Unit> units() {
		return units;
	}

	/// Every JDBC operation of this plan, in order of execution.
	List<JdbcOperationQueryMutation> operations() {
		return operations;
	}

	/// Whether the update counts of the operation at the given index of
	/// [#operations()] contribute to the result of the batch.
	boolean isCounted(int operationIndex) {
		return counted[operationIndex];
	}

	Set<String> affectedTableNames() {
		return affectedTableNames;
	}

	/// Translate and validate the given statement.
	///
	/// @param query the statement, with no parameter values bound
	/// @param statementLimit the maximum number of JDBC statements allowed
	/// @param lookupAssociationKeys whether unique keys of entity arguments are looked up
	///
	/// @throws UnbatchableStatementException if the statement cannot be batched
	static BatchPlan build(MutationQueryImpl<?> query, int statementLimit, boolean lookupAssociationKeys) {
		final String hql = statementText( query );
		final List<Unit> units = new ArrayList<>();
		collectUnits( query.buildNonSelectQueryPlanForBatch(), query, hql, lookupAssociationKeys, units );
		final var plan = new BatchPlan( units );
		for ( var unit : units ) {
			validateParameterTypes( unit, query, hql );
		}
		for ( var operation : plan.operations() ) {
			validateOperation( operation, hql );
		}
		final int statementCount = plan.operations().size();
		if ( statementCount > statementLimit ) {
			throw new UnbatchableStatementException(
					statementLimit == 1
							? "Statement translates to " + statementCount
									+ " JDBC statements and may only be batched by specifying a 'Batch.JdbcStatementLimit'"
							: "Statement translates to " + statementCount
									+ " JDBC statements, which exceeds the 'Batch.JdbcStatementLimit' of "
									+ statementLimit,
					hql
			);
		}
		return plan;
	}

	private static String statementText(MutationQueryImpl<?> query) {
		final String queryString = query.getQueryString();
		// criteria statements have a placeholder instead of HQL
		return CRITERIA_HQL_STRING.equals( queryString ) ? null : queryString;
	}

	private static void collectUnits(
			NonSelectQueryPlan queryPlan,
			MutationQueryImpl<?> query,
			String hql,
			boolean lookupAssociationKeys,
			List<Unit> units) {
		if ( queryPlan instanceof AggregatedNonSelectQueryPlanImpl aggregatedPlan ) {
			for ( var aggregated : aggregatedPlan.getAggregatedQueryPlans() ) {
				collectUnits( aggregated, query, hql, lookupAssociationKeys, units );
			}
		}
		else if ( queryPlan instanceof SimpleNonSelectQueryPlan simplePlan ) {
			final var interpretation = simplePlan.interpretForBatch( query, lookupAssociationKeys );
			units.add( new Unit(
					simplePlan,
					interpretation,
					collectCastOccurrences( interpretation, fallbackType( query ) )
			) );
		}
		else {
			throw new UnbatchableStatementException(
					"Statement must be executed via a multi-table mutation strategy and so cannot be batched",
					hql
			);
		}
	}

	/// Translation does not treat the target type of a `cast` as the type of
	/// its argument, since in general the argument of a cast is of some other
	/// type. So a parameter which is the argument of a `cast`, and which has
	/// no type implied by its context, is left untyped by translation. Such an
	/// occurrence of a parameter is acceptable in a batch, since the target
	/// type of the cast is available as the type of a null argument.
	private static List<CastOccurrence> collectCastOccurrences(
			BatchInterpretation batchInterpretation,
			BasicType<?> fallbackType) {
		final var interpretation = batchInterpretation.interpretation();
		final var types = interpretation.sqmParameterMappingModelTypes();
		final var parameterXref = interpretation.domainParameterXref();
		Map<SqmParameter<?>, MappingModelExpressible<?>> castTargetTypes = null;
		List<CastOccurrence> castOccurrences = null;
		if ( parameterXref != null ) {
			for ( var entry : parameterXref.getQueryParameters().entrySet() ) {
				for ( var sqmParameter : entry.getValue() ) {
					if ( types.containsKey( sqmParameter ) && !isTyped( types.get( sqmParameter ), fallbackType ) ) {
						if ( castTargetTypes == null ) {
							castTargetTypes = collectCastTargetTypes( batchInterpretation.statement() );
						}
						final var castTargetType = castTargetTypes.get( sqmParameter );
						if ( castTargetType != null ) {
							if ( castOccurrences == null ) {
								castOccurrences = new ArrayList<>();
							}
							castOccurrences.add( new CastOccurrence( entry.getKey(), sqmParameter, castTargetType ) );
						}
					}
				}
			}
		}
		return castOccurrences == null ? List.of() : castOccurrences;
	}

	private static Map<SqmParameter<?>, MappingModelExpressible<?>> collectCastTargetTypes(SqmDmlStatement<?> statement) {
		final Map<SqmParameter<?>, MappingModelExpressible<?>> castTargetTypes = new IdentityHashMap<>();
		statement.accept( new BaseSemanticQueryWalker() {
			@Override
			public Object visitFunction(SqmFunction<?> function) {
				final var arguments = function.getArguments();
				if ( arguments.size() == 2
						&& arguments.get( 0 ) instanceof SqmParameter<?> parameter
						&& arguments.get( 1 ) instanceof SqmCastTarget<?> castTarget
						&& castTarget.getType() instanceof MappingModelExpressible<?> castTargetType ) {
					castTargetTypes.put( parameter, castTargetType );
				}
				return super.visitFunction( function );
			}
		} );
		return castTargetTypes;
	}

	/// When translation is unable to determine the type of a parameter from
	/// the statement, it falls back to the basic type for [Object].
	private static boolean isTyped(MappingModelExpressible<?> type, BasicType<?> fallbackType) {
		return type != null && type != fallbackType;
	}

	private static BasicType<?> fallbackType(MutationQueryImpl<?> query) {
		return query.getSession().getFactory().getTypeConfiguration()
				.getBasicTypeForJavaType( Object.class );
	}

	private static void validateParameterTypes(Unit unit, MutationQueryImpl<?> query, String hql) {
		final var fallbackType = fallbackType( query );
		for ( var entry : unit.interpretation().interpretation().sqmParameterMappingModelTypes().entrySet() ) {
			if ( !isTyped( entry.getValue(), fallbackType ) && !unit.isCastArgument( entry.getKey() ) ) {
				throw new UnbatchableStatementException(
						"Type of parameter " + parameterLabel( entry.getKey() )
								+ " could not be determined from the statement"
								+ " (use 'cast()' to specify the type of the parameter)",
						hql
				);
			}
		}
	}

	private static String parameterLabel(SqmParameter<?> parameter) {
		if ( parameter.getName() != null ) {
			return "':" + parameter.getName() + "'";
		}
		else if ( parameter.getPosition() != null ) {
			return "'?" + parameter.getPosition() + "'";
		}
		else {
			return "of the criteria statement";
		}
	}

	private static void validateOperation(JdbcOperationQueryMutation operation, String hql) {
		if ( operation.dependsOnParameterBindings() ) {
			throw new UnbatchableStatementException(
					"SQL generated for the statement depends on the values of its parameters and so cannot be batched",
					hql
			);
		}
		if ( operation instanceof JdbcOperationQueryInsert insert
				&& insert.getUniqueConstraintNameThatMayFail() != null ) {
			throw new UnbatchableStatementException(
					"Conflict clause of the statement is emulated by handling a constraint violation and so cannot be batched",
					hql
			);
		}
	}

	/// An occurrence of a parameter as the argument of a `cast`, with no type
	/// implied by its context.
	///
	/// @param queryParameter the parameter
	/// @param sqmParameter the occurrence of the parameter
	/// @param castTargetType the target type of the cast
	record CastOccurrence(
			QueryParameterImplementor<?> queryParameter,
			SqmParameter<?> sqmParameter,
			MappingModelExpressible<?> castTargetType) {
	}

	/// One simple plan together with its interpretation.
	///
	/// @param queryPlan the plan, private to the batch
	/// @param interpretation its interpretation, built with no parameter values
	/// @param castOccurrences the occurrences of parameters typed by the row
	record Unit(
			SimpleNonSelectQueryPlan queryPlan,
			BatchInterpretation interpretation,
			List<CastOccurrence> castOccurrences) {
		JdbcOperationQueryMutation mainOperation() {
			return interpretation.interpretation().jdbcOperation();
		}

		SqmDmlStatement<?> statement() {
			return interpretation.statement();
		}

		/// The number of JDBC operations contributed by this unit.
		int operationCount() {
			return interpretation.precedingOperations().size() + 1;
		}

		boolean isCastArgument(SqmParameter<?> sqmParameter) {
			for ( var castOccurrence : castOccurrences ) {
				if ( castOccurrence.sqmParameter() == sqmParameter ) {
					return true;
				}
			}
			return false;
		}

		/// The interpretation to use for a row with the given bindings.
		///
		/// A parameter occurring as the argument of a `cast`, with no type
		/// implied by its context, is bound according to the type of its
		/// argument, just as when a query is executed, except that a null
		/// argument is bound with the target type of the cast.
		CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> interpretationForRow(
				QueryParameterBindings bindings,
				QueryParameterBindingTypeResolver typeResolver) {
			final var shared = interpretation.interpretation();
			if ( castOccurrences.isEmpty() ) {
				return shared;
			}
			final Map<SqmParameter<?>, MappingModelExpressible<?>> types =
					new IdentityHashMap<>( shared.sqmParameterMappingModelTypes() );
			for ( var castOccurrence : castOccurrences ) {
				final Object value = bindings.getBinding( castOccurrence.queryParameter() ).getBindValue();
				types.put(
						castOccurrence.sqmParameter(),
						value != null && typeResolver.resolveParameterBindType( value )
								instanceof MappingModelExpressible<?> valueType
								? valueType
								: castOccurrence.castTargetType()
				);
			}
			return new CacheableSqmInterpretation<>(
					shared.statement(),
					shared.jdbcOperation(),
					shared.jdbcParamsXref(),
					types,
					shared.domainParameterXref(),
					shared.requiresListForScroll()
			);
		}
	}
}
