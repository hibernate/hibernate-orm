package org.hibernate.event.internal;

import org.hibernate.CacheMode;
import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.NonUniqueObjectException;
import org.hibernate.PersistentObjectException;
import org.hibernate.TypeMismatchException;
import org.hibernate.action.internal.DelayedPostInsertIdentifier;
import org.hibernate.bytecode.enhance.spi.interceptor.EnhancementAsProxyLazinessInterceptor;
import org.hibernate.engine.internal.CacheHelper.CacheLock;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.PersistentAttributeInterceptable;
import org.hibernate.event.spi.EventSource;
import org.hibernate.event.spi.LoadEvent;
import org.hibernate.event.spi.LoadEventListener;
import org.hibernate.metamodel.mapping.CompositeIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.NonAggregatedIdentifierMapping;
import org.hibernate.persister.entity.EntityPersister;

import static org.hibernate.engine.internal.CacheHelper.writingToCache;
import static org.hibernate.engine.internal.ManagedTypeHelper.asPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.ManagedTypeHelper.isPersistentAttributeInterceptable;
import static org.hibernate.event.internal.EventListenerLogging.EVENT_LISTENER_LOGGER;
import static org.hibernate.loader.internal.CacheLoadHelper.loadFromSecondLevelCache;
import static org.hibernate.metamodel.mapping.internal.CurrentState.loadByKey;
import static org.hibernate.loader.internal.CacheLoadHelper.loadFromSessionCache;
import static org.hibernate.pretty.MessageHelper.infoString;
import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;
import static org.hibernate.proxy.ProxyLogging.PROXY_LOGGER;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * Defines the default load event listeners used by hibernate for loading entities
 * in response to generated load events.
 *
 * @author Steve Ebersole
 */
public class DefaultLoadEventListener implements LoadEventListener {

	/**
	 * Handle the given load event.
	 *
	 * @param event The load event to be handled.
	 */
	@Override
	public void onLoad(@Nonnull LoadEvent event, @Nonnull LoadType loadType) {
		final var persister = getPersister( event );
		if ( persister == null ) {
			throw new HibernateException( "Unable to locate persister: " + event.getEntityClassName() );
		}
		checkId( event, loadType, persister );
		// a load by id reads current state in an all-changesets session,
		// and so does the lookup in the persistence context and the cache
		loadByKey( persister, event.getSession(), () -> {
			doOnLoad( persister, event, loadType );
			return null;
		} );
	}

	private void checkId(@Nonnull LoadEvent event, @Nonnull LoadType loadType, @Nonnull EntityPersister persister) {
		final Object id = event.getEntityId();
		if ( !persister.getIdentifierMapping().getJavaType().isInstance( id )
				&& !( id instanceof DelayedPostInsertIdentifier ) ) {
			final Class<?> idClass = persister.getIdentifierType().getReturnedClass();
			if ( handleIdType( persister, event, loadType, idClass ) ) {
				throw new TypeMismatchException(
						"Supplied id had wrong type: entity '" + persister.getEntityName()
								+ "' has id type '" + idClass
								+ "' but supplied id was of type '" + event.getEntityId().getClass() + "'"
				);
			}
		}
	}

	@Nullable
	protected EntityPersister getPersister(@Nonnull final LoadEvent event) {
		final Object instanceToLoad = event.getInstanceToLoad();
		if ( instanceToLoad != null ) {
			//the load() which takes an entity does not pass an entityName
			event.setEntityClassName( instanceToLoad.getClass().getName() );
			return event.getSession().getEntityPersister( null, instanceToLoad );
		}
		else {
			return event.getFactory().getMappingMetamodel().getEntityDescriptor( event.getEntityClassName() );
		}
	}

