package org.hibernate.metamodel.mapping.internal;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.SqlColumnValueTransformer;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.NestedColumnReference;
import org.hibernate.sql.ast.spi.query.expression.ParameterizedSqlExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;

import static org.hibernate.sql.Template.TEMPLATE;

/// SQL templates for a [org.hibernate.annotations.ColumnTransformer], an aggregate
/// component, or a column of a table function.
/// Read and write templates surround SQL AST expressions. The translator
/// renders their operands, including any parameters, in the enclosing query.
public final class SqlColumnTransformer implements SqlColumnValueTransformer {
	private final @Nullable String columnName;
	private final @Nullable String readTemplate;
	private final @Nullable String writeTemplate;

	public SqlColumnTransformer(
			@Nullable String columnName,
			@Nullable String readTemplate,
			@Nullable String writeTemplate
	) {
		this.columnName = columnName;
		this.readTemplate = readTemplate;
		this.writeTemplate = writeTemplate;
	}

	public SqlColumnTransformer(@Nullable String readTemplate, @Nullable String writeTemplate) {
		this( null, readTemplate, writeTemplate );
	}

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
		// A joined subclass may rename a key column of the root table.
		final var name = column.getColumnExpression();
		final var template = columnName == null || columnName.equals( name )
				? readTemplate
				: readTemplate.replace( TEMPLATE + '.' + columnName, TEMPLATE + '.' + name );
		final var base = column instanceof NestedColumnReference nested
				? nested.getBaseExpression()
				: column.getQualifier() == null ? null : new SelfRenderingSqlFragmentExpression( column.getQualifier() );
		return new ReadExpression( template, base, column.getJdbcMapping() );
	}

	/// A table function may compute a column using other SQL AST expressions.
	public static SqlColumnValueTransformer forRead(Expression expression) {
		return new ComputedColumn( expression );
	}

	private record ComputedColumn(Expression expression) implements SqlColumnValueTransformer {
		@Override
		public Expression read(ColumnReference column) {
			return expression;
		}

		@Override
		public boolean hasWriteTransformation() {
			return false;
		}

		@Override
		public Expression write(Expression value) {
			return value;
		}
	}

	/// Apply a dialect's extraction template to a SQL expression.
	public static Expression readExpression(String template, Expression base, JdbcMapping type) {
		return new ReadExpression( template, base, type );
	}

	private record ReadExpression(String template, @Nullable Expression base, JdbcMapping type)
			implements SelfRenderingExpression {
		@Override
		public JdbcMappingContainer getExpressionType() {
			return type;
		}

		@Override
		public void renderToSql(
				SqlAppender appender,
				SqlAstTranslator<?> walker,
				SessionFactoryImplementor factory
		) {
			// A read template is a single operand, even inside arithmetic expressions.
			appender.append( '(' );
			int start = 0;
			int marker;
			while ( ( marker = template.indexOf( TEMPLATE, start ) ) != -1 ) {
				appender.append( template, start, marker );
				start = marker + TEMPLATE.length();
				if ( base != null ) {
					base.accept( walker );
				}
				else if ( start < template.length() && template.charAt( start ) == '.' ) {
					start++;
				}
			}
			appender.append( template, start, template.length() );
			appender.append( ')' );
		}
	}

	@Override
	public boolean hasWriteTransformation() {
		return writeTemplate != null && !writeTemplate.isEmpty() && !writeTemplate.equals( "?" );
	}

	@Override
	public Expression write(Expression value) {
		return hasWriteTransformation()
				? new ParameterizedSqlExpression( writeTemplate, List.of( value ), value.getExpressionType() )
				: value;
	}
}
