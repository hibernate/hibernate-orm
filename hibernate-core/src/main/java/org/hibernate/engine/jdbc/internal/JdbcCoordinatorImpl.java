package org.hibernate.engine.jdbc.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.HibernateException;
import org.hibernate.TransactionException;
import org.hibernate.engine.jdbc.batch.spi.Batch;
import org.hibernate.engine.jdbc.batch.spi.BatchKey;
import org.hibernate.engine.jdbc.batch.spi.GroupedBatch;
import org.hibernate.engine.jdbc.batch.spi.SingleStatementBatch;
import org.hibernate.engine.jdbc.mutation.group.PreparedStatementGroup;
import org.hibernate.engine.jdbc.mutation.internal.PreparedStatementGroupSingleTable;
import org.hibernate.engine.jdbc.spi.JdbcCoordinator;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.jdbc.spi.JdbcWrapper;
import org.hibernate.engine.jdbc.spi.MutationStatementPreparer;
import org.hibernate.engine.jdbc.spi.ResultSetReturn;
import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;
import org.hibernate.engine.jdbc.spi.StatementPreparer;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.jdbc.WorkExecutor;
import org.hibernate.jdbc.WorkExecutorVisitable;
import org.hibernate.resource.jdbc.internal.LogicalConnectionManagedImpl;
import org.hibernate.resource.jdbc.internal.LogicalConnectionProvidedImpl;
import org.hibernate.resource.jdbc.internal.ResourceRegistryStandardImpl;
import org.hibernate.resource.jdbc.spi.JdbcSessionOwner;
import org.hibernate.resource.jdbc.spi.LogicalConnectionImplementor;
import org.hibernate.resource.transaction.backend.jdbc.spi.JdbcResourceTransaction;
import org.hibernate.sql.spi.mutation.jdbc.PreparableMutationOperation;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.function.Supplier;

import static org.hibernate.ConnectionReleaseMode.AFTER_STATEMENT;
import static org.hibernate.engine.jdbc.batch.internal.JdbcBatchLogging.JDBC_BATCH_LOGGER;
import static org.hibernate.engine.jdbc.internal.JdbcLogging.JDBC_LOGGER;
import static org.hibernate.resource.jdbc.internal.LogicalConnectionLogging.LOGICAL_CONNECTION_LOGGER;

/**
 * Standard implementation of {@link JdbcCoordinator}.
 *
 * @author Steve Ebersole
 * @author Brett Meyer
 * @author Sanne Grinovero
 */
public class JdbcCoordinatorImpl implements JdbcCoordinator {
	private static final boolean TRACE_ENABLED = JDBC_LOGGER.isTraceEnabled();

	private transient final @Nonnull LogicalConnectionImplementor logicalConnection;
	private transient final @Nonnull JdbcSessionOwner owner;

	private transient final @Nonnull JdbcServices jdbcServices;

	private transient @Nullable Batch currentBatch;

	private transient @Nullable Integer currentBatchSize;

	private transient long transactionTimeOutInstant = -1;

	private @Nullable Statement lastQuery;
	private final boolean isUserSuppliedConnection;

	/**
	 * If true, manually (and temporarily) circumvent aggressive release processing.
	 */
	private boolean releasesEnabled = true;

	/**
	 * Constructs a {@code JdbcCoordinatorImpl}
	 *
	 * @param userSuppliedConnection The user supplied connection (may be null)
	 */
	public JdbcCoordinatorImpl(
			@Nullable Connection userSuppliedConnection,
			@Nonnull JdbcSessionOwner owner,
			@Nonnull JdbcServices jdbcServices) {
		this.owner = owner;
		this.jdbcServices = jdbcServices;
		this.isUserSuppliedConnection = userSuppliedConnection != null;
		this.logicalConnection = createLogicalConnection( userSuppliedConnection, owner );
		if ( TRACE_ENABLED ) {
			JDBC_LOGGER.jdbcCoordinatorCreated( hashCode() );
		}
	}

	@Nonnull
	private static LogicalConnectionImplementor createLogicalConnection(
			@Nullable Connection userSuppliedConnection,
			@Nonnull JdbcSessionOwner owner) {
		final var resourceRegistry =
				new ResourceRegistryStandardImpl( owner.getJdbcSessionContext().getEventHandler() );
		return userSuppliedConnection == null
				? new LogicalConnectionManagedImpl( owner, resourceRegistry )
				: new LogicalConnectionProvidedImpl( userSuppliedConnection, resourceRegistry );
	}

