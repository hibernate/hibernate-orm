package org.hibernate;

import jakarta.annotation.Nonnull;

import java.util.OptionalLong;

/// The outcome of a [Batch].
///
/// @see Batch#execute()
///
/// @since 8.1
///
/// @author Steve Ebersole
@Incubating(since = "8.1")
public interface BatchResult {
	/// The number of rows which were added to the batch and sent to the
	/// database.
	///
	/// @apiNote This is a count of rows of the batch, and not of rows of any
	///          database table.
	long getRowsExecuted();

	/// The total of the update counts reported by the JDBC driver for the rows
	/// of the batch, or an empty value if the driver did not report an update
	/// count for every row.
	///
	/// @apiNote The meaning of an update count is defined by the database and
	///          its JDBC driver. For example, some databases count a row which
	///          is updated by an upsert twice.
	@Nonnull
	OptionalLong getRowsAffected();
}
