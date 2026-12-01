package org.hibernate.tool.schema.extract.spi;

import java.util.List;

import jakarta.annotation.Nonnull;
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
}
