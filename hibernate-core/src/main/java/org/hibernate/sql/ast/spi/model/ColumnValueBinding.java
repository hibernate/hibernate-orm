package org.hibernate.sql.ast.spi.model;

import java.util.List;
import java.util.Objects;

import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.SqlColumnValueTransformer;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcLiteral;
import org.hibernate.sql.ast.spi.query.expression.Literal;

/**
 * Represents the binding of a value to a column.
 * Uniformly models both assignments and restrictions in
 * relation to inserts, updates and upserts.
 *
 * @author Steve Ebersole
 */
public class ColumnValueBinding {
	private final ColumnReference columnReference;
	private final SelectableMapping selectableMapping;
	private final Expression valueExpression;
	private final List<ColumnValueParameter> parameters;
	private final boolean attributeInsertable;

	public ColumnValueBinding(
			ColumnReference columnReference,
			SelectableMapping selectableMapping,
			Expression valueExpression
	) {
		this(
				columnReference,
				selectableMapping,
				valueExpression,
				valueExpression instanceof ColumnValueParameter parameter ? List.of( parameter ) : List.of()
		);
	}

	public ColumnValueBinding(
			ColumnReference columnReference,
			SelectableMapping selectableMapping,
			Expression valueExpression,
			List<ColumnValueParameter> parameters
	) {
		this( columnReference, selectableMapping, valueExpression, parameters, selectableMapping.isInsertable() );
	}

	public ColumnValueBinding(
			ColumnReference columnReference,
			SelectableMapping selectableMapping,
			Expression valueExpression,
			List<ColumnValueParameter> parameters,
			boolean insertable
	) {
		this.columnReference = columnReference;
		this.selectableMapping = selectableMapping;
		this.valueExpression = Objects.requireNonNull( valueExpression );
		this.parameters = parameters;
		this.attributeInsertable = insertable;
	}

	public ColumnValueBinding(ColumnValueBinding binding, boolean insertable) {
		this( binding.columnReference, binding.selectableMapping, binding.valueExpression, binding.parameters, insertable );
	}

	public static ColumnValueBinding nullValue(ColumnReference column, SelectableMapping mapping) {
		return new ColumnValueBinding( column, mapping, new JdbcLiteral<>( null, mapping.getJdbcMapping() ) );
	}

	public ColumnReference getColumnReference() {
		return columnReference;
	}

	public SelectableMapping getSelectableMapping() {
		return selectableMapping;
	}

	public Expression getValueExpression() {
		return valueExpression;
	}

	/// The mutation parameters supplied by the caller. A transformation may
	/// also introduce its own parameters, bound by the session.
	public List<ColumnValueParameter> getParameters() {
		return parameters;
	}

	public boolean isNull() {
		return valueExpression instanceof Literal literal && literal.getLiteralValue() == null;
	}

	public boolean isAttributeInsertable() {
		return attributeInsertable;
	}

	public boolean isAttributeUpdatable() {
		return selectableMapping.isUpdateable();
	}

	/// Apply the write transformation to a parameter being assigned to the column.
	/// A merge can reuse a key restriction for its insert, while the restriction
	/// itself must still bind the logical value.
	@Internal
	public ColumnValueBinding forAssignment() {
		if ( valueExpression instanceof ColumnValueParameter parameter
				&& selectableMapping.getValueTransformer() instanceof SqlColumnValueTransformer transformer ) {
			final var value = transformer.write( parameter );
			if ( value != parameter ) {
				return new ColumnValueBinding(
						columnReference,
						selectableMapping,
						value,
						parameters,
						attributeInsertable
				);
			}
		}
		return this;
	}

	/// The assignment made when an existing row is updated, which may differ
	/// from the value stored by an insert.
	///
	/// @param targetAlias the alias of the updated table, or `null` if its
	///                    columns are not qualified
	public ColumnValueBinding forUpdate(@Nullable String targetAlias) {
		return this;
	}

	/// Whether the value stored by an update depends on the existing row, so
	/// that it differs from the value stored by an insert, and is known only
	/// to the database.
	public boolean isUpdateConditional() {
		return false;
	}

	/// Whether the value is an SQL expression which only an update assigns.
	/// Such an expression may refer to the existing row.
	public boolean isUpdateExpression() {
		return !attributeInsertable && parameters.isEmpty();
	}

	public boolean matches(SelectableMapping selectableMapping) {
		return columnReference.isColumnExpressionFormula() == selectableMapping.isFormula()
			&& Objects.equals( columnReference.getColumnExpression(), selectableMapping.getSelectionExpression() );
	}

	@Override
	public String toString() {
		return "ColumnValueBinding(" + columnReference.getColumnExpression() + "=" + valueExpression + ")";
	}

	@Override
	public boolean equals(Object o) {
		if ( this == o ) {
			return true;
		}
		if ( o == null || getClass() != o.getClass() ) {
			return false;
		}
		ColumnValueBinding that = (ColumnValueBinding) o;
		return Objects.equals( columnReference, that.columnReference );
	}

	@Override
	public int hashCode() {
		return Objects.hash( columnReference );
	}
}
