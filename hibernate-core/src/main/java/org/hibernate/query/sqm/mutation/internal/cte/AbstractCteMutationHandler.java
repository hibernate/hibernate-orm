package org.hibernate.query.sqm.mutation.internal.cte;

import org.hibernate.sql.ast.spi.creation.SqlTreeCreationException;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.QueryEngine;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.mutation.internal.AbstractMutationHandler;
import org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper;
import org.hibernate.query.sqm.mutation.internal.MultiTableSqmMutationConverter;
import org.hibernate.query.sqm.mutation.internal.MutationTranslation;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmStar;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.sql.ast.spi.query.cte.CteColumn;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.cte.CteMaterialization;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.cte.CteTableGroup;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import java.util.ArrayList;
import java.util.List;

/**
 * Defines how identifier values are selected from the updatable/deletable tables.
 *
 * @author Christian Beikov
 */
public abstract class AbstractCteMutationHandler extends AbstractMutationHandler {

	public static final String CTE_TABLE_IDENTIFIER = "id";

	private final MutationTranslation.Parameters parameters;
	private final JdbcSelect operation;
	private final CteMutationResult result;

	public AbstractCteMutationHandler(
			CteTable cteTable,
			SqmDeleteOrUpdateStatement<?> sqmStatement,
			DomainParameterXref domainParameterXref,
			CteMutationStrategy strategy,
			SessionFactoryImplementor sessionFactory,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer) {
		this(
				cteTable,
				MutationTranslation.translate( sqmStatement, domainParameterXref, context ),
				context,
				firstJdbcParameterBindingsConsumer
		);
	}

