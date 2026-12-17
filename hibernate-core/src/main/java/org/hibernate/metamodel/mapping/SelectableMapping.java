package org.hibernate.metamodel.mapping;

import jakarta.annotation.Nonnull;

import jakarta.annotation.Nullable;
import org.hibernate.Incubating;
import org.hibernate.annotations.ColumnTransformer;

/**
 * Mapping of a selectable (column/formula)
 *
 * @author Christian Beikov
 */
@Incubating(since = "5.4")
public interface SelectableMapping extends SqlTypedMapping {
	/**
	 * The name of the table to which this selectable is mapped
	 */
	@Nonnull
	String getContainingTableExpression();

	/**
	 * The selection's expression.  This is the column name or formula
	 */
	@Nonnull
	String getSelectionExpression();
	@Nonnull
	default String getSelectableName() {
		return getSelectionExpression();
	}
	@Nonnull
	default SelectablePath getSelectablePath() {
		return new SelectablePath( getSelectableName() );
	}

	/**
	 * The transformation applied whenever the column is read or written.
	 * For a {@link ColumnTransformer}, this incorporates its
	 * {@link ColumnTransformer#read() read} and {@link ColumnTransformer#write() write} expressions.
	 *
	 * @since 8.1
	 */
	@Incubating(since = "8.1")
	default @Nullable ColumnValueTransformer getValueTransformer() {
		return null;
	}

	/**
	 * The SQL fragment for binding a value to this column, including any
	 * wrapping required by the JDBC type.
	 */
	@Nullable
	default String getWriteExpression() {
		return "?";
	}

	/**
	 * Is the mapping a formula instead of a physical column?
	 */
	boolean isFormula();

	/**
	 * Is the mapping considered nullable?
	 */
	boolean isNullable();

	boolean isInsertable();

	boolean isUpdateable();

	boolean isPartitioned();
}
