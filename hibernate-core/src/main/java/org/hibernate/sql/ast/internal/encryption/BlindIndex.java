package org.hibernate.sql.ast.internal.encryption;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nullable;

import org.hibernate.metamodel.mapping.ColumnValueTransformer.Index;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.query.SemanticException;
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
		String columnName,
		JdbcMapping jdbcMapping,
		ValueBinder<Object> binder,
		@Nullable Index alternate
) implements Index {
	@Override
	public String getColumnName() {
		return columnName;
	}

	@Override
	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}

	@Override
	public Expression of(Expression value) {
		if ( value instanceof ColumnValueParameter parameter ) {
			return writeParameter( parameter );
		}
		final var source = value instanceof SqmParameterInterpretation sqm ? sqm.getResolvedExpression() : value;
		if ( !(source instanceof JdbcParameter || source instanceof Literal) ) {
			throw new SemanticException( "A blind index requires a parameter or literal" );
		}
		return new AbstractJdbcParameter( jdbcMapping ) {
			@Override
			public void bindParameterValue(
					PreparedStatement statement,
					int position,
					JdbcParameterBindings bindings,
					ExecutionContext executionContext
			) throws SQLException {
				final var argument = source instanceof Literal literal
						? literal.getLiteralValue()
						: bindings.getBinding( (JdbcParameter) source ).getBindValue();
				binder.bind( statement, argument, position, executionContext.getSession() );
			}
		};
	}

	// Share the source column's binding slot, but bind its HMAC at this position.
	private ColumnValueParameter writeParameter(ColumnValueParameter parameter) {
		final var column = parameter.getColumnReference();
		final var mapping = new BasicTypeImpl<>( ObjectJavaType.INSTANCE, jdbcMapping.getJdbcType() ) {
			@Override
			public ValueBinder<Object> getJdbcValueBinder() {
				return binder;
			}
		};
		return new ColumnValueParameter(
				new ColumnReference( column.getQualifier(), column.getColumnExpression(), false, null, mapping ),
				parameter.getUsage()
		);
	}
}