	private void doOnLoad(@Nonnull EntityPersister persister, @Nonnull LoadEvent event, @Nonnull LoadType loadType) {
		final var keyToLoad = event.getSession().generateEntityKey( event.getEntityId(), persister );
		if ( loadType.isNakedEntityReturned() ) {
			//do not return a proxy!
			//(this option indicates we are initializing a proxy)
			event.setResult( load( event, persister, keyToLoad, loadType ) );
		}
		else {
			//return a proxy if appropriate
			final Object result =
					event.getLockMode() == LockMode.NONE
							? proxyOrLoad( event, persister, keyToLoad, loadType )
							: lockAndLoad( event, persister, keyToLoad, loadType );
			event.setResult( result );
		}
	}

	//TODO: this method is completely unreadable, clean it up:
	private boolean handleIdType(
			@Nonnull EntityPersister persister,
			@Nonnull LoadEvent event,
			@Nonnull LoadType loadType,
			@Nonnull Class<?> idClass) {
		// we may have the jpa requirement of allowing find-by-id where id is the "simple pk value" of a
		// dependent objects parent. This is part of its generally goofy derived identity "feature"
		final var idMapping = persister.getIdentifierMapping();
		if ( idMapping instanceof CompositeIdentifierMapping compositeIdMapping ) {
			final var partMappingType = compositeIdMapping.getPartMappingType();
			if ( partMappingType.getNumberOfAttributeMappings() == 1 ) {
				final var singleIdAttribute = partMappingType.getAttributeMapping( 0 );
				if ( singleIdAttribute.getMappedType() instanceof EntityMappingType parentIdTargetMapping ) {
					final var parentIdTargetIdMapping = parentIdTargetMapping.getIdentifierMapping();
					final var parentIdType =
							parentIdTargetIdMapping instanceof CompositeIdentifierMapping compositeMapping
									? compositeMapping.getMappedIdEmbeddableTypeDescriptor()
									: parentIdTargetIdMapping.getMappedType();
					if ( parentIdType.getMappedJavaType().isInstance( event.getEntityId() ) ) {
						// yep that's what we have...
						loadByDerivedIdentitySimplePkValue(
								event,
								loadType,
								persister,
								compositeIdMapping,
								(EntityPersister) parentIdTargetMapping
						);
						return false;
					}
					else {
						return !idClass.isInstance( event.getEntityId() );
					}
				}
				else {
					return !idClass.isInstance( event.getEntityId() );
				}
			}
			else if ( idMapping instanceof NonAggregatedIdentifierMapping ) {
				return !idClass.isInstance( event.getEntityId() );
			}
			else {
				return true;
			}
		}
		else {
			return true;
		}
	}

	private void loadByDerivedIdentitySimplePkValue(
			@Nonnull LoadEvent event,
			@Nonnull LoadType options,
			@Nonnull EntityPersister dependentPersister,
			@Nonnull CompositeIdentifierMapping dependentIdType,
			@Nonnull EntityPersister parentPersister) {
		final var session = event.getSession();
		final var parentEntityKey = session.generateEntityKey( event.getEntityId(), parentPersister );
		final Object parent = doLoad( event, parentPersister, parentEntityKey, options );
		final Object dependent = dependentIdType.instantiate();
		dependentIdType.getPartMappingType().setValues( dependent, new Object[] { parent } );
		final var dependentEntityKey = session.generateEntityKey( dependent, dependentPersister );
		event.setEntityId( dependent );
		event.setResult( doLoad( event, dependentPersister, dependentEntityKey, options ) );
	}

