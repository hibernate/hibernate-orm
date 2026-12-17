package org.hibernate.resource.transaction.backend.jta.internal.synchronization;

import jakarta.transaction.Status;

import org.hibernate.HibernateException;
import org.hibernate.exception.AfterTransactionCompletionException;

import static org.hibernate.engine.transaction.internal.jta.JtaStatusHelper.isRollback;
import static org.hibernate.resource.transaction.backend.jta.internal.JtaLogging.JTA_LOGGER;

/**
 * Extension of {@link SynchronizationCallbackCoordinatorNonTrackingImpl} that adds
 * checking of whether a rollback comes from a thread other than the application
 * thread (thread used to register the {@code Synchronization})
 *
 * @author Steve Ebersole
 * @author Brett Meyer
 */
public class SynchronizationCallbackCoordinatorTrackingImpl extends SynchronizationCallbackCoordinatorNonTrackingImpl {

	private volatile long registrationThreadId;
	private volatile boolean delayedCompletionHandling;
	// Published to the application thread by the volatile delayedCompletionHandling flag.
	private int delayedCompletionStatus;

	public SynchronizationCallbackCoordinatorTrackingImpl(SynchronizationCallbackTarget target) {
		// super ctor calls reset() followed by pulse()
		super( target );
	}

	@Override
	public void reset() {
		super.reset();
		// NOTE: reset is typically called:
		// 		1) on initialization, and
		// 		2) after "after completion" handling is finished.
		//
		// Here we use that to "clear out" all "delayed after-completion" state.  The registrationThreadId will
		// "lazily" be re-populated on the next synchronizationRegistered call to allow for the potential of the
		// next Session transaction occurring on a different thread (though that transaction would need to completely
		// operate on that thread).
		delayedCompletionHandling = false;
		delayedCompletionStatus = Status.STATUS_UNKNOWN;
	}

	@Override
	public void afterCompletion(int status) {
		JTA_LOGGER.synchronizationCoordinatorAfterCompletion( status );

		// The whole concept of "tracking" comes down to this code block.
		// Essentially, we need to see if we can process the callback immediately. So here we check whether the
		// current call is happening on the same thread as the thread under which we registered the Synchronization.
		// As far as we know, this can only ever happen in the rollback case where the transaction had been rolled
		// back on a separate "reaper" thread. Since we know the transaction status and that check is not as heavy
		// as accessing the current thread, we check that first
		if ( isRollback( status ) ) {
			// We are processing a rollback, see if it is the same thread
			final long currentThreadId = Thread.currentThread().getId();
			final boolean isRegistrationThread = currentThreadId == registrationThreadId;
			if ( ! isRegistrationThread ) {
				// So we do have the condition of a rollback initiated from a separate thread.
				// Set the flag here and check for it in SessionImpl. See HHH-7910.
				delayedCompletionStatus = status;
				delayedCompletionHandling = true;
				JTA_LOGGER.rollbackFromBackgroundThread( status );
				return;
			}
		}

		// otherwise, do the callback immediately
		doAfterCompletion( status, false );
	}

	@Override
	public void synchronizationRegistered() {
		registrationThreadId = Thread.currentThread().getId();
	}

	@Override
	public void processAnyDelayedAfterCompletion() {
		if ( delayedCompletionHandling ) {
			final int status = delayedCompletionStatus;
			delayedCompletionHandling = false;

			final var rollback = new HibernateException( "Transaction was rolled back in a different thread" );
			try {
				doAfterCompletion( status, true );
			}
			catch (AfterTransactionCompletionException e) {
				rollback.addSuppressed( e );
			}
			throw rollback;
		}
	}
}
