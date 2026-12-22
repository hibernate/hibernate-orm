package org.hibernate.query.sqm.mutation.internal.temptable;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import org.hibernate.LockMode;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper.TemporaryTableCreationWork;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper.TemporaryTableDropWork;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.jdbc.AbstractReturningWork;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.jdbc.AbstractWork;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.internal.CacheableSqmInterpretation;
import org.hibernate.query.sqm.mutation.internal.MultiTableSqmMutationConverter;
import org.hibernate.query.sqm.mutation.spi.AfterUseAction;
import org.hibernate.query.sqm.mutation.spi.BeforeUseAction;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.SimpleSelect;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static org.hibernate.query.sqm.mutation.internal.MatchingIdSelectionHelper.createMatchingIdSelection;
import static org.hibernate.sql.ast.spi.query.SqlAstTreeHelper.combinePredicates;

/**
 * @author Steve Ebersole
 */
public final class ExecuteWithTemporaryTableHelper {
	private ExecuteWithTemporaryTableHelper() {
	}

	/// Combines the given restriction of a statement which updates or deletes rows
	/// of a table of the given entity with the null restrictions which the
	/// state-management strategy of the entity contributes for the table.
	public static @Nullable Predicate rowRestriction(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull NamedTableReference table,
			@Nullable Predicate restriction) {
		final var predicate = new MutableObject<>( restriction );
		entityDescriptor.getRowLocator().forEachNullRestriction( table.getTableExpression(),
				column -> predicate.set( combinePredicates( predicate.get(),
						new NullnessPredicate( new ColumnReference( table, column ) ) ) ) );
		return predicate.get();
	}

	/// Combines the given restriction of a statement which selects the rows of the
	/// given entity to be updated or deleted with the null restrictions which the
	/// state-management strategy of the entity contributes for the tables of the
	/// given table group.
	public static @Nullable Predicate rowRestriction(
			@Nonnull EntityPersister entityDescriptor,
			@Nonnull TableGroup tableGroup,
			@Nullable Predicate restriction) {
		var predicate = restriction;
		if ( tableGroup.getPrimaryTableReference() instanceof NamedTableReference table ) {
			predicate = rowRestriction( entityDescriptor, table, predicate );
		}
		for ( var join : tableGroup.getTableReferenceJoins() ) {
			predicate = rowRestriction( entityDescriptor, join.getJoinedTableReference(), predicate );
		}
		return predicate;
	}

