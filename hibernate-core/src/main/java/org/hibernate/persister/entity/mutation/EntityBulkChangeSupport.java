package org.hibernate.persister.entity.mutation;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.Internal;
import org.hibernate.dialect.temptable.spi.TemporaryTableKind;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.internal.TemporaryTableColumn;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper.TemporaryTableCreationWork;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper.TemporaryTableDropWork;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.sqm.mutation.internal.temptable.GlobalTemporaryTableStrategy;
import org.hibernate.query.sqm.mutation.internal.temptable.PersistentTableStrategy;
import org.hibernate.query.sqm.mutation.internal.temptable.TableMutationLog;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcLiteral;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import static org.hibernate.dialect.temptable.internal.TemporaryTable.CHANGE_LOG_PREFIX;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.keyIn;
import static org.hibernate.persister.entity.mutation.BulkStatement.notEqual;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;

/// Logs the entities of a hierarchy which mutation queries, and then the
/// session, modified during a transaction, so that the rows a state-management
/// strategy keeps for them are written when the transaction completes.
///
/// Each statement saves the identifiers of the entities it modifies with a uid
/// of its own. It may insert the keys returned by the mutation, copy them from
/// a staging table, or use the log itself as the table of matching identifiers.
/// When the transaction completes, the changes the session made to the
/// entities of the hierarchy are added to the log in one batch. Each row records
/// the kind of change, so reconciliation never needs a list of statement uids.
/// The net change to an entity is determined by whether it is logged, whether
/// its row still exists, and whether the strategy kept a row for it before the
/// transaction. The order of the changes is never needed.
///
/// The log is a global temporary table if the dialect supports them, a local
/// temporary table, created by the first mutation query of a transaction, if it
/// supports only those, and otherwise a persistent table shared by all sessions.
///
/// @author Gavin King
/// @since 8.1
@Internal
public abstract class EntityBulkChangeSupport implements TableMutationLog {
	/// The entities of the hierarchy which a session logged during a transaction.
	public static final class Changes {
		private final EnumSet<Change> kinds = EnumSet.noneOf( Change.class );
		private @Nullable UUID statementUid;
		private @Nullable UUID transactionUid;
		private boolean logCreated;
		private boolean hasIgnoredRows;

		private UUID transactionUid() {
			if ( transactionUid == null ) {
				transactionUid = UUID.randomUUID();
			}
			return transactionUid;
		}
	}

	/// Which logged changes restrict rows.
	enum Logged {
		/// Any logged change.
		ANY,
		/// A change the strategy records as a change.
		RECORDED,
		/// The creation of an entity by an insert statement or the session.
		CREATED,
		/// A deletion by a mutation query or by the session.
		DELETED
	}

	private final EntityPersister rootPersister;
	private final SessionFactoryImplementor factory;
	private final TemporaryTable log;
	private final TemporaryTableColumn changeColumn;
	private final TemporaryTableStrategy logStrategy;
	private final @Nullable GlobalTemporaryTableStrategy globalLog;
	private final @Nullable PersistentTableStrategy persistentLog;
	private final List<TemporaryTableColumn> keyColumns;
	private volatile @Nullable GeneratedKeyInsert generatedKeyInsert;

	private record GeneratedKeyInsert(JdbcParameter id, JdbcOperationQueryMutation operation) {}

