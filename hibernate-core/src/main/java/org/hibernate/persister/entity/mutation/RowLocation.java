package org.hibernate.persister.entity.mutation;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.metamodel.mapping.SelectableMapping;

/// The location of the row of an instance of an entity, as far as it is
/// known: the values of the columns which belong, along with the identifier,
/// to the key of the row.
///
/// @see RowLocator#locate
///
/// @author Gavin King
/// @since 8.0
@Incubating(since = "8.0")
public final class RowLocation {
	private final List<KeyValue> keyValues;
	private final boolean dynamic;

	RowLocation(@Nonnull List<KeyValue> keyValues, boolean dynamic) {
		this.keyValues = keyValues;
		this.dynamic = dynamic;
	}

	/// The known values of the key columns.
	@Nonnull
	List<KeyValue> keyValues() {
		return keyValues;
	}

	/// Whether a statement with a parameter for each key column cannot be
	/// used to update or delete the row, because the value of a column is
	/// null, or is unknown. The row is then located by a statement built
	/// for this location.
	public boolean needsDynamicRestriction() {
		return dynamic;
	}

	/// The value of a key column of a table.
	record KeyValue(@Nonnull String table, @Nonnull SelectableMapping column, @Nullable Object value) {
	}
}
