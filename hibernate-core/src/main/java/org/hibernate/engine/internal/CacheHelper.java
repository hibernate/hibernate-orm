package org.hibernate.engine.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.CacheStoreMode;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.cache.spi.access.CachedDomainDataAccess;
import org.hibernate.cache.spi.access.CollectionDataAccess;
import org.hibernate.cache.spi.access.EntityDataAccess;
import org.hibernate.cache.spi.access.SoftLock;
import org.hibernate.cache.spi.entry.CacheEntryHelper;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.internal.EntityCollectionPart;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.internal.CustomCacheType;

import java.util.function.Consumer;
import java.util.function.Function;

import static org.hibernate.CacheMode.fromJpaModes;

/**
 * @author Steve Ebersole
 * @author Sanne Grinovero
 */
public final class CacheHelper {

	private CacheHelper() {
	}

	public record CacheLock(@Nonnull EntityDataAccess cache, Object cacheKey, SoftLock lock) {
	}

	/**
	 * Put a value read from the database into the cache, with the store
	 * mode of the fetch, if any, in effect. The cache access reads the
	 * store mode from the session.
	 */
	public static boolean putFromLoad(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull CachedDomainDataAccess cacheAccess,
			@Nonnull Object cacheKey,
			@Nonnull Object value,
			@Nullable Object version,
			boolean minimalPuts,
			@Nullable CacheStoreMode cacheStoreMode) {
		final var cacheMode = session.getCacheMode();
		if ( cacheStoreMode == null || cacheStoreMode == cacheMode.getJpaStoreMode() ) {
			return cacheAccess.putFromLoad( session, cacheKey, value, version, minimalPuts );
		}
		else {
			session.setCacheMode( fromJpaModes( cacheMode.getJpaRetrieveMode(), cacheStoreMode ) );
			try {
				return cacheAccess.putFromLoad( session, cacheKey, value, version, minimalPuts );
			}
			finally {
				session.setCacheMode( cacheMode );
			}
		}
	}

	/**
	 * Invalidate the key even if the cache is empty. A concurrent load
	 * might already have read the row but not yet cached it.
	 */
	public static void evictMissingEntity(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull EntityPersister persister,
			@Nonnull Object id) {
		if ( session.getCacheMode().isRefreshEnabled()
				&& !session.isRootTenant()
				// with a filter or a historical read, no row does not mean no entity
				&& !persister.isAffectedByEnabledFiltersForCache( session.getLoadQueryInfluencers() )
				&& !readsHistory( session, persister ) ) {
			writingToCache( persister, cache -> {
				final Object cacheKey =
						cache.generateCacheKey( id, persister, session.getFactory(), session.getTenantIdentifier() );
				final var lock = cache.lockItem( session, cacheKey, null );
				cache.remove( session, cacheKey );
				if ( session.isTransactionInProgress() ) {
					session.getTransactionCompletionCallbacks()
							.registerCallback( (success, completing) ->
									cache.unlockItem( completing, cacheKey, lock ) );
				}
				else {
					cache.unlockItem( session, cacheKey, lock );
				}
			} );
		}
	}

	/**
	 * Whether the given session reads a historical snapshot of the given
	 * entity, which the second-level cache, holding the current state of
	 * the entity, cannot supply.
	 */
	public static boolean readsHistory(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull EntityPersister persister) {
		final var auxiliaryMapping = persister.getAuxiliaryMapping();
		return auxiliaryMapping != null
			&& auxiliaryMapping.isAffectedByInfluencers( session.getLoadQueryInfluencers() );
	}

	/**
	 * Whether the changeset affects the collection table or its associated
	 * entities, its elements or the keys of a map, and therefore the
	 * collection's cached membership.
	 */
	public static boolean readsHistory(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull CollectionPersister persister) {
		final var influencers = session.getLoadQueryInfluencers();
		if ( influencers.getTemporalIdentifier() == null ) {
			return false;
		}
		final var auxiliaryMapping = persister.getAttributeMapping().getAuxiliaryMapping();
		return auxiliaryMapping != null && auxiliaryMapping.isAffectedByInfluencers( influencers )
			|| ( persister.isOneToMany() || persister.isManyToMany() )
					&& readsHistory( session, persister.getElementPersister() )
			|| persister.getAttributeMapping().getIndexDescriptor() instanceof EntityCollectionPart index
					&& readsHistory( session, index.getAssociatedEntityMappingType().getEntityPersister() );
	}

	/**
	 * A cached collection holds identifiers. A change to a map key may hide or reveal
	 * its entry without modifying the collection or invalidating its cache entry.
	 */
	public static boolean canUseCollectionCache(
			@Nonnull SharedSessionContractImplementor session, @Nonnull CollectionPersister persister) {
		if ( !persister.hasCache() || readsHistory( session, persister ) ) {
			return false;
		}
		if ( persister.getAttributeMapping().getIndexDescriptor() instanceof EntityCollectionPart key ) {
			final var keyType = key.getAssociatedEntityMappingType();
			return !keyType.hasWhereRestrictions() && keyType.getSoftDeleteMapping() == null;
		}
		return true;
	}

	public static Object fromSharedCache(
			SharedSessionContractImplementor session,
			Object cacheKey,
			EntityPersister persister,
			CachedDomainDataAccess cacheAccess) {
		return fromSharedCache( session, cacheKey, persister, false, cacheAccess );
	}

