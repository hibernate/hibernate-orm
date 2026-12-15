package org.hibernate.query.sqm.internal;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.sql.ast.spi.DmlTargetColumnQualifierSupport;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.query.sqm.sql.spi.SqmTranslation;
import org.hibernate.query.sqm.sql.spi.StandardSqmTranslation;
import org.hibernate.query.sqm.tree.spi.SqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.AbstractUpdateOrDeleteStatement;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.from.MutatingTableReferenceGroupWrapper;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import java.util.ArrayList;
import java.util.List;

import static java.util.Collections.singletonList;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.buildColumnReferenceExpression;

/**
 * @author Steve Ebersole
 */
public class SimpleDeleteQueryPlan extends SimpleNonSelectQueryPlan {

	private final EntityPersister entityDescriptor;

	private volatile List<JdbcOperationQueryMutation> collectionTableDeletes;
	private volatile MultiTableDeleteQueryPlan matchingIdPlan;

	public SimpleDeleteQueryPlan(
			EntityPersister entityDescriptor,
			SqmDeleteStatement<?> sqmDelete,
			DomainParameterXref domainParameterXref) {
		super( sqmDelete, domainParameterXref );
		this.entityDescriptor = entityDescriptor;
	}

	@Override
	public int executeUpdate(DomainQueryExecutionContext context) {
		var plan = matchingIdPlan;
		if ( plan != null ) {
			return plan.executeUpdate( context );
		}
		final var interpretation = getInterpretation( context );
		plan = matchingIdPlan;
		return plan == null
				? executeUpdate( interpretation, context )
				: plan.executeUpdate( context );
	}