	/**
	 * Performs the load of an entity.
	 *
	 * @param event The initiating load request event
	 * @param persister The persister corresponding to the entity to be loaded
	 * @param keyToLoad The key of the entity to be loaded
	 * @param options The defined load options
	 *
	 * @return The loaded entity.
	 */
	@Nullable
	private Object load(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options) {
		final Object instanceToLoad = event.getInstanceToLoad();
		if ( instanceToLoad != null ) {
			final var session = event.getSession();
			if ( session.getPersistenceContextInternal().getEntry( instanceToLoad ) != null ) {
				throw new PersistentObjectException(
						"attempted to load into an instance that was already associated with the session: "
								+ infoString( persister, event.getEntityId(), event.getFactory() )
				);
			}
			persister.setIdentifier( instanceToLoad, event.getEntityId(), session );
		}

		final Object entity = doLoad( event, persister, keyToLoad, options );
		final boolean isOptionalInstance = instanceToLoad != null;
		if ( entity == null
				&& ( !options.isAllowNulls() || isOptionalInstance ) ) {
			event.getFactory().getEntityNotFoundDelegate()
					.handleEntityNotFound( event.getEntityClassName(), event.getEntityId() );
		}
		else if ( isOptionalInstance && entity != instanceToLoad ) {
			throw new NonUniqueObjectException( event.getEntityId(), event.getEntityClassName() );
		}
		return entity;
	}

	/**
	 * Based on configured options, will either return a pre-existing proxy,
	 * generate a new proxy, or perform an actual load.
	 *
	 * @param event The initiating load request event
	 * @param persister The persister corresponding to the entity to be loaded
	 * @param keyToLoad The key of the entity to be loaded
	 * @param options The defined load options
	 *
	 * @return The result of the proxy/load operation.
	 */
	@Nullable
	private Object proxyOrLoad(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options) {
		if ( EVENT_LISTENER_LOGGER.isTraceEnabled() ) {
			EVENT_LISTENER_LOGGER.loadingEntity(
					infoString( persister, event.getEntityId(), persister.getFactory() ) );
		}
		if ( hasBytecodeProxy( persister, options ) ) {
			return loadWithBytecodeProxy( event, persister, keyToLoad, options );
		}
		else if ( persister.hasProxy() ) {
			return loadWithRegularProxy( event, persister, keyToLoad, options );
		}
		else {
			// no proxies, just return a newly loaded object
			return load( event, persister, keyToLoad, options );
		}
	}

	@Nullable
	private Object loadWithBytecodeProxy(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options) {
		// This is the case where we can use the entity itself as a proxy:
		// if there is already a managed entity instance associated with the PC, return it
		final var session = event.getSession();
		final var persistenceContext = session.getPersistenceContextInternal();
		final var holder = persistenceContext.getEntityHolder( keyToLoad );
		final Object managed = holder == null ? null : holder.getEntity();
		if ( managed != null ) {
			return options.isCheckDeleted()
				&& wasDeleted( persistenceContext, managed )
					? null
					: managed;
		}
		else if ( persister.getRepresentationStrategy().getProxyFactory() != null ) {
			// we have a HibernateProxy factory, this case is more complicated
			return loadWithProxyFactory( event, persister, keyToLoad, holder );
		}
		else if ( persister.hasSubclasses() ) {
			// the entity class has subclasses and there is no HibernateProxy factory
			return load( event, persister, keyToLoad, options );
		}
		else {
			// no HibernateProxy factory, and no subclasses
			return createBatchLoadableEnhancedProxy( persister, keyToLoad, session );
		}
	}

	@Nullable
	private Object loadWithRegularProxy(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options) {
		// This is the case where the proxy is a separate object:
		// look for a proxy
		final var persistenceContext = event.getSession().getPersistenceContextInternal();
		final var holder = persistenceContext.getEntityHolder( keyToLoad );
		final Object proxy = holder == null ? null : holder.getProxy();
		if ( proxy != null ) {
			// narrow the existing proxy to the type we're looking for
			return narrowedProxy( event, persister, keyToLoad, options, proxy );
		}
		else if ( options.isAllowProxyCreation() ) {
			// return a new proxy
			return createProxyIfNecessary( event, persister, keyToLoad, options, holder );
		}
		else {
			// return a newly loaded object
			return load( event, persister, keyToLoad, options );
		}
	}

	private static boolean hasBytecodeProxy(@Nonnull EntityPersister persister, @Nonnull LoadType options) {
		return options.isAllowProxyCreation()
			&& persister.getEntityPersister().getBytecodeEnhancementMetadata().isEnhancedForLazyLoading();
	}

