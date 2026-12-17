package org.hibernate.batch.internal;

import jakarta.annotation.Nonnull;
import org.hibernate.Batch;

import java.util.OptionalInt;

/// Standard [Batch.Chunk], a view of the outcome of one chunk which is
/// usable only while the chunk is being observed.
///
/// @author Steve Ebersole
final class ChunkImpl implements Batch.Chunk {
	/// Marks a row for which the JDBC driver did not report a count.
	static final int UNKNOWN = -1;

	private final long firstRow;
	private final int[] rowsAffected;
	private boolean active = true;

	/// @param firstRow the index within the batch of the first row of the chunk
	/// @param rowsAffected for each row of the chunk, the number of rows it
	///        affected, or [#UNKNOWN]
	ChunkImpl(long firstRow, int[] rowsAffected) {
		this.firstRow = firstRow;
		this.rowsAffected = rowsAffected;
	}

	/// Called when the function observing the chunk returns.
	void release() {
		active = false;
	}

	@Override
	public long getFirstRow() {
		checkActive();
		return firstRow;
	}

	@Override
	public int getRowCount() {
		checkActive();
		return rowsAffected.length;
	}

	@Override
	@Nonnull
	public OptionalInt getRowsAffected(int row) {
		checkActive();
		if ( row < 0 || row >= rowsAffected.length ) {
			throw new IndexOutOfBoundsException(
					"Row " + row + " is not a row of a chunk of " + rowsAffected.length + " rows" );
		}
		final int count = rowsAffected[row];
		return count == UNKNOWN ? OptionalInt.empty() : OptionalInt.of( count );
	}

	private void checkActive() {
		if ( !active ) {
			throw new IllegalStateException(
					"Batch.Chunk may not be used after the function observing it returns" );
		}
	}
}
