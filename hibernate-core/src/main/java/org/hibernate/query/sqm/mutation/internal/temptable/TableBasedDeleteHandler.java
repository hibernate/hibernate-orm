package org.hibernate.query.sqm.mutation.internal.temptable;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.persister.state.spi.StatementMutationSupport;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.internal.CacheableSqmInterpretation;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.mutation.internal.AbstractMutationHandler;
import org.hibernate.query.sqm.mutation.internal.DeleteHandler;
import org.hibernate.query.sqm.mutation.internal.MultiTableSqmMutationConverter;
import org.hibernate.query.sqm.mutation.internal.TableKeyExpressionCollector;
import org.hibernate.query.sqm.mutation.spi.AfterUseAction;
import org.hibernate.query.sqm.spi.SqmParameterMappingModelResolutionAccess;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateCollector;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter.omittingLockingAndPaging;
import static org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper.matchingIdColumn;
import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.collectionKeyExpression;
import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.collectionKeyRestriction;
import static org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper.visitCollectionTableDeletes;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createIdTableSelectQuerySpec;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createIdTableInsert;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createMatchingIdsIntoIdTableInsert;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createSessionUidParameter;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.performAfterTemporaryTableUseActions;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.performBeforeTemporaryTableUseActions;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.rowRestriction;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.saveIntoTemporaryTable;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithoutIdTableHelper.createIdMatchingSubQuerySpec;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithoutIdTableHelper.createMatchingSubQuerySpec;
import static org.hibernate.query.sqm.mutation.internal.temptable.StateManagedTableMutationStrategy.matchingIdTable;

