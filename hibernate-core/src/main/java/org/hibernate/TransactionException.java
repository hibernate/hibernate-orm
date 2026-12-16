package org.hibernate;

import org.hibernate.exception.AfterTransactionCompletionException;
import org.hibernate.exception.BeforeTransactionCompletionException;

/**
 * Indicates a failure while beginning or completing a transaction.
 *
 * @see BeforeTransactionCompletionException
 * @see AfterTransactionCompletionException
 *
 * @author Anton van Straaten
 */
public class TransactionException extends HibernateException {
	/**
	 * Constructs a {@code TransactionException} using the specified information.
	 *
	 * @param message The message explaining the exception condition
	 * @param cause The underlying cause
	 */
	public TransactionException(String message, Throwable cause) {
		super( message, cause );
	}

	/**
	 * Constructs a {@code TransactionException} using the specified information.
	 *
	 * @param message The message explaining the exception condition
	 */
	public TransactionException(String message) {
		super( message );
	}

}