	protected EntityBulkChangeSupport(
			@Nonnull EntityPersister rootPersister,
			@Nonnull RuntimeModelCreationContext creationContext) {
		this.rootPersister = rootPersister;
		this.factory = creationContext.getSessionFactory();
		final var dialect = creationContext.getDialect();
		final var globalStrategy = dialect.getGlobalTemporaryTableStrategy();
		final var localStrategy = dialect.getLocalTemporaryTableStrategy();
		logStrategy = globalStrategy != null ? globalStrategy
				: localStrategy != null ? localStrategy
				: dialect.getPersistentTemporaryTableStrategy();
		log = TemporaryTable.createChangeLog(
				creationContext.getBootModel().getEntityBinding( rootPersister.getEntityName() ),
				basename -> logStrategy.adjustTemporaryTableName( CHANGE_LOG_PREFIX + basename ),
				logStrategy.getTemporaryTableKind(),
				dialect,
				creationContext
		);
		changeColumn = castNonNull( log.getChangeColumn() );
		globalLog = logKind() == TemporaryTableKind.GLOBAL ? new GlobalTemporaryTableStrategy( log, factory ) : null;
		persistentLog = logKind() == TemporaryTableKind.PERSISTENT ? new PersistentTableStrategy( log, factory ) {} : null;
		final List<TemporaryTableColumn> keyColumns = new ArrayList<>();
		for ( var column : log.getPrimaryKeyColumns() ) {
			if ( column != log.getSessionUidColumn() ) {
				keyColumns.add( column );
			}
		}
		this.keyColumns = List.copyOf( keyColumns );
	}

	private TemporaryTableKind logKind() {
		return logStrategy.getTemporaryTableKind();
	}

	@Override
	public void prepare(
			@Nonnull MappingModelCreationProcess creationProcess,
			@Nonnull JdbcConnectionAccess connectionAccess) {
		if ( globalLog != null ) {
			globalLog.prepare( creationProcess, connectionAccess );
		}
		if ( persistentLog != null ) {
			persistentLog.prepare( creationProcess, connectionAccess );
		}
	}

	@Override
	public void release(
			@Nonnull SessionFactoryImplementor sessionFactory,
			@Nonnull JdbcConnectionAccess connectionAccess) {
		if ( globalLog != null ) {
			globalLog.release( sessionFactory, connectionAccess );
		}
		if ( persistentLog != null ) {
			persistentLog.release( sessionFactory, connectionAccess );
		}
	}

	@Nonnull
	public EntityPersister getRootPersister() {
		return rootPersister;
	}

	@Nonnull
	protected SessionFactoryImplementor getFactory() {
		return factory;
	}

	@Override
	public @Nonnull TemporaryTable getTable() {
		return log;
	}

	@Override
	public @Nonnull TemporaryTableStrategy getTableStrategy() {
		return logStrategy;
	}

	/// The entities which the given session logged during the current transaction.
	protected abstract Changes changes(@Nonnull SharedSessionContractImplementor session);

	@Override
	public void beginStatement(@Nonnull SharedSessionContractImplementor session) {
		final var changes = changes( session );
		ensureLogCreated( changes, session );
		changes.statementUid = UUID.randomUUID();
	}

	private void ensureLogCreated(Changes changes, SharedSessionContractImplementor session) {
		if ( logKind() == TemporaryTableKind.LOCAL && !changes.logCreated ) {
			session.doReturningWork( new TemporaryTableCreationWork( log, factory ) );
			changes.logCreated = true;
		}
	}

	@Override
	public @Nonnull String getStatementUid(@Nonnull SharedSessionContractImplementor session) {
		return castNonNull( changes( session ).statementUid ).toString();
	}

	@Override
	public InsertSelectStatement append(@Nonnull QuerySpec keys, @Nonnull Change change) {
		if ( keys.getSelectClause().getSqlSelections().size() != keyColumns.size() ) {
			throw new IllegalArgumentException( "Wrong number of identifier columns" );
		}
		final var insert = logInsert(
				change,
				value -> keys.getSelectClause().addSqlSelection( new SqlSelectionImpl( value ) )
		);
		insert.setSourceSelectStatement( keys );
		return insert;
	}

