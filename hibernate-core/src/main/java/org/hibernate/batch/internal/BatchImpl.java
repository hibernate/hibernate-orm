package org.hibernate.batch.internal;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Timeout;
import jakarta.persistence.TransactionRequiredException;
import org.hibernate.Batch;
import org.hibernate.BatchResult;
import org.hibernate.Timeouts;
import org.hibernate.action.internal.BulkOperationCleanupAction;
import org.hibernate.batch.BatchExecutionException;
import org.hibernate.batch.UnbatchableStatementException;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.query.internal.MutationQueryImpl;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.sqm.internal.SharedGenericMutationValidator;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.sql.exec.internal.FilterJdbcParameter;
import org.hibernate.sql.exec.internal.QuerySqlDecorator;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import java.sql.BatchUpdateException;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static java.util.Objects.requireNonNull;
import static org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter.omittingLockingAndPaging;

/// Standard [Batch].
///
/// Each row is bound directly to the JDBC statement, or statements, and added
/// to the JDBC batch, so no row values are held here. When the number of rows
/// in the JDBC batch reaches the batch size, the JDBC batch is executed.
///
/// @author Steve Ebersole
public final class BatchImpl implements Batch {
	private final MutationQueryImpl<?> query;
	private final SharedSessionContractImplementor session;
	private final BatchPlan plan;
	private final int batchSize;
	private final boolean flushEveryChunk;
	private final Timeout chunkTimeout;
	private final Consumer<? super Chunk> chunkObserver;
	private final BatchRegistry registry;
	// the parameter binders for each operation of the plan
	private final List<List<JdbcParameterBinder>> parameterBinders;

	// the SQL and the JDBC statement for each operation of the plan,
	// created when the first row is added
	private String[] sql;
	private PreparedStatement[] statements;

	private boolean ended;
	private boolean chunkSent;
	// whether the observer is being told about a chunk right now
	private boolean notifyingObserver;
	// rows in the JDBC batch, not yet sent
	private int pendingRows;
	// rows sent in completed chunks
	private long sentRows;
	private long affectedRows;
	private boolean affectedRowsKnown = true;

	private BatchImpl(
			MutationQueryImpl<?> query,
			SharedSessionContractImplementor session,
			BatchPlan plan,
			int batchSize,
			boolean flushEveryChunk,
			Timeout chunkTimeout,
			Consumer<? super Chunk> chunkObserver,
			BatchRegistry registry) {
		this.query = query;
		this.session = session;
		this.plan = plan;
		this.batchSize = batchSize;
		this.flushEveryChunk = flushEveryChunk;
		this.chunkTimeout = chunkTimeout;
		this.chunkObserver = chunkObserver;
		this.registry = registry;
		this.parameterBinders = captureParameterBinders( plan, session );
	}

	/// The values of the parameters of any filter are those in effect when
	/// the batch is created.
	private static List<List<JdbcParameterBinder>> captureParameterBinders(
			BatchPlan plan,
			SharedSessionContractImplementor session) {
		final List<List<JdbcParameterBinder>> parameterBinders = new ArrayList<>();
		for ( var operation : plan.operations() ) {
			final List<JdbcParameterBinder> binders = new ArrayList<>();
			for ( var binder : operation.getParameterBinders() ) {
				binders.add(
						binder instanceof FilterJdbcParameter filterParameter
								? filterParameter.captureSessionValue( session )
								: binder
				);
			}
			parameterBinders.add( binders );
		}
		return parameterBinders;
	}

	/// Create a batch for the given statement, validating it completely.
	///
	/// @param query the statement, with no parameter values bound
	/// @param options the options passed by the client
	/// @param session the session
	/// @param registry the open batches of the session
	public static BatchImpl create(
			MutationQueryImpl<?> query,
			Batch.Option[] options,
			SharedSessionContractImplementor session,
			BatchRegistry registry) {
		final var resolvedOptions = BatchOptions.resolve( options, session );
		// A stateless session with a supplied connection always claims to be in
		// a transaction, so ask the transaction coordinator as well, since a
		// batch depends on its transaction being tracked.
		if ( !session.isTransactionInProgress() || !session.getTransactionCoordinator().isTransactionActive() ) {
			throw new TransactionRequiredException( "A Batch may only be created within an active transaction" );
		}
		if ( !session.getJdbcServices().getExtractedMetaDataSupport().supportsBatchUpdates() ) {
			throw new UnbatchableStatementException(
					"JDBC driver does not support batch updates",
					null
			);
		}
		final var plan = BatchPlan.build(
				query,
				resolvedOptions.statementLimit(),
				resolvedOptions.lookupAssociationKeys()
		);
		final var batch = new BatchImpl(
				query,
				session,
				plan,
				resolvedOptions.batchSize(),
				resolvedOptions.flushEveryChunk(),
				resolvedOptions.chunkTimeout(),
				resolvedOptions.chunkObserver(),
				registry
		);
		registry.register( batch, session );
		return batch;
	}

