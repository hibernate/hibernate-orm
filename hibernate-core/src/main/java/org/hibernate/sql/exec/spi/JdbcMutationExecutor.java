package org.hibernate.sql.exec.spi;

import java.sql.PreparedStatement;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.hibernate.Incubating;
import org.hibernate.jdbc.Expectation;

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
		final var preparer = context.getSession().getJdbcCoordinator().getStatementPreparer();
		for ( int i = 0; i < rowCount; i++ ) {
			execute(
					mutation,
					nextBindings.get(),
					preparer::prepareStatement,
					(count, statement) -> Expectation.RowCount.INSTANCE.verifyOutcome( count, statement, -1, mutation.getSqlString() ),
					context
			);
		}
	}
}
