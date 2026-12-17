package org.hibernate.batch.internal;

import jakarta.annotation.Nonnull;
import org.hibernate.BatchResult;

import java.util.OptionalLong;

/// Standard [BatchResult].
///
/// @author Steve Ebersole
record BatchResultImpl(long rowsExecuted, OptionalLong rowsAffected) implements BatchResult {
	@Override
	public long getRowsExecuted() {
		return rowsExecuted;
	}

	@Override
	@Nonnull
	public OptionalLong getRowsAffected() {
		return rowsAffected;
	}
}
