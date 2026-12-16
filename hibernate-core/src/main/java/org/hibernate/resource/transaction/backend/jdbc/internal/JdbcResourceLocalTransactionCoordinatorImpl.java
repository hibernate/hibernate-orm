package org.hibernate.resource.transaction.backend.jdbc.internal;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.RollbackException;
import jakarta.transaction.Status;

import org.hibernate.exception.AfterTransactionCompletionException;
import org.hibernate.resource.transaction.backend.jta.internal.StatusTranslator;
import org.hibernate.resource.transaction.spi.IsolationDelegate;
import org.hibernate.jpa.spi.JpaCompliance;
import org.hibernate.resource.transaction.backend.jdbc.spi.JdbcResourceTransaction;
import org.hibernate.resource.transaction.backend.jdbc.spi.JdbcResourceTransactionAccess;
import org.hibernate.resource.transaction.internal.SynchronizationRegistryStandardImpl;
import org.hibernate.resource.transaction.spi.SynchronizationRegistry;
import org.hibernate.resource.transaction.spi.TransactionCoordinator;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorBuilder;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorOwner;
import org.hibernate.resource.transaction.spi.TransactionObserver;
import org.hibernate.resource.transaction.spi.TransactionStatus;

import static java.util.Collections.emptyList;
import static org.hibernate.engine.jdbc.JdbcLogging.JDBC_LOGGER;
import static org.hibernate.resource.transaction.internal.TransactionCompletion.notifyAfterCompletion;

/**
 * An implementation of {@link TransactionCoordinator} based on managing a
 * transaction through the JDBC {@link Connection} via {@link JdbcResourceTransaction}.
 *
 * @author Steve Ebersole
 *
 * @see JdbcResourceTransaction
 */
public class JdbcResourceLocalTransactionCoordinatorImpl implements TransactionCoordinator {

	private final @Nonnull TransactionCoordinatorBuilder transactionCoordinatorBuilder;
	private final @Nonnull JdbcResourceTransactionAccess jdbcResourceTransactionAccess;
	private final @Nonnull TransactionCoordinatorOwner transactionCoordinatorOwner;
	private final @Nonnull SynchronizationRegistryStandardImpl synchronizationRegistry =
			new SynchronizationRegistryStandardImpl();

	private final @Nonnull JpaCompliance jpaCompliance;

	private @Nullable TransactionDriverControlImpl physicalTransactionDelegate;

	private int timeOut = -1;

	@Nullable
	private transient List<TransactionObserver> observers = null;

	/**
	 * Construct a ResourceLocalTransactionCoordinatorImpl instance.  package-protected to ensure access goes through
	 * builder.
	 *
	 * @param owner The transactionCoordinatorOwner
	 */
	JdbcResourceLocalTransactionCoordinatorImpl(
			@Nonnull TransactionCoordinatorBuilder transactionCoordinatorBuilder,
			@Nonnull TransactionCoordinatorOwner owner,
			@Nonnull JdbcResourceTransactionAccess jdbcResourceTransactionAccess) {
		this.transactionCoordinatorBuilder = transactionCoordinatorBuilder;
		this.jdbcResourceTransactionAccess = jdbcResourceTransactionAccess;
		this.transactionCoordinatorOwner = owner;
		this.jpaCompliance = owner.getJdbcSessionOwner().getJdbcSessionContext().getJpaCompliance();
	}

	/**
	 * Needed because while iterating the observers list and executing the before/update callbacks,
	 * some observers might get removed from the list.
	 *
	 * @return TransactionObserver
	 */
	@Nonnull
	private Iterable<TransactionObserver> observers() {
		return observers == null || observers.isEmpty()
				? emptyList()
				: new ArrayList<>( observers );
	}

