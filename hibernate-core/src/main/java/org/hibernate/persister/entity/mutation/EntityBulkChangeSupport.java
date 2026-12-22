package org.hibernate.persister.entity.mutation;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import static org.hibernate.dialect.temptable.internal.TemporaryTable.CHANGE_LOG_PREFIX;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.keyIn;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;

/// Logs the entities of a hierarchy which mutation queries, and then the
/// session, modified during a transaction, so that the rows a state-management
/// strategy keeps for them are written when the transaction completes.
///
/// Each statement saves the identifiers of the entities it modifies with a uid
/// of its own. It may insert the keys returned by the mutation, copy them from
/// a staging table, or use the log itself as the table of matching identifiers.
/// When the transaction completes, the changes the session made to the
/// entities of the hierarchy are added to the log in one batch, each kind of change
/// with a uid of its own. The net change to an entity is then determined by whether
/// it is logged, whether its row still exists, and whether the strategy kept a row
/// for it before the transaction, so the order of the changes is never needed.
///
/// The log is a global temporary table if the dialect supports them, a local
/// temporary table, created by the first mutation query of a transaction, if it
/// supports only those, and otherwise a persistent table shared by all sessions.
///
/// @author Gavin King
/// @since 8.1
@Internal
public abstract class EntityBulkChangeSupport implements TableMutationLog {
	/// An entity created by the session.
	public static final int CREATED = 0;
	/// An entity updated by the session.
	public static final int UPDATED = 1;
	/// An entity deleted by the session.
	public static final int DELETED = 2;
	/// An entity updated by the session only in attributes whose changes the
	/// strategy does not record as changes.
	public static final int REFRESHED = 3;

	/// The entities of the hierarchy which a session logged during a transaction.
	public static final class Changes {
		private @Nullable UUID statementUid;
		private final List<UUID> uids = new ArrayList<>();
		private final List<UUID> refreshingUids = new ArrayList<>();
		private final @Nullable UUID[] entityChangeUids = new UUID[4];
		private boolean logCreated;
		private final List<UUID> creationUids = new ArrayList<>();
		private final List<UUID> removalUids = new ArrayList<>();

