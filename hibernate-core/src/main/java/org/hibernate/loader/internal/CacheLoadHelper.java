package org.hibernate.loader.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.bytecode.enhance.spi.interceptor.EnhancementAsProxyLazinessInterceptor;
import org.hibernate.cache.spi.access.CollectionDataAccess;
import org.hibernate.cache.spi.access.EntityDataAccess;
import org.hibernate.cache.spi.entry.CacheEntry;
import org.hibernate.cache.spi.entry.CollectionCacheEntry;
import org.hibernate.cache.spi.entry.ReferenceCacheEntryImpl;
import org.hibernate.cache.spi.entry.StandardCacheEntryImpl;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.ManagedEntity;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.Status;
import org.hibernate.event.spi.LoadEventListener;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.type.Type;
import org.hibernate.type.TypeHelper;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;
import static org.hibernate.engine.internal.CacheHelper.canUseCollectionCache;
import static org.hibernate.engine.internal.CacheHelper.fromSharedCache;
import static org.hibernate.engine.internal.CacheHelper.readingFromCache;
import static org.hibernate.engine.internal.CacheHelper.readsHistory;
import static org.hibernate.engine.internal.CacheHelper.usingCache;
import static org.hibernate.engine.internal.ManagedTypeHelper.asPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.ManagedTypeHelper.isManagedEntity;
import static org.hibernate.engine.internal.ManagedTypeHelper.isPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.Versioning.getVersion;
import static org.hibernate.loader.internal.CacheLoadHelper.PersistenceContextEntry.EntityStatus.INCONSISTENT_RTN_CLASS_MARKER;
import static org.hibernate.loader.internal.CacheLoadHelper.PersistenceContextEntry.EntityStatus.MANAGED;
import static org.hibernate.loader.internal.CacheLoadHelper.PersistenceContextEntry.EntityStatus.REMOVED_ENTITY_MARKER;
import static org.hibernate.loader.ast.internal.LoaderHelper.upgradeLock;
import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;
import static org.hibernate.stat.internal.StatsHelper.getRootEntityRole;
import static org.hibernate.loader.internal.EntityLoadLogging.ENTITY_LOAD_LOGGER;

/**
 * Some logic which originally resided in
 * {@link org.hibernate.event.internal.DefaultLoadEventListener} and in
 * {@link org.hibernate.event.internal.DefaultInitializeCollectionEventListener}
 * but was moved here to make it reusable.
 */
public class CacheLoadHelper {

	private CacheLoadHelper() {
	}

	/**
	 * Attempts to locate the entity in the session-level cache.
	 * <p>
	 * If allowed to return nulls, then if the entity happens to be found
	 * in the session cache, we check the entity type for proper handling
	 * of entity hierarchies.
	 * <p>
	 * If {@code checkDeleted} was true, and if the entity is found in the
	 * session-level cache, its current status within the session cache
	 * is checked to see if it has previously been scheduled for deletion.
	 *
	 * @param keyToLoad The EntityKey representing the entity to be loaded
	 * @param lockOptions The lock options
	 * @param options The load options
	 * @param session The originating session
	 *
	 * @return The entity from the session-level cache, or null.
	 *
	 * @throws HibernateException Generally indicates problems applying a lock mode.
	 */
	@Nonnull
	public static PersistenceContextEntry loadFromSessionCache(
			@Nonnull EntityKey keyToLoad,
			@Nonnull LockOptions lockOptions,
			@Nonnull LoadEventListener.LoadType options,
			@Nonnull SharedSessionContractImplementor session) {
		final Object old = session.getEntityUsingInterceptor( keyToLoad );
		final PersistenceContextEntry.EntityStatus entityStatus;
		if ( old != null ) {
			// this object was already loaded
			final var oldEntry = session.getPersistenceContext().getEntry( old );
			entityStatus = entityStatus( keyToLoad, options, session, oldEntry, old );
			if ( entityStatus == MANAGED ) {
				upgradeLock( old, oldEntry, lockOptions, session );
			}
		}
		else {
			entityStatus = MANAGED;
		}
		return new PersistenceContextEntry( old, entityStatus );
	}