	@Override
	protected Interpretation buildInterpretation(
			SqmDmlStatement<?> sqm,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext context) {
		final var sqmInterpretation = super.buildInterpretation( sqm, domainParameterXref, context );

		final var affectedTables = sqmInterpretation.interpretation().jdbcOperation().getAffectedTableNames();
		// If cleanup would change which owners match, select their ids before deleting any rows.
		// Decide this before translating the individual collection deletes.
		final var strategy = entityDescriptor.getSqmMultiTableDeleteStrategy();
		if ( strategy != null
				&& ( affectedTables.size() != 1 || !affectedTables.contains( entityDescriptor.getTableName() ) )
				&& SqmMutationStrategyHelper.hasCollectionTableDeletes( entityDescriptor, affectedTables ) ) {
			matchingIdPlan = new MultiTableDeleteQueryPlan(
					(SqmDeleteStatement<?>) sqm,
					domainParameterXref,
					strategy
			);
			return sqmInterpretation;
		}

		final var factory = context.getSession().getFactory();
		final var statement =
				(AbstractUpdateOrDeleteStatement)
						sqmInterpretation.interpretation().statement();
		final ArrayList<JdbcOperationQueryMutation> collectionTableDeletes = new ArrayList<>();
		SqmMutationStrategyHelper.visitCollectionTableDeletes(
				entityDescriptor,
				(tableReference, attributeMapping) -> {
					final TableGroup collectionTableGroup = new MutatingTableReferenceGroupWrapper(
							new NavigablePath( attributeMapping.getRootPathName() ),
							attributeMapping,
							(NamedTableReference) tableReference
					);

					final MutableObject<Predicate> additionalPredicate = new MutableObject<>();
					attributeMapping.applyBaseRestrictions(
							p -> additionalPredicate.set( Predicate.combinePredicates( additionalPredicate.get(), p ) ),
							collectionTableGroup,
							getDialect( factory ).getDmlTargetColumnQualifierSupport()
									== DmlTargetColumnQualifierSupport.TABLE_ALIAS,
							context.getSession().getLoadQueryInfluencers().getEnabledFilters(),
							false,
							null,
							null
					);

					// Even without a where clause, an inner join can restrict the owners.
					final var roots = statement.getFromClause().getRoots();
					final var owner = roots.get( 0 );
					if ( statement.getRestriction() == null && roots.size() == 1 && !owner.hasRealJoins() ) {
						return additionalPredicate.get();
					}

					final var fkDescriptor = attributeMapping.getKeyDescriptor();
					final var fkColumnExpression = buildColumnReferenceExpression(
							collectionTableGroup,
							fkDescriptor.getKeyPart(),
							null,
							factory
					);

					final var matchingIdSubQuery = new QuerySpec( false );

					final var fkTargetColumnExpression = buildColumnReferenceExpression(
							owner,
							fkDescriptor.getTargetPart(),
							null,
							factory
					);
					matchingIdSubQuery.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, fkTargetColumnExpression ) );
					statement.getFromClause().visitRoots( matchingIdSubQuery.getFromClause()::addRoot );
					matchingIdSubQuery.applyPredicate( statement.getRestriction() );

					return Predicate.combinePredicates(
							additionalPredicate.get(),
							new InSubQueryPredicate( fkColumnExpression, matchingIdSubQuery, false )
					);
				},
				sqmInterpretation.jdbcParameterBindings(),
				context.getQueryOptions(),
				collectionTableDeletes::add
		);
		this.collectionTableDeletes = collectionTableDeletes;
		return sqmInterpretation;
	}

	private static Dialect getDialect(SessionFactoryImplementor factory) {
		return factory.getJdbcServices().getDialect();
	}

	// For Hibernate Reactive
	protected List<JdbcOperationQueryMutation> getCollectionTableDeletes() {
		return collectionTableDeletes;
	}

	@Override
	protected List<JdbcOperationQueryMutation> getPrecedingOperations() {
		final var deletes = collectionTableDeletes;
		return deletes == null ? List.of() : List.copyOf( deletes );
	}

	@Override
	protected int execute(CacheableSqmInterpretation<MutationStatement, JdbcOperationQueryMutation> sqmInterpretation, JdbcParameterBindings jdbcParameterBindings, ExecutionContext executionContext) {
		final var factory = executionContext.getSession().getFactory();
		final var jdbcMutationExecutor = factory.getJdbcServices().getJdbcMutationExecutor();
		for ( var delete : collectionTableDeletes ) {
			jdbcMutationExecutor.execute(
					delete,
					jdbcParameterBindings,
					sql -> executionContext.getSession()
							.getJdbcCoordinator()
							.getStatementPreparer()
							.prepareStatement( sql ),
					(integer, preparedStatement) -> {},
					executionContext
			);
		}
		return super.execute( sqmInterpretation, jdbcParameterBindings, executionContext );
	}

	@Override
	protected SqmTranslation<? extends MutationStatement> buildTranslation(SqmDmlStatement<?> sqm, DomainParameterXref domainParameterXref, DomainQueryExecutionContext executionContext) {
		final var sqmTranslation = super.buildTranslation( sqm, domainParameterXref, executionContext );
		final var columnMapping = entityDescriptor.getSoftDeleteMapping();
		if ( columnMapping == null ) {
			return sqmTranslation;
		}
		else {
			final var sqlDeleteAst = (AbstractUpdateOrDeleteStatement) sqmTranslation.getSqlAst();
			final var targetTable = sqlDeleteAst.getTargetTable();
			final var assignment = columnMapping.createSoftDeleteAssignment( targetTable );
			return new StandardSqmTranslation<>(
					new UpdateStatement(
							sqlDeleteAst,
							targetTable,
							sqlDeleteAst.getMutationTarget(),
							sqlDeleteAst.getFromClause(),
							singletonList( assignment ),
							sqlDeleteAst.getRestriction(),
							sqlDeleteAst.getReturningColumns()
					),
					sqmTranslation.getJdbcParamsBySqmParam(),
					sqmTranslation.getSqmParameterMappingModelTypeResolutions(),
					sqmTranslation.getSqlExpressionResolver(),
					sqmTranslation.getFromClauseAccess()
			);
		}
	}

}