	public static @Nullable JdbcParameter createSessionUidParameter(
			@Nonnull TemporaryTable temporaryTable,
			@Nonnull Function<SharedSessionContractImplementor, String> sessionUidAccess
	) {
		final var column = temporaryTable.getSessionUidColumn();
		if ( column == null ) {
			return null;
		}
		return new SessionJdbcParameter( column ) {
			@Override
			protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
				return UUID.fromString( sessionUidAccess.apply( session ) );
			}
		};
	}

	public static CacheableSqmInterpretation<InsertSelectStatement, JdbcOperationQueryMutation> createMatchingIdsIntoIdTableInsert(
			MultiTableSqmMutationConverter sqmConverter,
			Predicate suppliedPredicate,
			TemporaryTable idTable,
			JdbcParameter sessionUidParameter,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext) {
		final var insert = createIdTableInsert( sqmConverter, suppliedPredicate, idTable, sessionUidParameter );
		return createTemporaryTableInsert( insert, jdbcParameterBindings, executionContext );
	}

	static InsertSelectStatement createIdTableInsert(
			MultiTableSqmMutationConverter sqmConverter,
			Predicate suppliedPredicate,
			TemporaryTable idTable,
			JdbcParameter sessionUidParameter) {
		final var mutatingTableGroup = sqmConverter.getMutatingTableGroup();
		final var mutatingEntityDescriptor = (EntityMappingType) mutatingTableGroup.getModelPart();

		final var idTableReference = new NamedTableReference(
				idTable.getTableExpression(),
				InsertSelectStatement.DEFAULT_ALIAS
		);
		final var idTableInsert = new InsertSelectStatement( idTableReference,
				mutatingEntityDescriptor.getEntityPersister() );

		for ( var temporaryTableColumn : idTable.getPrimaryKeyColumns() ) {
			idTableInsert.addTargetColumnReferences(
					new ColumnReference(
							idTableReference,
							temporaryTableColumn.getColumnName(),
							false,
							null,
							temporaryTableColumn.getJdbcMapping()
					)
			);
		}

		final var matchingIdSelection = createMatchingIdSelection(
				mutatingEntityDescriptor,
				mutatingTableGroup,
				true,
				suppliedPredicate
		);
		idTableInsert.setSourceSelectStatement( matchingIdSelection );

		if ( idTable.getSessionUidColumn() != null ) {
			final int jdbcPosition = matchingIdSelection.getSelectClause().getSqlSelections().size();
			matchingIdSelection.getSelectClause().addSqlSelection(
					new SqlSelectionImpl( jdbcPosition, sessionUidParameter )
			);
		}

		return idTableInsert;
	}

	public static void addInsertSelection(InsertSelectStatement insert, ColumnReference target, Expression value) {
		insert.addTargetColumnReference( target );
		insert.getSourceSelectStatement().getFirstQuerySpec().getSelectClause()
				.addSqlSelection( new SqlSelectionImpl( value ) );
	}

	/// The staging insert already applied the write transformation. Copy the
	/// stored value directly and return the physical target for in-place updates.
	public static ColumnReference copyStagedColumn(
			InsertSelectStatement insert,
			ColumnReference target,
			ColumnReference staged
	) {
		final var physical = target.withoutValueTransformer();
		addInsertSelection( insert, physical, staged.withoutValueTransformer() );
		return physical;
	}

	public static CacheableSqmInterpretation<InsertSelectStatement, JdbcOperationQueryMutation> createTemporaryTableInsert(
			InsertSelectStatement temporaryTableInsert,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext) {
		final var factory = executionContext.getSession().getFactory();
		final var jdbcEnvironment = factory.getJdbcServices().getJdbcEnvironment();
		final var lockOptions = executionContext.getQueryOptions().getLockOptions();
		final var lockMode = lockOptions.getLockMode();
		// Acquire a WRITE lock for the rows that are about to be modified
		lockOptions.setLockMode( LockMode.WRITE );
		// Visit the table joins and reset the lock mode if we encounter OUTER joins that are not supported
		final var sourceSelectStatement = temporaryTableInsert.getSourceSelectStatement();
		final var outerJoinLocking = jdbcEnvironment.getDialect().getLockingSupport().getMetadata().getOuterJoinLockingType();
		if ( sourceSelectStatement != null
				&& (outerJoinLocking == OuterJoinLockingType.UNSUPPORTED
						|| outerJoinLocking == OuterJoinLockingType.NON_NULL_TARGETS) ) {
			sourceSelectStatement.visitQuerySpecs( querySpec -> {
				querySpec.getFromClause().visitTableJoins( tableJoin -> {
					if ( tableJoin.isInitialized()
						&& tableJoin.getJoinType() != SqlAstJoinType.INNER ) {
						lockOptions.setLockMode( lockMode );
					}
				} );
			} );
		}
		lockOptions.setLockMode( lockMode );
		return new CacheableSqmInterpretation<>(
				temporaryTableInsert,
				jdbcEnvironment.getSqlAstTranslatorFactory()
						.buildTranslator( new SqlAstTranslationRequest.QueryMutation( factory, temporaryTableInsert ) )
						.translate( jdbcParameterBindings, executionContext.getQueryOptions() ),
				Map.of(),
				Map.of()
		);
	}

	public static int saveIntoTemporaryTable(
			JdbcOperationQueryMutation jdbcInsert,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext) {
		return executionContext.getSession().getFactory().getJdbcServices().getJdbcMutationExecutor().execute(
				jdbcInsert,
				jdbcParameterBindings,
				sql -> executionContext.getSession().getJdbcCoordinator()
						.getStatementPreparer().prepareStatement( sql ),
				(integer, preparedStatement) -> {},
				executionContext
		);
	}

	public static QuerySpec createIdTableSelectQuerySpec(
			TemporaryTable idTable,
			JdbcParameter sessionUidParameter,
			EntityMappingType entityDescriptor,
			ExecutionContext executionContext) {
		return createIdTableSelectQuerySpec(
				idTable,
				null,
				sessionUidParameter,
				entityDescriptor,
				executionContext
		);
	}

	public static QuerySpec createIdTableSelectQuerySpec(
			TemporaryTable idTable,
			ModelPart fkModelPart,
			JdbcParameter sessionUidParameter,
			EntityMappingType entityDescriptor,
			ExecutionContext executionContext) {
		final var querySpec = new QuerySpec( false );

		final var idTableReference = new NamedTableReference(
				idTable.getTableExpression(),
				TemporaryTable.DEFAULT_ALIAS,
				true
		);
		final var idTableGroup = new StandardTableGroup(
				true,
				new NavigablePath( idTableReference.getTableExpression() ),
				entityDescriptor,
				null,
				idTableReference,
				null,
				executionContext.getSession().getFactory()
		);

		querySpec.getFromClause().addRoot( idTableGroup );

		applyIdTableSelections( querySpec, idTableReference, idTable, fkModelPart, entityDescriptor );
		applyIdTableRestrictions( querySpec, idTableReference, idTable, sessionUidParameter );

		return querySpec;
	}

	private static void applyIdTableSelections(
			QuerySpec querySpec,
			TableReference tableReference,
			TemporaryTable idTable,
			ModelPart fkModelPart,
			EntityMappingType entityDescriptor) {
		if ( fkModelPart == null ) {
			final int size = entityDescriptor.getIdentifierMapping().getJdbcTypeCount();
			for ( int i = 0; i < size; i++ ) {
				final var temporaryTableColumn = idTable.getColumns().get( i );
				if ( temporaryTableColumn != idTable.getSessionUidColumn() ) {
					querySpec.getSelectClause().addSqlSelection(
							new SqlSelectionImpl(
									i,
									new ColumnReference(
											tableReference,
											temporaryTableColumn.getColumnName(),
											false,
											null,
											temporaryTableColumn.getJdbcMapping()
									)
							)
					);
				}
			}
		}
		else {
			fkModelPart.forEachSelectable( (i, selectableMapping) -> {
				querySpec.getSelectClause().addSqlSelection(
						new SqlSelectionImpl(
								i,
								new ColumnReference(
										tableReference,
										selectableMapping.getSelectionExpression(),
										false,
										null,
										selectableMapping.getJdbcMapping()
								)
						)
				);
			} );
		}
	}

	static void applyIdTableRestrictions(
			QuerySpec querySpec,
			TableReference idTableReference,
			TemporaryTable idTable,
			JdbcParameter sessionUidParameter) {
		final var sessionUidColumn = idTable.getSessionUidColumn();
		if ( sessionUidColumn != null ) {
			querySpec.applyPredicate(
					new ComparisonPredicate(
							new ColumnReference(
									idTableReference,
									sessionUidColumn.getColumnName(),
									false,
									null,
									sessionUidColumn.getJdbcMapping()
							),
							ComparisonOperator.EQUAL,
							sessionUidParameter
					)
			);
		}
	}

	public static boolean performBeforeTemporaryTableUseActions(
			TemporaryTable temporaryTable,
			TemporaryTableStrategy temporaryTableStrategy,
			ExecutionContext executionContext) {
		return performBeforeTemporaryTableUseActions(
				temporaryTable,
				temporaryTableStrategy.getTemporaryTableBeforeUseAction(),
				executionContext
		);
	}

	private static boolean performBeforeTemporaryTableUseActions(
			TemporaryTable temporaryTable,
			BeforeUseAction beforeUseAction,
			ExecutionContext executionContext) {
		final var factory = executionContext.getSession().getFactory();
		final var dialect = factory.getJdbcServices().getDialect();
		return beforeUseAction == BeforeUseAction.CREATE
			&& doWork( executionContext,
				new TemporaryTableCreationWork( temporaryTable, factory ) );
	}

