package org.hibernate.tool.schema.extract.spi;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.boot.model.naming.Identifier;

/**
 * Provides access to information about existing index in the database
 *
 * @author Christoph Sturm
 * @author Steve Ebersole
 */
public interface IndexInformation {
	/**
	 * Obtain the identifier for this index.
	 *
	 * @return The index identifier.
	 */
	@Nonnull Identifier getIndexIdentifier();

	/**
	 * Obtain the columns indexed under this index. Returned in sequential order.
	 * An entry may be {@code null} if the JDBC metadata describes an expression
	 * instead of a table column.
	 *
	 * @return The columns
	 */
	@Nonnull List<ColumnInformation> getIndexedColumns();

	/**
	 * Whether this index enforces uniqueness.
	 *
	 * @return {@code true} if the index is unique, {@code false} if it is not,
	 *         or {@code null} if this is not known.
	 *
	 * @since 8.1
	 */
	default @Nullable Boolean isUnique() {
		return null;
	}

	/**
	 * The predicate restricting the rows covered by this index, if it is a
	 * partial index.
	 *
	 * @return The filter condition, or {@code null} if this index covers every
	 *         row of the table, or if this is not known.
	 *
	 * @since 8.1
	 */
	default @Nullable String getFilterCondition() {
		return null;
	}
}