	@Override
	@Nonnull
	public Batch add(@Nonnull Consumer<? super Row> binder) {
		requireNonNull( binder, "binder" );
		checkOpen();
		final var bindings = bindRow( binder );
		if ( ended ) {
			throw new IllegalStateException( "Batch was ended by the function binding the row" );
		}
		addRow( bindings );
		return this;
	}

	@Override
	@Nonnull
	public <T> Batch addAll(@Nonnull Iterable<? extends T> items, @Nonnull BiConsumer<? super Row, ? super T> binder) {
		requireNonNull( items, "items" );
		requireNonNull( binder, "binder" );
		checkOpen();
		for ( T item : items ) {
			add( row -> binder.accept( row, item ) );
		}
		return this;
	}

	@Override
	@Nonnull
	public BatchResult execute() {
		checkOpen();
		try {
			if ( pendingRows > 0 ) {
				sendChunk();
			}
			return new BatchResultImpl(
					sentRows,
					affectedRowsKnown ? OptionalLong.of( affectedRows ) : OptionalLong.empty()
			);
		}
		finally {
			end();
		}
	}

	@Override
	public void close() {
		end();
	}

	private void checkOpen() {
		if ( notifyingObserver ) {
			// a row added now could be discarded without ever being sent
			throw new IllegalStateException( "Batch may not be used by its ChunkObserver" );
		}
		if ( !ended ) {
			if ( session.isClosed() ) {
				end();
			}
			else {
				// In JTA, a background rollback may have deferred completion
				// callbacks until this thread next uses the session.
				session.prepareForQueryExecution( true );
			}
		}
		if ( ended ) {
			throw new IllegalStateException( "Batch has ended" );
		}
	}

	/// Call the given function to bind the parameters of a row, and check
	/// that it bound every parameter.
	private QueryParameterBindings bindRow(Consumer<? super Row> binder) {
		final var bindings = query.createRowBindingsForBatch();
		final var row = new RowImpl( query, bindings );
		try {
			binder.accept( row );
		}
		finally {
			row.release();
		}
		for ( var parameter : query.getParameterMetadata().getRegistrations() ) {
			if ( !bindings.getBinding( parameter ).isBound() ) {
				throw new IllegalStateException(
						"Parameter " + parameterLabel( parameter.getName(), parameter.getPosition() )
								+ " of the Batch was not set for the row"
				);
			}
		}
		if ( query.getSqmStatement() instanceof SqmUpdateStatement<?> update ) {
			SharedGenericMutationValidator.validate( update, query.getDomainParameterXref(), bindings, session );
		}
		return bindings;
	}

	private static String parameterLabel(String name, Integer position) {
		return name != null ? "':" + name + "'" : "'?" + position + "'";
	}

	/// Bind the given row to the JDBC statements, add it to their JDBC
	/// batches, and send the chunk if it is now full.
	private void addRow(QueryParameterBindings bindings) {
		final var rowContext = new RowContext( query, bindings );
		final var executionContext = omittingLockingAndPaging( rowContext );
		// create all the JDBC parameter bindings before touching any JDBC
		// statement, since this is where an unacceptable value is detected
		final var units = plan.units();
		final var jdbcParameterBindings = new JdbcParameterBindings[units.size()];
		for ( int i = 0; i < jdbcParameterBindings.length; i++ ) {
			final var unit = units.get( i );
			final var parameterXref = unit.interpretation().interpretation().domainParameterXref();
			if ( parameterXref != null && !parameterXref.matches( bindings ) ) {
				// the SQL was generated on the assumption that the unique key
				// referenced by an association is read from the entity instance
				throw new IllegalArgumentException(
						"Entity bound to a parameter of the Batch does not have the unique key"
								+ " referenced by the statement available (initialize the entity before adding"
								+ " the row, or specify 'Batch.EntityArguments.POSSIBLY_UNINITIALIZED')"
				);
			}
			jdbcParameterBindings[i] =
					unit.queryPlan().createJdbcParameterBindingsForBatch(
							unit.interpretationForRow( bindings, session.getFactory().getMappingMetamodel() ),
							rowContext
					);
		}

		prepareStatements();

		int statementIndex = 0;
		try {
			for ( int i = 0; i < jdbcParameterBindings.length; i++ ) {
				final int operationCount = units.get( i ).operationCount();
				for ( int j = 0; j < operationCount; j++ ) {
					bindStatement( statementIndex++, jdbcParameterBindings[i], executionContext );
				}
			}
		}
		catch (SQLException e) {
			clearParameters();
			throw session.getJdbcServices().getSqlExceptionHelper()
					.convert( e, "JDBC exception binding row of batch", sql[statementIndex - 1] );
		}
		catch (RuntimeException e) {
			clearParameters();
			throw e;
		}

		for ( int i = 0; i < statements.length; i++ ) {
			try {
				statements[i].addBatch();
			}
			catch (SQLException e) {
				// the JDBC batches might now be inconsistent with one another
				throw chunkFailure( e, sql[i] );
			}
		}

		pendingRows++;
		if ( pendingRows >= batchSize ) {
			sendChunk();
		}
	}

