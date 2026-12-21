package org.hibernate.resource.transaction.backend.jta.internal.synchronization;

import jakarta.transaction.Status;

import static org.hibernate.engine.transaction.internal.jta.JtaStatusHelper.isCommitted;
import static org.hibernate.resource.transaction.backend.jta.internal.synchronization.JtaSynchronizationLogging.JTA_SYNCHRONIZATION_LOGGER;

/**
 * Manages callbacks from the {@link jakarta.transaction.Synchronization} registered by Hibernate.
 *
 * @author Steve Ebersole
 */
public class SynchronizationCallbackCoordinatorNonTrackingImpl implements SynchronizationCallbackCoordinator {

	private final SynchronizationCallbackTarget target;

	public SynchronizationCallbackCoordinatorNonTrackingImpl(SynchronizationCallbackTarget target) {
		this.target = target;
		reset();
	}

	public void reset() {
	}

	@Override
	public void synchronizationRegistered() {
		// Nothing to do here
	}

	// sync callbacks ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public void beforeCompletion() {
		JTA_SYNCHRONIZATION_LOGGER.synchronizationCoordinatorBeforeCompletion();
		target.validateBeforeCompletion();
		if ( target.isActive() ) {
			target.beforeCompletion();
		}
	}

	@Override
	public void afterCompletion(int status) {
		JTA_SYNCHRONIZATION_LOGGER.synchronizationCoordinatorAfterCompletion( status );
		doAfterCompletion( status, false );
	}

	protected void doAfterCompletion(boolean successful, boolean delayed) {
		doAfterCompletion( successful ? Status.STATUS_COMMITTED : Status.STATUS_UNKNOWN, delayed );
	}

	protected void doAfterCompletion(int status, boolean delayed) {
		JTA_SYNCHRONIZATION_LOGGER.processingSynchronizationAfterCompletion( isCommitted( status ), delayed );
		try {
			target.afterCompletion( status, delayed );
		}
		finally {
			reset();
		}
	}

	@Override
	public void processAnyDelayedAfterCompletion() {
	}
}