	// Used by Hibernate Reactive
	@Nonnull
	public static PersistenceContextEntry.EntityStatus entityStatus(
			@Nonnull EntityKey keyToLoad,
			@Nonnull LoadEventListener.LoadType options,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull EntityEntry oldEntry,
			@Nonnull Object old) {
		if ( options.isCheckDeleted() && oldEntry.getStatus().isDeletedOrGone() ) {
			ENTITY_LOAD_LOGGER.entityScheduledForRemoval();
			return REMOVED_ENTITY_MARKER;
		}
		else if ( options.isAllowNulls() && !session.getFactory().getMappingMetamodel()
				.getEntityDescriptor( keyToLoad.getEntityName() ).isInstance( old ) ) {
			ENTITY_LOAD_LOGGER.entityTypeMismatch();
			return INCONSISTENT_RTN_CLASS_MARKER;
		}
		else {
			return MANAGED;
		}
	}

	/**
	 * Attempts to load the entity from the second-level cache.
	 *
	 * @param source The source
	 * @param entity The entity
	 * @param lockMode The lock mode
	 * @param persister The persister for the entity being requested for load
	 * @param entityKey The entity key
	 *
	 * @return The entity from the second-level cache, or null.
	 */
	@Nullable
	public static Object loadFromSecondLevelCache(
			@Nonnull final SharedSessionContractImplementor source,
			@Nullable final Object entity,
			@Nonnull final LockMode lockMode,
			@Nonnull final EntityPersister persister,
			@Nonnull final EntityKey entityKey) {
		final boolean useCache =
				source.getCacheMode().isGetEnabled()
						&& lockMode.lessThan( LockMode.READ )
						&& !persister.hasSqlRestrictedAssociations()
						&& !persister.isAffectedByEnabledFiltersForCache( source.getLoadQueryInfluencers() )
						&& !readsHistory( source, persister );
		if ( useCache ) {
			final Object cacheEntry = readingFromCache(
					persister,
					cache -> getFromSharedCache( entityKey.getIdentifier(), persister, source, cache ),
					null
			);
			return cacheEntry == null
					? null
					: processCachedEntry( entity, persister, cacheEntry, source, entityKey );
		}
		else {
			// we can't use cache here
			return null;
		}
	}


	@Nullable
	private static Object getFromSharedCache(
			@Nonnull final Object entityId,
			@Nonnull final EntityPersister persister,
			@Nonnull final SharedSessionContractImplementor source,
			@Nonnull final EntityDataAccess cache) {
		final var factory = source.getFactory();
		final Object cacheKey = cache.generateCacheKey( entityId, persister, factory, source.getTenantIdentifier() );
		final Object cacheEntry = fromSharedCache( source, cacheKey, persister, cache );
		final var statistics = factory.getStatistics();
		if ( statistics.isStatisticsEnabled() ) {
			final var rootEntityRole = getRootEntityRole( persister );
			final String regionName = cache.getRegion().getName();
			if ( cacheEntry == null ) {
				statistics.entityCacheMiss( rootEntityRole, regionName );
			}
			else {
				statistics.entityCacheHit( rootEntityRole, regionName );
			}
		}
		return cacheEntry;
	}

