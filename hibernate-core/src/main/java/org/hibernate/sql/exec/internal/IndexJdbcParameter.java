package org.hibernate.sql.exec.internal;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.metamodel.mapping.ColumnValueTransformer.Index;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.SqlTypedExpression;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

import static java.util.Objects.requireNonNull;

/// The [index][Index] of the value bound to a parameter of a query,
/// [computed][Index#compute] in Java when the statement is executed.
///
/// The value bound to the parameter is part of the key of a cached query
/// result, so this parameter contributes nothing more to the key.
public final class IndexJdbcParameter implements JdbcParameter, JdbcParameterBinder, SqlTypedExpression {
	private final Index index;
	private final JdbcParameter parameter;
	private final SqlTypedMapping sqlTypedMapping;

	/// @param index the index of the values of a column
	/// @param parameter a parameter of the query compared with the column
	public IndexJdbcParameter(@Nonnull Index index, @Nonnull JdbcParameter parameter) {
		this.index = index;
		this.parameter = parameter;
		this.sqlTypedMapping = new SqlTypedMappingImpl( index.getJdbcMapping() );
	}

	@Override
	public @Nonnull JdbcParameterBinder getParameterBinder() {
		return this;
	}

	@Override
	public @Nullable Integer getParameterId() {
		return null;
	}

	@Override
	public @Nonnull SqlTypedMapping getSqlTypedMapping() {
		return sqlTypedMapping;
	}

	@Override
	public @Nonnull JdbcMapping getExpressionType() {
		return index.getJdbcMapping();
	}

	@Override
	public void accept(@Nonnull SqlAstWalker sqlTreeWalker) {
		sqlTreeWalker.visitParameter( this );
	}

	@Override
	public void bindParameterValue(
			@Nonnull PreparedStatement statement,
			int startPosition,
			@Nonnull JdbcParameterBindings jdbcParameterBindings,
			@Nonnull ExecutionContext executionContext) throws SQLException {
		final var binding = jdbcParameterBindings.getBinding( parameter );
		if ( binding == null ) {
			throw new ExecutionException( "JDBC parameter value not bound - " + parameter );
		}
		final var bindType = binding.getBindType();
		final var type = bindType == null
				? requireNonNull( parameter.getExpressionType() ).getSingleJdbcMapping()
				: bindType;
		final var session = executionContext.getSession();
		final var indexType = index.getJdbcMapping();
		//noinspection unchecked
		indexType.getJdbcValueBinder()
				.bind( statement, index.compute( binding.getBindValue(), type, session ), startPosition, session );
	}

	@Override
	public @Nonnull String toString() {
		return "IndexJdbcParameter(" + parameter + ")";
	}
}
