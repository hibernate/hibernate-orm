package org.hibernate.resource.transaction.internal;

import java.util.function.Supplier;

import org.hibernate.exception.AfterTransactionCompletionException;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorOwner;
import org.hibernate.resource.transaction.spi.TransactionObserver;

/// Completes the owner and observers even if an interceptor throws after completion.
public final class TransactionCompletion {
	private TransactionCompletion() {
	}

	public static void notifyAfterCompletion(
			TransactionCoordinatorOwner owner,
			Supplier<Iterable<TransactionObserver>> observers,
			boolean successful,
			boolean delayed) {
		RuntimeException failure = null;
		try {
			owner.afterTransactionCompletion( successful, delayed );
		}
		catch (AfterTransactionCompletionException e) {
			failure = e;
		}
		for ( var observer : observers.get() ) {
			try {
				observer.afterCompletion( successful, delayed );
			}
			catch (RuntimeException e) {
				if ( failure == null ) {
					if ( !(e instanceof AfterTransactionCompletionException) ) {
						throw e;
					}
					failure = e;
				}
				else if ( failure != e ) {
					failure.addSuppressed( e );
				}
			}
		}
		if ( failure != null ) {
			throw failure;
		}
	}
}
