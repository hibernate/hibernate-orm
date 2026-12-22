package org.hibernate.sql.exec.spi;

import java.io.Serializable;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.SqlTypedExpression;
import org.hibernate.type.descriptor.ParameterContext;

import static org.hibernate.engine.internal.CacheHelper.addBasicValueToCacheKey;

/// A JDBC parameter whose value is supplied by the session executing the
/// statement, instead of by an argument of the query: the changeset the
/// session reads at, for example, or an
/// [option][org.hibernate.engine.spi.LoadQueryInfluencers#getCustomOption]
/// the session was created with.
///
/// The value is not captured when the SQL AST is created, so the SQL, and
/// any plan which caches it, may be shared by sessions with different
/// parameter values. Since the value is not an argument of the query,
/// the parameter itself contributes it to
/// the key of a cached query result.
///
/// The parameter has the type of a given column, which determines its JDBC
/// type, and the size of any cast of it.
///
/// A session parameter may also occur in the expressions of a
/// [org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer], and therefore in
/// statements which are executed without parameter bindings, including entity
/// mutations, which bind its value using [#bindSessionValue]. It is always
/// rendered as a JDBC parameter, never as a literal.
///
/// @see JdbcParameterBinder#addToQueryCacheKey
///
/// @author Gavin King
/// @since 8.0
@Incubating(since = "8.0")
public abstract class SessionJdbcParameter implements JdbcParameter, JdbcParameterBinder, SqlTypedExpression {
	private final SqlTypedMapping sqlTypedMapping;
	private final ParameterContext parameterContext;

	protected SessionJdbcParameter(@Nonnull SqlTypedMapping sqlTypedMapping) {
		this( sqlTypedMapping, ParameterContext.OTHER );
	}

	protected SessionJdbcParameter(@Nonnull SqlTypedMapping sqlTypedMapping, @Nonnull ParameterContext parameterContext) {
		this.sqlTypedMapping = sqlTypedMapping;
		this.parameterContext = parameterContext;
	}

	/// The value of this parameter in the given session, as an instance of
	/// the Java type of the column mapping, or `null` for a SQL null.
	@Nullable
	protected abstract Object getSessionValue(@Nonnull SharedSessionContractImplementor session);

	/// The value which distinguishes the cached results of a statement
	/// executed in the given session from its cached results in a session
	/// with a different value of this parameter. By default, this is the
	/// value of the parameter.
	///
	/// @return an instance of the Java type of the column mapping, or `null`
	///         if the cached results do not depend on the value bound, as
	///         when a change to the value is always accompanied by an
	///         invalidation of the cached results
	@Nullable
	protected Object getCacheKeyValue(@Nonnull SharedSessionContractImplementor session) {
		return getSessionValue( session );
	}

	@Nonnull
	@Override
	public final SqlTypedMapping getSqlTypedMapping() {
		return sqlTypedMapping;
	}

	@Nonnull
	@Override
	public final JdbcMapping getExpressionType() {
		return sqlTypedMapping.getJdbcMapping();
	}

	@Nonnull
	@Override
	public final JdbcParameterBinder getParameterBinder() {
		return this;
	}

	@Nullable
	@Override
	public final Integer getParameterId() {
		return null;
	}

	@Override
	public final void accept(@Nonnull SqlAstWalker sqlTreeWalker) {
		sqlTreeWalker.visitParameter( this );
	}

	@Override
	public final void bindParameterValue(
			@Nonnull PreparedStatement statement,
			int startPosition,
			@Nonnull JdbcParameterBindings jdbcParameterBindings,
			@Nonnull ExecutionContext executionContext)
			throws SQLException {
		bindSessionValue( statement, startPosition, executionContext.getSession() );
	}

	@Override
	public final boolean isSessionBound() {
		return true;
	}

	/// Bind the [value][#getSessionValue] of this parameter in the given session.
	@Override
	public void bindSessionValue(
			@Nonnull PreparedStatement statement,
			int position,
			@Nonnull SharedSessionContractImplementor session)
			throws SQLException {
		final var jdbcMapping = getExpressionType();
		final Object value = jdbcMapping.convertToRelationalValue( getSessionValue( session ) );
		bindValue( statement, position, value, session );
	}

	protected final void bindValue(
			PreparedStatement statement,
			int position,
			@Nullable Object value,
			SharedSessionContractImplementor session
	) throws SQLException {
		//noinspection unchecked
		getExpressionType().getJdbcValueBinder().bind( statement, value, position, session, parameterContext );
	}

	@Override
	public final void addToQueryCacheKey(
			@Nonnull MutableCacheKeyBuilder cacheKey,
			int position,
			@Nonnull SharedSessionContractImplementor session) {
		// The same SQL may also be executed with explicit parameters in these positions.
		cacheKey.addValue( new Position( position ) );
		cacheKey.addHashCode( position );
		final Object value = getCacheKeyValue( session );
		if ( value != null ) {
			addBasicValueToCacheKey( cacheKey, value, getExpressionType(), session );
		}
	}

	private record Position(int index) implements Serializable {
	}
}