	private JdbcCoordinatorImpl(
			@Nonnull LogicalConnectionImplementor logicalConnection,
			boolean isUserSuppliedConnection,
			@Nonnull JdbcSessionOwner owner) {
		this.logicalConnection = logicalConnection;
		this.isUserSuppliedConnection = isUserSuppliedConnection;
		this.owner = owner;
		this.jdbcServices = owner.getJdbcSessionContext().getJdbcServices();
		if ( TRACE_ENABLED ) {
			JDBC_LOGGER.jdbcCoordinatorCreated( hashCode() );
		}
	}

	@Override
	@Nonnull
	public LogicalConnectionImplementor getLogicalConnection() {
		return logicalConnection;
	}

	/**
	 * Access to the {@link SqlExceptionHelper}
	 *
	 * @return The {@code SqlExceptionHelper}
	 */
	@Nonnull
	public SqlExceptionHelper sqlExceptionHelper() {
		return jdbcServices.getSqlExceptionHelper();
	}

	private int flushDepth;

	@Override
	public void flushBeginning() {
		if ( flushDepth == 0 ) {
			releasesEnabled = false;
		}
		flushDepth++;
	}

	@Override
	public void flushEnding() {
		flushDepth--;
		if ( flushDepth < 0 ) {
			throw new HibernateException( "Mismatched flush handling" );
		}
		if ( flushDepth == 0 ) {
			releasesEnabled = true;
		}

		afterStatementExecution();
	}

	@Override
	@Nullable
	public Connection close() {
		if ( TRACE_ENABLED ) {
			JDBC_LOGGER.closingJdbcCoordinator( hashCode() );
		}
		final Connection connection;
		try {
			if ( currentBatch != null ) {
				JDBC_BATCH_LOGGER.closingUnreleasedBatch( hashCode() );
				currentBatch.release();
				currentBatch = null;
				currentBatchSize = null;
			}
		}
		finally {
			connection = logicalConnection.close();
		}
		return connection;
	}

	@Override
	@Nonnull
	public GroupedBatch getGroupedBatch(
			@Nonnull BatchKey key,
			@Nullable Integer batchSize,
			@Nonnull Supplier<PreparedStatementGroup> statementGroupSupplier) {
		return getBatch(
				key,
				batchSize,
				GroupedBatch.class,
				() -> owner.getJdbcSessionContext().getBatchBuilder()
						.buildGroupedBatch( key, batchSize, statementGroupSupplier, this )
		);
	}

	@Nonnull
	private <B extends Batch> B getBatch(
			@Nonnull BatchKey key,
			@Nullable Integer batchSize,
			@Nonnull Class<B> batchType,
			@Nonnull Supplier<B> batchSupplier) {
		if ( currentBatch != null ) {
			if ( currentBatch.getKey().equals( key ) && batchType.isInstance( currentBatch )
				&& Objects.equals( currentBatchSize, batchSize ) ) {
				return batchType.cast( currentBatch );
			}
			else {
				try {
					currentBatch.execute();
				}
				finally {
					if ( currentBatch != null ) {
						currentBatch.release();
						currentBatch = null;
					}
				}
			}
		}

		currentBatch = batchSupplier.get();
		currentBatchSize = batchSize;
		return batchType.cast( currentBatch );
	}

	@Override
	@Nonnull
	public GroupedBatch getGroupedBatch(
			@Nonnull BatchKey key,
			@Nullable Integer batchSize,
			@Nonnull PreparableMutationOperation mutationOperation) {
		final var session = (SharedSessionContractImplementor) owner;
		return getGroupedBatch(
				key,
				batchSize,
				() -> new PreparedStatementGroupSingleTable( mutationOperation, session )
		);
	}

	@Override
	@Nonnull
	public SingleStatementBatch getSingleStatementBatch(
			@Nonnull BatchKey key,
			@Nullable Integer batchSize,
			@Nonnull PreparableMutationOperation mutationOperation) {
		return getBatch(
				key,
				batchSize,
				SingleStatementBatch.class,
				() -> owner.getJdbcSessionContext().getBatchBuilder()
						.buildSingleStatementBatch( key, batchSize, mutationOperation, this )
		);
	}

	@Override
	public void executeBatch() {
		if ( currentBatch != null ) {
			try {
				currentBatch.execute();
			}
			finally {
				if ( currentBatch != null ) { // abortBatch() might have been called
					currentBatch.release();
					currentBatch = null;
					currentBatchSize = null;
				}
			}
		}
	}

	@Override
	public void conditionallyExecuteBatch(@Nullable BatchKey key) {
		if ( currentBatch != null && !currentBatch.getKey().equals( key ) ) {
			if ( JDBC_BATCH_LOGGER.isTraceEnabled() ) {
				JDBC_BATCH_LOGGER.conditionallyExecutingBatch(
						currentBatch.getKey().toLoggableString() );
			}
			try {
				currentBatch.execute();
			}
			finally {
				if ( currentBatch != null ) { // abortBatch() might have been called
					currentBatch.release();
					currentBatch = null;
					currentBatchSize = null;
				}
			}
		}
	}