	private InsertSelectStatement logInsert(Change change, Consumer<Expression> addValue) {
		final var target = logTable( InsertSelectStatement.DEFAULT_ALIAS );
		final var insert = new InsertSelectStatement( target, List.of() );
		for ( var key : keyColumns ) {
			insert.addTargetColumnReference( column( target, key.getColumnName(), key.getJdbcMapping() ) );
		}
		insert.addTargetColumnReference( logColumn( target, changeColumn ) );
		addValue.accept( changeLiteral( change ) );
		final var transaction = log.getTransactionUidColumn();
		if ( transaction != null ) {
			insert.addTargetColumnReference( logColumn( target, transaction ) );
			addValue.accept( new SessionJdbcParameter( transaction ) {
				@Override
				protected Object getSessionValue(SharedSessionContractImplementor session) {
					return changes( session ).transactionUid();
				}
			} );
		}
		final var uid = new SessionJdbcParameter( castNonNull( log.getSessionUidColumn() ) ) {
			@Override
			protected Object getSessionValue(SharedSessionContractImplementor session) {
				return castNonNull( changes( session ).statementUid );
			}
		};
		insert.addTargetColumnReference( uidColumn( target ) );
		addValue.accept( uid );
		return insert;
	}

	@Override
	public void appendGeneratedIdentifiers(
			int count,
			@Nonnull Supplier<?> nextIdentifier,
			@Nonnull ExecutionContext context
	) {
		final var mapping = keyColumns.get( 0 ).getJdbcMapping();
		final var insert = generatedKeyInsert( mapping );
		factory.getJdbcServices().getJdbcMutationExecutor().executeBatch(
				insert.operation(),
				log.getTableExpression(),
				count,
				() -> {
					final var bindings = new JdbcParameterBindingsImpl( 1 );
					final var value = mapping.convertToRelationalValue( nextIdentifier.get() );
					bindings.addBinding( insert.id(), new JdbcParameterBindingImpl( mapping, value ) );
					return bindings;
				},
				context
		);
	}

	private GeneratedKeyInsert generatedKeyInsert(JdbcMapping mapping) {
		var plan = generatedKeyInsert;
		if ( plan == null ) {
			final var id = new JdbcParameterImpl( mapping );
			final List<Expression> values = new ArrayList<>();
			values.add( id );
			final var insert = logInsert( Change.CREATE, values::add );
			insert.setValuesList( List.of( new Values( values ) ) );
			plan = new GeneratedKeyInsert( id, newStatement().translate( insert ) );
			generatedKeyInsert = plan;
		}
		return plan;
	}

	@Override
	public void recordChange(Change change, SharedSessionContractImplementor session) {
		final var changes = changes( session );
		if ( change == Change.NONE ) {
			// An excluded update used the log only to stage its keys. Leave
			// them for normal cleanup instead of deleting them per statement.
			changes.hasIgnoredRows = true;
		}
		else {
			changes.kinds.add( change );
		}
	}

	/// Whether a mutation query or the session deleted entities of the hierarchy.
	static boolean hasRemovals(Changes changes) {
		return changes.kinds.contains( Change.DELETE );
	}

	static boolean hasOnlyRemovals(Changes changes) {
		return changes.kinds.size() == 1 && hasRemovals( changes );
	}

	/// Whether a mutation query or the session created entities of the hierarchy.
	static boolean hasCreations(Changes changes) {
		return changes.kinds.contains( Change.CREATE );
	}

	static boolean hasOnlyCreations(Changes changes) {
		return changes.kinds.size() == 1 && hasCreations( changes );
	}

	/// Release an unused log without allocating a changeset or diverting session work to it.
	public boolean discardIfEmpty(@Nonnull Changes changes, @Nonnull SharedSessionContractImplementor session) {
		if ( changes.kinds.isEmpty() ) {
			clear( changes, session );
			return true;
		}
		return false;
	}