	private void bindStatement(
			int statementIndex,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext) throws SQLException {
		final var statement = statements[statementIndex];
		int position = 1;
		for ( var parameterBinder : parameterBinders.get( statementIndex ) ) {
			parameterBinder.bindParameterValue( statement, position++, jdbcParameterBindings, executionContext );
		}
	}

	private void clearParameters() {
		for ( var statement : statements ) {
			try {
				statement.clearParameters();
			}
			catch (SQLException ignored) {
				// the row is discarded in any case
			}
		}
	}

	private void prepareStatements() {
		if ( statements == null ) {
			final var operations = plan.operations();
			final var queryOptions = query.getQueryOptions();
			final var jdbcServices = session.getJdbcServices();
			final boolean commentsEnabled = session.getFactory().getSessionFactoryOptions().isCommentsEnabled();
			final var statementPreparer = session.getJdbcCoordinator().getStatementPreparer();
			final var timeout = statementTimeout();
			final var sql = new String[operations.size()];
			final var statements = new PreparedStatement[operations.size()];
			// assigned up front so that statements prepared before a failure are released
			this.sql = sql;
			this.statements = statements;
			for ( int i = 0; i < sql.length; i++ ) {
				sql[i] = QuerySqlDecorator.decorate(
						operations.get( i ).getSqlString(),
						queryOptions,
						commentsEnabled,
						jdbcServices.getDialect()
				);
				try {
					statements[i] = statementPreparer.prepareStatement( sql[i] );
					if ( Timeouts.isRealTimeout( timeout ) ) {
						statements[i].setQueryTimeout( Timeouts.getTimeoutInSeconds( timeout ) );
					}
				}
				catch (SQLException e) {
					end();
					throw jdbcServices.getSqlExceptionHelper()
							.convert( e, "JDBC exception preparing batch", sql[i] );
				}
				catch (RuntimeException e) {
					// the batch is unusable without its JDBC statements
					end();
					throw e;
				}
			}
		}
	}

	/// Execute the JDBC batches, sending every pending row to the database.
	private void sendChunk() {
		try {
			applyTransactionTimeout();
			if ( flushEveryChunk ) {
				// requested explicitly, so regardless of the flush mode of the session
				session.flush();
			}
			else if ( !chunkSent ) {
				session.autoFlushIfRequired( plan.affectedTableNames() );
			}
			if ( flushEveryChunk || !chunkSent ) {
				// execute any JDBC batch held by the session for entity operations
				session.getJdbcCoordinator().executeBatch();
			}
		}
		catch (RuntimeException e) {
			// the pending rows cannot be sent, so do not leave them to be
			// sent along with a later row
			end();
			throw e;
		}
		if ( !chunkSent || !session.isEventSource() ) {
			// a stateful session cleans up again when the transaction completes,
			// so for it, it is enough to schedule the cleanup once
			for ( var unit : plan.units() ) {
				BulkOperationCleanupAction.schedule( session, unit.statement() );
			}
		}

		// the rows affected by each row of the chunk, if anyone is interested
		final int[] rowsAffected = chunkObserver == null ? null : new int[pendingRows];

		final var eventListenerManager = session.getEventListenerManager();
		final var eventMonitor = session.getEventMonitor();
		for ( int i = 0; i < statements.length; i++ ) {
			final int[] updateCounts;
			final var executionEvent = eventMonitor.beginJdbcBatchExecutionEvent();
			eventListenerManager.jdbcExecuteBatchStart();
			try {
				updateCounts = statements[i].executeBatch();
			}
			catch (SQLException e) {
				throw chunkFailure( e, sql[i] );
			}
			finally {
				eventMonitor.completeJdbcBatchExecutionEvent( executionEvent, sql[i] );
				eventListenerManager.jdbcExecuteBatchEnd();
			}
			if ( plan.isCounted( i ) ) {
				countAffectedRows( updateCounts );
				if ( rowsAffected != null ) {
					countAffectedRows( updateCounts, rowsAffected );
				}
			}
		}

		if ( !chunkSent ) {
			for ( var unit : plan.units() ) {
				unit.queryPlan().afterExecution( session );
			}
		}
		final long firstRow = sentRows;
		chunkSent = true;
		sentRows += pendingRows;
		pendingRows = 0;

		if ( rowsAffected != null ) {
			final var chunk = new ChunkImpl( firstRow, rowsAffected );
			notifyingObserver = true;
			try {
				chunkObserver.accept( chunk );
			}
			finally {
				notifyingObserver = false;
				chunk.release();
			}
		}
	}