	@Override
	@Nonnull
	public TransactionDriver getTransactionDriverControl() {
		// Again, this PhysicalTransactionDelegate will act as the bridge from the
		// local transaction back into the coordinator. We lazily build it as we
		// invalidate each delegate after each transaction (a delegate is valid for
		// just one transaction)
		if ( physicalTransactionDelegate == null ) {
			physicalTransactionDelegate =
					new TransactionDriverControlImpl( jdbcResourceTransactionAccess.getResourceLocalTransaction() );
		}
		return physicalTransactionDelegate;
	}

	@Override
	public void explicitJoin() {
		// nothing to do here, but log a warning
		JDBC_LOGGER.callingJoinTransactionOnNonJtaEntityManager();
	}

	@Override
	public boolean isJoined() {
		return physicalTransactionDelegate != null
			&& getTransactionDriverControl().isActive();
	}

	@Override
	public void pulse() {
		// nothing to do here
	}

	@Override
	@Nonnull
	public SynchronizationRegistry getLocalSynchronizations() {
		return synchronizationRegistry;
	}

	@Override
	@Nonnull
	public JpaCompliance getJpaCompliance() {
		return jpaCompliance;
	}

	@Override
	public boolean isActive() {
		return transactionCoordinatorOwner.isActive();
	}

	@Override
	@Nonnull
	public IsolationDelegate createIsolationDelegate() {
		return new JdbcIsolationDelegate( transactionCoordinatorOwner );
	}

	@Override
	@Nonnull
	public TransactionCoordinatorBuilder getTransactionCoordinatorBuilder() {
		return transactionCoordinatorBuilder;
	}

	@Override
	public void setTimeOut(int seconds) {
		this.timeOut = seconds;
	}

	@Override
	public int getTimeOut() {
		return timeOut;
	}

	// PhysicalTransactionDelegate ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	private void afterBeginCallback() {
		if ( timeOut > 0 ) {
			transactionCoordinatorOwner.setTransactionTimeOut( timeOut );
		}

		// report entering into a "transactional context"
		transactionCoordinatorOwner.startTransactionBoundary();

		JDBC_LOGGER.notifyingResourceLocalObserversAfterBegin();

		// trigger the Transaction-API-only after-begin callback
		transactionCoordinatorOwner.afterTransactionBegin();

