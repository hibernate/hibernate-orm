package org.hibernate.batch.internal;

import java.util.ArrayList;
import java.util.List;

/// The open [batches][org.hibernate.Batch] of a session.
///
/// @author Steve Ebersole
public final class BatchRegistry {
	private final List<BatchImpl> openBatches = new ArrayList<>();

	void register(BatchImpl batch) {
		openBatches.add( batch );
	}

	void deregister(BatchImpl batch) {
		openBatches.remove( batch );
	}

	/// End every open batch, discarding any rows not yet sent.
	///
	/// @return `true` if there was an open batch
	public boolean endAll() {
		if ( openBatches.isEmpty() ) {
			return false;
		}
		else {
			for ( var batch : List.copyOf( openBatches ) ) {
				batch.close();
			}
			return true;
		}
	}
}