	/// Logs the changes which the session made to entities of the hierarchy, in one batch.
	///
	/// @param ids the identifiers of the entities
	/// @param kinds the [kind][Change] of the change made to each entity
	public void logEntityChanges(
			@Nonnull Changes changes,
			@Nonnull List<Object> ids,
			@Nonnull List<Change> kinds,
			@Nonnull SharedSessionContractImplementor session) {
		if ( ids.isEmpty() ) {
			return;
		}
		final var statement = newStatement();
		final var table = logTable( InsertSelectStatement.DEFAULT_ALIAS );
		final var insert = new InsertSelectStatement( table, List.of() );
		final List<JdbcParameter> keyParameters = new ArrayList<>();
		final List<Expression> values = new ArrayList<>();
		final var identifier = rootPersister.getIdentifierMapping();
		for ( int i = 0; i < keyColumns.size(); i++ ) {
			final var column = keyColumns.get( i );
			// The log holds physical keys. Apply the same write transformation
			// as the entity insert to values supplied by the session.
			insert.addTargetColumnReference( new ColumnReference(
					table,
					column.getColumnName(),
					false,
					identifier.getSelectable( i ).getValueTransformer(),
					column.getJdbcMapping()
			) );
			final var parameter = statement.parameter( null, column.getJdbcMapping() );
			keyParameters.add( parameter );
			values.add( parameter );
		}
		insert.addTargetColumnReference( logColumn( table, changeColumn ) );
		final var kindParameter = statement.parameter( null, changeColumn.getJdbcMapping() );
		values.add( kindParameter );
		final var transaction = log.getTransactionUidColumn();
		if ( transaction != null ) {
			insert.addTargetColumnReference( logColumn( table, transaction ) );
			values.add( statement.parameter( changes.transactionUid(), transaction.getJdbcMapping() ) );
		}
		// The work queue has already merged changes to each entity into a single row.
		insert.addTargetColumnReference( uidColumn( table ) );
		values.add( statement.parameter( UUID.randomUUID(), uidMapping() ) );
		insert.setValuesList( List.of( new Values( values ) ) );
		final var operation = statement.translate( insert );
		final String sql = operation.getSqlString();
		final var jdbcCoordinator = session.getJdbcCoordinator();
		final var preparedStatement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
		try {
			for ( int i = 0; i < ids.size(); i++ ) {
				final var kind = kinds.get( i );
				changes.kinds.add( kind );
				statement.bind( kindParameter, kind.ordinal() );
				identifier.breakDownJdbcValues(
						ids.get( i ),
						(valueIndex, value, jdbcValueMapping) -> statement.bind( keyParameters.get( valueIndex ), value ),
						session
				);
				statement.bindParameters( operation, preparedStatement, session );
				preparedStatement.addBatch();
			}
			preparedStatement.executeBatch();
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper()
					.convert( e, "Could not log the entities changed by the session", sql );
		}
		finally {
			jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( preparedStatement );
			jdbcCoordinator.afterStatementExecution();
		}
	}

	/// Rollback discards the log rows. A DELETE in an aborted transaction
	/// could hide the original error. Only tables created on the connection
	/// may still need to be dropped before the connection is reused.
	public static void dropLocalLogsAfterFailure(
			Map<? extends EntityBulkChangeSupport, Changes> logs,
			SharedSessionContractImplementor session,
			Throwable failure
	) {
		for ( var entry : logs.entrySet() ) {
			final var changes = entry.getValue();
			if ( changes.logCreated ) {
				try {
					entry.getKey().clear( changes, session );
				}
				catch (RuntimeException | Error cleanupFailure) {
					failure.addSuppressed( cleanupFailure );
				}
			}
		}
	}

	/// Removes the rows of the transaction from the change log, unless the database
	/// deletes them when the transaction commits.
	public void clear(@Nonnull Changes changes, @Nonnull SharedSessionContractImplementor session) {
		if ( changes.logCreated ) {
			changes.logCreated = false;
			session.doWork( new TemporaryTableDropWork( log, factory ) );
		}
		else if ( ( changes.hasIgnoredRows || !changes.kinds.isEmpty() )
				&& !logStrategy.isTemporaryTableClearedOnCommit() ) {
			final var statement = newStatement();
			final var table = logTable( "l" );
			final var restriction = transactionRestriction( statement, table, changes );
			statement.executeUpdate( new DeleteStatement( table, restriction ), session );
		}
	}

