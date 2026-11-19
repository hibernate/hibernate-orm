package org.hibernate.sql.exec.spi;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.Incubating;
import org.hibernate.type.descriptor.ParameterContext;

/**
 * Performs parameter value binding to a JDBC PreparedStatement.
 *
 * @author Steve Ebersole
 * @author John O'Hara
 */
@Incubating(since = "6.0", group = "sql-execution")
public interface JdbcParameterBinder {

	JdbcParameterBinder NOOP = (statement, startPosition, jdbcParameterBindings, executionContext) -> {};

	/**
	 * Bind the appropriate value in the JDBC statement
	 */
	void bindParameterValue(
			PreparedStatement statement,
			int startPosition,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext) throws SQLException;

	/**
	 * Returns a binder which binds the value like this binder, but tells the
	 * {@link org.hibernate.type.descriptor.ValueBinder} the given context of the parameter
	 * in the SQL statement. The default implementation returns this binder,
	 * which is always correct, since a binder may ignore the context.
	 *
	 * @since 8.0
	 */
	@Incubating(since = "8.0")
	default JdbcParameterBinder withParameterContext(ParameterContext context) {
		return this;
	}
}
