package org.hibernate.action.queue.spi.meta;

import jakarta.annotation.Nonnull;

import jakarta.annotation.Nullable;
import org.hibernate.Incubating;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.sql.spi.mutation.jdbc.JdbcValueDescriptor;

import java.io.Serializable;

/// Immutable descriptor for a column involved in a mutation.
///
/// Extends existing ColumnDetails with additional mutation context.
///
/// @param name Column name from the mapping model.
/// @param selectionExpression The SQL selection expression for this column.
/// @param tableName Table name containing this column.
/// @param jdbcMapping Details about the JDBC type of the column.
/// @param length The column length.
/// @param arrayLength The number of elements of an array or vector.
/// @param precision The numeric precision.
/// @param scale The numeric scale.
/// @param temporalPrecision The fractional second precision.
/// @param valueTransformer Any transformation applied when the column is read or written.
///
/// @author Steve Ebersole
/// @since 8.0
@Incubating(since = "8.0", group = "action-queue")
public record ColumnDescriptor(
		String name,
		String selectionExpression,
		String tableName,
		JdbcMapping jdbcMapping,
		@Nullable Long length,
		@Nullable Integer arrayLength,
		@Nullable Integer precision,
		@Nullable Integer scale,
		@Nullable Integer temporalPrecision,
		@Nullable ColumnValueTransformer valueTransformer,
		boolean isFormula,
		boolean nullable,
		boolean insertable,
		boolean updatable,
		boolean isPartitioned
) implements SelectableMapping, Serializable {

	public static ColumnDescriptor from(SelectableMapping selectable) {
		return new ColumnDescriptor(
				selectable.getSelectableName(),
				selectable.getSelectionExpression(),
				selectable.getContainingTableExpression(),
				selectable.getJdbcMapping(),
				selectable.getLength(),
				selectable.getArrayLength(),
				selectable.getPrecision(),
				selectable.getScale(),
				selectable.getTemporalPrecision(),
				selectable.getValueTransformer(),
				selectable.isFormula(),
				selectable.isNullable(),
				selectable.isInsertable(),
				selectable.isUpdateable(),
				selectable.isPartitioned()
		);
	}

	/// Key restrictions must not depend on another mapping of the same column.
	public static ColumnDescriptor fromKey(SelectableMapping selectable) {
		return new ColumnDescriptor(
				selectable.getSelectableName(),
				selectable.getSelectionExpression(),
				selectable.getContainingTableExpression(),
				selectable.getJdbcMapping(),
				selectable.getLength(),
				selectable.getArrayLength(),
				selectable.getPrecision(),
				selectable.getScale(),
				selectable.getTemporalPrecision(),
				selectable.getValueTransformer(),
				selectable.isFormula(),
				false,
				selectable.isInsertable(),
				selectable.isUpdateable(),
				selectable.isPartitioned()
		);
	}

	public JdbcValueDescriptor createValueDescriptor(ParameterUsage parameterUsage, int parameterIndex) {
		return new JdbcValueDescriptorImpl( name, jdbcMapping, parameterUsage, parameterIndex );
	}

	@Nonnull
	@Override
	public String getContainingTableExpression() {
		return tableName;
	}

	@Nonnull
	@Override
	public String getSelectionExpression() {
		return selectionExpression;
	}

	@Nonnull
	@Override
	public String getSelectableName() {
		return name;
	}

	@Override
	public @Nullable ColumnValueTransformer getValueTransformer() {
		return valueTransformer;
	}

	@Override
	public boolean isNullable() {
		return nullable;
	}

	@Override
	public boolean isInsertable() {
		return insertable;
	}

	@Override
	public boolean isUpdateable() {
		return updatable;
	}

	@Override
	public @Nullable Long getLength() {
		return length;
	}

	@Override
	public @Nullable Integer getArrayLength() {
		return arrayLength;
	}

	@Override
	public @Nullable Integer getPrecision() {
		return precision;
	}

	@Override
	public @Nullable Integer getScale() {
		return scale;
	}

	@Override
	public @Nullable Integer getTemporalPrecision() {
		return temporalPrecision;
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}
}