	AbstractCteMutationHandler(
			CteTable cteTable,
			MutationTranslation translation,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstBindings
	) {
		super( translation.statement(), context.getSession().getFactory() );
		final var factory = getSessionFactory();
		final var entityDescriptor = getEntityDescriptor();
		if ( entityDescriptor.getMutationQuerySupport() instanceof MutationLog log ) {
			final var change = translation.statement() instanceof SqmUpdateStatement<?>
					? log.updateKind( entityDescriptor, translation.assignedAttributes() )
					: MutationLog.Change.DELETE;
			result = change == MutationLog.Change.NONE
					? CteMutationResult.COUNT_ONLY
					: new CteMutationResult( log, change );
		}
		else {
			result = CteMutationResult.COUNT_ONLY;
		}

		final var sqmConverter = translation.converter();
		final var statement = new SelectStatement( new QuerySpec( true, 1 ), new ArrayList<>( 1 ) );
		final var idSelectCte = new CteStatement(
				cteTable,
				MatchingIdSelectionHelper.generateMatchingIdSelectStatement(
						entityDescriptor,
						translation.statement(),
						statement.getQuerySpec(),
						translation.restriction(),
						sqmConverter,
						context
				),
				CteMaterialization.MATERIALIZED
		);
		statement.addCteStatement( idSelectCte );
		addDmlCtes( statement, idSelectCte, sqmConverter, translation.assignments(), factory );
		result.applyTo( statement, cteTable, createCountStar( factory, sqmConverter ) );

		parameters = translation.parameters();
		final var bindings = parameters.bind( context );
		operation = factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( factory, statement ) )
				.translate( bindings, context.getQueryOptions() );
		firstBindings.set( bindings );
	}

	@Override
	public JdbcParameterBindings createJdbcParameterBindings(DomainQueryExecutionContext context) {
		return parameters.bind( context );
	}

	@Override
	public boolean dependsOnParameterBindings() {
		return operation.dependsOnParameterBindings();
	}

	@Override
	public boolean isCompatibleWith(JdbcParameterBindings jdbcParameterBindings, QueryOptions queryOptions) {
		return operation.isCompatibleWith( jdbcParameterBindings, queryOptions );
	}

	@Override
	public int execute(JdbcParameterBindings jdbcParameterBindings, DomainQueryExecutionContext context) {
		return result.execute( getSelect(), jdbcParameterBindings, context );
	}

	// For Hibernate Reactive
	protected JdbcSelect getSelect() {
		return operation;
	}

	/**
	 * Used by Hibernate Reactive
	 */
	protected Expression createCountStar(
			SessionFactoryImplementor factory,
			MultiTableSqmMutationConverter sqmConverter) {
		final QueryEngine queryEngine = factory.getQueryEngine();
		final SqmExpression<?> arg = new SqmStar( queryEngine.getCriteriaBuilder() );
		final var countExpression = queryEngine.getSqmFunctionRegistry()
				.findFunctionDescriptor( "count" )
				.generateSqmExpression( arg, null, queryEngine )
				.convertToSqlAst( sqmConverter );
		if ( countExpression == null ) {
			throw new SqlTreeCreationException( "The count function did not produce a SQL expression" );
		}
		return countExpression;
	}

	protected Predicate createIdSubQueryPredicate(
			List<? extends Expression> lhsExpressions,
			CteStatement idSelectCte,
			SessionFactoryImplementor factory) {
		return createIdSubQueryPredicate( lhsExpressions, idSelectCte, null, factory );
	}

	protected Predicate createIdSubQueryPredicate(
			List<? extends Expression> lhsExpressions,
			CteStatement idSelectCte,
			ModelPart fkModelPart,
			SessionFactoryImplementor factory) {
		final QuerySpec subQuery = createIdSubQuery(
				idSelectCte,
				fkModelPart,
				factory
		);
		final Expression lhs;
		if ( lhsExpressions.size() == 1 ) {
			lhs = lhsExpressions.get( 0 );
		}
		else {
			lhs = new SqlTuple( lhsExpressions, null );
		}
		return new InSubQueryPredicate( lhs, subQuery, false );
	}

	protected QuerySpec createIdSubQuery(
			CteStatement idSelectCte,
			ModelPart fkModelPart,
			SessionFactoryImplementor factory) {
		final NamedTableReference idSelectTableReference = new NamedTableReference(
				idSelectCte.getCteTable().getTableExpression(),
				CTE_TABLE_IDENTIFIER
		);
		final List<CteColumn> cteColumns = idSelectCte.getCteTable().getCteColumns();
		final int size = cteColumns.size();
		final QuerySpec subQuery = new QuerySpec( false, 1 );
		subQuery.getFromClause().addRoot( new CteTableGroup( idSelectTableReference ) );
		final SelectClause subQuerySelectClause = subQuery.getSelectClause();
		if ( fkModelPart == null ) {
			for ( int i = 0; i < size; i++ ) {
				final CteColumn cteColumn = cteColumns.get( i );
				subQuerySelectClause.addSqlSelection(
						new SqlSelectionImpl(
								i,
								new ColumnReference(
										idSelectTableReference,
										cteColumn.getColumnExpression(),
										cteColumn.getJdbcMapping()
								)
						)
				);
			}
		}
		else {
			fkModelPart.forEachSelectable(
					(selectionIndex, selectableMapping) -> subQuerySelectClause.addSqlSelection(
							new SqlSelectionImpl(
									selectionIndex,
									new ColumnReference(
											idSelectTableReference,
											selectableMapping.getSelectionExpression(),
											selectableMapping.getJdbcMapping()

									)
							)
					)
			);
		}
		return subQuery;
	}

	protected abstract void addDmlCtes(
			CteContainer statement,
			CteStatement idSelectCte,
			MultiTableSqmMutationConverter sqmConverter,
			List<Assignment> assignments,
			SessionFactoryImplementor factory
	);


	protected NamedTableReference resolveUnionTableReference(
			TableReference tableReference,
			String tableExpression) {
		if ( tableReference instanceof UnionTableReference ) {
			return new NamedTableReference(
					tableExpression,
					tableReference.getIdentificationVariable(),
					tableReference.isOptional()
			);
		}
		else {
			return (NamedTableReference) tableReference;
		}
	}

	protected abstract String getCteTableName(String tableExpression);
}