	/// Check that the timeout of the transaction, if it has one, has not
	/// expired, and limit the JDBC statements to the time remaining.
	///
	/// The JDBC statements are reused for every chunk, so the limit given
	/// to them when they were prepared is out of date by now.
	private void applyTransactionTimeout() {
		final int remainingSeconds = session.getJdbcCoordinator().determineRemainingTransactionTimeOutPeriod();
		if ( remainingSeconds > 0 && !Timeouts.isRealTimeout( statementTimeout() ) ) {
			for ( int i = 0; i < statements.length; i++ ) {
				try {
					statements[i].setQueryTimeout( remainingSeconds );
				}
				catch (SQLException e) {
					throw session.getJdbcServices().getSqlExceptionHelper()
							.convert( e, "JDBC exception setting timeout of batch", sql[i] );
				}
			}
		}
	}

	/// The timeout explicitly requested for the JDBC statements, if any.
	private Timeout statementTimeout() {
		return chunkTimeout != null ? chunkTimeout : query.getQueryOptions().getTimeout();
	}

	/// Add the given update counts of one JDBC statement to the rows
	/// affected by each row of the chunk.
	private static void countAffectedRows(int[] updateCounts, int[] rowsAffected) {
		for ( int row = 0; row < rowsAffected.length; row++ ) {
			// a driver which does not report one count for each row tells
			// us nothing about the individual rows
			final int updateCount =
					updateCounts.length == rowsAffected.length
							? updateCounts[row]
							: Statement.SUCCESS_NO_INFO;
			if ( updateCount < 0 ) {
				rowsAffected[row] = ChunkImpl.UNKNOWN;
			}
			else if ( rowsAffected[row] != ChunkImpl.UNKNOWN ) {
				rowsAffected[row] += updateCount;
			}
		}
	}

	private void countAffectedRows(int[] updateCounts) {
		for ( int updateCount : updateCounts ) {
			if ( updateCount >= 0 ) {
				affectedRows += updateCount;
			}
			else if ( updateCount == Statement.SUCCESS_NO_INFO ) {
				affectedRowsKnown = false;
			}
		}
	}

	/// End this batch and mark the transaction for rollback, since some rows
	/// of the batch may have been applied and others not.
	private BatchExecutionException chunkFailure(SQLException e, String sql) {
		final var cause =
				session.getJdbcServices().getSqlExceptionHelper()
						.convert( e, "JDBC exception executing batch", sql );
		final int[] updateCounts =
				e instanceof BatchUpdateException batchUpdateException
						? batchUpdateException.getUpdateCounts()
						: null;
		final long rowsSentBeforeFailure = sentRows;
		end();
		final var exception = new BatchExecutionException(
				"Batch failed and the transaction was marked for rollback: " + cause.getMessage(),
				cause,
				rowsSentBeforeFailure,
				updateCounts
		);
		try {
			// StatelessSession.markForRollbackOnly() deliberately does nothing,
			// but a partially applied statement batch must never be committed.
			session.accessTransaction().markRollbackOnly();
		}
		catch (RuntimeException markingFailure) {
			// the transaction might already have completed
			exception.addSuppressed( markingFailure );
		}
		return exception;
	}

	/// End this batch, discarding any pending rows and releasing the JDBC
	/// statements.
	private void end() {
		if ( !ended ) {
			ended = true;
			registry.deregister( this );
			pendingRows = 0;
			final var statements = this.statements;
			this.statements = null;
			if ( statements != null && !session.isClosed() ) {
				final var jdbcCoordinator = session.getJdbcCoordinator();
				final var resourceRegistry = jdbcCoordinator.getLogicalConnection().getResourceRegistry();
				for ( var statement : statements ) {
					if ( statement != null ) {
						try {
							statement.clearBatch();
						}
						catch (SQLException ignored) {
							// the statement is released in any case
						}
						resourceRegistry.release( statement );
					}
				}
				jdbcCoordinator.afterStatementExecution();
			}
		}
	}

	String getStatementText() {
		return query.getQueryString();
	}
}
