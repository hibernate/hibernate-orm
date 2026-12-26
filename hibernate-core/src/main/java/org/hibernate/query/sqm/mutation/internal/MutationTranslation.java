package org.hibernate.query.sqm.mutation.internal;

import java.util.List;
import java.util.Map;

import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.persister.state.spi.MutationAssignments;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.spi.SqmParameterMappingModelResolutionAccess;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcParametersList;

import jakarta.annotation.Nullable;

import static org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter.omittingLockingAndPaging;

/// The SQL AST used to choose the handler and then to build it. Only the
/// parameter mappings need to survive in the cached handler.
public record MutationTranslation(
		SqmDeleteOrUpdateStatement<?> statement,
		MultiTableSqmMutationConverter converter,
		List<Assignment> assignments,
		@Nullable Predicate restriction,
		MutationAssignments assignedAttributes,
		@Nullable Assignment implicitVersion,
		Parameters parameters
) {
	public static MutationTranslation translate(
			SqmDeleteOrUpdateStatement<?> statement,
			DomainParameterXref xref,
			DomainQueryExecutionContext context
	) {
		final var factory = context.getSession().getFactory();
		final var target = statement.getTarget();
		final var entity = factory.getMappingMetamodel().getEntityDescriptor( target.getEntityName() );
		final var alias = target.getExplicitAlias();
		final var converter = new MultiTableSqmMutationConverter(
				entity,
				statement,
				target,
				alias == null ? "dml_target" : alias,
				xref,
				context.getQueryOptions(),
				context.getSession().getLoadQueryInfluencers(),
				context.getQueryParameterBindings(),
				factory.getSqlTranslationEngine()
		);
		final List<Assignment> assignments;
		final MutationAssignments assigned;
		final Assignment version;
		if ( statement instanceof SqmUpdateStatement<?> update ) {
			assignments = converter.visitSetClause( update.getSetClause() );
			assigned = entity.getMutationQuerySupport() == null
					? MutationAssignments.EMPTY
					: SqmMutationStrategyHelper.assignedAttributes( update, entity );
			final var increment = SqmMutationStrategyHelper.requiresVersionIncrement( update, entity, assigned );
			converter.addVersionedAssignment( assignments::add, update, increment );
			version = increment ? assignments.get( assignments.size() - 1 ) : null;
		}
		else {
			assignments = List.of();
			assigned = MutationAssignments.EMPTY;
			version = null;
		}
		final var restriction = converter.visitRestriction( statement.getWhereClause() );
		final var parameters = new Parameters(
				xref,
				SqmUtil.generateJdbcParamsXref( xref, converter ),
				converter.getSqmParameterMappingModelExpressibleResolutions()
		);
		return new MutationTranslation( statement, converter, assignments, restriction, assigned, version, parameters );
	}

	@Nullable UpdateHandler directUpdate(
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstBindings
	) {
		final var direct = SqmMutationStrategyHelper.directUpdate(
				converter.getMutatingEntityDescriptor().getEntityPersister(),
				converter.getMutatingTableGroup(),
				assignments,
				restriction
		);
		if ( direct == null ) {
			return null;
		}
		final var bindings = parameters.bind( context );
		firstBindings.set( bindings );
		final var operation = SqmMutationStrategyHelper.translate(
				direct,
				context.getSession().getFactory(),
				bindings,
				omittingLockingAndPaging( context ).getQueryOptions()
		);
		return new DirectUpdateHandler( operation, parameters );
	}

	public record Parameters(
			DomainParameterXref xref,
			Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref,
			Map<SqmParameter<?>, MappingModelExpressible<?>> mappingTypes
	) implements SqmParameterMappingModelResolutionAccess {
		@Override
		@SuppressWarnings("unchecked")
		public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
			return (MappingModelExpressible<T>) mappingTypes.get( parameter );
		}

		public JdbcParameterBindings bind(DomainQueryExecutionContext context) {
			return SqmUtil.createJdbcParameterBindings(
					context.getQueryParameterBindings(),
					xref,
					jdbcParamsXref,
					this,
					context.getSession()
			);
		}
	}

	private record DirectUpdateHandler(
			JdbcOperationQueryMutation operation,
			Parameters parameters
	) implements UpdateHandler {
		@Override
		public JdbcParameterBindings createJdbcParameterBindings(DomainQueryExecutionContext context) {
			return parameters.bind( context );
		}

		@Override
		public boolean dependsOnParameterBindings() {
			return operation.dependsOnParameterBindings();
		}

		@Override
		public boolean isCompatibleWith(JdbcParameterBindings bindings, QueryOptions options) {
			return operation.isCompatibleWith( bindings, options );
		}

		@Override
		public int execute(JdbcParameterBindings bindings, DomainQueryExecutionContext context) {
			return SqmMutationStrategyHelper.executeMutation( operation, bindings, omittingLockingAndPaging( context ) );
		}
	}
}