	@Nullable
	private static Object processCachedEntry(
			@Nullable final Object instanceToLoad,
			@Nonnull final EntityPersister persister,
			@Nonnull final Object cacheEntry,
			@Nonnull final SharedSessionContractImplementor source,
			@Nonnull final EntityKey entityKey) {
		final var entry = (CacheEntry)
				persister.getCacheEntryStructure().destructure( cacheEntry, source.getFactory() );
		if ( entry.isReferenceEntry() ) {
			if ( instanceToLoad != null ) {
				throw new HibernateException( "Attempt to load entity from cache using provided object instance, "
						+ "but cache is storing references: " + entityKey.getIdentifier() );
			}
			else {
				return convertCacheReferenceEntryToEntity( (ReferenceCacheEntryImpl) entry, source, entityKey );
			}
		}
		else {
			final Object entity =
					convertCacheEntryToEntity(
							entry,
							entityKey.getIdentifier(),
							source,
							persister,
							instanceToLoad,
							entityKey
					);
			if ( entity == null ) {
				return null;
			}
			if ( !persister.isInstance( entity ) ) {
				// Clean up the inconsistent return class entity from the persistence context
				final var persistenceContext = source.getPersistenceContext();
				persistenceContext.removeEntry( entity );
				persistenceContext.removeEntity( entityKey );
				return null;
			}
			return entity;
		}
	}

	@Nonnull
	private static Object convertCacheReferenceEntryToEntity(
			@Nonnull ReferenceCacheEntryImpl referenceCacheEntry,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull EntityKey entityKey) {
		final Object entity = referenceCacheEntry.getReference();
		if ( entity == null ) {
			throw new IllegalStateException( "Reference cache entry contained null: " + referenceCacheEntry );
		}
		else {
			makeEntityCircularReferenceSafe( referenceCacheEntry, session, entity, entityKey );
			if ( session.isStateless() ) {
				final var persister = referenceCacheEntry.getSubclassPersister();
				session.runEntityLifecycleCallback( () -> persister.getEntityCallbacks().postLoad( entity ) );
			}
			return entity;
		}
	}

	private static void makeEntityCircularReferenceSafe(
			@Nonnull ReferenceCacheEntryImpl referenceCacheEntry,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object entity,
			@Nonnull EntityKey entityKey) {
		// make it circular-reference safe
		final var persistenceContext = session.getPersistenceContext();
		if ( isManagedEntity( entity ) ) {
			final var entityHolder = persistenceContext.addEntityHolder( entityKey, entity );
			final var entityEntry = persistenceContext.addReferenceEntry( entity, Status.READ_ONLY );
			entityHolder.setEntityEntry( entityEntry );
		}
		else {
			addUninitializedCachedEntity(
					entityKey,
					entity,
					referenceCacheEntry.getSubclassPersister(),
					LockMode.NONE,
					referenceCacheEntry.getVersion(),
					session
			);
		}
		persistenceContext.initializeNonLazyCollections();
	}