	@Nullable
	private static Object loadWithProxyFactory(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nullable EntityHolder holder) {
		final var session = event.getSession();
		final var persistenceContext = session.getPersistenceContextInternal();
//		if ( persistenceContext.containsDeletedUnloadedEntityKey( keyToLoad ) ) {
//			// an unloaded proxy with this key was deleted
//			return null;
//		}
//		else {
			// if the entity defines a HibernateProxy factory, see if there is an
			// existing proxy associated with the PC - and if so, use it
			final Object proxy = holder == null ? null : holder.getProxy();
			if ( proxy != null ) {
				PROXY_LOGGER.entityProxyFoundInSessionCache();
				if ( PROXY_LOGGER.isDebugEnabled() && extractLazyInitializer( proxy ).isUnwrap() ) {
					PROXY_LOGGER.ignoringNoProxyToHonorLaziness();
				}
				return persistenceContext.narrowProxy( proxy, persister, keyToLoad, null );
			}
			else if ( persister.hasSubclasses() ) {
				// specialized handling for entities with subclasses with a HibernateProxy factory
				return proxyOrCached( event, persister, keyToLoad );
			}
			else {
				// no existing proxy, and no subclasses
				return createBatchLoadableEnhancedProxy( persister, keyToLoad, session );
			}
//		}
	}

	private static @Nonnull PersistentAttributeInterceptable createBatchLoadableEnhancedProxy(
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull EventSource session) {
		if ( keyToLoad.isBatchLoadable( session.getLoadQueryInfluencers() ) ) {
			// Add a batch-fetch entry into the queue for this entity
			session.getPersistenceContextInternal().getBatchFetchQueue()
					.addBatchLoadableEntityKey( keyToLoad );
		}
		// This is the crux of HHH-11147
		// create the (uninitialized) entity instance - has only id set
		return persister.getBytecodeEnhancementMetadata()
				.createEnhancedProxy( keyToLoad, true, session );
	}

	@Nonnull
	private static Object proxyOrCached(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad) {
		final Object cachedEntity = loadFromSecondLevelCache(
				event.getSession(),
				null,
				LockMode.NONE,
				persister,
				keyToLoad
		);
		if ( cachedEntity != null ) {
			return cachedEntity;
		}
		// entities with subclasses that define a ProxyFactory can create a HibernateProxy
		return createProxy( event, persister, keyToLoad );
	}

	/**
	 * Given a proxy, initialize it and/or narrow it provided either
	 * is necessary.
	 *
	 * @param event The initiating load request event
	 * @param persister The persister corresponding to the entity to be loaded
	 * @param keyToLoad The key of the entity to be loaded
	 * @param options The defined load options
	 * @param proxy The proxy to narrow
	 *
	 * @return The created/existing proxy
	 */
	@Nullable
	private Object narrowedProxy(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options,
			@Nullable Object proxy) {
		if ( PROXY_LOGGER.isTraceEnabled() ) {
				PROXY_LOGGER.entityProxyFoundInSessionCache();
		}
		final var li = extractLazyInitializer( proxy );
		if ( li.isUnwrap() ) {
			return li.getImplementation();
		}
		else {
			final var persistenceContext = event.getSession().getPersistenceContextInternal();
			if ( options.isAllowProxyCreation() ) {
				return persistenceContext.narrowProxy( proxy, persister, keyToLoad, null );
			}
			else {
				final Object impl = proxyImplementation( event, persister, keyToLoad, options );
				return impl == null ? null : persistenceContext.narrowProxy( proxy, persister, keyToLoad, impl );
			}
		}
	}

