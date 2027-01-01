package org.hibernate.event.internal;

import org.hibernate.HibernateException;
import org.hibernate.cascade.internal.Cascade;
import org.hibernate.cascade.spi.CascadePoint;
import org.hibernate.cascade.spi.CascadingActions;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.event.spi.EventSource;
import org.hibernate.event.spi.EvictEvent;
import org.hibernate.event.spi.EvictEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.proxy.LazyInitializer;

import static org.hibernate.event.internal.EventListenerLogging.EVENT_LISTENER_LOGGER;
import static org.hibernate.pretty.MessageHelper.infoString;
import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * Defines the default evict event listener used by hibernate for evicting entities
 * in response to generated flush events.  In particular, this implementation will
 * remove any hard references to the entity that are held by the infrastructure
 * (references held by application or other persistent instances are okay)
 *
 * @author Steve Ebersole
 */
public class DefaultEvictEventListener implements EvictEventListener {

	/**
	 * Handle the given evict event.
	 *
	 * @param event The evict event to be handled.
	 *
	 */
	@Override
	public void onEvict(@Nonnull EvictEvent event) {
		final var source = event.getSession();
		final var persistenceContext = source.getPersistenceContextInternal();
		final Object object = event.getObject();
		//noinspection ConstantValue
		if ( object == null ) {
			throw new NullPointerException( "null passed to Session.evict()" );
		}
		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			if ( lazyInitializer.getSession() != source ) {
				// Another instance with the same entity key may be managed by this session.
				return;
			}
			final Object id = lazyInitializer.getInternalIdentifier();
			if ( id == null ) {
				throw new IllegalArgumentException( "Could not determine identifier of proxy passed to evict()" );
			}
			final var persister =
					source.getFactory().getMappingMetamodel()
							.getEntityDescriptor( lazyInitializer.getEntityName() );
			final var key = source.getLoadQueryInfluencers().withCapturedTemporalIdentifier(
					lazyInitializer.getTemporalIdentifier(), () -> source.generateEntityKey( id, persister ) );
			if ( isReplaced( object, lazyInitializer, persistenceContext.getEntityHolder( key ) ) ) {
				lazyInitializer.unsetSession();
				return;
			}
			final var holder = persistenceContext.detachEntity( key );
			// if the entity has been evicted then its holder is null
			if ( holder != null && !lazyInitializer.isUninitialized() ) {
				final Object entity = holder.getEntity();
				if ( entity != null ) {
					final var entry = persistenceContext.removeEntry( entity );
					doEvict( entity, key, entry.getPersister(), event.getSession() );
				}
			}
			lazyInitializer.unsetSession();
		}
		else {
			final var entry = persistenceContext.getEntry( object );
			if ( entry != null ) {
				doEvict( object, entry.getEntityKey(), entry.getPersister(), source );
			}
			else {
				checkEntity( object, source );
			}
		}
	}

	private static boolean isReplaced(
			@Nonnull Object proxy,
			@Nonnull LazyInitializer lazyInitializer,
			@Nullable EntityHolder holder) {
		return holder != null
			&& holder.getProxy() != proxy
			&& !lazyInitializer.isUninitialized()
			&& holder.getEntity() != lazyInitializer.getImplementation();
	}

	/**
	 * Make sure the passed object is even an entity, and if not throw an exception.
	 * This is different to the legacy Hibernate behavior, but is what JPA 2.1
	 * requires with EntityManager.detach().
	 */
	private static void checkEntity(@Nonnull Object object, @Nonnull EventSource source) {
		final String entityName = source.getSession().guessEntityName( object );
		if ( entityName != null ) {
			try {
				final var persister =
						source.getFactory().getMappingMetamodel()
								.getEntityDescriptor( entityName );
				if ( persister != null ) {
					return; //ALL GOOD
				}
			}
			catch (Exception ignore) {
			}
		}
		throw new IllegalArgumentException( "Non-entity object instance passed to evict: " + object);
	}

	protected void doEvict(
			@Nonnull final Object object,
			@Nonnull final EntityKey key,
			@Nonnull final EntityPersister persister,
			@Nonnull final EventSource session)
			throws HibernateException {
		if ( EVENT_LISTENER_LOGGER.isTraceEnabled() ) {
			EVENT_LISTENER_LOGGER.evicting( infoString( persister ) );
		}

		final var persistenceContext = session.getPersistenceContextInternal();
		if ( persister.hasNaturalIdentifier() ) {
			persistenceContext.getNaturalIdResolutions().handleEviction( key.getIdentifier(), object, persister );
		}

		// remove all collections for the entity from the session-level cache
		if ( persister.hasCollections() ) {
			new EvictVisitor( session, object ).process( object, persister );
		}

		// remove any snapshot, not really for memory management purposes, but
		// rather because it might now be stale, and there is no longer any
		// EntityEntry to take precedence
		// This is now handled by removeEntity()
		//session.getPersistenceContext().removeDatabaseSnapshot(key);

		persistenceContext.removeEntityHolder( key );
		persistenceContext.removeEntry( object );

		Cascade.cascade( CascadingActions.EVICT, CascadePoint.AFTER_EVICT, session, persister, object );
	}
}
