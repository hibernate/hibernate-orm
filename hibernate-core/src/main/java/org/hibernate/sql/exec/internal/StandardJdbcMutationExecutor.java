package org.hibernate.sql.exec.internal;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;
import jakarta.persistence.Timeout;
import org.hibernate.HibernateException;
import org.hibernate.Timeouts;
import org.hibernate.engine.jdbc.batch.internal.BasicBatchKey;
import org.hibernate.engine.jdbc.batch.spi.SingleStatementBatch;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.jdbc.Expectation;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcMutationExecutor;
import org.hibernate.sql.exec.spi.JdbcOperationQueryInsert;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import static java.sql.Statement.RETURN_GENERATED_KEYS;
import static org.hibernate.engine.jdbc.JdbcLogging.JDBC_LOGGER;

/**
 * @author Steve Ebersole
 */
public class StandardJdbcMutationExecutor implements JdbcMutationExecutor {
	/**
	 * Singleton access
	 */
	public static final StandardJdbcMutationExecutor INSTANCE = new StandardJdbcMutationExecutor();

	@Override
	public int execute(
			JdbcOperationQueryMutation jdbcMutation,
			JdbcParameterBindings jdbcParameterBindings,
			Function<String, PreparedStatement> statementCreator,
			BiConsumer<Integer, PreparedStatement> expectationCheck,
			ExecutionContext executionContext) {
		executionContext.getSession().autoFlushIfRequired( jdbcMutation.getAffectedTableNames() );
		final int countParameter = jdbcMutation instanceof JdbcOperationQueryInsert insert
				&& insert.returnsRowCountViaParameter() ? jdbcMutation.getParameterBinders().size() + 1 : 0;
		return execute(
				jdbcMutation,
				jdbcParameterBindings,
				countParameter == 0 ? statementCreator
						: executionContext.getSession().getJdbcCoordinator().getStatementPreparer()::prepareCallableStatement,
				executionContext,
				statement -> {
					final int rows;
					if ( countParameter != 0 ) {
						final var call = (CallableStatement) statement;
						call.registerOutParameter( countParameter, Types.INTEGER );
						call.execute();
						rows = call.getInt( countParameter );
					}
					else {
						rows = statement.executeUpdate();
					}
					expectationCheck.accept( rows, statement );
					return rows;
				}
		);
	}

	@Override
	public List<Object> executeReturning(
			JdbcOperationQueryMutation mutation,
			JdbcParameterBindings bindings,
			JdbcMapping mapping,
			boolean generatedKeys,
			ExecutionContext context
	) {
		final var session = context.getSession();
		session.autoFlushIfRequired( mutation.getAffectedTableNames() );
		final var preparer = session.getJdbcCoordinator().getStatementPreparer();
		final List<Object> results = new ArrayList<>();
		final int count = execute(
				mutation,
				bindings,
				generatedKeys ? sql -> preparer.prepareStatement( sql, RETURN_GENERATED_KEYS ) : preparer::prepareStatement,
				context,
				statement -> {
					final int inserted = generatedKeys ? statement.executeUpdate() : 0;
					if ( generatedKeys && inserted == 0 ) {
						// Some drivers return a closed generated-keys cursor in this case.
						return 0;
					}
					final var extractor = mapping.getJdbcValueExtractor();
					try ( var rows = generatedKeys ? statement.getGeneratedKeys() : statement.executeQuery() ) {
						while ( rows.next() ) {
							results.add( mapping.convertToDomainValue( extractor.extract( rows, 1, session ) ) );
						}
					}
					return generatedKeys ? inserted : results.size();
				}
		);
		if ( count != results.size() ) {
			throw new HibernateException( "Expected " + count + " generated keys, but received " + results.size() );
		}
		return results;
	}

	@FunctionalInterface
	private interface StatementExecution {
		int execute(PreparedStatement statement) throws SQLException;
	}

	private int execute(
			JdbcOperationQueryMutation jdbcMutation,
			JdbcParameterBindings jdbcParameterBindings,
			Function<String, PreparedStatement> statementCreator,
			ExecutionContext executionContext,
			StatementExecution execution
	) {
		final var session = executionContext.getSession();

		final var logicalConnection =
				session.getJdbcCoordinator().getLogicalConnection();

		final var jdbcServices = session.getJdbcServices();
		final String finalSql = applyOptions( jdbcMutation, executionContext, jdbcServices );
		try {
			final var preparedStatement = statementCreator.apply( finalSql );
			try {
				applyTimeout( preparedStatement, executionContext );
				bindParameters( preparedStatement, jdbcMutation, jdbcParameterBindings, executionContext );

				session.getEventListenerManager().jdbcExecuteStatementStart();
				final var eventMonitor = session.getEventMonitor();
				final var executionEvent = eventMonitor.beginJdbcPreparedStatementExecutionEvent();
				try {
					return execution.execute( preparedStatement );
				}
				finally {
					eventMonitor.completeJdbcPreparedStatementExecutionEvent( executionEvent, finalSql );
					session.getEventListenerManager().jdbcExecuteStatementEnd();
				}
			}
			finally {
				logicalConnection.getResourceRegistry().release( preparedStatement );
			}
		}
		catch (SQLException e) {
			return handleException( jdbcMutation, e, jdbcServices, finalSql );
		}
		finally {
			executionContext.afterStatement( logicalConnection );
		}
	}

