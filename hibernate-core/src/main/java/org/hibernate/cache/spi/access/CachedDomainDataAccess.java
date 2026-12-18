package org.hibernate.cache.spi.access;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.Cache;

import org.hibernate.cache.CacheException;
import org.hibernate.cache.spi.DomainDataRegion;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

/**
 * Base contract for accessing the cached data for a particular element of
 * the domain model in a transactionally ACID manner.
 *
 * @apiNote Note that the following methods are not considered "transactional"
 * in this sense: {@link #contains}, {@link #lockRegion}, {@link #unlockRegion},
 * {@link #evict}, {@link #evictAll}. The semantics of these methods come from
 * JPA's {@link Cache} contract.
 *
 * @implSpec The "non-transactional" methods noted in the {@code @apiNote}
 * should be implemented to ignore any locking. That is, when {@link #evict}
 * is called, the item should be forcibly removed from the cache regardless
 * of whether anything has locked it.
 *
 * @author Steve Ebersole
 * @author Gail Badner
 */
public interface CachedDomainDataAccess {
	/**
	 * The region containing the data being accessed
	 */
	@Nonnull
	DomainDataRegion getRegion();

	/**
	 * The type of access implemented
	 */
	@Nonnull
	AccessType getAccessType();


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Transactional

	/**
	 * Attempt to retrieve an object from the cache. Usually used when
	 * attempting to resolve an entity or collection from the second-level
	 * cache.
	 *
	 * @param session Current session.
	 * @param key The key of the item to be retrieved.
	 *
	 * @return the cached data or {@code null}
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	@Nullable
	Object get(@Nonnull SharedSessionContractImplementor session, @Nonnull Object key);

	/**
	 * Attempt to cache an object, after loading it from the database.
	 *
	 * @param session Current session.
	 * @param key The item key
	 * @param value The item
	 * @param version the item version number
	 *
	 * @return {@code true} if the object was successfully cached
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	boolean putFromLoad(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nonnull Object value,
			@Nullable Object version);

	/**
	 * Attempt to cache an object, after loading from the database,
	 * explicitly specifying the {@code minimalPut} behavior.
	 *
	 * @param session Current session.
	 * @param key The item key
	 * @param value The item
	 * @param version the item version number
	 * @param minimalPutOverride Explicit minimalPut flag
	 *
	 * @return {@code true} if the object was successfully cached
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	boolean putFromLoad(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nonnull Object value,
			@Nullable Object version,
			boolean minimalPutOverride);

	/**
	 * Notify before an attempt to update or delete the keyed object.
	 * This operation is used by "asynchronous" concurrency strategies.
	 * <p>
	 * The returned object must be passed back to {@link #unlockItem},
	 * to release the lock. Concurrency strategies which do not support
	 * client-visible locks may silently return null.
	 *
	 * @param session Current session.
	 * @param key The key of the item to lock
	 * @param version The item's current version value
	 *
	 * @return A representation of our lock on the item; or {@code null}.
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	@Nullable
	SoftLock lockItem(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nullable Object version);

	/**
	 * Notify that an attempt to update or delete the keyed object has
	 * completed, with or without success, after transaction completion.
	 * This operation is used by "asynchronous" concurrency strategies.
	 *
	 * @param session Current session.
	 * @param key The item key
	 * @param lock The lock previously obtained from {@link #lockItem}
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	void unlockItem(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nullable SoftLock lock);

	/**
	 * Notify that an item has become stale, before completion of the
	 * transaction. This operation is used by "synchronous" concurrency
	 * strategies.
	 *
	 * @param session Current session.
	 * @param key The key of the item to remove
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	void remove(@Nonnull SharedSessionContractImplementor session, @Nonnull Object key);

	/**
	 * Remove all data for this accessed type.
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	void removeAll(@Nonnull SharedSessionContractImplementor session);



	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Non-transactional

	/**
	 * Determine whether this region contains data for the given key.
	 * <p>
	 * The semantic here is whether the cache contains data visible for the
	 * current call context.  This should be viewed as a "best effort", meaning
	 * blocking should be avoided if possible.
	 *
	 * @param key The cache key
	 *
	 * @return True if the underlying cache contains corresponding data; false
	 * otherwise.
	 */
	boolean contains(@Nonnull Object key);

	/**
	 * Lock the entire region
	 *
	 * @return A representation of our lock on the item; or {@code null}.
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	@Nullable
	SoftLock lockRegion();

	/**
	 * Called after we have finished the attempted invalidation of the entire
	 * region
	 *
	 * @param lock The lock previously obtained from {@link #lockRegion}
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	void unlockRegion(@Nullable SoftLock lock);

	/**
	 * Lock the entire region on behalf of the given session, before a bulk
	 * operation which invalidates it.
	 *
	 * @implNote The default implementation calls {@link #lockRegion()}.
	 *
	 * @param session The session performing the bulk operation
	 *
	 * @return A representation of our lock on the region; or {@code null}.
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 *
	 * @since 8.1
	 */
	@Nullable
	default SoftLock lockRegion(@Nonnull SharedSessionContractImplementor session) {
		return lockRegion();
	}

	/**
	 * Called on behalf of the given session after we have finished the
	 * attempted invalidation of the entire region
	 *
	 * @implNote The default implementation calls {@link #unlockRegion(SoftLock)}.
	 *
	 * @param lock The lock previously obtained from {@link #lockRegion(SharedSessionContractImplementor)}
	 * @param session The session which performed the bulk operation
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 *
	 * @since 8.1
	 */
	default void unlockRegion(@Nullable SoftLock lock, @Nonnull SharedSessionContractImplementor session) {
		unlockRegion( lock );
	}

	/**
	 * Forcibly evict an item from the cache immediately without regard for transaction
	 * isolation and/or locking.  This behavior is exactly Hibernate legacy behavior, but
	 * it is also required by JPA - so we cannot remove it.
	 * <p>
	 * Used from JPA's {@link jakarta.persistence.Cache#evict(Class, Object)}, as well as the
	 * Hibernate extension {@link org.hibernate.Cache#evictEntityData(Class, Object)}
	 * and {@link org.hibernate.Cache#evictEntityData(String, Object)}
	 *
	 * @param key The key of the item to remove
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	void evict(@Nonnull Object key);

	/**
	 * Forcibly evict all items from the cache immediately without regard for transaction
	 * isolation.  This behavior is exactly Hibernate legacy behavior, but it is also required
	 * by JPA - so we cannot remove it.
	 * <p>
	 * Used from our JPA impl of {@link Cache#evictAll()} as well as the Hibernate
	 * extensions {@link org.hibernate.Cache#evictEntityData(Class)},
	 * {@link org.hibernate.Cache#evictEntityData(String)} and
	 * {@link org.hibernate.Cache#evictEntityData()}
	 *
	 * @throws CacheException Propagated from underlying cache provider
	 */
	void evictAll();
}