		private UUID newUid() {
			final var uid = UUID.randomUUID();
			uids.add( uid );
			return uid;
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
	private final TemporaryTableStrategy logStrategy;
	private final @Nullable GlobalTemporaryTableStrategy globalLog;
	private final @Nullable PersistentTableStrategy persistentLog;
	private final List<TemporaryTableColumn> keyColumns;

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
	public InsertSelectStatement append(QuerySpec keys) {
		if ( keys.getSelectClause().getSqlSelections().size() != keyColumns.size() ) {
			throw new IllegalArgumentException( "Wrong number of identifier columns" );
		}
		final var target = logTable( InsertSelectStatement.DEFAULT_ALIAS );
		final var insert = new InsertSelectStatement( target, List.of() );
		for ( var key : keyColumns ) {
			insert.addTargetColumnReference( column( target, key.getColumnName(), key.getJdbcMapping() ) );
		}
		insert.addTargetColumnReference( uidColumn( target ) );
		final var uid = new SessionJdbcParameter( castNonNull( log.getSessionUidColumn() ) ) {
			@Override
			protected Object getSessionValue(SharedSessionContractImplementor session) {
				return castNonNull( changes( session ).statementUid );
			}
		};
		keys.getSelectClause().addSqlSelection( new SqlSelectionImpl( uid ) );
		insert.setSourceSelectStatement( keys );
		return insert;
	}

	@Override
	public void recordChange(Change change, SharedSessionContractImplementor session) {
		final var changes = changes( session );
		switch ( change ) {
			case CREATE -> changes.creationUids.add( recordStatement( changes ) );
			case UPDATE -> recordStatement( changes );
			case DELETE -> changes.removalUids.add( recordStatement( changes ) );
			case REFRESH -> changes.refreshingUids.add( recordStatement( changes ) );
			case NONE -> forgetStatement( session );
		}
	}

	/// Whether a mutation query or the session deleted entities of the hierarchy.
	static boolean hasRemovals(Changes changes) {
		return !changes.removalUids.isEmpty();
	}

	static boolean hasOnlyRemovals(Changes changes) {
		return hasRemovals( changes ) && changes.removalUids.size() == changes.uids.size();
	}

	/// Whether a mutation query or the session created entities of the hierarchy.
	static boolean hasCreations(Changes changes) {
		return !changes.creationUids.isEmpty();
	}

	/// Each logged statement and each kind of change made by the session
	/// contributes one uid. The creation uids are a subset of these.
	static boolean hasOnlyCreations(Changes changes) {
		return hasCreations( changes ) && changes.creationUids.size() == changes.uids.size();
	}

	/// Keep a statement only when it actually matched rows which the strategy records.
	protected static UUID recordStatement(Changes changes) {
		final var uid = castNonNull( changes.statementUid );
		changes.uids.add( uid );
		return uid;
	}

	/// Release an unused log without allocating a changeset or diverting session work to it.
	public boolean discardIfEmpty(@Nonnull Changes changes, @Nonnull SharedSessionContractImplementor session) {
		if ( changes.uids.isEmpty() ) {
			clear( changes, session );
			return true;
		}
		return false;
	}

	/// Removes the identifiers which the current mutation query logged, which belong to
	/// entities whose changes the strategy does not record at all.
	protected void forgetStatement(@Nonnull SharedSessionContractImplementor session) {
		final var changes = changes( session );
		final var uid = castNonNull( changes.statementUid );
		final var statement = newStatement();
		final var table = logTable( "l" );
		statement.executeUpdate(
				new DeleteStatement( table, equal( uidColumn( table ), statement.parameter( uid, uidMapping() ) ) ),
				session
		);
	}

	/// Logs the changes which the session made to entities of the hierarchy, in one batch.
	///
	/// @param ids the identifiers of the entities
	/// @param kinds the [kind][#UPDATED] of the change made to each entity
	public void logEntityChanges(
			@Nonnull Changes changes,
			@Nonnull List<Object> ids,
			@Nonnull List<Integer> kinds,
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
		insert.addTargetColumnReference( uidColumn( table ) );
		final var uidParameter = statement.parameter( null, uidMapping() );
		values.add( uidParameter );
		insert.setValuesList( List.of( new Values( values ) ) );
		final var operation = statement.translate( insert );
		final String sql = operation.getSqlString();
		final var jdbcCoordinator = session.getJdbcCoordinator();
		final var preparedStatement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
		try {
			for ( int i = 0; i < ids.size(); i++ ) {
				final int kind = kinds.get( i );
				var uid = changes.entityChangeUids[kind];
				if ( uid == null ) {
					uid = changes.newUid();
					changes.entityChangeUids[kind] = uid;
					if ( kind == REFRESHED ) {
						changes.refreshingUids.add( uid );
					}
					else if ( kind == DELETED ) {
						changes.removalUids.add( uid );
					}
					else if ( kind == CREATED ) {
						changes.creationUids.add( uid );
					}
				}
				identifier.breakDownJdbcValues(
						ids.get( i ),
						(valueIndex, value, jdbcValueMapping) -> statement.bind( keyParameters.get( valueIndex ), value ),
						session
				);
				statement.bind( uidParameter, uid );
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

	/// Removes the rows of the transaction from the change log, unless the database
	/// deletes them when the transaction commits.
	public void clear(@Nonnull Changes changes, @Nonnull SharedSessionContractImplementor session) {
		if ( changes.logCreated ) {
			session.doWork( new TemporaryTableDropWork( log, factory ) );
			changes.logCreated = false;
		}
		else if ( !changes.uids.isEmpty() && !logStrategy.isTemporaryTableClearedOnCommit() ) {
			final var statement = newStatement();
			final var table = logTable( "l" );
			// a persistent log is shared by the sessions
			final Predicate restriction =
					logKind() == TemporaryTableKind.PERSISTENT
							? statement.in( uidColumn( table ), changes.uids, uidMapping() )
							: null;
			statement.executeUpdate( new DeleteStatement( table, restriction ), session );
		}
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
		switch ( logged ) {
			case CREATED -> select.applyPredicate( statement.in( uidColumn( table ), changes.creationUids, uidMapping() ) );
			case DELETED -> select.applyPredicate( statement.in( uidColumn( table ), changes.removalUids, uidMapping() ) );
			case RECORDED, ANY -> {
				if ( logged == Logged.RECORDED && hasRefreshes( changes ) ) {
					select.applyPredicate( not( statement.in( uidColumn( table ), changes.refreshingUids, uidMapping() ) ) );
				}
				// A persistent log is shared by all sessions.
				if ( logKind() == TemporaryTableKind.PERSISTENT ) {
					select.applyPredicate( statement.in( uidColumn( table ), changes.uids, uidMapping() ) );
				}
			}
		}
		return keyIn( rowKey, select );
	}

	/// Whether the session logged changes which the strategy does not record as changes.
	boolean hasRefreshes(Changes changes) {
		return !changes.refreshingUids.isEmpty();
	}

	boolean hasOnlyRefreshes(Changes changes) {
		return hasRefreshes( changes ) && changes.refreshingUids.size() == changes.uids.size();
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
		final var column = castNonNull( log.getSessionUidColumn() );
		return column( table, column.getColumnName(), column.getJdbcMapping() );
	}

	private JdbcMapping uidMapping() {
		return castNonNull( log.getSessionUidColumn() ).getJdbcMapping();
	}

	BulkStatement newStatement() {
		return new BulkStatement( factory, rootPersister );
	}
}