	@Override
	public void executeBatchAfterFlush(
			JdbcOperationQueryMutation mutation,
			String tableName,
			int rowCount,
			int batchSize,
			Supplier<JdbcParameterBindings> nextBindings,
			Expectation expectation,
			ExecutionContext context
	) {
		final var session = context.getSession();
		final var batch = createBatch( mutation, tableName, Math.min( batchSize, rowCount ), expectation, context );
		if ( batch == null ) {
			final var preparer = session.getJdbcCoordinator().getMutationStatementPreparer();
			for ( int i = 0; i < rowCount; i++ ) {
				execute(
						mutation,
						nextBindings.get(),
						sql -> {
							session.getJdbcServices().getSqlStatementLogger().logStatement( sql );
							session.getJdbcSessionContext().getStatementObserver().performingSql( sql, -1 );
							return preparer.prepareStatement( sql, false );
						},
						context,
						statement -> {
							final int count = statement.executeUpdate();
							expectation.verifyOutcome( count, statement, -1, mutation.getSqlString() );
							return count;
						}
				);
			}
			return;
		}

		try {
			for ( int i = 0; i < rowCount; i++ ) {
				final var bindings = nextBindings.get();
				final boolean first = i == 0;
				batch.addToBatch(
						(statement, ignored) -> {
							if ( first ) {
								applyTimeout( statement, context );
							}
							bindParameters( statement, mutation, bindings, context );
						},
						(count, statement, position, sql, factory) -> false
				);
			}
			batch.execute();
		}
		finally {
			batch.release();
		}
	}

	private static @Nullable SingleStatementBatch createBatch(
			JdbcOperationQueryMutation mutation,
			String tableName,
			int batchSize,
			Expectation expectation,
			ExecutionContext context
	) {
		final var session = context.getSession();
		final var services = session.getJdbcServices();
		if ( batchSize < 2 || !expectation.canBeBatched() || !services.getJdbcMetadata().supportsBatchUpdates() ) {
			return null;
		}

		// Generating the next row can execute the coordinator's current batch.
		// Keep this batch local to the query until all its rows have been added.
		return session.getJdbcSessionContext().getBatchBuilder().buildQueryBatch(
				new BasicBatchKey( tableName ),
				batchSize,
				tableName,
				applyOptions( mutation, context, services ),
				expectation,
				session.getJdbcCoordinator()
		);
	}

	private static void applyTimeout(PreparedStatement statement, ExecutionContext context) throws SQLException {
		final Timeout timeout = context.getQueryOptions().getTimeout();
		if ( Timeouts.isRealTimeout( timeout ) ) {
			final int timeoutInSeconds = Timeouts.getTimeoutInSeconds( timeout );
			JDBC_LOGGER.settingQueryTimeout( timeoutInSeconds );
			statement.setQueryTimeout( timeoutInSeconds );
		}
	}

	private static void bindParameters(
			PreparedStatement statement,
			JdbcOperationQueryMutation mutation,
			JdbcParameterBindings bindings,
			ExecutionContext context
	) throws SQLException {
		int position = 1;
		for ( var binder : mutation.getParameterBinders() ) {
			binder.bindParameterValue( statement, position++, bindings, context );
		}
	}

	private static int handleException(
			JdbcOperationQueryMutation jdbcMutation, SQLException sqle, JdbcServices jdbcServices, String finalSql) {
		final var exception =
				jdbcServices.getSqlExceptionHelper()
						.convert( sqle, "JDBC exception executing SQL", finalSql );
		if ( exception instanceof ConstraintViolationException constraintViolationException
				&& jdbcMutation instanceof JdbcOperationQueryInsert jdbcInsert ) {
			if ( constraintViolationException.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE ) {
				final String uniqueConstraintNameThatMayFail = jdbcInsert.getUniqueConstraintNameThatMayFail();
				if ( uniqueConstraintNameThatMayFail != null ) {
					final String violatedConstraintName = constraintViolationException.getConstraintName();
					if ( constraintNameMatches( uniqueConstraintNameThatMayFail, violatedConstraintName ) ) {
						return 0;
					}
				}
			}
		}
		throw exception;
	}

	private static String applyOptions(
			JdbcOperationQueryMutation jdbcMutation, ExecutionContext executionContext, JdbcServices jdbcServices) {
		final var queryOptions = executionContext.getQueryOptions();
		return QuerySqlDecorator.decorate(
				jdbcMutation.getSqlString(),
				queryOptions,
				executionContext.getSession().getFactory().getSessionFactoryOptions().isCommentsEnabled(),
				jdbcServices.getDialect()
		);
	}

	private static boolean constraintNameMatches(String uniqueConstraintNameThatMayFail, String violatedConstraintName) {
		return uniqueConstraintNameThatMayFail.isEmpty()
			|| uniqueConstraintNameThatMayFail.equalsIgnoreCase( violatedConstraintName )
			|| violatedConstraintName != null && violatedConstraintName.indexOf('.') > 0
				&& uniqueConstraintNameThatMayFail.equalsIgnoreCase( violatedConstraintName.substring(violatedConstraintName.lastIndexOf('.') + 1) );
	}
}
