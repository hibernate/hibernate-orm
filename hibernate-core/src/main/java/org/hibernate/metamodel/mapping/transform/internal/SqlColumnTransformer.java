package org.hibernate.metamodel.mapping.transform.internal;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer;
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
	private final @Nullable Equality equality;

	public SqlColumnTransformer(
			@Nullable String columnName,
			@Nullable String readTemplate,
			@Nullable String writeTemplate
	) {
		this( columnName, readTemplate, writeTemplate, null );
	}

	private SqlColumnTransformer(
			@Nullable String columnName,
			@Nullable String readTemplate,
			@Nullable String writeTemplate,
			@Nullable Equality equality
	) {
		this.columnName = columnName;
		this.readTemplate = readTemplate;
		this.writeTemplate = writeTemplate;
		this.equality = equality;
	}

	public SqlColumnTransformer(@Nullable String readTemplate, @Nullable String writeTemplate) {
		this( null, readTemplate, writeTemplate );
	}

	public @Nullable String columnName() {
		return columnName;
	}

	public @Nullable String readTemplate() {
		return readTemplate;
	}

	public @Nullable String writeTemplate() {
		return writeTemplate;
	}

	public boolean identifier() {
		return equality != null;
	}

	public static @Nullable SqlColumnTransformer forRead(@Nullable String readTemplate) {
		return readTemplate == null ? null : new SqlColumnTransformer( readTemplate, null );
	}

	/// Only an identifier promises a canonical stored representation. Foreign
	/// keys inherit this transformer from the identifier mapping.
	public static @Nonnull ColumnValueTransformer forIdentifier(@Nonnull ColumnValueTransformer transformer) {
		if ( transformer instanceof SqlColumnTransformer sql
				&& sql.equality == null && sql.readTemplate != null && sql.hasWriteTransformation() ) {
			return new SqlColumnTransformer(
					sql.columnName,
					sql.readTemplate,
					sql.writeTemplate,
					new KeyEquality( sql.readTemplate, sql.writeTemplate )
			);
		}
		return transformer;
	}

	@Override
	public @Nullable Equality getEqualityComparison() {
		return equality;
	}

	// A derived identifier may resolve the same templates independently.
	private record KeyEquality(@Nonnull String readTemplate, @Nonnull String writeTemplate) implements Equality {
		@Override
		public boolean canCompareDirectlyWith(@Nonnull Equality other) {
			return equals( other );
		}

		@Override
		public @Nonnull List<Expression> values(@Nonnull Expression value) {
			return List.of( write( writeTemplate, value ) );
		}
	}

	@Override
	public boolean hasParameterizedRead() {
		return false;
	}

	@Override
	public @Nonnull Expression read(@Nonnull ColumnReference column) {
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
	public static @Nonnull SqlColumnValueTransformer forRead(@Nonnull Expression expression) {
		return new ComputedColumn( expression );
	}

	private record ComputedColumn(@Nonnull Expression expression) implements SqlColumnValueTransformer {
		@Override
		public @Nonnull Expression read(@Nonnull ColumnReference column) {
			return expression;
		}

		@Override
		public boolean hasWriteTransformation() {
			return false;
		}

		@Override
		public @Nonnull Expression write(@Nonnull Expression value) {
			return value;
		}
	}

	/// Apply a dialect's extraction template to a SQL expression.
	public static @Nonnull Expression readExpression(
			@Nonnull String template,
			@Nonnull Expression base,
			@Nonnull JdbcMapping type
	) {
		return new ReadExpression( template, base, type );
	}

	private record ReadExpression(
			@Nonnull String template,
			@Nullable Expression base,
			@Nonnull JdbcMapping type
	) implements SelfRenderingExpression {
		@Override
		public @Nonnull JdbcMappingContainer getExpressionType() {
			return type;
		}

		@Override
		public void renderToSql(
				@Nonnull SqlAppender appender,
				@Nonnull SqlAstTranslator<?> walker,
				@Nonnull SessionFactoryImplementor factory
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
	public @Nonnull Expression write(@Nonnull Expression value) {
		return hasWriteTransformation() ? write( writeTemplate, value ) : value;
	}

	private static @Nonnull Expression write(@Nonnull String template, @Nonnull Expression value) {
		return new ParameterizedSqlExpression( template, List.of( value ), value.getExpressionType() );
	}
}