	@Nullable
	private static Object convertCacheEntryToEntity(
			@Nonnull CacheEntry entry,
			@Nonnull Object entityId,
			@Nonnull SharedSessionContractImplementor source,
			@Nonnull EntityPersister persister,
			@Nullable Object instanceToLoad,
			@Nonnull EntityKey entityKey) {

		final var subclassPersister =
				source.getFactory().getMappingMetamodel()
						.getEntityDescriptor( entry.getSubclass() );
		final var persistenceContext = source.getPersistenceContextInternal();
		final var oldHolder = persistenceContext.getEntityHolder( entityKey );

		final Object entity;
		if ( instanceToLoad != null ) {
			entity = instanceToLoad;
		}
		else if ( oldHolder != null && oldHolder.getEntity() != null ) {
			if ( oldHolder.isInitialized() ) {
				return oldHolder.getEntityEntry() != null && oldHolder.getEntityEntry().getStatus().isDeletedOrGone()
						? null
						: oldHolder.getEntity();
			}
			else {
				entity = oldHolder.getEntity();
			}
		}
		else {
			entity = source.instantiate( subclassPersister, entityId );
		}

		if ( isPersistentAttributeInterceptable( entity ) ) {
			final var persistentAttributeInterceptor =
					asPersistentAttributeInterceptable( entity ).$$_hibernate_getInterceptor();
			// if we do this after the entity has been initialized, the
			// BytecodeLazyAttributeInterceptor#isAttributeLoaded(String fieldName)
			// would return false
			if ( persistentAttributeInterceptor == null
					|| persistentAttributeInterceptor instanceof EnhancementAsProxyLazinessInterceptor ) {
				persister.getBytecodeEnhancementMetadata()
						.injectInterceptor( entity, entityId, source );
			}
		}

		// make it circular-reference safe
		final var holder = persistenceContext.addEntityHolder( entityKey, entity );
		final Object proxy = holder.getProxy();
		final boolean isReadOnly;
		if ( proxy != null ) {
			// there is already a proxy for this impl
			// only set the status to read-only if the proxy is read-only
			final var lazyInitializer = extractLazyInitializer( proxy );
			assert lazyInitializer != null;
			lazyInitializer.setImplementation( entity );
			isReadOnly = lazyInitializer.isReadOnly();
		}
		else {
			isReadOnly = source.isDefaultReadOnly();
		}
		holder.setEntityEntry(
				persistenceContext.addEntry(
						entity,
						Status.LOADING,
						null,
						null,
						entityKey.getIdentifier(),
						entry.getVersion(),
						LockMode.NONE,
						true,
						persister
				)
		);

		final Type[] types = subclassPersister.getPropertyTypes();
		// initializes the entity by (desired) side effect
		final var standardCacheEntry = (StandardCacheEntryImpl) entry;
		final Object[] values = standardCacheEntry.assemble(
				entity,
				entityId,
				subclassPersister,
				source.getInterceptor(),
				source
		);
		boolean deferredSnapshot = false;
		if ( standardCacheEntry.isDeepCopyNeeded() ) {
			if ( persistenceContext.hasLoadContext() && persistenceContext.getLoadContexts().hasLoadingEmbeddables() ) {
				final var updateability = subclassPersister.getPropertyUpdateability();
				for ( int i = 0; i < values.length; i++ ) {
					if ( updateability[i] && values[i] != UNFETCHED_PROPERTY && values[i] != PropertyValueAccessor.UNKNOWN ) {
						if ( types[i].hasDeferredCollectionAssignments( values[i], source ) ) {
							values[i] = types[i].deepCopyForLoad( values[i], source );
							deferredSnapshot = true;
						}
						else {
							values[i] = types[i].deepCopy( values[i], source.getFactory() );
						}
					}
				}
			}
			else {
				TypeHelper.deepCopy(
						values,
						types,
						subclassPersister.getPropertyUpdateability(),
						values,
						source
				);
			}
		}
		final Object version = getVersion( values, subclassPersister );
		final var entityEntry = persistenceContext.addEntry(
				entity,
				isReadOnly ? Status.READ_ONLY : Status.MANAGED,
				values,
				null,
				entityId,
				version,
				LockMode.NONE,
				true,
				subclassPersister
		);
		holder.setEntityEntry( entityEntry );
		subclassPersister.afterInitialize( entity, source );
		entityEntry.postLoad( entity );
		if ( deferredSnapshot && entity instanceof ManagedEntity managedEntity ) {
			persistenceContext.getLoadContexts().registerCollectionSnapshot(
					() -> managedEntity.$$_hibernate_setUseTracker( false )
			);
		}
		persistenceContext.initializeNonLazyCollections();
		if ( source.isStateless() && persister.isInstance( entity ) ) {
			final var loadContexts = persistenceContext.hasLoadContext() ? persistenceContext.getLoadContexts() : null;
			if ( loadContexts != null && loadContexts.hasDeferredCollectionAssignments() && !loadContexts.isLoadingFinished() ) {
				loadContexts.registerCachedPostLoad(
						() -> source.runEntityLifecycleCallback( () -> subclassPersister.getEntityCallbacks().postLoad( entity ) )
				);
			}
			else {
				source.runEntityLifecycleCallback( () -> subclassPersister.getEntityCallbacks().postLoad( entity ) );
			}
		}

		return entity;
	}

