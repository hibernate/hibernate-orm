package org.hibernate.sql.ast.spi.query.expression;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import org.hibernate.Incubating;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SelectablePath;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.update.Assignable;

import jakarta.annotation.Nullable;

import static org.hibernate.internal.util.StringHelper.nullIfEmpty;
import static org.hibernate.internal.util.StringHelper.qualifyConditionally;
import static org.hibernate.internal.util.StringHelper.replace;
import static org.hibernate.sql.Template.TEMPLATE;

/**
 * Models a reference to a Column in a SQL AST
 *
 * @author Steve Ebersole
 * @author Nathan Xu
 * @author Yanming Zhou
 */
public class ColumnReference implements Expression, Assignable {
	private final @Nullable String qualifier;
	private final String columnExpression;
	private final String columnExpressionTemplate;
	private final @Nullable SelectablePath selectablePath;
	private final boolean isFormula;
	private final JdbcMapping jdbcMapping;
	private final @Nullable ColumnValueTransformer valueTransformer;

	public ColumnReference(TableReference tableReference, SelectableMapping selectableMapping) {
		this( tableReference.getIdentificationVariable(), selectableMapping );
	}

	public ColumnReference(TableReference tableReference, String mapping, JdbcMapping jdbcMapping) {
		this(
				tableReference.getIdentificationVariable(),
				mapping,
				null,
				false,
				null,
				jdbcMapping
		);
	}

	public ColumnReference(@Nullable String qualifier, SelectableMapping selectableMapping) {
		this( qualifier, selectableMapping, selectableMapping.getJdbcMapping() );
	}

	public ColumnReference(@Nullable String qualifier, SelectableMapping selectableMapping, JdbcMapping jdbcMapping) {
		this(
				qualifier,
				selectableMapping.getSelectionExpression(),
				selectableMapping.getSelectablePath(),
				selectableMapping.isFormula(),
				selectableMapping.getValueTransformer(),
				jdbcMapping
		);
	}

	public ColumnReference(
			TableReference tableReference,
			String columnExpression,
			boolean isFormula,
			@Nullable ColumnValueTransformer valueTransformer,
			JdbcMapping jdbcMapping
	) {
		this( tableReference.getIdentificationVariable(), columnExpression, isFormula, valueTransformer, jdbcMapping );
	}

	public ColumnReference(
			@Nullable String qualifier,
			String columnExpression,
			boolean isFormula,
			@Nullable ColumnValueTransformer valueTransformer,
			JdbcMapping jdbcMapping
	) {
		this( qualifier, columnExpression, null, isFormula, valueTransformer, jdbcMapping );
	}

	public ColumnReference(
			@Nullable String qualifier,
			String columnExpression,
			@Nullable SelectablePath selectablePath,
			boolean isFormula,
			@Nullable ColumnValueTransformer valueTransformer,
			JdbcMapping jdbcMapping
	) {
		this.qualifier = nullIfEmpty( qualifier );
		this.columnExpressionTemplate = columnExpression;

		this.columnExpression = isFormula
				? renderColumnExpression( columnExpression, this.qualifier )
				: columnExpression;

		this.selectablePath = selectablePath == null
				? new SelectablePath( this.columnExpression )
				: selectablePath;

		this.isFormula = isFormula;
		this.jdbcMapping = jdbcMapping;
		this.valueTransformer = isFormula ? null : valueTransformer;
	}

	@Override
	public ColumnReference getColumnReference() {
		return this;
	}

	public @Nullable String getQualifier() {
		return qualifier;
	}

	public String getColumnExpression() {
		return columnExpression;
	}

	public @Nullable String getSelectableName() {
		return selectablePath == null ? null : selectablePath.getSelectableName();
	}

	public @Nullable SelectablePath getSelectablePath() {
		return selectablePath;
	}

	public boolean isColumnExpressionFormula() {
		return isFormula;
	}

	/// The transformation which must be applied when this column is read, if any.
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	public @Nullable ColumnValueTransformer getValueTransformer() {
		return valueTransformer;
	}

	/// This column reference, without its [value transformer][#getValueTransformer].
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	public ColumnReference withoutValueTransformer() {
		return valueTransformer == null ? this : withoutValueTransformer( qualifier );
	}

	/// This column reference, qualified by the given qualifier, without its
	/// [value transformer][#getValueTransformer].
	///
	/// @since 8.1
	@Incubating(since = "8.1")
	public ColumnReference withoutValueTransformer(@Nullable String qualifier) {
		return new ColumnReference( qualifier, columnExpressionTemplate, selectablePath, isFormula, null, jdbcMapping );
	}

	private static String renderColumnExpression(String template, @Nullable String qualifier) {
		return qualifier == null
				? replace( template, TEMPLATE + '.', "" )
				: replace( template, TEMPLATE, qualifier );
	}

	public void appendColumnExpression(SqlAppender appender, @Nullable String qualifier) {
		if ( isFormula ) {
			appender.appendSql( renderColumnExpression( columnExpressionTemplate, qualifier ) );
		}
		else {
			appendColumnForWrite( appender, qualifier );
		}
	}

	public void appendColumnForWrite(SqlAppender appender) {
		appendColumnForWrite( appender, qualifier );
	}

	public void appendColumnForWrite(SqlAppender appender, @Nullable String qualifier) {
		if ( qualifier != null ) {
			appender.append( qualifier );
			appender.append( '.' );
		}
		appender.append( columnExpression );
	}

	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}

	@Override
	public JdbcMapping getExpressionType() {
		return jdbcMapping;
	}

	@Override
	public void accept(SqlAstWalker interpreter) {
		interpreter.visitColumnReference( this );
	}

	@Override
	public String toString() {
		final var name = isFormula ? columnExpression : qualifyConditionally( qualifier, columnExpression );
		return getClass().getSimpleName() + '(' + name + ')';
	}

	@Override
	public boolean equals(Object o) {
		if ( this == o ) {
			return true;
		}
		if ( o == null || getClass() != o.getClass() ) {
			return false;
		}

		final ColumnReference that = (ColumnReference) o;
		return isFormula == that.isFormula
				&& Objects.equals( qualifier, that.qualifier )
				&& Objects.equals( columnExpression, that.columnExpression )
				&& Objects.equals( columnExpressionTemplate, that.columnExpressionTemplate )
				&& valueTransformer == that.valueTransformer;
	}

	@Override
	public int hashCode() {
		int result = qualifier != null ? qualifier.hashCode() : 0;
		result = 31 * result + ( columnExpression != null ? columnExpression.hashCode() : 0 );
		result = 31 * result + columnExpressionTemplate.hashCode();
		result = 31 * result + ( isFormula ? 1 : 0 );
		result = 31 * result + Objects.hashCode( valueTransformer );
		return result;
	}

	@Override
	public void visitColumnReferences(Consumer<ColumnReference> columnReferenceConsumer) {
		columnReferenceConsumer.accept( this );
	}

	@Override
	public List<ColumnReference> getColumnReferences() {
		return Collections.singletonList( this );
	}
}
