package org.hibernate.event.internal;

import org.hibernate.event.spi.EventSource;
import org.hibernate.event.spi.PreFlushEvent;
import org.hibernate.event.spi.PreFlushEventListener;
import jakarta.annotation.Nonnull;

public class DefaultPreFlushEventListener extends AbstractFlushingEventListener implements PreFlushEventListener {

	@Override
	public void onAutoPreFlush(@Nonnull PreFlushEvent event) {
		final var source = event.getEventSource();
		final var eventListenerManager = source.getEventListenerManager();
		eventListenerManager.prePartialFlushStart();
		final var eventMonitor = source.getEventMonitor();
		final var diagnosticEvent = eventMonitor.beginPrePartialFlush();
		final var persistenceContext = source.getPersistenceContextInternal();
		// set if the session is flushing, and this pre-flush is for a query run by that flush
		final var previousTracker = persistenceContext.getCollectionFlushActionTracker();
			try {
				if ( preFlushMightBeNeeded( source )
						&& event.getParameterBindings().hasAnyTransientEntityBindings( source ) ) {
					preFlush( source, persistenceContext, beginFlushProcessing( source, persistenceContext ) );
				}
			}
			finally {
				restoreFlushProcessing( persistenceContext, previousTracker );
				eventMonitor.completePrePartialFlush( diagnosticEvent, source );
				eventListenerManager.prePartialFlushEnd();
		}
	}


	private static boolean preFlushMightBeNeeded(@Nonnull EventSource source) {
		return flushMightBeNeededForMode( source )
			&& nonEmpty( source );
	}

	private static boolean flushMightBeNeededForMode(@Nonnull EventSource source) {
		return switch ( source.getHibernateFlushMode() ) {
			case ALWAYS, AUTO -> true;
			case MANUAL, COMMIT -> false;
		};
	}

	private static boolean nonEmpty(@Nonnull EventSource source) {
		final var persistenceContext = source.getPersistenceContextInternal();
		return persistenceContext.getNumberOfManagedEntities() > 0
			|| persistenceContext.getCollectionEntriesSize() > 0;
	}
}