	/**
	 * Try to initialize a collection from the cache
	 *
	 * @param key The key of the collection to initialize
	 * @param persister The collection persister
	 * @param collection The collection to initialize
	 * @param source The originating session
	 *
	 * @return true if we were able to initialize the collection from the cache;
	 *         false otherwise.
	 */
	public static boolean initializeCollectionFromCache(
			@Nonnull Object key,
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull SharedSessionContractImplementor source) {
		if ( source.getCacheMode().isGetEnabled() && canUseCollectionCache( source, persister ) ) {
			return usingCache( persister, cache -> {
				final Object cachedEntry = getFromSharedCache( key, persister, source, cache );
				if ( cachedEntry == null ) {
					return false;
				}
				else {
					processCachedEntry( key, persister, cachedEntry, collection, source );
					return true;
				}
			}, false );
		}
		else {
			// we can't use cache here
			return false;
		}
	}

	private static void processCachedEntry(
			@Nonnull Object key,
			@Nonnull CollectionPersister persister,
			@Nonnull Object cachedEntry,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull SharedSessionContractImplementor source) {
			final var cacheEntry = (CollectionCacheEntry)
					persister.getCacheEntryStructure().destructure( cachedEntry, source.getFactory() );
			final var persistenceContext = source.getPersistenceContextInternal();
			if ( persistenceContext.getCollectionEntry( collection ) == null ) {
				persistenceContext.addUninitializedDetachedCollection( persister, collection );
			}
			cacheEntry.assemble( collection, persister, persistenceContext.getCollectionOwner( key, persister ) );
			final var collectionEntry = persistenceContext.getCollectionEntry( collection );
			if ( collectionEntry != null ) {
				collectionEntry.postInitialize( collection, source );
			}
			// addInitializedCollection(collection, persister, key);
		}

	@Nullable
	private static Object getFromSharedCache(
			@Nonnull Object key,
			@Nonnull CollectionPersister persister,
			@Nonnull SharedSessionContractImplementor source,
			@Nonnull CollectionDataAccess cache) {
		final var factory = source.getFactory();
		final Object cacheKey = cache.generateCacheKey( key, persister, factory, source.getTenantIdentifier() );
		final Object cachedEntry = fromSharedCache( source, cacheKey, persister, cache );
		final var statistics = factory.getStatistics();
		if ( statistics.isStatisticsEnabled() ) {
			final var navigableRole = persister.getNavigableRole();
			final String regionName = cache.getRegion().getName();
			if ( cachedEntry == null ) {
				statistics.collectionCacheMiss( navigableRole, regionName );
			}
			else {
				statistics.collectionCacheHit( navigableRole, regionName );
			}
		}
		return cachedEntry;
	}

	/**
	 *
	 * @param key The entity key
	 * @param object The entity instance
	 * @param persister The entity persister
	 * @param lockMode The lock mode
	 * @param version The version
	 * @param session The Session
	 */
	static void addUninitializedCachedEntity(
			@Nonnull final EntityKey key,
			@Nonnull final Object object,
			@Nonnull final EntityPersister persister,
			@Nonnull final LockMode lockMode,
			@Nullable final Object version,
			@Nonnull final SharedSessionContractImplementor session) {
		final var persistenceContext = session.getPersistenceContextInternal();
		final var entityHolder = persistenceContext.addEntityHolder( key, object );
		final var entityEntry = persistenceContext.addEntry(
				object,
				Status.LOADING,
				null,
				null,
				key.getIdentifier(),
				version,
				lockMode,
				true,
				persister
		);
		entityHolder.setEntityEntry( entityEntry );
		final Object proxy = entityHolder.getProxy();
		if ( proxy != null ) {
			// there is already a proxy for this impl
			final var lazyInitializer = extractLazyInitializer( proxy );
			assert lazyInitializer != null;
			lazyInitializer.setImplementation( object );
		}
	}

	public record PersistenceContextEntry(Object entity, EntityStatus status) {
		public enum EntityStatus {
			MANAGED,
			REMOVED_ENTITY_MARKER,
			INCONSISTENT_RTN_CLASS_MARKER
		}

		public boolean isManaged() {
			return EntityStatus.MANAGED == status;
		}
	}
}
