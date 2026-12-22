package org.hibernate.resource.transaction.backend.jta.internal;

import jakarta.annotation.Nonnull;
import jakarta.transaction.SystemException;
import jakarta.transaction.UserTransaction;

import org.hibernate.TransactionException;
import org.hibernate.resource.transaction.spi.TransactionStatus;

import static org.hibernate.resource.transaction.backend.jta.internal.JtaUserTransactionLogging.JTA_USER_TRANSACTION_LOGGER;

/**
 * JtaTransactionAdapter for coordinating with the JTA UserTransaction
 *
 * @author Steve Ebersole
 */
public class JtaTransactionAdapterUserTransactionImpl implements JtaTransactionAdapter {

	private final UserTransaction userTransaction;


	private boolean initiator;

	public JtaTransactionAdapterUserTransactionImpl(@Nonnull UserTransaction userTransaction) {
		this.userTransaction = userTransaction;
	}

	@Override
	public void begin() {
		try {
			if ( getStatus() == TransactionStatus.NOT_ACTIVE ) {
				JTA_USER_TRANSACTION_LOGGER.callingUserTransactionBegin();
				userTransaction.begin();
				initiator = true;
				JTA_USER_TRANSACTION_LOGGER.userTransactionBeginReturned();
			}
			else {
				JTA_USER_TRANSACTION_LOGGER.skippingUserTransactionBegin();
			}
		}
		catch (Exception e) {
			throw new TransactionException( "JTA UserTransaction.begin() failed", e );
		}
	}

	@Override
	public void commit() {
		try {
			if ( initiator ) {
				initiator = false;
				JTA_USER_TRANSACTION_LOGGER.callingUserTransactionCommit();
				userTransaction.commit();
				JTA_USER_TRANSACTION_LOGGER.userTransactionCommitReturned();
			}
			else {
				JTA_USER_TRANSACTION_LOGGER.skippingUserTransactionCommit();
			}
		}
		catch (Exception e) {
			throw new TransactionException( "JTA UserTransaction.commit() failed", e );
		}
	}

	@Override
	public void rollback() {
		try {
			if ( initiator ) {
				initiator = false;
				JTA_USER_TRANSACTION_LOGGER.callingUserTransactionRollback();
				userTransaction.rollback();
				JTA_USER_TRANSACTION_LOGGER.userTransactionRollbackReturned();
			}
			else {
				markRollbackOnly();
			}
		}
		catch (Exception e) {
			throw new TransactionException( "JTA UserTransaction.rollback() failed", e );
		}
	}

	@Override
	@Nonnull
	public TransactionStatus getStatus() {
		try {
			final var status = StatusTranslator.translate( userTransaction.getStatus() );
			if ( status == null ) {
				throw new TransactionException( "UserTransaction reported transaction status as unknown" );
			}
			return status;
		}
		catch (SystemException e) {
			throw new TransactionException( "JTA UserTransaction.getStatus() failed", e );
		}
	}

	@Override
	public void markRollbackOnly(){
		try {
			userTransaction.setRollbackOnly();
		}
		catch (SystemException e) {
			throw new TransactionException( "Unable to mark transaction for rollback only", e );
		}
	}

	@Override
	public void setTimeOut(int seconds) {
		if ( seconds > 0 ) {
			try {
				userTransaction.setTransactionTimeout( seconds );
			}
			catch (SystemException e) {
				throw new TransactionException( "Unable to apply requested transaction timeout", e );
			}
		}
	}
}
