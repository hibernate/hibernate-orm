package org.hibernate.sql.ast.spi.model;

import jakarta.annotation.Nonnull;

import java.util.ArrayList;

import jakarta.annotation.Nullable;
import org.hibernate.Internal;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.model.builder.ColumnValueBindingBuilder;

/// List of [value bindings][ColumnValueBinding] allowing the grouping to act as
/// a consumer for JDBC value mappings.
public class ColumnValueBindingList extends ArrayList<ColumnValueBinding> implements ModelPart.JdbcValueConsumer {

	private final MutatingTableReference mutatingTable;
	private final ColumnValueParameterList parameters;
	private final ParameterUsage parameterUsage;
	private boolean hasNonNullOldValue;

	public ColumnValueBindingList(
			MutatingTableReference mutatingTable,
			ColumnValueParameterList parameters,
			ParameterUsage parameterUsage) {
		this.mutatingTable = mutatingTable;
		this.parameters = parameters;
		this.parameterUsage = parameterUsage;
	}

	@Override
	public Object clone() {
		throw new UnsupportedOperationException();
	}

	@Override
	public void consume(int valueIndex, @Nullable Object value, @Nonnull SelectableMapping jdbcValueMapping) {
		if ( value == null ) {
			addNullRestriction( jdbcValueMapping );
		}
		else {
			addRestriction( jdbcValueMapping );
			hasNonNullOldValue |= !jdbcValueMapping.isFormula();
		}
	}

	/// Whether a restriction compares a non-null old value of a physical column.
	boolean hasNonNullOldValue() {
		return hasNonNullOldValue;
	}

	@Internal
	public void addRestriction(ColumnValueBinding valueBinding) {
		add( valueBinding );
	}

	public void addRestriction(SelectableMapping column) {
		// A transformed column is compared using its read expression or its
		// equality comparison. The parameter holds the original logical value.
		add( createValueBinding( column, column.getValueTransformer() == null ? column.getWriteExpression() : "?" ) );
	}

	@Internal
	public void addTenantRestriction(SelectableMapping column) {
		add( ColumnValueBindingBuilder.createTenantRestriction( column, mutatingTable, parameters::apply ) );
	}

	public void addNullRestriction(SelectableMapping column) {
		add( createValueBinding( column, null ) );
	}

	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	protected ColumnValueBinding createValueBinding(SelectableMapping column, @Nullable String customWriteExpression) {
		return ColumnValueBindingBuilder.createValueBinding(
				customWriteExpression,
				column,
				mutatingTable,
				parameterUsage,
				parameters::apply
		);
	}

	public boolean containsColumn(String columnName, JdbcMapping jdbcMapping) {
		final ColumnReference reference = new ColumnReference( mutatingTable, columnName, jdbcMapping );
		for ( int i = 0; i < size(); i++ ) {
			if ( get( i ).getColumnReference().equals( reference ) ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public String toString() {
		return "ColumnValueBindingList" + super.toString();
	}
}