//	public static int[] loadInsertedRowNumbers(
//			TemporaryTable temporaryTable,
//			Function<SharedSessionContractImplementor, String> sessionUidAccess,
//			int rows,
//			ExecutionContext executionContext) {
//		final String sqlSelect =
//				createInsertedRowNumbersSelectSql( temporaryTable, sessionUidAccess, executionContext );
//		return loadInsertedRowNumbers( sqlSelect, temporaryTable, sessionUidAccess, rows, executionContext );
//	}

	public static int[] loadInsertedRowNumbers(
			String sqlSelect,
			TemporaryTable temporaryTable,
			Function<SharedSessionContractImplementor, String> sessionUidAccess,
			int rows,
			ExecutionContext executionContext) {
		final var sessionUidColumn = temporaryTable.getSessionUidColumn();
		final var session = executionContext.getSession();
		final var jdbcCoordinator = session.getJdbcCoordinator();
		PreparedStatement preparedStatement = null;
		try {
			preparedStatement = jdbcCoordinator.getStatementPreparer().prepareStatement( sqlSelect );
			if ( sessionUidColumn != null ) {
				//noinspection unchecked
				sessionUidColumn.getJdbcMapping().getJdbcValueBinder().bind(
						preparedStatement,
						UUID.fromString( sessionUidAccess.apply( session ) ),
						1,
						session
				);
			}
			final var resultSet = jdbcCoordinator.getResultSetReturn().extract( preparedStatement, sqlSelect );
			final var rowNumbers = new int[rows];
			try {
				int rowIndex = 0;
				while (resultSet.next()) {
					rowNumbers[rowIndex++] = resultSet.getInt( 1 );
				}
				return rowNumbers;
			}
			catch ( IndexOutOfBoundsException e ) {
				throw new IllegalArgumentException( "Expected " + rows + " to be inserted but found more", e );
			}
		}
		catch( SQLException ex ) {
			throw new IllegalStateException( ex );
		}
		finally {
			if ( preparedStatement != null ) {
				try {
					jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( preparedStatement );
				}
				catch( Throwable ignore ) {
					// ignore
				}
				jdbcCoordinator.afterStatementExecution();
			}
		}
	}

	public static String createInsertedRowNumbersSelectSql(
			TemporaryTable temporaryTable,
			ExecutionContext executionContext) {
		final var sessionUidColumn = temporaryTable.getSessionUidColumn();

		final var rowNumberColumn =
				temporaryTable.getColumns()
						.get( temporaryTable.getColumns().size() - (sessionUidColumn == null ? 1 : 2 ) );
		assert rowNumberColumn != null;

		final var session = executionContext.getSession();
		final var simpleSelect =
				new SimpleSelect( session.getFactory() )
						.setTableName( temporaryTable.getQualifiedTableName() )
						.addColumn( rowNumberColumn.getColumnName() );
		if ( sessionUidColumn != null ) {
			simpleSelect.addRestriction( sessionUidColumn.getColumnName() );
		}
		return simpleSelect.toStatementString();
	}

	public static void performAfterTemporaryTableUseActions(
			TemporaryTable temporaryTable,
			Function<SharedSessionContractImplementor, String> sessionUidAccess,
			AfterUseAction afterUseAction,
			ExecutionContext executionContext) {
		final var factory = executionContext.getSession().getFactory();
		final var dialect = factory.getJdbcServices().getDialect();
		switch ( afterUseAction ) {
			case CLEAN:
				TemporaryTableHelper.cleanTemporaryTableRows(
						temporaryTable,
						dialect.getTemporaryTableExporter(),
						sessionUidAccess,
						executionContext.getSession()
				);
				break;
			case DROP:
				doWork( executionContext,
						new TemporaryTableDropWork( temporaryTable, factory ) );
		}
	}

	private static <T> T doWork(
			ExecutionContext executionContext,
			AbstractReturningWork<T> temporaryTableCreationWork) {
		return executionContext.getSession().doReturningWork( temporaryTableCreationWork );
	}

	private static void doWork(
			ExecutionContext executionContext,
			AbstractWork temporaryTableDropWork) {
		executionContext.getSession().doWork( temporaryTableDropWork );
	}
}
