package org.hibernate.query.sqm.mutation.internal.temptable;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.identity.spi.IdentityColumnSupport.IdentityInsertCommands;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SoftDeleteMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.persister.state.spi.StatementMutationSupport;
import org.hibernate.query.SemanticException;
import org.hibernate.query.results.internal.TableGroupImpl;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.internal.CacheableSqmInterpretation;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.mutation.internal.AbstractMutationHandler;
import org.hibernate.query.sqm.mutation.internal.MultiTableSqmMutationConverter;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.query.sqm.mutation.internal.TableKeyExpressionCollector;
import org.hibernate.query.sqm.mutation.internal.UpdateHandler;
import org.hibernate.query.sqm.mutation.spi.AfterUseAction;
import org.hibernate.query.sqm.spi.SqmParameterMappingModelResolutionAccess;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslatorFactory;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.PredicateCollector;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.hibernate.internal.util.collections.ArrayHelper.EMPTY_INT_ARRAY;
import static org.hibernate.internal.util.collections.CollectionHelper.mapOfSize;
import static org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter.omittingLockingAndPaging;
import static org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper.matchingIdColumn;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createIdTableSelectQuerySpec;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createIdTableInsert;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createMatchingIdsIntoIdTableInsert;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.createSessionUidParameter;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.performAfterTemporaryTableUseActions;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.performBeforeTemporaryTableUseActions;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.rowRestriction;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.saveIntoTemporaryTable;
import static org.hibernate.query.sqm.mutation.internal.temptable.StateManagedTableMutationStrategy.matchingIdTable;
import static org.hibernate.sql.ast.spi.query.predicate.Predicate.combinePredicates;

