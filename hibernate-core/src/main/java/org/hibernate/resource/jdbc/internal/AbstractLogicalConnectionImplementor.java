package org.hibernate.resource.jdbc.internal;

import java.sql.Connection;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import org.hibernate.TransactionException;
import org.hibernate.resource.jdbc.LogicalConnection;
import org.hibernate.resource.jdbc.spi.LogicalConnectionImplementor;
import org.hibernate.resource.jdbc.spi.PhysicalJdbcTransaction;
import org.hibernate.resource.transaction.spi.TransactionStatus;

import static org.hibernate.resource.transaction.backend.jdbc.internal.LocalTransactionLogging.LOCAL_TRANSACTION_LOGGER;

/**
 * Base support for {@link LogicalConnection} implementations
 *
 * @author Steve Ebersole
 */
public abstract class AbstractLogicalConnectionImplementor implements LogicalConnectionImplementor, PhysicalJdbcTransaction {

	@Nonnull
	private TransactionStatus status = TransactionStatus.NOT_ACTIVE;

	@Override
	@Nonnull
	public PhysicalJdbcTransaction getPhysicalJdbcTransaction() {
		errorIfClosed();
		return this;
	}

	protected void errorIfClosed() {
		if ( !isOpen() ) {
			throw new IllegalStateException( this + " is closed" );
		}
	}

	@Override
	public void afterStatement() {
	}

	@Override
	public void beforeTransactionCompletion() {
	}

	@Override
	public void afterTransaction() {
		getResourceRegistry().releaseResources();
	}

	// PhysicalJdbcTransaction impl ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	protected abstract Connection getConnectionForTransactionManagement();

	@Override
	public void begin() {
		try {
			if ( !doConnectionsFromProviderHaveAutoCommitDisabled() ) {
				LOCAL_TRANSACTION_LOGGER.disablingAutoCommitForTransaction();
				getConnectionForTransactionManagement().setAutoCommit( false );
				LOCAL_TRANSACTION_LOGGER.autoCommitDisabledForTransaction();
			}
			status = TransactionStatus.ACTIVE;
		}
		catch( SQLException e ) {
			throw new TransactionException( "JDBC begin transaction failed: ", e );
		}
	}

	@Override
	public void commit() {
		if ( isPhysicallyConnected() ) {
			commitConnection();
		}
		else {
			errorIfClosed();
			status = TransactionStatus.COMMITTED;
		}
		afterCompletion();
	}

	private void commitConnection() {
		try {
			LOCAL_TRANSACTION_LOGGER.committingJdbcTransaction();
			status = TransactionStatus.COMMITTING;
			getConnectionForTransactionManagement().commit();
			status = TransactionStatus.COMMITTED;
			LOCAL_TRANSACTION_LOGGER.jdbcTransactionCommitted();
		}
		catch (SQLException e) {
			// commit failed, the current status of the
			// transaction is ambiguous
			status = TransactionStatus.FAILED_COMMIT;
			// make a last ditch attempt to roll it back
			try {
				getConnectionForTransactionManagement().rollback();
				status = TransactionStatus.ROLLED_BACK;
			}
			catch (SQLException e2) {
				e.addSuppressed( e2 );
				LOCAL_TRANSACTION_LOGGER.unableToRollBackAfterFailedCommit( e2 );
				// at this point we can't really know for
				// sure what happened to the transaction
			}
			throw new TransactionException( "Unable to commit against JDBC Connection", e );
		}
	}

	protected void afterCompletion() {
		// by default, nothing to do
	}

	protected void resetConnection(boolean initiallyAutoCommit) {
		try {
			if ( initiallyAutoCommit ) {
				LOCAL_TRANSACTION_LOGGER.reenablingAutoCommitAfterJdbcTransaction();
				getConnectionForTransactionManagement().setAutoCommit( true );
				status = TransactionStatus.NOT_ACTIVE;
			}
		}
		catch ( Exception e ) {
			LOCAL_TRANSACTION_LOGGER.unableToReenableAutoCommit( e );
		}
	}

	@Override
	public void rollback() {
		try {
			LOCAL_TRANSACTION_LOGGER.rollingBackJdbcTransaction();
			status = TransactionStatus.ROLLING_BACK;
			if ( isPhysicallyConnected() ) {
				getConnectionForTransactionManagement().rollback();
			}
			else {
				errorIfClosed();
			}
			status = TransactionStatus.ROLLED_BACK;
			LOCAL_TRANSACTION_LOGGER.jdbcTransactionRolledBack();
		}
		catch ( SQLException e ) {
			status = TransactionStatus.FAILED_ROLLBACK;
			throw new TransactionException( "Unable to rollback against JDBC Connection", e );
		}

		afterCompletion();
	}

	protected static boolean determineInitialAutoCommitMode(Connection providedConnection) {
		try {
			return providedConnection.getAutoCommit();
		}
		catch (SQLException e) {
			LOCAL_TRANSACTION_LOGGER.unableToDetermineInitialAutoCommit();
			return true;
		}
	}

	@Override
	@Nonnull
	public TransactionStatus getStatus() {
		return status;
	}

	protected boolean doConnectionsFromProviderHaveAutoCommitDisabled() {
		return false;
	}

	@Override
	public void markRollbackOnly() {
		if ( status == TransactionStatus.ACTIVE ) {
			status = TransactionStatus.MARKED_ROLLBACK;
		}
	}
}
