package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;

/// SQL templates for a [org.hibernate.annotations.ColumnTransformer], an aggregate
/// component, or a column of a table function.
/// The read template already accounts for column qualification and the write
/// template includes any wrapping required by the JDBC type.
public record SqlColumnTransformer(
		@Nullable String readTemplate,
		@Nullable String writeTemplate
) implements ColumnValueTransformer {
	public static @Nullable SqlColumnTransformer forRead(@Nullable String readTemplate) {
		return readTemplate == null ? null : new SqlColumnTransformer( readTemplate, null );
	}

	@Override
	public boolean hasParameterizedRead() {
		return false;
	}

	@Override
	public Expression read(ColumnReference column) {
		if ( readTemplate == null ) {
			return column;
		}
		// A read template is a single operand, even inside arithmetic expressions.
		return new ColumnReference(
				column.getQualifier(),
				column.getColumnExpression(),
				column.getSelectablePath(),
				false,
				'(' + readTemplate + ')',
				column.getJdbcMapping()
		);
	}

	@Override
	public Expression write(Expression value) {
		return writeTemplate == null || writeTemplate.equals( "?" )
				? value
				: new WriteExpression( writeTemplate, value );
	}

	/// Substitute the actual expression, which in a bulk statement might be
	/// an arithmetic expression, a column reference, or a subquery.
	private record WriteExpression(String template, Expression value) implements SelfRenderingExpression {
		@Override
		public JdbcMappingContainer getExpressionType() {
			return value.getExpressionType();
		}

		@Override
		public void renderToSql(
				SqlAppender appender,
				SqlAstTranslator<?> walker,
				SessionFactoryImplementor factory
		) {
			final int marker = template.indexOf( '?' );
			appender.append( template, 0, marker );
			value.accept( walker );
			appender.append( template, marker + 1, template.length() );
		}
	}
}