	@Nullable
	private Object proxyImplementation(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options) {
		final Object entity = load( event, persister, keyToLoad, options );
		if ( entity != null ) {
			return entity;
		}
		else {
			if ( options != INTERNAL_LOAD_NULLABLE ) {
				// throw an appropriate exception
				event.getFactory().getEntityNotFoundDelegate()
						.handleEntityNotFound( persister.getEntityName(), keyToLoad.getIdentifier() );
			}
			// Otherwise, if it's INTERNAL_LOAD_NULLABLE, the proxy is
			// for a non-existing association mapped as @NotFound.
			// Don't throw an exception; just return null.
			return null;
		}
	}

	/**
	 * If there is already a corresponding proxy associated with the
	 * persistence context, return it; otherwise create a proxy, associate it
	 * with the persistence context, and return the just-created proxy.
	 *
	 * @param event The initiating load request event
	 * @param persister The persister corresponding to the entity to be loaded
	 * @param keyToLoad The key of the entity to be loaded
	 * @param options The defined load options
	 * @param holder an {@link EntityHolder} for the key
	 *
	 * @return The created/existing proxy
	 */
	@Nullable
	private static Object createProxyIfNecessary(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options,
			@Nullable EntityHolder holder) {
		final Object existing = holder == null ? null : holder.getEntity();
		if ( existing != null ) {
			// return existing object or initialized proxy (unless deleted)
			EVENT_LISTENER_LOGGER.entityResolvedInPersistenceContext();
			return options.isCheckDeleted()
				&& wasDeleted( event.getSession().getPersistenceContextInternal(), existing )
					? null : existing;
		}
		else {
			PROXY_LOGGER.creatingEntityProxy();
			return createProxy( event, persister, keyToLoad );
		}
	}

	private static boolean wasDeleted(@Nonnull PersistenceContext persistenceContext, @Nonnull Object existing) {
		return persistenceContext.getEntry( existing ).getStatus().isDeletedOrGone();
	}

	@Nonnull
	private static Object createProxy(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad) {
		// return new uninitialized proxy
		final var session = event.getSession();
		final Object proxy = persister.createProxy( event.getEntityId(), session );
		final var persistenceContext = session.getPersistenceContextInternal();
		persistenceContext.getBatchFetchQueue().addBatchLoadableEntityKey( keyToLoad );
		persistenceContext.addProxy( keyToLoad, proxy );
		return proxy;
	}

	/**
	 * If the class to be loaded has been configured with a cache, then lock
	 * given id in that cache and then perform the load.
	 *
	 * @param event The initiating load request event
	 * @param persister The persister corresponding to the entity to be loaded
	 * @param keyToLoad The key of the entity to be loaded
	 * @param options The defined load options
	 *
	 * @return The loaded entity
	 */
	@Nullable
	private Object lockAndLoad(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options) {
		final var source = event.getSession();
		final var cacheLock = writingToCache( persister, cache -> {
			final Object cacheKey = cache.generateCacheKey(
					event.getEntityId(),
					persister,
					event.getFactory(),
					source.getTenantIdentifier()
			);
			final var lock = cache.lockItem( source, cacheKey, null );
			return new CacheLock( cache, cacheKey, lock );
		}, null );

		final Object entity;
		try {
			entity = load( event, persister, keyToLoad, options );
		}
		finally {
			if ( cacheLock != null ) {
				cacheLock.cache().unlockItem( source, cacheLock.cacheKey(), cacheLock.lock() );
			}
		}

		return source.getPersistenceContextInternal().proxyFor( persister, keyToLoad, entity );
	}

