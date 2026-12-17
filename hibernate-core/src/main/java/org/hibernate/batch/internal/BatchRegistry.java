package org.hibernate.batch.internal;

import org.hibernate.HibernateException;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import java.util.ArrayList;
import java.util.List;

/// The open [batches][org.hibernate.Batch] of a session.
///
/// A batch belongs to the transaction in which it was created. So an attempt
/// to commit the transaction while a batch is open fails, and every batch is
/// ended when the transaction completes.
///
/// @author Steve Ebersole
public final class BatchRegistry {
	private final List<BatchImpl> openBatches = new ArrayList<>();
	// whether the callbacks are registered for the current transaction
	private boolean callbacksRegistered;

	void register(BatchImpl batch, SharedSessionContractImplementor session) {
		openBatches.add( batch );
		if ( !callbacksRegistered ) {
			final var completionCallbacks = session.getTransactionCompletionCallbacks();
			completionCallbacks.registerCallback( this::beforeTransactionCompletion );
			completionCallbacks.registerCallback( this::afterTransactionCompletion );
			callbacksRegistered = true;
		}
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

	private void beforeTransactionCompletion(SharedSessionContractImplementor session) {
		if ( !openBatches.isEmpty() ) {
			final String statement = openBatches.get( 0 ).getStatementText();
			endAll();
			throw new HibernateException(
					"Transaction may not be committed while a Batch is open"
							+ " (call 'execute()' or 'close()' before committing): "
							+ statement
			);
		}
	}

	private void afterTransactionCompletion(boolean success, SharedSessionContractImplementor session) {
		callbacksRegistered = false;
		endAll();
	}
}