	/// Only persistent logs are shared between transactions.
	private @Nullable Predicate transactionRestriction(
			BulkStatement statement,
			NamedTableReference table,
			Changes changes
	) {
		final var transaction = log.getTransactionUidColumn();
		return transaction == null ? null : equal(
				logColumn( table, transaction ),
				statement.parameter( changes.transactionUid(), transaction.getJdbcMapping() )
		);
	}

	/// Restricts rows to those whose key the change log holds, logged by changes of
	/// the given kind.
	///
	/// @param rowKey the key columns of the rows, in the order of the key of the log
	Predicate logged(
			BulkStatement statement,
			List<? extends Expression> rowKey,
			Changes changes,
			Logged logged) {
		final var table = logTable( "l" );
		// An uncorrelated subquery lets the database look up just the logged keys.
		final var select = statement.from( table );
		for ( var column : keyColumns ) {
			final var key = column( table, column.getColumnName(), column.getJdbcMapping() );
			select.getSelectClause().addSqlSelection( new SqlSelectionImpl( key ) );
		}
		select.applyPredicate( transactionRestriction( statement, table, changes ) );
		final var kind = logColumn( table, changeColumn );
		if ( changes.hasIgnoredRows && ( logged == Logged.ANY || logged == Logged.RECORDED ) ) {
			select.applyPredicate( notEqual( kind, changeLiteral( Change.NONE ) ) );
		}
		switch ( logged ) {
			case CREATED -> select.applyPredicate( equal( kind, changeLiteral( Change.CREATE ) ) );
			case DELETED -> select.applyPredicate( equal( kind, changeLiteral( Change.DELETE ) ) );
			case RECORDED -> {
				if ( hasRefreshes( changes ) ) {
					select.applyPredicate( notEqual( kind, changeLiteral( Change.REFRESH ) ) );
				}
			}
			case ANY -> {}
		}
		return keyIn( rowKey, select );
	}

	/// Whether the session logged changes which the strategy does not record as changes.
	boolean hasRefreshes(Changes changes) {
		return changes.kinds.contains( Change.REFRESH );
	}

	boolean hasOnlyRefreshes(Changes changes) {
		return changes.kinds.size() == 1 && hasRefreshes( changes );
	}

	/// The changeset identifier, as a call to a timestamp function, or as a
	/// parameter cast to the type of the column, so that it is compared at the
	/// precision at which the database stores it.
	static Expression changesetId(
			BulkStatement statement,
			@Nullable String timestampFunction,
			@Nullable Object changesetId,
			SelectableMapping mapping) {
		return timestampFunction == null
				? statement.cast( statement.parameter( changesetId, mapping.getJdbcMapping() ), mapping )
				: new SelfRenderingSqlFragmentExpression( timestampFunction, mapping.getJdbcMapping() );
	}

	private NamedTableReference logTable(String alias) {
		return table( log.getQualifiedTableName(), alias );
	}

	private ColumnReference uidColumn(NamedTableReference table) {
		return logColumn( table, castNonNull( log.getSessionUidColumn() ) );
	}

	private static ColumnReference logColumn(NamedTableReference table, TemporaryTableColumn column) {
		return column( table, column.getColumnName(), column.getJdbcMapping() );
	}

	private JdbcLiteral<Integer> changeLiteral(Change change) {
		return new JdbcLiteral<>( change.ordinal(), changeColumn.getJdbcMapping() );
	}

	private JdbcMapping uidMapping() {
		return castNonNull( log.getSessionUidColumn() ).getJdbcMapping();
	}

	BulkStatement newStatement() {
		return new BulkStatement( factory, rootPersister );
	}
}
