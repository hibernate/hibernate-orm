package org.hibernate.resource.transaction.backend.jta.internal;

import jakarta.annotation.Nonnull;
import jakarta.transaction.SystemException;
import jakarta.transaction.TransactionManager;

import org.hibernate.TransactionException;
import org.hibernate.resource.transaction.spi.TransactionStatus;

import static org.hibernate.resource.transaction.backend.jta.internal.JtaTransactionManagerLogging.JTA_TRANSACTION_MANAGER_LOGGER;

/**
 * JtaTransactionAdapter for coordinating with the JTA TransactionManager
 *
 * @author Steve Ebersole
 */
public class JtaTransactionAdapterTransactionManagerImpl implements JtaTransactionAdapter {

	private final TransactionManager transactionManager;

	private boolean initiator;

	public JtaTransactionAdapterTransactionManagerImpl(@Nonnull TransactionManager transactionManager) {
		this.transactionManager = transactionManager;
	}

	@Override
	public void begin() {
		try {
			if ( getStatus() == TransactionStatus.NOT_ACTIVE ) {
				JTA_TRANSACTION_MANAGER_LOGGER.callingTransactionManagerBegin();
				transactionManager.begin();
				initiator = true;
				JTA_TRANSACTION_MANAGER_LOGGER.transactionManagerBeginReturned();
			}
			else {
				JTA_TRANSACTION_MANAGER_LOGGER.skippingTransactionManagerBegin();
			}
		}
		catch (Exception e) {
			throw new TransactionException( "JTA TransactionManager.begin() failed", e );
		}
	}

	@Override
	public void commit() {
		try {
			if ( initiator ) {
				initiator = false;
				JTA_TRANSACTION_MANAGER_LOGGER.callingTransactionManagerCommit();
				transactionManager.commit();
				JTA_TRANSACTION_MANAGER_LOGGER.transactionManagerCommitReturned();
			}
			else {
				JTA_TRANSACTION_MANAGER_LOGGER.skippingTransactionManagerCommit();
			}
		}
		catch (Exception e) {
			throw new TransactionException( "JTA TransactionManager.commit() failed", e );
		}
	}

	@Override
	public void rollback() {
		try {
			if ( initiator ) {
				initiator = false;
				JTA_TRANSACTION_MANAGER_LOGGER.callingTransactionManagerRollback();
				transactionManager.rollback();
				JTA_TRANSACTION_MANAGER_LOGGER.transactionManagerRollbackReturned();
			}
			else {
				markRollbackOnly();
			}
		}
		catch (Exception e) {
			throw new TransactionException( "JTA TransactionManager.rollback() failed", e );
		}
	}

	@Override
	@Nonnull
	public TransactionStatus getStatus() {
		try {
			final var status = StatusTranslator.translate( transactionManager.getStatus() );
			if ( status == null ) {
				throw new TransactionException( "TransactionManager reported transaction status as unknown" );
			}
			return status;
		}
		catch (SystemException e) {
			throw new TransactionException( "JTA TransactionManager#getStatus failed", e );
		}
	}

	@Override
	public void markRollbackOnly() {
		try {
			transactionManager.setRollbackOnly();
		}
		catch (SystemException e) {
			throw new TransactionException( "Could not set transaction to rollback only", e );
		}
	}

	@Override
	public void setTimeOut(int seconds) {
		if ( seconds > 0 ) {
			try {
				transactionManager.setTransactionTimeout( seconds );
			}
			catch (SystemException e) {
				throw new TransactionException( "Unable to apply requested transaction timeout", e );
			}
		}
	}
}