/**
* @author Steve Ebersole
*/
public class TableBasedDeleteHandler
		extends AbstractMutationHandler
		implements DeleteHandler {
	private static final Logger LOG = Logger.getLogger( TableBasedDeleteHandler.class );

	private final TemporaryTable idTable;
	private final TemporaryTableStrategy temporaryTableStrategy;
	private final boolean forceDropAfterUse;
	private final Function<SharedSessionContractImplementor,String> sessionUidAccess;
	private final DomainParameterXref domainParameterXref;
	private final Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref;
	private final Map<SqmParameter<?>, MappingModelExpressible<?>> resolvedParameterMappingModelTypes;
	private final @Nullable JdbcParameter sessionUidParameter;
	private final @Nullable MutationLogPlan logPlan;

	private final @Nullable CacheableSqmInterpretation<InsertSelectStatement, JdbcOperationQueryMutation> idTableInsert;
	private final ArrayList<JdbcOperationQueryMutation> deletes;
	private final ArrayList<JdbcOperationQueryMutation> collectionTableDeletes;

	public TableBasedDeleteHandler(
			SqmDeleteStatement<?> sqmDelete,
			DomainParameterXref domainParameterXref,
			TemporaryTable idTable,
			TemporaryTableStrategy temporaryTableStrategy,
			boolean forceDropAfterUse,
			Function<SharedSessionContractImplementor, String> sessionUidAccess,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer) {
		super( sqmDelete, context.getSession().getSessionFactory() );
		this.idTable = idTable;

		this.temporaryTableStrategy  = temporaryTableStrategy;
		this.forceDropAfterUse = forceDropAfterUse;

		this.sessionUidAccess = sessionUidAccess;

		this.sessionUidParameter = createSessionUidParameter( idTable, sessionUidAccess );

		final var converter = new MultiTableSqmMutationConverter(
				getEntityDescriptor(),
				sqmDelete,
				sqmDelete.getTarget(),
				domainParameterXref,
				context.getQueryOptions(),
				context.getSession().getLoadQueryInfluencers(),
				context.getQueryParameterBindings(),
				getSessionFactory().getSqlTranslationEngine()
		);

		final var entityDescriptor =
				getSessionFactory().getMappingMetamodel()
						.getEntityDescriptor( sqmDelete.getTarget().getEntityName() );
		final String hierarchyRootTableName = entityDescriptor.getTableName();

		final var deletingTableGroup = converter.getMutatingTableGroup();

		final var hierarchyRootTableReference = deletingTableGroup.resolveTableReference(
				deletingTableGroup.getNavigablePath(),
				hierarchyRootTableName
		);
		assert hierarchyRootTableReference != null;

		// Use the converter to interpret the where-clause.  We do this for 2 reasons:
		//		1) the resolved Predicate is ultimately the base for applying restriction to the deletes
		//		2) we also inspect each ColumnReference that is part of the where-clause to see which
		//			table it comes from.  if all of the referenced columns (if any at all) are from the root table
		//			we can perform all of the deletes without using an id-table
		final var specifiedRestriction = converter.visitWhereClause( sqmDelete.getWhereClause() );

		final var predicateCollector = new PredicateCollector( specifiedRestriction );
		entityDescriptor.applyBaseRestrictions(
				predicateCollector,
				deletingTableGroup,
				true,
				context.getSession().getLoadQueryInfluencers().getEnabledFilters(),
				false,
				null,
				converter
		);

		converter.pruneTableGroupJoins();

		// We need an id table if we want to delete from an intermediate table to avoid FK violations
		// The intermediate table has a FK to the root table, so we can't delete from the root table first
		// Deleting from the intermediate table first also isn't possible,
		// because that is the source for deletion in other tables, hence we need an id table
		final boolean needsIdTable =
				// For a single-table owner we get here only when cleanup would change the restriction,
				// or when its state management maintains its own state from the deleted identifiers.
				!entityDescriptor.hasMultipleTables()
						|| entityDescriptor.getMutationQuerySupport() != null
						|| deletingTableGroup.hasRealJoins()
						|| entityDescriptor != entityDescriptor.getRootEntityDescriptor()
						|| !ColumnReferenceCheckingSqlAstWalker.canUseDirectRestriction(
								hierarchyRootTableReference,
								predicateCollector.getPredicate()
						);

		final var executionContextAdapter = omittingLockingAndPaging( context );

		this.domainParameterXref = domainParameterXref;
		this.jdbcParamsXref = SqmUtil.generateJdbcParamsXref( domainParameterXref, converter );
		this.resolvedParameterMappingModelTypes = converter.getSqmParameterMappingModelExpressibleResolutions();

		final var jdbcParameterBindings = SqmUtil.createJdbcParameterBindings(
				context.getQueryParameterBindings(),
				domainParameterXref,
				jdbcParamsXref,
				new SqmParameterMappingModelResolutionAccess() {
					@Override @SuppressWarnings("unchecked")
					public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
						return (MappingModelExpressible<T>) resolvedParameterMappingModelTypes.get( parameter );
					}
				},
				context.getSession()
		);

		logPlan = entityDescriptor.getMutationQuerySupport() instanceof MutationLog log
				? MutationLogPlan.forIdTable(
						log,
						MutationLog.Change.DELETE,
						idTable,
						sessionUidParameter,
						entityDescriptor
				)
				: null;
		this.idTableInsert =
				!needsIdTable
						? null
						: createMatchingIdsIntoIdTableInsert(
								converter,
								createIdTableInsert(
										converter,
										predicateCollector.getPredicate(),
										idTable,
										sessionUidParameter,
										logPlan
								),
								jdbcParameterBindings,
								executionContextAdapter
						);

		final ArrayList<JdbcOperationQueryMutation> deletes = new ArrayList<>();
		final ArrayList<JdbcOperationQueryMutation> collectionTableDeletes = new ArrayList<>();
		if ( needsIdTable ) {
			final var idTableIdentifierSubQuery = createIdTableSelectQuerySpec(
					idTable,
					sessionUidParameter,
					getEntityDescriptor(),
					executionContextAdapter
			);

			visitCollectionTableDeletes(
					getEntityDescriptor(),
					(tableReference, attributeMapping) -> collectionKeyRestriction(
							collectionKeyExpression( tableReference, attributeMapping ),
							attributeMapping,
							getEntityDescriptor(),
							idTableIdentifierSubQuery
					),
					JdbcParameterBindings.NO_BINDINGS,
					executionContextAdapter.getQueryOptions(),
					collectionTableDeletes::add
			);

			getEntityDescriptor().visitConstraintOrderedTables(
					(tableExpression, tableKeyColumnVisitationSupplier) ->
							deletes.add( createTableDelete(
									tableExpression,
									tableKeyColumnVisitationSupplier,
									idTableIdentifierSubQuery,
									JdbcParameterBindings.NO_BINDINGS,
									executionContextAdapter
							) )
			);
		}
		else {
			final var rootEntityPersister = getEntityDescriptor().getEntityPersister();
			final String rootTableName = rootEntityPersister.getTableName();
			final var rootTableReference =
					(NamedTableReference)
							deletingTableGroup.resolveTableReference(
									deletingTableGroup.getNavigablePath(),
									rootTableName
							);

			final var matchingIdSubQuerySpec = createIdMatchingSubQuerySpec(
					deletingTableGroup.getNavigablePath(),
					rootTableReference,
					predicateCollector.getPredicate(),
					rootEntityPersister,
					converter.getSqlExpressionResolver(),
					getSessionFactory()
			);

			final boolean union = rootTableReference instanceof UnionTableReference;
			visitCollectionTableDeletes(
					getEntityDescriptor(),
					(tableReference, attributeMapping) -> {
						// No need for a predicate if there is no supplied predicate i.e. this is a full cleanup
						if ( predicateCollector.getPredicate() == null ) {
							return null;
						}
						final var targetPart = attributeMapping.getKeyDescriptor().getTargetPart();
						final var key = collectionKeyExpression( tableReference, attributeMapping );
						if ( !targetPart.isEntityIdentifierMapping()
								&& !union
								&& rootTableReference.getTableExpression().equals( targetPart.getContainingTableExpression() ) ) {
							final var keySubQuery = createMatchingSubQuerySpec(
									deletingTableGroup.getNavigablePath(),
									rootTableReference,
									targetPart,
									predicateCollector.getPredicate(),
									rootEntityPersister,
									converter.getSqlExpressionResolver(),
									getSessionFactory()
							);
							return new InSubQueryPredicate( key, keySubQuery, false );
						}
						return collectionKeyRestriction(
								key,
								attributeMapping,
								getEntityDescriptor(),
								matchingIdSubQuerySpec
						);
					},
					jdbcParameterBindings,
					executionContextAdapter.getQueryOptions(),
					collectionTableDeletes::add
			);

			getEntityDescriptor().visitConstraintOrderedTables( (tableExpression, tableKeyColumns) -> {
				if ( union || !tableExpression.equals( rootTableName ) ) {
					deletes.add( createTableDelete(
							tableExpression,
							tableKeyColumns,
							predicateCollector.getPredicate() == null ? null : matchingIdSubQuerySpec,
							jdbcParameterBindings,
							executionContextAdapter
					) );
				}
			} );
			if ( !union ) {
				deletes.add( createDelete(
						rootTableReference,
						predicateCollector.getPredicate(),
						jdbcParameterBindings,
						executionContextAdapter
				) );
			}
		}
		this.deletes = deletes;
		this.collectionTableDeletes = collectionTableDeletes;
		firstJdbcParameterBindingsConsumer.set( jdbcParameterBindings );
	}

	private JdbcOperationQueryMutation createTableDelete(
			String tableExpression,
			Supplier<Consumer<SelectableConsumer>> tableKeyColumns,
			@Nullable QuerySpec matchingIds,
			JdbcParameterBindings bindings,
			ExecutionContext context
	) {
		final var target = new NamedTableReference( tableExpression, DeleteStatement.DEFAULT_ALIAS, true );
		final Predicate restriction;
		if ( matchingIds == null ) {
			// No restriction for a full cleanup.
			restriction = null;
		}
		else {
			final var key = new TableKeyExpressionCollector( getEntityDescriptor() );
			tableKeyColumns.get().accept( (index, column) -> {
				assert column.getContainingTableExpression().equals( tableExpression );
				assert !column.isFormula();
				key.apply( matchingIdColumn( target, column ) );
			} );
			restriction = new InSubQueryPredicate( key.buildKeyExpression(), matchingIds, false );
		}
		return createDelete( target, rowRestriction( getEntityDescriptor(), target, restriction ), bindings, context );
	}

	private JdbcOperationQueryMutation createDelete(
			NamedTableReference target,
			@Nullable Predicate predicate,
			JdbcParameterBindings bindings,
			ExecutionContext context
	) {
		final var factory = context.getSession().getFactory();
		final var statement = new DeleteStatement( target, predicate );
		return factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.QueryMutation( factory, statement ) )
				.translate( bindings, context.getQueryOptions() );
	}

	@Override
	public JdbcParameterBindings createJdbcParameterBindings(DomainQueryExecutionContext context) {
		return SqmUtil.createJdbcParameterBindings(
				context.getQueryParameterBindings(),
				domainParameterXref,
				jdbcParamsXref,
				new SqmParameterMappingModelResolutionAccess() {
					@Override
					@SuppressWarnings("unchecked")
					public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
						return (MappingModelExpressible<T>) resolvedParameterMappingModelTypes.get( parameter );
					}
				},
				context.getSession()
		);
	}

	@Override
	public boolean dependsOnParameterBindings() {
		if ( idTableInsert != null && idTableInsert.jdbcOperation().dependsOnParameterBindings() ) {
			return true;
		}
		for ( var delete : deletes ) {
			if ( delete.dependsOnParameterBindings() ) {
				return true;
			}
		}
		for ( var delete : collectionTableDeletes ) {
			if ( delete.dependsOnParameterBindings() ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean isCompatibleWith(JdbcParameterBindings jdbcParameterBindings, QueryOptions queryOptions) {
		if ( idTableInsert != null
			&& !idTableInsert.jdbcOperation().isCompatibleWith( jdbcParameterBindings, queryOptions ) ) {
			return false;
		}
		for ( var delete : deletes ) {
			if ( !delete.isCompatibleWith( jdbcParameterBindings, queryOptions ) ) {
				return false;
			}
		}
		for ( var delete : collectionTableDeletes ) {
			if ( !delete.isCompatibleWith( jdbcParameterBindings, queryOptions ) ) {
				return false;
			}
		}
		return true;
	}

	@Override
	public int execute(JdbcParameterBindings jdbcParameterBindings, DomainQueryExecutionContext context) {
		if ( LOG.isTraceEnabled() ) {
			LOG.tracef(
					"Starting multi-table delete execution - %s",
					getSqmStatement().getTarget().getModel().getName()
			);
		}
		final var executionContext = omittingLockingAndPaging( context );
		if ( idTableInsert != null ) {
			if ( logPlan != null ) {
				logPlan.beforeMutation( executionContext );
			}
			performBeforeTemporaryTableUseActions(
					idTable,
					temporaryTableStrategy,
					executionContext
			);

			try {
				final int rows = saveIntoTemporaryTable(
						idTableInsert.jdbcOperation(),
						jdbcParameterBindings,
						executionContext
				);
				if ( rows == 0 ) {
					return 0;
				}
				final var support = getEntityDescriptor().getMutationQuerySupport();
				final boolean deleteRows = !( support instanceof StatementMutationSupport direct ) || direct.beforeDelete(
						getEntityDescriptor(),
						matchingIdTable( idTable, sessionUidAccess ),
						rows,
						executionContext.getSession()
				);
				final var jdbcMutationExecutor =
						executionContext.getSession().getFactory()
								.getJdbcServices().getJdbcMutationExecutor();
				for ( var delete : collectionTableDeletes ) {
					jdbcMutationExecutor.execute(
							delete,
							JdbcParameterBindings.NO_BINDINGS,
							sql -> executionContext.getSession()
									.getJdbcCoordinator()
									.getStatementPreparer()
									.prepareStatement( sql ),
							(integer, preparedStatement) -> {},
							executionContext
					);
				}
				if ( !deleteRows ) {
					return rows;
				}
				for ( var delete : deletes ) {
					jdbcMutationExecutor.execute(
							delete,
							JdbcParameterBindings.NO_BINDINGS,
							sql -> executionContext.getSession()
									.getJdbcCoordinator()
									.getStatementPreparer()
									.prepareStatement( sql ),
							(integer, preparedStatement) -> {},
							executionContext
					);
				}
				if ( logPlan != null ) {
					logPlan.afterMutation( executionContext );
				}
				return rows;
			}
			finally {
				performAfterTemporaryTableUseActions(
						idTable,
						sessionUidAccess,
						getAfterUseAction(),
						executionContext
				);
			}
		}
		else {
			final var jdbcMutationExecutor =
					executionContext.getSession().getFactory()
							.getJdbcServices().getJdbcMutationExecutor();
			for ( var delete : collectionTableDeletes ) {
				jdbcMutationExecutor.execute(
						delete,
						jdbcParameterBindings,
						sql -> executionContext.getSession().getJdbcCoordinator()
								.getStatementPreparer().prepareStatement( sql ),
						(integer, preparedStatement) -> {},
						executionContext
				);
			}

			if ( getEntityDescriptor() instanceof UnionSubclassEntityPersister ) {
				int rows = 0;
				for ( var delete : deletes ) {
					rows += jdbcMutationExecutor.execute(
							delete,
							jdbcParameterBindings,
							sql -> executionContext.getSession().getJdbcCoordinator()
									.getStatementPreparer().prepareStatement( sql ),
							(integer, preparedStatement) -> {},
							executionContext
					);
				}
				return rows;
			}
			else {
				int rows = 0;
				for ( var delete : deletes ) {
					rows = jdbcMutationExecutor.execute(
							delete,
							jdbcParameterBindings,
							sql -> executionContext.getSession().getJdbcCoordinator()
									.getStatementPreparer().prepareStatement( sql ),
							(integer, preparedStatement) -> {},
							executionContext
					);
				}
				return rows;
			}
		}
	}

	// For Hibernate Reactive
	public @Nullable CacheableSqmInterpretation<InsertSelectStatement, JdbcOperationQueryMutation> getIdTableInsert() {
		return idTableInsert;
	}

	// For Hibernate Reactive
	protected ArrayList<JdbcOperationQueryMutation> getDeletes() {
		return deletes;
	}

	// For Hibernate Reactive
	protected ArrayList<JdbcOperationQueryMutation> getCollectionTableDeletes() {
		return collectionTableDeletes;
	}

	// For Hibernate Reactive
	protected AfterUseAction getAfterUseAction() {
		return forceDropAfterUse ? AfterUseAction.DROP : temporaryTableStrategy.getTemporaryTableAfterUseAction();
	}

	// For Hibernate Reactive
	protected TemporaryTable getIdTable() {
		return idTable;
	}

	// For Hibernate Reactive
	protected TemporaryTableStrategy getTemporaryTableStrategy() {
		return temporaryTableStrategy;
	}

	// For Hibernate Reactive
	protected Function<SharedSessionContractImplementor, String> getSessionUidAccess() {
		return sessionUidAccess;
	}

	// For Hibernate Reactive
	protected @Nullable JdbcParameter getSessionUidParameter() {
		return sessionUidParameter;
	}
}