	@Override
	public void abortBatch() {
		if ( currentBatch != null ) {
			if ( JDBC_BATCH_LOGGER.isTraceEnabled() ) {
				JDBC_BATCH_LOGGER.abortingBatch(
						currentBatch.getKey().toLoggableString() );
			}
			currentBatch.release();
			currentBatch = null;
			currentBatchSize = null;
		}
	}

	private transient @Nullable StatementPreparer statementPreparer;

	@Override
	@Nonnull
	public StatementPreparer getStatementPreparer() {
		if ( statementPreparer == null ) {
			statementPreparer = new StatementPreparerImpl( this, jdbcServices );
		}
		return statementPreparer;
	}

	private transient @Nullable MutationStatementPreparer mutationStatementPreparer;

	@Override
	@Nonnull
	public MutationStatementPreparer getMutationStatementPreparer() {
		if ( mutationStatementPreparer == null ) {
			mutationStatementPreparer = new MutationStatementPreparerImpl( this, jdbcServices );
		}
		return mutationStatementPreparer;
	}

	private transient @Nullable ResultSetReturn resultSetExtractor;

	@Override
	@Nonnull
	public ResultSetReturn getResultSetReturn() {
		if ( resultSetExtractor == null ) {
			resultSetExtractor = new ResultSetReturnImpl( this, jdbcServices );
		}
		return resultSetExtractor;
	}

	@Override
	public void setTransactionTimeOut(int seconds) {
		transactionTimeOutInstant = System.currentTimeMillis() + ( seconds * 1000L );
	}

	@Override
	public void flushBeforeTransactionCompletion() {
		getJdbcSessionOwner().flushBeforeTransactionCompletion();
	}

	@Override
	public int determineRemainingTransactionTimeOutPeriod() {
		if ( transactionTimeOutInstant < 0 ) {
			return -1;
		}
		final long millisecondsRemaining = transactionTimeOutInstant - System.currentTimeMillis();
		if ( millisecondsRemaining <= 0L ) {
			throw new TransactionException( "Transaction timeout expired" );
		}
		return Math.max( (int) (millisecondsRemaining / 1000), 1 );
	}

	@Override
	public void afterStatementExecution() {
		final var connectionReleaseMode = getLogicalConnection().resolvedConnectionReleaseMode();
		if ( LOGICAL_CONNECTION_LOGGER.isTraceEnabled() ) {
			LOGICAL_CONNECTION_LOGGER.statementExecutionCompleted( connectionReleaseMode, hashCode() );
		}
		if ( connectionReleaseMode == AFTER_STATEMENT ) {
			if ( !releasesEnabled ) {
				LOGICAL_CONNECTION_LOGGER.skippingAggressiveConnectionRelease( "manually disabled" );
			}
			else if ( hasRegisteredResources() ) {
				LOGICAL_CONNECTION_LOGGER.skippingAggressiveConnectionRelease( "registered resources" );
			}
			else {
				getLogicalConnection().afterStatement();
			}
		}
	}

	/**
	 * Notification that a {@link SQLException} has occurred
	 * while executing a JDBC {@linkplain java.sql.Statement}
	 * or {@link java.sql.PreparedStatement}. This gives us a
	 * chance to mark the current transaction as rollback-only
	 * on those databases where exceptions always cause the
	 * transaction to be marked for rollback (PostgreSQL).
	 */
	@Override
	public void afterFailedStatementExecution(@Nonnull SQLException sqlException) {
		if ( jdbcServices.getDialect().causesRollback( sqlException ) ) {
			getLogicalConnection().markRollbackOnly();
		}
	}

	@Override
	public void afterTransaction() {
		transactionTimeOutInstant = -1;
		switch ( logicalConnection.resolvedConnectionReleaseMode() ) {
			case AFTER_STATEMENT:
			case AFTER_TRANSACTION:
			case BEFORE_TRANSACTION_COMPLETION:
				logicalConnection.afterTransaction();
		}
	}

	private boolean hasRegisteredResources() {
		return getLogicalConnection().getResourceRegistry().hasRegisteredResources();
	}

	@Override
	@Nullable
	public <T> T coordinateWork(@Nonnull WorkExecutorVisitable<T> work) {
		final var connection = getLogicalConnection().getPhysicalConnection();
		try {
			final T result = work.accept( new WorkExecutor<>(), connection );
			afterStatementExecution();
			return result;
		}
		catch ( SQLException e ) {
			afterFailedStatementExecution( e );
			throw sqlExceptionHelper().convert( e, "Error executing work" );
		}
	}