/**
* @author Steve Ebersole
*/
public class TableBasedUpdateHandler
		extends AbstractMutationHandler
		implements UpdateHandler {
	private static final Logger LOG = Logger.getLogger( TableBasedUpdateHandler.class );

	private final TemporaryTable idTable;
	private final TemporaryTableStrategy temporaryTableStrategy;
	private final boolean forceDropAfterUse;
	private final Function<SharedSessionContractImplementor,String> sessionUidAccess;
	private final DomainParameterXref domainParameterXref;
	private final Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref;
	private final Map<SqmParameter<?>, MappingModelExpressible<?>> resolvedParameterMappingModelTypes;
	private final @Nullable JdbcParameter sessionUidParameter;
	private final @Nullable MutationLogPlan logPlan;

	private final @Nullable CacheableSqmInterpretation<InsertSelectStatement, JdbcOperationQueryMutation> matchingIdsIntoIdTableInsert;
	private final List<TableUpdater> tableUpdaters;
	private final @Nullable EntityMutationQuerySupport mutationQuerySupport;
	private final int[] assignedAttributes;

	public TableBasedUpdateHandler(
			SqmUpdateStatement<?> sqmUpdate,
			DomainParameterXref domainParameterXref,
			TemporaryTable idTable,
			TemporaryTableStrategy temporaryTableStrategy,
			boolean forceDropAfterUse,
			Function<SharedSessionContractImplementor, String> sessionUidAccess,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer) {
		super( sqmUpdate, context.getSession().getSessionFactory() );
		this.idTable = idTable;
		this.temporaryTableStrategy  = temporaryTableStrategy;
		this.forceDropAfterUse = forceDropAfterUse;
		this.sessionUidAccess = sessionUidAccess;

		this.sessionUidParameter = createSessionUidParameter( idTable, sessionUidAccess );
		final var sessionFactory = getSessionFactory();
		final var domainModel = sessionFactory.getMappingMetamodel();
		final var entityDescriptor =
				domainModel.getEntityDescriptor( sqmUpdate.getTarget().getEntityName() );

		final String rootEntityName = entityDescriptor.getRootEntityName();
		final var rootEntityDescriptor = domainModel.getEntityDescriptor( rootEntityName );

		final String hierarchyRootTableName = rootEntityDescriptor.getTableName();

		final var converterDelegate = new MultiTableSqmMutationConverter(
				entityDescriptor,
				sqmUpdate,
				sqmUpdate.getTarget(),
				domainParameterXref,
				context.getQueryOptions(),
				context.getSession().getLoadQueryInfluencers(),
				context.getQueryParameterBindings(),
				sessionFactory.getSqlTranslationEngine()
		);

		final var updatingTableGroup = converterDelegate.getMutatingTableGroup();

		final var hierarchyRootTableReference = updatingTableGroup.resolveTableReference(
				updatingTableGroup.getNavigablePath(),
				hierarchyRootTableName
		);
		assert hierarchyRootTableReference != null;

		// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
		// visit the set-clause using our special converter, collecting
		// information about the assignments

		final var assignments = converterDelegate.visitSetClause( sqmUpdate.getSetClause() );
		mutationQuerySupport = entityDescriptor.getMutationQuerySupport();
		assignedAttributes = mutationQuerySupport == null
				? EMPTY_INT_ARRAY
				: SqmMutationStrategyHelper.assignedAttributes( sqmUpdate, entityDescriptor );
		logPlan = mutationQuerySupport instanceof MutationLog log
				? MutationLogPlan.forIdTable(
						log,
						log.updateKind( entityDescriptor, assignedAttributes ),
						idTable,
						sessionUidParameter,
						entityDescriptor
				)
				: null;
		final boolean requireVersionIncrement =
				SqmMutationStrategyHelper.requiresVersionIncrement( sqmUpdate, entityDescriptor, assignedAttributes );
		converterDelegate.addVersionedAssignment( assignments::add, sqmUpdate, requireVersionIncrement );
		final var implicitVersion = requireVersionIncrement ? assignments.get( assignments.size() - 1 ) : null;

		// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
		// visit the where-clause using our special converter, collecting information
		// about the restrictions

		final var predicateCollector = new PredicateCollector(
				converterDelegate.visitWhereClause( sqmUpdate.getWhereClause() )
		);

		entityDescriptor.applyBaseRestrictions(
				predicateCollector::applyPredicate,
				updatingTableGroup,
				true,
				context.getSession().getLoadQueryInfluencers().getEnabledFilters(),
				false,
				null,
				converterDelegate
		);

		converterDelegate.pruneTableGroupJoins();

		// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
		// cross-reference the TableReference by alias.  The TableGroup already
		// cross-references it by name, bu the ColumnReference only has the alias

		final Map<String, TableReference> tableReferenceByAlias =
				mapOfSize( updatingTableGroup.getTableReferenceJoins().size() + 1 );
		collectTableReference( updatingTableGroup.getPrimaryTableReference(), tableReferenceByAlias::put );
		for ( int i = 0; i < updatingTableGroup.getTableReferenceJoins().size(); i++ ) {
			collectTableReference( updatingTableGroup.getTableReferenceJoins().get( i ), tableReferenceByAlias::put );
		}

		final var softDeleteMapping = entityDescriptor.getSoftDeleteMapping();
		final var suppliedPredicate =
				suppliedPredicate( softDeleteMapping, updatingTableGroup, entityDescriptor, predicateCollector );

		final Map<TableReference, List<Assignment>> assignmentsByTable =
				mapOfSize( updatingTableGroup.getTableReferenceJoins().size() + 1 );

		this.domainParameterXref = domainParameterXref;
		this.jdbcParamsXref = SqmUtil.generateJdbcParamsXref( domainParameterXref, converterDelegate );
		this.resolvedParameterMappingModelTypes =
				converterDelegate.getSqmParameterMappingModelExpressibleResolutions();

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


		// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
		// segment the assignments by table-reference

		for ( int i = 0; i < assignments.size(); i++ ) {
			final var assignment = assignments.get( i );
			final var assignmentColumnRefs = assignment.getAssignable().getColumnReferences();
			TableReference assignmentTableReference = null;
			for ( int c = 0; c < assignmentColumnRefs.size(); c++ ) {
				final var columnReference = assignmentColumnRefs.get( c );
				final var tableReference = resolveTableReference( columnReference, tableReferenceByAlias );
				if ( assignmentTableReference != null && assignmentTableReference != tableReference ) {
					throw new SemanticException( "Assignment referred to columns from multiple tables: "
													+ assignment.getAssignable(), (String) null );
				}
				assignmentTableReference = tableReference;
			}
			assignmentsByTable.computeIfAbsent( assignmentTableReference, k -> new ArrayList<>() )
					.add( assignment );
		}

		final var executionContext = omittingLockingAndPaging( context );
		if ( mutationQuerySupport == null
				&& entityDescriptor == rootEntityDescriptor
				&& hierarchyRootTableReference instanceof NamedTableReference root
				&& canUpdateDirectly( root, updatingTableGroup, assignmentsByTable, suppliedPredicate ) ) {
			// Let the database test the predicate and report the count in the UPDATE itself.
			final var update = new UpdateStatement( root, assignments, suppliedPredicate );
			final var operation = sessionFactory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
					.buildTranslator( new SqlAstTranslationRequest.QueryMutation( sessionFactory, update ) )
					.translate( jdbcParameterBindings, executionContext.getQueryOptions() );
			this.matchingIdsIntoIdTableInsert = null;
			this.tableUpdaters = List.of( new TableUpdater( operation, null ) );
			firstJdbcParameterBindingsConsumer.set( jdbcParameterBindings );
			return;
		}
		final var idTableInsert = createIdTableInsert(
				converterDelegate,
				suppliedPredicate,
				idTable,
				sessionUidParameter,
				logPlan
		);

		final var idTableSubQuery = createIdTableSelectQuerySpec(
				idTable,
				sessionUidParameter,
				entityDescriptor,
				executionContext
		);
		final ArrayList<TableUpdater> tableUpdaters = new ArrayList<>();
		entityDescriptor.visitConstraintOrderedTables(
				(tableExpression, tableKeyColumnVisitationSupplier) -> addTableUpdaters(
						updatingTableGroup,
						tableExpression,
						tableKeyColumnVisitationSupplier,
						assignmentsByTable,
						implicitVersion,
						idTableInsert,
						idTableSubQuery,
						jdbcParameterBindings,
						executionContext,
						tableUpdaters
				)
		);
		// A state-management strategy may have added projections to the id table insert.
		this.matchingIdsIntoIdTableInsert = createMatchingIdsIntoIdTableInsert(
				converterDelegate,
				idTableInsert,
				jdbcParameterBindings,
				executionContext
		);
		this.tableUpdaters = tableUpdaters;
		firstJdbcParameterBindingsConsumer.set( jdbcParameterBindings );
	}

	private boolean canUpdateDirectly(
			NamedTableReference root,
			TableGroup group,
			Map<TableReference, List<Assignment>> assignments,
			@Nullable Predicate predicate
	) {
		// Subclasses such as Hibernate Reactive execute the ID insert themselves.
		// Only skip it when we also control execution of the direct UPDATE.
		return getClass() == TableBasedUpdateHandler.class
				&& root == group.getPrimaryTableReference()
				&& !( root instanceof UnionTableReference )
				&& assignments.size() == 1 && assignments.containsKey( root )
				&& !group.hasRealJoins()
				&& group.getTableReferenceJoins().stream().allMatch( join -> join.getJoinType() == SqlAstJoinType.LEFT )
				&& ColumnReferenceCheckingSqlAstWalker.canUseDirectRestriction( root, predicate, assignments.get( root ) );
	}

	private static Predicate suppliedPredicate(
			SoftDeleteMapping softDeleteMapping,
			TableGroup updatingTableGroup,
			EntityPersister entityDescriptor,
			PredicateCollector predicateCollector) {
		if ( softDeleteMapping != null ) {
			final var rootTableReference =
					(NamedTableReference)
							updatingTableGroup.resolveTableReference(
									updatingTableGroup.getNavigablePath(),
									entityDescriptor.getIdentifierTableDetails().getTableName()
							);
			return combinePredicates( predicateCollector.getPredicate(),
					softDeleteMapping.createNonDeletedRestriction( rootTableReference ) );
		}
		else {
			return predicateCollector.getPredicate();
		}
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
		if ( matchingIdsIntoIdTableInsert != null
				&& matchingIdsIntoIdTableInsert.jdbcOperation().dependsOnParameterBindings() ) {
			return true;
		}
		for ( var updater : tableUpdaters ) {
			if ( updater.jdbcUpdate.dependsOnParameterBindings()
					|| updater.jdbcInsert != null && updater.jdbcInsert.dependsOnParameterBindings()
					|| updater.updateReplacedRows != null && updater.updateReplacedRows.dependsOnParameterBindings() ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean isCompatibleWith(JdbcParameterBindings jdbcParameterBindings, QueryOptions queryOptions) {
		if ( matchingIdsIntoIdTableInsert != null
				&& !matchingIdsIntoIdTableInsert.jdbcOperation().isCompatibleWith( jdbcParameterBindings, queryOptions ) ) {
			return false;
		}
		for ( var updater : tableUpdaters ) {
			if ( !updater.jdbcUpdate.isCompatibleWith( jdbcParameterBindings, queryOptions ) ) {
				return false;
			}
			if ( updater.updateReplacedRows != null
					&& !updater.updateReplacedRows.isCompatibleWith( jdbcParameterBindings, queryOptions ) ) {
				return false;
			}
			if ( updater.jdbcInsert != null
				&& !updater.jdbcInsert.isCompatibleWith( jdbcParameterBindings, queryOptions ) ) {
				return false;
			}
		}
		return true;
	}

	protected TableReference resolveTableReference(
			ColumnReference columnReference,
			Map<String, TableReference> tableReferenceByAlias) {
		final var tableReferenceByQualifier =
				tableReferenceByAlias.get( columnReference.getQualifier() );
		if ( tableReferenceByQualifier != null ) {
			return tableReferenceByQualifier;
		}

		throw new SemanticException( "Assignment referred to column of a joined association: " + columnReference, (String) null );
	}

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
		return (NamedTableReference) tableReference;
	}

	private void addTableUpdaters(
			TableGroup updatingTableGroup,
			String tableExpression,
			Supplier<Consumer<SelectableConsumer>> tableKeyColumnVisitationSupplier,
			Map<TableReference, List<Assignment>> assignmentsByTable,
			@Nullable Assignment implicitVersion,
			InsertSelectStatement idTableInsert,
			QuerySpec idTableSubQuery,
			JdbcParameterBindings firstJdbcParameterBindings,
			ExecutionContext executionContext,
			List<TableUpdater> updaters) {

		// update `updatingTableReference`
		// set ...
		// where `keyExpression` in ( `idTableSubQuery` )

		final var updatingTableReference = updatingTableGroup.getTableReference(
				updatingTableGroup.getNavigablePath(),
				tableExpression,
				true
		);

		final var assignments = assignmentsByTable.get( updatingTableReference );
		if ( assignments == null || assignments.isEmpty() ) {
			// no assignments for this table - skip it
			return;
		}

		final var dmlTableReference =
				resolveUnionTableReference( updatingTableReference, tableExpression );
		final var sqlAstTranslatorFactory =
				executionContext.getSession().getFactory()
						.getJdbcServices().getJdbcEnvironment()
						.getSqlAstTranslatorFactory();

		final var keyExpression =
				resolveMutatingTableKeyExpression( dmlTableReference,
						tableKeyColumnVisitationSupplier );
		final boolean optional = isTableOptional( tableExpression );
		final var marker = optional ? idTable.getOptionalTableKey( tableExpression ) : null;
		final QuerySpec existingIds;
		final QuerySpec missingIds;
		if ( marker == null ) {
			existingIds = idTableSubQuery;
			missingIds = null;
		}
		else {
			final var keyColumn = keyExpression instanceof SqlTuple tuple
					? tuple.getExpressions().get( 0 )
					: keyExpression;
			ExecuteWithTemporaryTableHelper.addInsertSelection(
					idTableInsert,
					new ColumnReference(
							idTableInsert.getTargetTable(),
							marker.getColumnName(),
							false,
							null,
							marker.getJdbcMapping()
					),
					keyColumn
			);
			final var staged = new ColumnReference(
					TemporaryTable.DEFAULT_ALIAS,
					marker.getColumnName(),
					false,
					null,
					marker.getJdbcMapping()
			);
			existingIds = makeInsertSourceSelectQuerySpec( idTableSubQuery ).asSubQuery();
			existingIds.applyPredicate( new NullnessPredicate( staged, true ) );
			missingIds = makeInsertSourceSelectQuerySpec( idTableSubQuery );
			missingIds.applyPredicate( new NullnessPredicate( staged ) );
		}
		final var update = new UpdateStatement(
				dmlTableReference,
				assignments,
				rowRestriction(
						getEntityDescriptor(),
						dmlTableReference,
						new InSubQueryPredicate( keyExpression, existingIds, false )
				)
		);
		final var factory = executionContext.getSession().getFactory();
		final var plan = !( mutationQuerySupport instanceof StatementMutationSupport direct ) || optional ? null
				: direct.interpretTableUpdate(
						getEntityDescriptor(),
						assignedAttributes,
						update,
						implicitVersion,
						idTableInsert,
						idTableSubQuery
				);
		final Function<MutationStatement, JdbcOperationQueryMutation> translate = statement ->
				sqlAstTranslatorFactory.buildTranslator( new SqlAstTranslationRequest.QueryMutation( factory, statement ) )
						.translate( firstJdbcParameterBindings, executionContext.getQueryOptions() );
		if ( plan == null ) {
			updaters.add( new TableUpdater(
					translate.apply( update ),
					optional ? createTableInsert(
							tableExpression,
							dmlTableReference,
							keyExpression,
							tableKeyColumnVisitationSupplier,
							idTableSubQuery,
							missingIds,
							assignments,
							sqlAstTranslatorFactory,
							firstJdbcParameterBindings,
							executionContext
					) : null
			) );
		}
		else {
			final var commands = getEntityDescriptor().getGenerator().requiresIdentityColumn()
					? factory.getJdbcServices().getDialect().getIdentityColumnSupport()
							.getExplicitIdentityInsertCommands( tableExpression )
					: null;
			updaters.add( new TableUpdater(
					translate.apply( plan.update() ),
					translate.apply( plan.insert() ),
					translate.apply( plan.updateReplacedRows() ),
					commands
			) );
		}
	}

	protected boolean isTableOptional(String tableExpression) {
		final var entityPersister = getEntityDescriptor().getEntityPersister();
		for ( int i = 0; i < entityPersister.getTableSpan(); i++ ) {
			if ( tableExpression.equals( entityPersister.getTableName( i ) )
				&& entityPersister.isNullableTable( i ) ) {
				return true;
			}
		}
		return false;
	}

	private JdbcOperationQueryMutation createTableInsert(
			String targetTableExpression,
			NamedTableReference targetTableReference,
			Expression targetTableKeyExpression,
			Supplier<Consumer<SelectableConsumer>> tableKeyColumnVisitationSupplier,
			QuerySpec idTableSubQuery,
			@Nullable QuerySpec missingIds,
			List<Assignment> assignments,
			SqlAstTranslatorFactory sqlAstTranslatorFactory,
			JdbcParameterBindings firstJdbcParameterBindings,
			ExecutionContext executionContext) {

		final var sessionFactory = executionContext.getSession().getFactory();
		final var insertSourceSelectQuerySpec = missingIds == null
				? makeInsertSourceSelectQuerySpec( idTableSubQuery )
				: missingIds;
		if ( missingIds == null ) {
			insertSourceSelectQuerySpec.applyPredicate(
					new ExistsPredicate(
							createExistsSubQuerySpec(
									targetTableExpression,
									tableKeyColumnVisitationSupplier,
									idTableSubQuery,
									sessionFactory
							),
							true,
							sessionFactory.getTypeConfiguration().getBasicTypeForJavaType( Boolean.class )
					)
			);
		}

		// Collect the target column references from the key expressions
		final List<ColumnReference> targetColumnReferences = new ArrayList<>();
		if ( targetTableKeyExpression instanceof SqlTuple sqlTuple ) {
			final var expressions = sqlTuple.getExpressions();
			//noinspection unchecked
			targetColumnReferences.addAll( (Collection<? extends ColumnReference>) expressions );
		}
		else {
			targetColumnReferences.add( (ColumnReference) targetTableKeyExpression );
		}

		// And transform assignments to target column references and selections
		for ( var assignment : assignments ) {
			targetColumnReferences.addAll( assignment.getAssignable().getColumnReferences() );
			insertSourceSelectQuerySpec.getSelectClause()
					.addSqlSelection( new SqlSelectionImpl( assignment.getAssignedValue() ) );
		}

		final var insertSqlAst = new InsertSelectStatement( targetTableReference, getEntityDescriptor() );
		insertSqlAst.addTargetColumnReferences( targetColumnReferences.toArray( new ColumnReference[0] ) );
		insertSqlAst.setSourceSelectStatement( insertSourceSelectQuerySpec );

		return sqlAstTranslatorFactory.buildTranslator( new SqlAstTranslationRequest.QueryMutation( sessionFactory, insertSqlAst ) )
				.translate( firstJdbcParameterBindings, executionContext.getQueryOptions() );
	}

	protected QuerySpec createExistsSubQuerySpec(
			String targetTableExpression,
			Supplier<Consumer<SelectableConsumer>> tableKeyColumnVisitationSupplier,
			QuerySpec idTableSubQuery,
			SessionFactoryImplementor sessionFactory) {
		final var existsTableReference =
				new NamedTableReference( targetTableExpression, "dml_" );

		// Prepare a not exists sub-query to avoid violating constraints
		final var existsSubQuerySpec = new QuerySpec( false );
		existsSubQuerySpec.getSelectClause()
				.addSqlSelection( new SqlSelectionImpl(
						new QueryLiteral<>( 1,
								sessionFactory.getTypeConfiguration()
										.getBasicTypeForJavaType( Integer.class ) )
				) );
		existsSubQuerySpec.getFromClause()
				.addRoot( new TableGroupImpl( null, null,
						existsTableReference, getEntityDescriptor() ) );

		final var existsKeyColumnCollector = new TableKeyExpressionCollector( getEntityDescriptor() );
		tableKeyColumnVisitationSupplier.get().accept( (columnIndex, selection) -> {
			assert selection.getContainingTableExpression().equals( targetTableExpression );
			existsKeyColumnCollector.apply( matchingIdColumn( existsTableReference, selection ) );
		} );
		existsSubQuerySpec.applyPredicate(
				new ComparisonPredicate(
						existsKeyColumnCollector.buildKeyExpression(),
						ComparisonOperator.EQUAL,
						asExpression( idTableSubQuery.getSelectClause())
				)
		);
		return existsSubQuerySpec;
	}

	protected static QuerySpec makeInsertSourceSelectQuerySpec(QuerySpec idTableSubQuery) {
		final var idTableQuerySpec = new QuerySpec( true );
		final var fromClause = idTableSubQuery.getFromClause();
		for ( var root : fromClause.getRoots() ) {
			idTableQuerySpec.getFromClause().addRoot( root );
		}
		final var selectClause = idTableSubQuery.getSelectClause();
		for ( var sqlSelection : selectClause.getSqlSelections() ) {
			idTableQuerySpec.getSelectClause().addSqlSelection( sqlSelection );
		}
		idTableQuerySpec.applyPredicate( idTableSubQuery.getWhereClauseRestrictions() );
		return idTableQuerySpec;
	}

	protected Expression resolveMutatingTableKeyExpression(
			NamedTableReference dmlTableReference,
			Supplier<Consumer<SelectableConsumer>> tableKeyColumnVisitationSupplier) {
		final var keyColumnCollector = new TableKeyExpressionCollector( getEntityDescriptor() );
		tableKeyColumnVisitationSupplier.get().accept(
				(columnIndex, selection) -> {
					assert selection.getContainingTableExpression().equals( dmlTableReference.getTableExpression() );
					keyColumnCollector.apply( matchingIdColumn( dmlTableReference, selection ) );
				}
		);
		return keyColumnCollector.buildKeyExpression();
	}

	protected Expression asExpression(SelectClause selectClause) {
		final List<SqlSelection> sqlSelections = selectClause.getSqlSelections();
		if ( sqlSelections.size() == 1 ) {
			return sqlSelections.get( 0 ).getExpression();
		}
		final List<Expression> expressions = new ArrayList<>( sqlSelections.size() );
		for ( var sqlSelection : sqlSelections ) {
			expressions.add( sqlSelection.getExpression() );
		}
		return new SqlTuple( expressions, null );
	}

	protected void collectTableReference(
			TableReference tableReference,
			BiConsumer<String, TableReference> consumer) {
		consumer.accept( tableReference.getIdentificationVariable(), tableReference );
	}

	protected void collectTableReference(
			TableReferenceJoin tableReferenceJoin,
			BiConsumer<String, TableReference> consumer) {
		collectTableReference( tableReferenceJoin.getJoinedTableReference(), consumer );
	}

	@Override
	public int execute(JdbcParameterBindings jdbcParameterBindings, DomainQueryExecutionContext context) {
		if ( LOG.isTraceEnabled() ) {
			LOG.tracef(
					"Starting multi-table update execution - %s",
					getSqmStatement().getTarget().getModel().getName()
			);
		}

		final var executionContext = omittingLockingAndPaging( context );
		if ( matchingIdsIntoIdTableInsert == null ) {
			return executeMutation( tableUpdaters.get( 0 ).jdbcUpdate, jdbcParameterBindings, executionContext );
		}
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
					matchingIdsIntoIdTableInsert.jdbcOperation(),
					jdbcParameterBindings,
					executionContext
			);
			if ( rows == 0 && mutationQuerySupport != null ) {
				return 0;
			}
			final var support = mutationQuerySupport;
			final var matchingIds = support instanceof StatementMutationSupport
					? matchingIdTable( idTable, sessionUidAccess )
					: null;
			final var session = executionContext.getSession();
			if ( support instanceof StatementMutationSupport direct ) {
				direct.beforeUpdate( getEntityDescriptor(), matchingIds, assignedAttributes, session );
			}
			for ( var tableUpdater : tableUpdaters ) {
				updateTable(
						tableUpdater,
						rows,
						jdbcParameterBindings,
						executionContext
				);
			}
			if ( support instanceof StatementMutationSupport direct ) {
				direct.afterUpdate( getEntityDescriptor(), matchingIds, assignedAttributes, session );
			}
			else if ( logPlan != null ) {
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

	private void updateTable(
			TableUpdater tableUpdater,
			int expectedUpdateCount,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext) {
		if ( tableUpdater.updateReplacedRows != null ) {
			final int inserted = insertReplacements( tableUpdater, jdbcParameterBindings, executionContext );
			final var update = inserted == expectedUpdateCount && inserted > 0
					? tableUpdater.updateReplacedRows
					: tableUpdater.jdbcUpdate;
			executeMutation( update, jdbcParameterBindings, executionContext );
		}
		else {
			final int updated = executeMutation( tableUpdater.jdbcUpdate, jdbcParameterBindings, executionContext );
			if ( updated != expectedUpdateCount && tableUpdater.jdbcInsert != null ) {
				// Insert missing rows of an optional table.
				final int inserted = executeMutation( tableUpdater.jdbcInsert, jdbcParameterBindings, executionContext );
				assert inserted + updated == expectedUpdateCount;
			}
		}
	}

	private int insertReplacements(
			TableUpdater tableUpdater,
			JdbcParameterBindings bindings,
			ExecutionContext context) {
		final var insert = tableUpdater.jdbcInsert;
		assert insert != null;
		final var commands = tableUpdater.identityInsertCommands;
		if ( commands == null ) {
			return executeMutation( insert, bindings, context );
		}
		final var session = context.getSession();
		executeCommand( commands.enable(), session );
		try {
			return executeMutation( insert, bindings, context );
		}
		finally {
			executeCommand( commands.disable(), session );
		}
	}

	private int executeMutation(JdbcOperationQueryMutation jdbcUpdate, JdbcParameterBindings jdbcParameterBindings, ExecutionContext executionContext) {
		return executionContext.getSession().getFactory().getJdbcServices()
				.getJdbcMutationExecutor().execute(
						jdbcUpdate,
						jdbcParameterBindings,
						sql -> executionContext.getSession().getJdbcCoordinator()
								.getStatementPreparer().prepareStatement( sql ),
						(integer, preparedStatement) -> {},
						executionContext
				);
	}

	private static void executeCommand(String command, SharedSessionContractImplementor session) {
		session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				statement.execute( command );
			}
		} );
	}

	protected record TableUpdater(
			JdbcOperationQueryMutation jdbcUpdate,
			@Nullable JdbcOperationQueryMutation jdbcInsert,
			@Nullable JdbcOperationQueryMutation updateReplacedRows,
			@Nullable IdentityInsertCommands identityInsertCommands) {
		protected TableUpdater(JdbcOperationQueryMutation jdbcUpdate, @Nullable JdbcOperationQueryMutation jdbcInsert) {
			this( jdbcUpdate, jdbcInsert, null, null );
		}
	}

	// For Hibernate reactive
	protected List<TableUpdater> getTableUpdaters() {
		return tableUpdaters;
	}

	// For Hibernate reactive
	protected AfterUseAction getAfterUseAction() {
		return forceDropAfterUse ? AfterUseAction.DROP : temporaryTableStrategy.getTemporaryTableAfterUseAction();
	}

	// For Hibernate reactive
	protected TemporaryTable getIdTable() {
		return idTable;
	}

	// For Hibernate reactive
	protected TemporaryTableStrategy getTemporaryTableStrategy() {
		return temporaryTableStrategy;
	}

	// For Hibernate reactive
	protected @Nullable CacheableSqmInterpretation<InsertSelectStatement, JdbcOperationQueryMutation> getMatchingIdsIntoIdTableInsert() {
		return matchingIdsIntoIdTableInsert;
	}

	// For Hibernate reactive
	protected Function<SharedSessionContractImplementor, String> getSessionUidAccess() {
		return sessionUidAccess;
	}

	// For Hibernate reactive
	protected @Nullable JdbcParameter getSessionUidParameter() {
		return sessionUidParameter;
	}
}
