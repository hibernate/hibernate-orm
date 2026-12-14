package org.hibernate.event.internal;

import org.hibernate.FlushMode;
import org.hibernate.event.spi.AutoFlushEvent;
import org.hibernate.event.spi.AutoFlushEventListener;
import org.hibernate.event.spi.EventSource;

import static org.hibernate.event.internal.EventListenerLogging.EVENT_LISTENER_LOGGER;
import jakarta.annotation.Nonnull;


/**
 * Defines the default flush event listeners used by hibernate for
 * flushing session state in response to generated auto-flush events.
 *
 * @author Steve Ebersole
 */
public class DefaultAutoFlushEventListener extends AbstractFlushingEventListener implements AutoFlushEventListener {

	/**
	 * Handle the given auto-flush event.
	 *
	 * @param event The auto-flush event to be handled.
	 */
	@Override
	public void onAutoFlush(@Nonnull AutoFlushEvent event) {
		final var source = event.getSession();
		final var eventListenerManager = source.getEventListenerManager();
		final var eventMonitor = source.getEventMonitor();
		final var partialFlushEvent = eventMonitor.beginPartialFlushEvent();
		// set if the session is flushing, and this auto-flush is for a query run by that flush
		final var previousTracker = source.getPersistenceContextInternal().getCollectionFlushActionTracker();
		try {
			eventListenerManager.partialFlushStart();
			if ( flushMightBeNeeded( event, source ) ) {
				final var actionQueue = source.getActionQueue();
				final var actionQueueCheckpoint = actionQueue.checkpoint();
				final var session = event.getSession();
				final var persistenceContext = session.getPersistenceContextInternal();
				final var flushProcessingContext = beginFlushProcessing( session, persistenceContext, true );
				if ( !event.isSkipPreFlush() ) {
					preFlush( session, persistenceContext, flushProcessingContext );
				}
				flushEverythingToExecutions( event, persistenceContext, session, flushProcessingContext );
				if ( flushIsReallyNeeded( event, source ) ) {
					EVENT_LISTENER_LOGGER.needToExecuteFlush();
					event.setFlushRequired( true );

					// note: performExecutions() clears all collectionXxxxtion
					// collections (the collection actions) in the session
					final var flushEvent = eventMonitor.beginFlushEvent();
					try {
						performExecutions( source );
						postFlush( source, flushProcessingContext );
						postPostFlush( source );
					}
					finally {
						eventMonitor.completeFlushEvent( flushEvent, event, true );
					}
					final var statistics = source.getFactory().getStatistics();
					if ( statistics.isStatisticsEnabled() ) {
						statistics.flush();
					}
				}
				else {
					EVENT_LISTENER_LOGGER.noNeedToExecuteFlush();
					event.setFlushRequired( false );
					actionQueue.restore( actionQueueCheckpoint );
				}
			}
		}
		finally {
			restoreFlushProcessing( source.getPersistenceContextInternal(), previousTracker );
			eventMonitor.completePartialFlushEvent( partialFlushEvent, event );
			eventListenerManager.partialFlushEnd(
					event.getNumberOfEntitiesProcessed(),
					event.getNumberOfCollectionsProcessed()
			);
		}
	}

	private static boolean flushIsReallyNeeded(@Nonnull AutoFlushEvent event, @Nonnull EventSource source) {
		return source.getHibernateFlushMode() == FlushMode.ALWAYS
			|| source.getActionQueue().areTablesToBeUpdated( event.getQuerySpaces() );
	}

	private static boolean flushMightBeNeeded(@Nonnull AutoFlushEvent event, @Nonnull EventSource source) {
		return flushMightBeNeededForMode( event, source )
			&& nonEmpty( source );
	}

	private static boolean flushMightBeNeededForMode(@Nonnull AutoFlushEvent event, @Nonnull EventSource source) {
		return switch ( source.getHibernateFlushMode() ) {
			case ALWAYS -> true;
			case AUTO -> {
				final var querySpaces = event.getQuerySpaces();
				yield querySpaces == null || !querySpaces.isEmpty();
			}
			case MANUAL, COMMIT -> false;
		};
	}

	private static boolean nonEmpty(@Nonnull EventSource source) {
		final var persistenceContext = source.getPersistenceContextInternal();
		return persistenceContext.getNumberOfManagedEntities() > 0
			|| persistenceContext.getCollectionEntriesSize() > 0;
	}
}