	/**
	 * Coordinates the efforts to load a given entity.  First, an attempt is
	 * made to load the entity from the session-level cache.  If not found there,
	 * an attempt is made to locate it in second-level cache.  Lastly, an
	 * attempt is made to load it directly from the datasource.
	 *
	 * @param event The load event
	 * @param persister The persister for the entity being requested for load
	 * @param keyToLoad The EntityKey representing the entity to be loaded.
	 * @param options The load options.
	 *
	 * @return The loaded entity, or null.
	 */
	@Nullable
	private Object doLoad(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadType options) {

		if ( EVENT_LISTENER_LOGGER.isTraceEnabled() ) {
			EVENT_LISTENER_LOGGER.resolving(
					infoString( persister, event.getEntityId(), event.getFactory() ) );
		}

		final var session = event.getSession();
		if ( session.getPersistenceContextInternal().containsDeletedUnloadedEntityKey( keyToLoad ) ) {
			return null;
		}
		else if ( session.getCacheMode() != CacheMode.REFRESH_SESSION ) {
			final var persistenceContextEntry =
					loadFromSessionCache( keyToLoad, event.getLockOptions(), options, session );
			final Object entity = persistenceContextEntry.entity();
			if ( entity != null ) {
				if ( persistenceContextEntry.isManaged() ) {
					initializeIfNecessary( entity );
					return entity;
				}
				else {
					return null;
				}
			}
			else {
				return load( event, persister, keyToLoad );
			}
		}
		else {
			return load( event, persister, keyToLoad );
		}
	}

	private static void initializeIfNecessary(@Nonnull Object entity) {
		if ( isPersistentAttributeInterceptable( entity )
				&& asPersistentAttributeInterceptable( entity ).$$_hibernate_getInterceptor()
						instanceof EnhancementAsProxyLazinessInterceptor lazinessInterceptor ) {
			lazinessInterceptor.forceInitialize( entity, null );
		}
	}

	@Nullable
	private Object load(@Nonnull LoadEvent event, @Nonnull EntityPersister persister, @Nonnull EntityKey keyToLoad) {
		final Object entity = loadFromCacheOrDatasource( event, persister, keyToLoad );
		if ( entity != null && persister.hasNaturalIdentifier() ) {
			event.getSession().getPersistenceContextInternal().getNaturalIdResolutions()
					.cacheResolutionFromLoad(
							keyToLoad,
							persister.getNaturalIdMapping().extractNaturalIdFromEntity( entity )
					);
		}
		return entity;
	}

	@Nullable
	private Object loadFromCacheOrDatasource(
			@Nonnull LoadEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey keyToLoad) {
		final Object entity = event.getSession()
				.loadFromSecondLevelCache( persister, keyToLoad, event.getInstanceToLoad(), event.getLockMode() );
		if ( entity == null ) {
			return loadFromDatasource( event, persister );
		}
		else {
			if ( EVENT_LISTENER_LOGGER.isTraceEnabled() ) {
				EVENT_LISTENER_LOGGER.entityResolvedInCache(
						infoString( persister, event.getEntityId(), event.getFactory() ) );
			}
			return entity;
		}
	}

	/**
	 * Performs the process of loading an entity from the configured
	 * underlying datasource.
	 *
	 * @param event The load event
	 * @param persister The persister for the entity being requested for load
	 *
	 * @return The object loaded from the datasource, or null if not found.
	 */
	@Nullable
	protected Object loadFromDatasource(@Nonnull LoadEvent event, @Nonnull EntityPersister persister) {
		if ( EVENT_LISTENER_LOGGER.isTraceEnabled() ) {
			EVENT_LISTENER_LOGGER.entityNotResolvedInCache(
					infoString( persister, event.getEntityId(), event.getFactory() ) );
		}

		final Object entity = persister.load(
				event.getEntityId(),
				event.getInstanceToLoad(),
				event.getLockOptions(),
				event.getSession(),
				event.getReadOnly()
		);

		// todo (6.0) : this is a change from previous versions
		//		specifically the load call previously always returned a non-proxy
		//		so we emulate that here.  Longer term we should make the
		//		persister/loader/initializer sensitive to this fact - possibly
		//		passing LoadType along

		final var lazyInitializer = extractLazyInitializer( entity );
		final Object impl = lazyInitializer != null ? lazyInitializer.getImplementation() : entity;
		final var statistics = event.getFactory().getStatistics();
		if ( event.isAssociationFetch() && statistics.isStatisticsEnabled() ) {
			statistics.fetchEntity( event.getEntityClassName() );
		}
		return impl;
	}

}
