package org.hibernate.batch;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.HibernateException;

/// Thrown when the database rejects a chunk of a [org.hibernate.Batch].
///
/// When this exception is thrown, the batch has ended and the transaction has
/// been marked for rollback. The information carried by this exception is for
/// diagnosis: chunks sent before the failed chunk were applied, and the failed
/// chunk itself may have been partly applied, but all of that work belongs to
/// a transaction which can only roll back.
///
/// The [cause][#getCause()] is the exception to which the underlying
/// [java.sql.SQLException] was converted.
///
/// @since 8.1
///
/// @author Steve Ebersole
public class BatchExecutionException extends HibernateException {
	private final long rowsSentBeforeFailure;
	private final @Nullable int[] updateCounts;

	public BatchExecutionException(
			@Nonnull String message,
			@Nonnull Throwable cause,
			long rowsSentBeforeFailure,
			@Nullable int[] updateCounts) {
		super( message, cause );
		this.rowsSentBeforeFailure = rowsSentBeforeFailure;
		this.updateCounts = updateCounts == null ? null : updateCounts.clone();
	}

	/// The number of rows which were sent successfully, in chunks preceding
	/// the failed chunk.
	public long getRowsSentBeforeFailure() {
		return rowsSentBeforeFailure;
	}

	/// The update counts reported by the JDBC driver for the failed chunk, or
	/// `null` if the driver did not report any.
	///
	/// @see java.sql.BatchUpdateException#getUpdateCounts()
	public @Nullable int[] getUpdateCounts() {
		return updateCounts == null ? null : updateCounts.clone();
	}
}