	public static Object fromSharedCache(
			SharedSessionContractImplementor session,
			Object cacheKey,
			EntityPersister persister,
			boolean isNaturalKey,
			CachedDomainDataAccess cacheAccess) {
		if ( session.isRootTenant() ) {
			return null;
		}
		final var eventListenerManager = session.getEventListenerManager();
		Object cachedValue = null;
		eventListenerManager.cacheGetStart();
		final var eventMonitor = session.getEventMonitor();
		final var cacheGetEvent = eventMonitor.beginCacheGetEvent();
		try {
			cachedValue = cacheAccess.get( session, cacheKey );
			if ( cachedValue != null && !isNaturalKey
					&& !CacheEntryHelper.canAssemble( persister, cachedValue ) ) {
				cacheAccess.remove( session, cacheKey );
				cachedValue = null;
			}
		}
		finally {
			eventMonitor.completeCacheGetEvent(
					cacheGetEvent,
					session,
					cacheAccess.getRegion(),
					persister,
					isNaturalKey,
					cachedValue != null
			);
			eventListenerManager.cacheGetEnd( cachedValue != null );
		}
		return cachedValue;
	}

	public static Object fromSharedCache(
			SharedSessionContractImplementor session,
			Object cacheKey,
			CollectionPersister persister,
			CachedDomainDataAccess cacheAccess) {
		if ( session.isRootTenant() ) {
			return null;
		}
		final var eventListenerManager = session.getEventListenerManager();
		Object cachedValue = null;
		eventListenerManager.cacheGetStart();
		final var eventMonitor = session.getEventMonitor();
		final var cacheGetEvent = eventMonitor.beginCacheGetEvent();
		try {
			cachedValue = cacheAccess.get( session, cacheKey );
			if ( cachedValue != null && persister.hasIndex()
					&& !CacheEntryHelper.canAssemble( persister, cachedValue ) ) {
				cacheAccess.remove( session, cacheKey );
				cachedValue = null;
			}
		}
		finally {
			eventMonitor.completeCacheGetEvent(
					cacheGetEvent,
					session,
					cacheAccess.getRegion(),
					persister,
					cachedValue != null
			);
			eventListenerManager.cacheGetEnd( cachedValue != null );
		}
		return cachedValue;
	}

	public static void writingToCache(
			@Nonnull EntityPersister persister,
			@Nonnull Consumer<EntityDataAccess> action) {
		if ( persister.canWriteToCache() ) {
			final var cache = persister.getCacheAccessStrategy();
			assert cache != null;
			action.accept( cache );
		}
	}

	public static void readingFromCache(
			@Nonnull EntityPersister persister,
			@Nonnull Consumer<EntityDataAccess> action) {
		if ( persister.canReadFromCache() ) {
			final var cache = persister.getCacheAccessStrategy();
			assert cache != null;
			action.accept( cache );
		}
	}

	public static <T> T readingFromCache(
			@Nonnull EntityPersister persister,
			@Nonnull Function<EntityDataAccess, T> action,
			T defaultValue) {
		if ( persister.canReadFromCache() ) {
			final var cache = persister.getCacheAccessStrategy();
			assert cache != null;
			return action.apply( cache );
		}
		else {
			return defaultValue;
		}
	}

	public static <T> T writingToCache(
			@Nonnull EntityPersister persister,
			@Nonnull Function<EntityDataAccess, T> action,
			T defaultValue) {
		if ( persister.canWriteToCache() ) {
			final var cache = persister.getCacheAccessStrategy();
			assert cache != null;
			return action.apply( cache );
		}
		else {
			return defaultValue;
		}
	}

	public static void usingCache(
			@Nonnull CollectionPersister persister,
			@Nonnull Consumer<CollectionDataAccess> action) {
		if ( persister.hasCache() ) {
			final var cache = persister.getCacheAccessStrategy();
			assert cache != null;
			action.accept( cache );
		}
	}

	public static <T> T usingCache(
			@Nonnull CollectionPersister persister,
			@Nonnull Function<CollectionDataAccess, T> action,
			T defaultValue) {
		if ( persister.hasCache() ) {
			final var cache = persister.getCacheAccessStrategy();
			assert cache != null;
			return action.apply( cache );
		}
		else {
			return defaultValue;
		}
	}

	public static void addBasicValueToCacheKey(
			MutableCacheKeyBuilder cacheKey,
			Object value,
			JdbcMapping jdbcMapping,
			SharedSessionContractImplementor session) {
		if ( jdbcMapping instanceof CustomCacheType<?> type ) {
			type.addToCacheKey( cacheKey, value, session );
			return;
		}
		final BasicValueConverter converter = jdbcMapping.getValueConverter();
		final Object convertedValue;
		final JavaType javaType;
		if ( converter == null ) {
			javaType = jdbcMapping.getJavaTypeDescriptor();
			convertedValue = value;
		}
		else {
			javaType = converter.getRelationalJavaType();
			convertedValue = converter.toRelationalValue( value );
		}
		addBasicValueToCacheKey( cacheKey, convertedValue, javaType, session );
	}

	public static <T> void addBasicValueToCacheKey(
			MutableCacheKeyBuilder cacheKey,
			T value,
			JavaType<T> javaType,
			SharedSessionContractImplementor session) {
		if ( value == null ) {
			cacheKey.addValue( null );
			cacheKey.addHashCode( 0 );
		}
		else {
			cacheKey.addValue( javaType.getMutabilityPlan().disassemble( value, session ) );
			cacheKey.addHashCode( javaType.extractHashCode( value ) );
		}
	}
}
