package org.hibernate.sql.exec.spi;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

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
	 * Contribute to the key of a cached query result whatever determines
	 * the value bound by this binder, when that is not already part of
	 * the key. The arguments of the query, the limit, and the tenant and
	 * enabled filters of the session are always part of the key, so by
	 * default, a binder contributes nothing.
	 *
	 * @param cacheKey the key being built
	 * @param position the position of this binder among the
	 *                 {@linkplain JdbcOperation#getParameterBinders binders}
	 *                 of the statement
	 * @param session the session executing the statement
	 *
	 * @see SessionJdbcParameter
	 *
	 * @since 8.0
	 */
	default void addToQueryCacheKey(
			@Nonnull MutableCacheKeyBuilder cacheKey,
			int position,
			@Nonnull SharedSessionContractImplementor session) {
	}
}
