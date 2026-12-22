package org.hibernate.sql.exec.internal;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;
import jakarta.persistence.Timeout;
import org.hibernate.Timeouts;
import org.hibernate.engine.jdbc.batch.internal.BasicBatchKey;
import org.hibernate.engine.jdbc.batch.spi.SingleStatementBatch;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcMutationExecutor;
import org.hibernate.sql.exec.spi.JdbcOperationQueryInsert;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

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
		final var session = executionContext.getSession();
		session.autoFlushIfRequired( jdbcMutation.getAffectedTableNames() );

		final var logicalConnection =
				session.getJdbcCoordinator().getLogicalConnection();

		final var jdbcServices = session.getJdbcServices();
		final String finalSql = applyOptions( jdbcMutation, executionContext, jdbcServices );
		try {
			final int countParameter = jdbcMutation instanceof JdbcOperationQueryInsert insert
					&& insert.returnsRowCountViaParameter() ? jdbcMutation.getParameterBinders().size() + 1 : 0;
			final var preparedStatement = countParameter == 0
					? statementCreator.apply( finalSql )
					: session.getJdbcCoordinator().getStatementPreparer().prepareCallableStatement( finalSql );
			try {
				applyTimeout( preparedStatement, executionContext );
				bindParameters( preparedStatement, jdbcMutation, jdbcParameterBindings, executionContext );

				session.getEventListenerManager().jdbcExecuteStatementStart();
				final var eventMonitor = session.getEventMonitor();
				final var executionEvent = eventMonitor.beginJdbcPreparedStatementExecutionEvent();
				try {
					final int rows;
					if ( countParameter != 0 ) {
						final var call = (CallableStatement) preparedStatement;
						call.registerOutParameter( countParameter, Types.INTEGER );
						call.execute();
						rows = call.getInt( countParameter );
					}
					else {
						rows = preparedStatement.executeUpdate();
					}
					expectationCheck.accept( rows, preparedStatement );
					return rows;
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
	public void executeBatch(
			JdbcOperationQueryMutation mutation,
			String tableName,
			int rowCount,
			Supplier<JdbcParameterBindings> nextBindings,
			ExecutionContext context
	) {
		final var session = context.getSession();
		final var coordinator = session.getJdbcCoordinator();
		final var batch = createBatch( mutation, tableName, rowCount, context );
		if ( batch == null ) {
			JdbcMutationExecutor.super.executeBatch( mutation, tableName, rowCount, nextBindings, context );
			return;
		}

		try {
			session.autoFlushIfRequired( mutation.getAffectedTableNames() );
			coordinator.executeBatch();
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
			int rowCount,
			ExecutionContext context
	) {
		final var session = context.getSession();
		final var services = session.getJdbcServices();
		final var size = session.getConfiguredJdbcBatchSize();
		if ( rowCount < 2 || size == null || size < 2 || !services.getJdbcMetadata().supportsBatchUpdates() ) {
			return null;
		}

		// Generating the next row can execute the coordinator's current batch.
		// Keep this batch local to the query until all its rows have been added.
		return session.getJdbcSessionContext().getBatchBuilder().buildQueryBatch(
				new BasicBatchKey( tableName ),
				Math.min( size, rowCount ),
				tableName,
				applyOptions( mutation, context, services ),
				Expectation.RowCount.INSTANCE,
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
