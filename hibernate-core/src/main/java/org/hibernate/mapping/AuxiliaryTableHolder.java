package org.hibernate.mapping;

import java.util.function.BiConsumer;

import org.hibernate.Internal;

/**
 * Something that can have an associated auxiliary table,
 * for example, an audit table or a temporal history table.
 *
 * @author Gavin King
 * @author Marco Belladelli
 * @see Stateful
 * @since 7.4
 */
public interface AuxiliaryTableHolder {

	Table getAuxiliaryTable();

	void setAuxiliaryTable(Table auxiliaryTable);

	Column getAuxiliaryColumn(String name);

	void addAuxiliaryColumn(String name, Column column);

	/**
	 * Visits explicitly owned auxiliary columns, including columns in the main table.
	 */
	@Internal
	default void visitAuxiliaryColumns(BiConsumer<String, Column> consumer) {
	}

}