		// notify all registered observers
		for ( var observer : observers() ) {
			observer.afterBegin();
		}
	}

	private void beforeCompletionCallback() {
		JDBC_LOGGER.notifyingResourceLocalObserversBeforeCompletion();
		try {
			transactionCoordinatorOwner.validateBeforeCompletion();
			for ( var observer : observers() ) {
				observer.validateBeforeCompletion();
			}
			transactionCoordinatorOwner.beforeTransactionCompletion();
			synchronizationRegistry.notifySynchronizationsBeforeTransactionCompletion();
			for ( var transactionObserver : observers() ) {
				transactionObserver.beforeCompletion();
			}
			transactionCoordinatorOwner.beforeTransactionCommit();
		}
		catch (RuntimeException e) {
			if ( physicalTransactionDelegate != null ) {
				// should never happen that the physicalTransactionDelegate is null, but to be safe
				physicalTransactionDelegate.markRollbackOnly();
			}
			throw e;
		}
	}

	private void afterCompletionCallback(int status) {
		JDBC_LOGGER.notifyingResourceLocalObserversAfterCompletion();
		synchronizationRegistry.notifySynchronizationsAfterTransactionCompletion( status );
		notifyAfterCompletion( transactionCoordinatorOwner, this::observers, status == Status.STATUS_COMMITTED, false );
	}

	@Override
	public void addObserver(@Nonnull TransactionObserver observer) {
		if ( observers == null ) {
			observers = new ArrayList<>( 6 );
		}
		observers.add( observer );
	}

	@Override
	public void removeObserver(@Nonnull TransactionObserver observer) {
		if ( observers != null ) {
			observers.remove( observer );
		}
	}

	/**
	 * The delegate bridging between the local (application facing) transaction and the "physical" notion of a
	 * transaction via the JDBC Connection.
	 */
	public class TransactionDriverControlImpl implements TransactionDriver {
		private final JdbcResourceTransaction jdbcResourceTransaction;
//		private boolean invalid;

		public TransactionDriverControlImpl(@Nonnull JdbcResourceTransaction jdbcResourceTransaction) {
			this.jdbcResourceTransaction = jdbcResourceTransaction;
		}

//		protected void invalidate() {
//			invalid = true;
//		}

		@Override
		public void begin() {
//			errorIfInvalid();
			jdbcResourceTransaction.begin();
			JdbcResourceLocalTransactionCoordinatorImpl.this.afterBeginCallback();
		}

//		protected void errorIfInvalid() {
//			if ( invalid ) {
//				throw new IllegalStateException( "Physical transaction delegate is no longer valid" );
//			}
//		}

		@Override
		public void commit() {
			if ( isRollbackOnly() ) {
				commitRollbackOnly();
			}
			else {
				commitNoRollbackOnly();
			}
		}

		private boolean isRollbackOnly() {
			return jdbcResourceTransaction.getStatus() == TransactionStatus.MARKED_ROLLBACK;
		}

		private void commitNoRollbackOnly() {
			try {
				beforeCompletionCallback();
			}
			catch (RuntimeException e) {
				// error processing before completion callbacks
				// attempt to roll back the transaction
				try {
					jdbcResourceTransaction.rollback();
				}
				catch (RuntimeException e2) {
					e.addSuppressed( e2 );
				}
				try {
					afterCompletionCallback( StatusTranslator.STATUS_FAILED_ROLLBACK );
				}
				catch (RuntimeException e2) {
					e.addSuppressed( e2 );
				}
				throw e;
			}

			try {
				jdbcResourceTransaction.commit();
			}
			catch (RuntimeException e) {
				// commit failed
				try {
					afterCompletionCallback( StatusTranslator.STATUS_FAILED_COMMIT );
				}
				catch (RuntimeException e2) {
					e.addSuppressed( e2 );
				}
				throw e;
			}
			// commit successful
			afterCompletionCallback( Status.STATUS_COMMITTED );
		}

		private void commitRollbackOnly() {
			JDBC_LOGGER.onCommitMarkedRollbackOnlyRollingBack();
			if ( jpaCompliance.isJpaTransactionComplianceEnabled() ) {
				final var failure = new RollbackException( "Transaction was marked for rollback only" );
				try {
					rollback();
				}
				catch (AfterTransactionCompletionException e) {
					failure.addSuppressed( e );
				}
				throw failure;
			}
			rollback();
		}

		@Override
		public void rollback() {
			if ( isActive() ) {
				try {
					jdbcResourceTransaction.rollback();
				}
				catch (RuntimeException e) {
					try {
						// Rollback may have succeeded before connection cleanup failed.
						// Resetting auto-commit changes ROLLED_BACK to NOT_ACTIVE.
						if ( getStatus().isOneOf( TransactionStatus.ROLLED_BACK, TransactionStatus.NOT_ACTIVE ) ) {
							afterCompletionCallback( Status.STATUS_ROLLEDBACK );
						}
					}
					catch (RuntimeException e2) {
						e.addSuppressed( e2 );
					}
					throw e;
				}
				afterCompletionCallback( Status.STATUS_ROLLEDBACK );
			}
		}

		@Override
		@Nonnull
		public TransactionStatus getStatus() {
			return jdbcResourceTransaction.getStatus();
		}

		@Override
		public void markRollbackOnly() {
			if ( getStatus() != TransactionStatus.ROLLED_BACK ) {
				if ( JDBC_LOGGER.isTraceEnabled() ) {
					JDBC_LOGGER.jdbcTransactionMarkedForRollbackOnly(
							new Exception( "exception just for purpose of providing stack trace" ) );
				}
				jdbcResourceTransaction.markRollbackOnly();
			}
		}
	}
}
