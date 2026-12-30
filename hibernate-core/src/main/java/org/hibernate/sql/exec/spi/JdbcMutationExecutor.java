package org.hibernate.sql.exec.spi;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.hibernate.Incubating;
import org.hibernate.jdbc.Expectation;
import org.hibernate.metamodel.mapping.JdbcMapping;

/**
 * Executor for model-mutation operations
 *
 * @author Steve Ebersole
 */
@Incubating(since = "6.0", group = "sql-execution")
public interface JdbcMutationExecutor {
	/**
	 * Perform the execution
	 */
	int execute(
			JdbcOperationQueryMutation jdbcMutation,
			JdbcParameterBindings jdbcParameterBindings,
			Function<String, PreparedStatement> statementCreator,
			BiConsumer<Integer, PreparedStatement> expectationCheck,
			ExecutionContext executionContext);

	/**
	 * Execute a mutation returning a single column for every affected row.
	 * Finish reading and release the result set before returning the domain
	 * values to the caller.
	 */
	List<Object> executeReturning(
			JdbcOperationQueryMutation mutation,
			JdbcParameterBindings bindings,
			JdbcMapping mapping,
			boolean generatedKeys,
			ExecutionContext context
	);

	/**
	 * Execute repeated mutations of one row of the same table. Obtain the
	 * bindings lazily since producing a row may itself require JDBC work.
	 * All mutations must be complete on return.
	 */
	default void executeBatch(
			JdbcOperationQueryMutation mutation,
			String tableName,
			int rowCount,
			Supplier<JdbcParameterBindings> nextBindings,
			ExecutionContext context
	) {
		final var session = context.getSession();
		session.autoFlushIfRequired( mutation.getAffectedTableNames() );
		session.getJdbcCoordinator().executeBatch();
		final var size = session.getConfiguredJdbcBatchSize();
		executeBatchAfterFlush( mutation, tableName, rowCount, size == null ? 0 : size, nextBindings, context );
	}

	/**
	 * Execute a batch of single-row mutations after the session has flushed.
	 * This also allows work performed during transaction completion to specify
	 * its own batch size without changing the session's batch size.
	 */
	default void executeBatchAfterFlush(
			JdbcOperationQueryMutation mutation,
			String tableName,
			int rowCount,
			int batchSize,
			Supplier<JdbcParameterBindings> nextBindings,
			ExecutionContext context
	) {
		executeBatchAfterFlush(
				mutation,
				tableName,
				rowCount,
				batchSize,
				nextBindings,
				Expectation.RowCount.INSTANCE,
				context
		);
	}

	/// Execute repeated mutations, each of which may affect multiple rows.
	void executeBatchAfterFlush(
			JdbcOperationQueryMutation mutation,
			String tableName,
			int rowCount,
			int batchSize,
			Supplier<JdbcParameterBindings> nextBindings,
			Expectation expectation,
			ExecutionContext context
	);
}