	@Override
	public boolean isReadyForSerialization() {
		return isUserSuppliedConnection
				? ! getLogicalConnection().isPhysicallyConnected()
				: ! hasRegisteredResources();
	}

	@Override
	@SuppressWarnings("unchecked")
	public void registerLastQuery(@Nullable Statement statement) {
//		if ( TRACE_ENABLED ) {
//			LOG.tracef( "Registering last query statement [%s] @%s", statement, hashCode() );
//		}
		if ( statement instanceof JdbcWrapper ) {
			final var wrapper = (JdbcWrapper<Statement>) statement;
			registerLastQuery( wrapper.getWrappedObject() );
		}
		else {
			lastQuery = statement;
		}
	}

	@Override
	public void cancelLastQuery() {
		try {
			if ( lastQuery != null ) {
				lastQuery.cancel();
			}
		}
		catch ( SQLException sqle ) {
			throw safeSqlExceptionHelper().convert( sqle, "Cannot cancel query" );
		}
		finally {
			lastQuery = null;
		}
	}

	@Nonnull
	private SqlExceptionHelper safeSqlExceptionHelper() {
		final var sqlExceptionHelper = sqlExceptionHelper();
		//Should always be non-null, but to make sure as the implementation is lazy:
		return sqlExceptionHelper == null ? new SqlExceptionHelper( false ) : sqlExceptionHelper;
	}

	@Override
	public void enableReleases() {
		releasesEnabled = true;
	}

	@Override
	public void disableReleases() {
		releasesEnabled = false;
	}

	@Override
	public boolean isActive() {
		return owner.getJdbcSessionContext().isActive();
	}

	@Override
	public void afterTransactionBegin() {
		if ( TRACE_ENABLED ) {
			JDBC_LOGGER.jdbcCoordinatorAfterTransactionBegin( hashCode() );
		}
		owner.afterTransactionBegin();
	}

	@Override
	public void validateBeforeCompletion() {
		owner.validateBeforeCompletion();
	}

	@Override
	public void beforeTransactionCompletion() {
		if ( TRACE_ENABLED ) {
			JDBC_LOGGER.jdbcCoordinatorBeforeTransactionCompletion( hashCode() );
		}
		owner.beforeTransactionCompletion();
	}

	@Override
	public void beforeTransactionCommit() {
		owner.beforeTransactionCommit();
		logicalConnection.beforeTransactionCompletion();
	}

	@Override
	public void afterTransactionCompletion(boolean successful, boolean delayed) {
		if ( TRACE_ENABLED ) {
			JDBC_LOGGER.jdbcCoordinatorAfterTransactionCompletion(
					successful ? "successful" : "unsuccessful",
					hashCode() );
		}
		afterTransaction();
		owner.afterTransactionCompletion( successful, delayed );
	}

	@Override
	@Nonnull
	public JdbcSessionOwner getJdbcSessionOwner() {
		return owner;
	}

	@Override
	@Nonnull
	public JdbcResourceTransaction getResourceLocalTransaction() {
		return logicalConnection.getPhysicalJdbcTransaction();
	}

	/**
	 * JDK serialization hook
	 *
	 * @param oos The stream into which to write our state
	 *
	 * @throws IOException Trouble accessing the stream
	 */
	@Override
	public void serialize(@Nonnull ObjectOutputStream oos) throws IOException {
		if ( !isReadyForSerialization() ) {
			throw new HibernateException( "Cannot serialize Session while connected" );
		}
		oos.writeBoolean( isUserSuppliedConnection );
		logicalConnection.serialize( oos );
	}

	/**
	 * JDK deserialization hook
	 *
	 * @param ois The stream into which to write our state
	 * @param owner The Jdbc Session owner which owns the JdbcCoordinatorImpl to be deserialized.
	 *
	 * @return The deserialized {@code JdbcCoordinatorImpl}
	 *
	 * @throws IOException Trouble accessing the stream
	 * @throws ClassNotFoundException Trouble reading the stream
	 */
	@Nonnull
	public static JdbcCoordinatorImpl deserialize(@Nonnull ObjectInputStream ois, @Nonnull JdbcSessionOwner owner)
			throws IOException, ClassNotFoundException {
		final boolean isUserSuppliedConnection = ois.readBoolean();
		final var logicalConnection =
				isUserSuppliedConnection
						? LogicalConnectionProvidedImpl.deserialize( ois )
						: LogicalConnectionManagedImpl.deserialize( ois, owner );
		return new JdbcCoordinatorImpl( logicalConnection, isUserSuppliedConnection, owner );
	}
}
