package org.hibernate.exception;

import org.hibernate.Interceptor;
import org.hibernate.TransactionException;

/// Indicates that [Interceptor#beforeTransactionCompletion] failed and aborted the commit.
public final class BeforeTransactionCompletionException extends TransactionException {
	public BeforeTransactionCompletionException(RuntimeException cause) {
		super( "Interceptor.beforeTransactionCompletion() failed", cause );
	}
}
