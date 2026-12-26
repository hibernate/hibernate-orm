package org.hibernate.sql.exec.spi;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.query.QueryParameter;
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

	/**
	 * Contribute to the key of a cached query result whatever determines
	 * the value bound by this binder, when that is not already part of
	 * the key. The arguments of the query, the limit, and the tenant of
	 * the session are always part of the key, so by default, a binder
	 * contributes nothing. This method is called before the query arguments
	 * are added to the key.
	 *
	 * @param cacheKey the key being built
	 * @param position the position of this binder among the
	 *                 {@linkplain JdbcOperation#getParameterBinders binders}
	 *                 of the statement
	 * @param session the session executing the statement
	 *
	 * @see SessionJdbcParameter
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	default void addToQueryCacheKey(
			@Nonnull QueryCacheKeyBuilder cacheKey,
			int position,
			@Nonnull SharedSessionContractImplementor session
	) {
	}

	/// A binder may require a particular cache representation of a query
	/// parameter even when another occurrence determines its bind type.
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	interface QueryCacheKeyBuilder extends MutableCacheKeyBuilder {
		void registerParameterType(@Nonnull QueryParameter<?> parameter, @Nonnull MappingModelExpressible<?> type);
	}

	/// Whether this binder obtains its value from the session, independently
	/// of the [JdbcParameterBindings]. A statement which is executed without
	/// parameter bindings, for example, an entity mutation, binds the value of
	/// such a binder using [#bindSessionValue].
	///
	/// @see SessionJdbcParameter
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	default boolean isSessionBound() {
		return false;
	}

	/// Bind the value which this binder obtains from the session.
	///
	/// @see #isSessionBound()
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	default void bindSessionValue(
			@Nonnull PreparedStatement statement,
			int position,
			@Nonnull SharedSessionContractImplementor session) throws SQLException {
		throw new UnsupportedOperationException( "Parameter does not obtain its value from the session" );
	}

	/// Bind the values of the [session-bound][#isSessionBound] binders among the
	/// given binders of a statement.
	///
	/// @param offset the number of JDBC parameters preceding the given binders
	/// @return the number of session parameters bound
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	static int bindSessionValues(
			@Nonnull PreparedStatement statement,
			@Nonnull List<? extends JdbcParameterBinder> binders,
			int offset,
			@Nonnull SharedSessionContractImplementor session) {
		int bound = 0;
		try {
			for ( int i = 0; i < binders.size(); i++ ) {
				final var binder = binders.get( i );
				if ( binder.isSessionBound() ) {
					binder.bindSessionValue( statement, offset + i + 1, session );
					bound++;
				}
			}
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper()
					.convert( e, "Unable to bind session parameter" );
		}
		return bound;
	}
}
