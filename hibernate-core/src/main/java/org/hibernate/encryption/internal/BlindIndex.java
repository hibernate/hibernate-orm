package org.hibernate.encryption.internal;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer.Equality;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer.AdditionalWrite;
import org.hibernate.query.SemanticException;
import org.hibernate.query.internal.QueryParameterBindingsImpl.QueryCacheKeyBuilder;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.exec.internal.AbstractJdbcParameter;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.java.ObjectJavaType;
import org.hibernate.type.internal.BasicTypeImpl;

/// A blind index binds the HMAC of a value using the key for its encryption context.
record BlindIndex(
		@Nonnull EncryptionMapping mapping,
		@Nonnull SelectableMapping column,
		@Nonnull ValueBinder<Object> binder
) implements AdditionalWrite {
	record Comparison(@Nonnull BlindIndex current, @Nullable BlindIndex next) implements Equality {
		@Override
		public @Nonnull ColumnReference column(@Nonnull ColumnReference column) {
			return new ColumnReference( column.getQualifier(), current.column );
		}

		@Override
		public @Nonnull List<Expression> values(@Nonnull Expression value) {
			final var index = current.write( value );
			return next == null ? List.of( index ) : List.of( index, next.write( value ) );
		}
	}

	@Override
	public @Nonnull SelectableMapping getColumn() {
		return column;
	}

	@Override
	public @Nonnull Expression write(@Nonnull Expression value) {
		if ( value instanceof ColumnValueParameter parameter ) {
			return writeParameter( parameter );
		}
		final var source = value instanceof SqmParameterInterpretation sqm ? sqm.getResolvedExpression() : value;
		final var parameter = value instanceof SqmParameterInterpretation sqm ? sqm.getQueryParameter() : null;
		if ( !(source instanceof JdbcParameter || source instanceof Literal) ) {
			throw new SemanticException( "A blind index requires a parameter or literal" );
		}
		return new AbstractJdbcParameter( column.getJdbcMapping() ) {
			@Override
			public void addToQueryCacheKey(
					@Nonnull MutableCacheKeyBuilder cacheKey,
					int position,
					@Nonnull SharedSessionContractImplementor session
			) {
				// Literals become JDBC parameters too, but have no domain parameter binding.
				if ( source instanceof Literal literal ) {
					cacheKey.addValue( position );
					cacheKey.addHashCode( position );
					mapping.addToCacheKey( cacheKey, literal.getLiteralValue(), session );
				}
				else if ( parameter != null && cacheKey instanceof QueryCacheKeyBuilder builder ) {
					builder.registerParameterType( parameter, mapping.type() );
				}
			}

			@Override
			public void bindParameterValue(
					@Nonnull PreparedStatement statement,
					int position,
					@Nonnull JdbcParameterBindings bindings,
					@Nonnull ExecutionContext executionContext
			) throws SQLException {
				final var argument = source instanceof Literal literal
						? literal.getLiteralValue()
						: bindings.getBinding( (JdbcParameter) source ).getBindValue();
				binder.bind( statement, argument, position, executionContext.getSession() );
			}
		};
	}

	// Share the source column's binding slot, but bind its HMAC at this position.
	private @Nonnull ColumnValueParameter writeParameter(@Nonnull ColumnValueParameter parameter) {
		final var source = parameter.getColumnReference();
		final var mapping = new BasicTypeImpl<>( ObjectJavaType.INSTANCE, column.getJdbcMapping().getJdbcType() ) {
			@Override
			public @Nonnull ValueBinder<Object> getJdbcValueBinder() {
				return binder;
			}
		};
		return new ColumnValueParameter(
				new ColumnReference( source.getQualifier(), source.getColumnExpression(), false, null, mapping ),
				parameter.getUsage()
		);
	}
}
