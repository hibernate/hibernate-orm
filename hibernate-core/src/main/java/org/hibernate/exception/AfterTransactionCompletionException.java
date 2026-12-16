package org.hibernate.exception;

import org.hibernate.Interceptor;
import org.hibernate.TransactionException;

/// Indicates that [Interceptor#afterTransactionCompletion] failed after the transaction completed.
/// The transaction outcome is already final when this exception is raised.
public final class AfterTransactionCompletionException extends TransactionException {
	public AfterTransactionCompletionException(boolean committed, RuntimeException cause) {
		super(
				committed
						? "Transaction committed, but Interceptor.afterTransactionCompletion() failed"
						: "Interceptor.afterTransactionCompletion() failed after unsuccessful transaction completion",
				cause
		);
	}
}
