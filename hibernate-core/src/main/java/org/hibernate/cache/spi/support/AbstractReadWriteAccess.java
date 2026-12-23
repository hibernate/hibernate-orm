package org.hibernate.cache.spi.support;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.Serial;
import java.io.Serializable;
import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.hibernate.cache.spi.DomainDataRegion;
import org.hibernate.cache.spi.access.SoftLock;
import org.hibernate.engine.spi.SharedSessionContractImplementor;


import static org.hibernate.cache.spi.SecondLevelCacheLogger.L2CACHE_LOGGER;

/**
 * @author Steve Ebersole
 */
public abstract class AbstractReadWriteAccess extends AbstractCachedDomainDataAccess {

	/**
	 * The key under which the lock on the whole region is stored.
	 */
	private static final RegionLockKey REGION_LOCK_KEY = new RegionLockKey();

	private final UUID uuid = UUID.randomUUID();
	private final AtomicLong nextLockId = new AtomicLong();
	private final Lock readLock;
	private final Lock writeLock;

	protected AbstractReadWriteAccess(
			@Nonnull DomainDataRegion domainDataRegion,
			@Nonnull DomainDataStorageAccess storageAccess) {
		this( domainDataRegion, storageAccess, new ReentrantReadWriteLock() );
	}

	/**
	 * @param storageLock A lock shared by every access to the given storage.
	 * Every key, including the key of the lock on the whole region, must be
	 * read and written under the same lock.
	 *
	 * @since 8.1
	 */
	protected AbstractReadWriteAccess(
			@Nonnull DomainDataRegion domainDataRegion,
			@Nonnull DomainDataStorageAccess storageAccess,
			@Nonnull ReadWriteLock storageLock) {
		super( domainDataRegion, storageAccess );
		readLock = storageLock.readLock();
		writeLock = storageLock.writeLock();
	}

	@Nullable
	protected abstract Comparator<Object> getVersionComparator();

	@Nonnull
	protected UUID uuid() {
		return uuid;
	}

	protected long nextLockId() {
		return nextLockId.getAndIncrement();
	}

	protected Lock readLock() {
		return readLock;
	}

	protected Lock writeLock() {
		return writeLock;
	}

	/**
	 * Returns <code>null</code> if the item is not readable.  Locked items are not readable, nor are items created
	 * afterQuery the start of this transaction.
	 */
	@Override
	@Nullable
	public Object get(@Nonnull SharedSessionContractImplementor session, @Nonnull Object key) {
			final boolean traceEnabled = L2CACHE_LOGGER.isTraceEnabled();
			if ( traceEnabled ) {
				L2CACHE_LOGGER.gettingCachedData( getRegion().getName(), getAccessType(), key );
			}
			try {
				readLock.lock();
				final var item = (Lockable) getStorageAccess().getFromCache( key, session );
				if ( item == null ) {
					if ( traceEnabled ) {
						L2CACHE_LOGGER.cacheMiss( getRegion().getName(), key );
					}
					return null;
				}

				final long txTimestamp = session.getCacheTransactionSynchronization().getCachingTimestamp();
				// the lock on the region only matters for an item which would be returned
				if ( item.isReadable( txTimestamp ) && !isRegionLocked( session, txTimestamp ) ) {
					if ( traceEnabled ) {
						L2CACHE_LOGGER.cacheHit( getRegion().getName(), key );
					}
					return item.getValue();
				}
				else {
					if ( traceEnabled ) {
						L2CACHE_LOGGER.cacheHitUnreadable( getRegion().getName(), key );
					}
					return null;
				}
		}
		finally {
			readLock.unlock();
		}
	}

	@Override
	public boolean putFromLoad(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nonnull Object value,
			@Nullable Object version) {
		return doPutFromLoad( session, key, value, version, false );
	}

	@Override
	public final boolean putFromLoad(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nonnull Object value,
			@Nullable Object version,
			boolean minimalPutOverride) {
		return doPutFromLoad( session, key, value, version, minimalPutOverride );
	}

	private boolean doPutFromLoad(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nonnull Object value,
			@Nullable Object version,
			boolean minimalPutOverride) {
		try {
			final boolean traceEnabled = L2CACHE_LOGGER.isTraceEnabled();
			if ( traceEnabled ) {
				L2CACHE_LOGGER.cachingDataFromLoad( getRegion().getName(), getAccessType(), key, value );
			}
			writeLock.lock();
			final var item = (Lockable) getStorageAccess().getFromCache( key, session );
			final long txTimestamp = session.getCacheTransactionSynchronization().getCachingTimestamp();
			if ( isRegionLocked( session, txTimestamp ) ) {
				if ( traceEnabled ) {
					L2CACHE_LOGGER.cachePutFromLoadFailedNonWritable(
							getRegion().getName(),
							getAccessType(),
							key,
							value
					);
				}
				return false;
			}
			if ( version == null && session.getCacheMode().isRefreshEnabled() ) {
				return refreshUnversioned( session, key, value, item, txTimestamp );
			}
			if ( item == null || item.isWriteable( txTimestamp, version, getVersionComparator() ) ) {
				// Minimal puts may skip a cached value, but a released soft lock
				// must be replaced on the next eligible load.
				if ( minimalPutOverride && version == null && item != null && item.getValue() != null ) {
					if ( traceEnabled ) {
						L2CACHE_LOGGER.cachePutFromLoadSkippedDueToMinimalPut(
								getRegion().getName(),
								getAccessType(),
								key
						);
					}
					return false;
				}
				else {
					final var entry = new Item( value, version, txTimestamp, writableAfter( item, version ) );
					getStorageAccess().putIntoCache( key, entry, session );
					return true;
				}
			}
			else {
				if ( traceEnabled ) {
					L2CACHE_LOGGER.cachePutFromLoadFailedNonWritable(
							getRegion().getName(),
							getAccessType(),
							key,
							value
					);
				}
				return false;
			}
		}
		finally {
			writeLock.unlock();
		}
	}

	private long writableAfter(@Nullable Lockable item, @Nullable Object version) {
		if ( version == null ) {
			// A later refresh must account for when we actually published this load.
			return nextTimestamp();
		}
		// After deletion a new row may reuse the id and restart at version zero.
		// Preserve the invalidation time across subsequent loads of the new row.
		if ( item instanceof SoftLockImpl lock && lock.version == null ) {
			return lock.unlockTimestamp;
		}
		return item instanceof Item cached ? cached.writableAfter : Long.MIN_VALUE;
	}

	private boolean refreshUnversioned(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nonnull Object value,
			@Nullable Lockable item,
			long txTimestamp
	) {
		if ( item instanceof Item cached ) {
			// A transaction may refresh its own load. Otherwise the entry must
			// have been published before this transaction started.
			if ( cached.version != null
					|| txTimestamp != cached.timestamp && txTimestamp <= cached.writableAfter ) {
				return false;
			}
		}
		else if ( item instanceof SoftLockImpl lock
				&& lock.refreshTransaction != null && txTimestamp <= lock.timeout ) {
			// The last refresh by the same transaction supersedes the earlier one.
			// Between transactions we cannot order the two reads. Invalidate instead.
			if ( lock.refreshTransaction != txTimestamp || lock.wasLockedConcurrently() ) {
				invalidateConcurrentRefresh( session, key, lock );
				return false;
			}
		}
		else if ( item != null && !item.isWriteable( txTimestamp, null, getVersionComparator() ) ) {
			return false;
		}

		if ( session.isTransactionInProgress() ) {
			// The row might include this transaction's own uncommitted changes.
			// Keep the value local until commit, even on a cache miss.
			final var lock = new SoftLockImpl( nextTimestamp() + getTimeout(), uuid, nextLockId(), null );
			lock.refreshTransaction = txTimestamp;
			getStorageAccess().putIntoCache( key, lock, session );
			session.getTransactionCompletionCallbacks()
					.registerCallback( (success, completing) -> afterRefresh( completing, key, value, lock, success ) );
		}
		else {
			getStorageAccess().putIntoCache( key, new Item( value, null, txTimestamp, nextTimestamp() ), session );
		}
		return true;
	}

	private void invalidateConcurrentRefresh(
			SharedSessionContractImplementor session,
			Object key,
			SoftLockImpl lock
	) {
		// Share the lock until both transactions have completed.
		lock.lock( nextTimestamp() + getTimeout(), uuid, nextLockId() );
		if ( session.isTransactionInProgress() ) {
			getStorageAccess().putIntoCache( key, lock, session );
			session.getTransactionCompletionCallbacks()
					.registerCallback( (success, completing) -> unlockItem( completing, key, lock ) );
		}
		else {
			decrementLock( session, key, lock );
		}
	}

	private void afterRefresh(
			SharedSessionContractImplementor session,
			Object key,
			Object value,
			SoftLockImpl lock,
			boolean success
	) {
		writeLock.lock();
		try {
			final var item = getStorageAccess().getFromCache( key, session );
			if ( item instanceof SoftLockImpl current && current.isUnlockable( lock ) ) {
				if ( success && !current.wasLockedConcurrently() ) {
					// Timestamp publication, since transactions can read in the
					// opposite order to the one in which they started.
					getStorageAccess().putIntoCache( key, new Item( value, null, nextTimestamp() ), session );
				}
				else {
					decrementLock( session, key, current );
				}
			}
		}
		finally {
			writeLock.unlock();
		}
	}

	/**
	 * @deprecated No longer called
	 */
	@Deprecated(since = "7.4")
	protected abstract AccessedDataClassification getAccessedDataClassification();

	@Override
	@Nonnull
	public SoftLock lockItem(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nullable Object version) {
		try {
			writeLock.lock();
			final long timeout = nextTimestamp() + getTimeout();
			if ( L2CACHE_LOGGER.isTraceEnabled() ) {
				L2CACHE_LOGGER.lockingCacheItem( getRegion().getName(), getAccessType(), key, timeout, version );
			}
			final var item = (Lockable) getStorageAccess().getFromCache( key, session );
			final var lock = lock( item, version, timeout );
			getStorageAccess().putIntoCache( key, lock, session );
			return lock;
		}
		finally {
			writeLock.unlock();
		}
	}

	@Nonnull
	private SoftLockImpl lock(@Nullable Lockable item, @Nullable Object version, long timeout) {
		return item == null
				? new SoftLockImpl( timeout, uuid, nextLockId(), version )
				: item.lock( timeout, uuid, nextLockId() );
	}

	@Override
	public void unlockItem(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nullable SoftLock lock) {
		try {
			if ( L2CACHE_LOGGER.isTraceEnabled() ) {
				L2CACHE_LOGGER.unlockingCacheItem( getRegion().getName(), getAccessType(), key );
			}
			writeLock.lock();
			final var item = (Lockable) getStorageAccess().getFromCache( key, session );
			if ( item != null && item.isUnlockable( lock ) ) {
				decrementLock( session, key, (SoftLockImpl) item );
			}
			else {
				handleLockExpiry( session, key );
			}
		}
		finally {
			writeLock.unlock();
		}
	}

	long getTimeout() {
		return getRegion().getRegionFactory().getTimeout();
	}

	long nextTimestamp() {
		return getRegion().getRegionFactory().nextTimestamp();
	}

	protected void decrementLock(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull Object key,
			@Nonnull SoftLockImpl lock) {
		lock.unlock( nextTimestamp() );
		getStorageAccess().putIntoCache( key, lock, session );
	}

	protected void handleLockExpiry(@Nonnull SharedSessionContractImplementor session, @Nonnull Object key) {
		L2CACHE_LOGGER.softLockedCacheExpired( getRegion().getName(), key );
		if ( L2CACHE_LOGGER.isTraceEnabled() ) {
			L2CACHE_LOGGER.cachedEntryExpired( key );
		}
		final var regionFactory = getRegion().getRegionFactory();
		// create a new lock that times out immediately
		long timestamp = regionFactory.nextTimestamp() + regionFactory.getTimeout();
		final var newLock = new SoftLockImpl( timestamp, uuid, nextLockId.getAndIncrement(), null );
		//newLock.unlock( timestamp );
		newLock.unlock( timestamp - regionFactory.getTimeout() );
		getStorageAccess().putIntoCache( key, newLock, session );
	}

	/**
	 * A soft lock is not cached data, so a key mapped to a soft lock,
	 * for example after the entry was removed or invalidated, is not
	 * reported.
	 */
	@Override
	public boolean contains(@Nonnull Object key) {
		return getStorageAccess().contains( key, item -> ( (Lockable) item ).getValue() != null );
	}

	@Override
	public void remove(@Nonnull SharedSessionContractImplementor session, @Nonnull Object key) {
		writeLock.lock();
		try {
			final var item = getStorageAccess().getFromCache( key, session );
			if ( item instanceof SoftLock ) {
				// Keep the lock in place. A missing row has no version, so even
				// a higher version might predate this invalidation.
				if ( item instanceof SoftLockImpl lock
						&& lock.version != null && session.getCacheMode().isRefreshEnabled() ) {
					lock.version = null;
					getStorageAccess().putIntoCache( key, lock, session );
				}
				else if ( L2CACHE_LOGGER.isDebugEnabled() ) {
					L2CACHE_LOGGER.debugf( "Skipping remove call in read-write access to maintain SoftLock: ", key );
				}
			}
			else {
				super.remove( session, key );
			}
		}
		finally {
			writeLock.unlock();
		}
	}

	@Override
	public void removeAll(@Nonnull SharedSessionContractImplementor session) {
		// A no-op, since the region is evicted when it is unlocked
	}

	/**
	 * Lock the region until the bulk operation completes, just as an item is
	 * locked until its update completes. The lock is stored in the region.
	 */
	@Override
	@Nonnull
	public SoftLock lockRegion(@Nonnull SharedSessionContractImplementor session) {
		try {
			writeLock.lock();
			final long timestamp = nextTimestamp();
			final long timeout = timestamp + getTimeout();
			final var held = (SoftLockImpl) getStorageAccess().getFromCache( REGION_LOCK_KEY, session );
			// a lock which expired without being released is not shared
			final var lock =
					held == null || held.timeout < timestamp
							? new SoftLockImpl( timeout, uuid, nextLockId(), null )
							: held.lock( timeout, uuid, nextLockId() );
			getStorageAccess().putIntoCache( REGION_LOCK_KEY, lock, session );
			return lock;
		}
		finally {
			writeLock.unlock();
		}
	}

	/**
	 * Evict the region and release the lock. The released lock stays in the
	 * region, so that a transaction which began before the bulk operation
	 * completed stores nothing it loaded.
	 */
	@Override
	public void unlockRegion(@Nullable SoftLock lock, @Nonnull SharedSessionContractImplementor session) {
		try {
			writeLock.lock();
			final var held = (SoftLockImpl) getStorageAccess().getFromCache( REGION_LOCK_KEY, session );
			evictAll();
			final long timestamp = nextTimestamp();
			if ( held == null ) {
				// the lock was evicted, but the bulk operation is still recorded
				final var released = new SoftLockImpl( timestamp, uuid, nextLockId(), null );
				released.unlock( timestamp );
				getStorageAccess().putIntoCache( REGION_LOCK_KEY, released, session );
			}
			else {
				if ( held.isUnlockable( lock ) ) {
					held.unlock( timestamp );
				}
				getStorageAccess().putIntoCache( REGION_LOCK_KEY, held, session );
			}
		}
		finally {
			writeLock.unlock();
		}
	}

	/**
	 * While the region is locked, nothing is read from it and nothing loaded is
	 * stored in it. After it is unlocked, nothing loaded by a transaction which
	 * began earlier is stored in it.
	 */
	private boolean isRegionLocked(@Nonnull SharedSessionContractImplementor session, long txTimestamp) {
		final var lock = (Lockable) getStorageAccess().getFromCache( REGION_LOCK_KEY, session );
		return lock != null && !lock.isWriteable( txTimestamp, null, null );
	}

	/**
	 * Every other key in the region is generated by the {@code CacheKeysFactory}.
	 */
	private record RegionLockKey() implements Serializable {
	}

	/**
	 * Interface type implemented by all wrapper objects in the cache.
	 */
	public interface Lockable {

		/**
		 * Returns <code>true</code> if the enclosed value can be read by a transaction started at the given time.
		 */
		boolean isReadable(long txTimestamp);

		/**
		 * Returns <code>true</code> if the enclosed value can be replaced with one of the given version by a
		 * transaction started at the given time.
		 */
		boolean isWriteable(
				long txTimestamp,
				@Nullable Object version,
				@Nullable Comparator<Object> versionComparator);

		/**
		 * Returns the enclosed value.
		 */
		@Nullable
		Object getValue();

		/**
		 * Returns <code>true</code> if the given lock can be unlocked using the given SoftLock instance as a handle.
		 */
		boolean isUnlockable(@Nullable SoftLock lock);

		/**
		 * Locks this entry, stamping it with the UUID and lockId given, with the lock timeout occurring at the specified
		 * time.  The returned Lock object can be used to unlock the entry in the future.
		 */
		@Nonnull
		SoftLockImpl lock(long timeout, @Nonnull UUID uuid, long lockId);
	}

	/**
	 * Wrapper type representing unlocked items.
	 */
	public final static class Item implements Serializable, Lockable {
		@Serial
		private static final long serialVersionUID = 1L;
		private final Object value;
		private final Object version;
		// A load's transaction timestamp determines who can read the entry.
		// Its publication or the last invalidation can be later and limits writes.
		private final long timestamp;
		private final long writableAfter;

		/**
		 * Creates an unlocked item wrapping the given value with a version and creation timestamp.
		 */
		Item(@Nonnull Object value, @Nullable Object version, long timestamp) {
			this( value, version, timestamp, version == null ? timestamp : Long.MIN_VALUE );
		}

		private Item(@Nonnull Object value, @Nullable Object version, long timestamp, long writableAfter) {
			this.value = value;
			this.version = version;
			this.timestamp = timestamp;
			this.writableAfter = writableAfter;
		}

		@Override
		public boolean isReadable(long txTimestamp) {
			if ( L2CACHE_LOGGER.isTraceEnabled() ) {
				L2CACHE_LOGGER.checkingReadWriteItemReadability( timestamp, version, txTimestamp );
			}

			return txTimestamp > timestamp;
		}

		@Override
		public boolean isWriteable(
				long txTimestamp,
				@Nullable Object newVersion,
				@Nullable Comparator<Object> versionComparator) {
			if ( L2CACHE_LOGGER.isTraceEnabled() ) {
				L2CACHE_LOGGER.checkingReadWriteItemWriteability( timestamp, version, txTimestamp, newVersion );
			}

			return version != null && txTimestamp > writableAfter
				&& versionComparator.compare( version, newVersion ) < 0;
		}

		@Override
		@Nonnull
		public Object getValue() {
			return value;
		}

		@Override
		public boolean isUnlockable(@Nullable SoftLock lock) {
			return false;
		}

		@Override
		@Nonnull
		public SoftLockImpl lock(long timeout, @Nonnull UUID uuid, long lockId) {
			return new SoftLockImpl( timeout, uuid, lockId, version );
		}

		@Override
		public String toString() {
			return String.format(
					Locale.ROOT,
					"read-write Item(%s)",
					getValue()
			);
		}
	}

	/**
	 * Wrapper type representing locked items.
	 */
	public static class SoftLockImpl implements Serializable, Lockable, SoftLock {

		@Serial
		private static final long serialVersionUID = 2L;

		private final UUID sourceUuid;
		private final long lockId;
		private Object version;
		private Long refreshTransaction;

		private long timeout;
		private boolean concurrent;
		private int multiplicity = 1;
		private long unlockTimestamp;

		/**
		 * Creates a locked item with the given identifiers and object version.
		 */
		SoftLockImpl(long timeout, @Nonnull UUID sourceUuid, long lockId, @Nullable Object version) {
			this.timeout = timeout;
			this.lockId = lockId;
			this.version = version;
			this.sourceUuid = sourceUuid;
		}


		@Override
		public boolean isReadable(long txTimestamp) {
			return false;
		}

		@Override
		public boolean isWriteable(
				long txTimestamp,
				@Nullable Object newVersion,
				@Nullable Comparator<Object> versionComparator) {
			if ( L2CACHE_LOGGER.isTraceEnabled() ) {
				L2CACHE_LOGGER.checkingReadWriteLockWriteability(
						timeout,
						lockId,
						version,
						sourceUuid,
						multiplicity,
						unlockTimestamp,
						txTimestamp,
						newVersion
				);
			}

			if ( txTimestamp > timeout ) {
				// if timed-out - allow write
				return true;
			}
			if ( multiplicity > 0 ) {
				// if still locked - disallow write
				return false;
			}

			return version == null
					? txTimestamp > unlockTimestamp
					: versionComparator.compare( version, newVersion ) < 0;
		}

		@Override
		@Nullable
		public Object getValue() {
			return null;
		}

		@Override
		public boolean isUnlockable(@Nullable SoftLock lock) {
			return equals( lock );
		}

		@Override
		public boolean equals(Object other) {
			if ( other == this ) {
				return true;
			}
			else if ( other instanceof SoftLockImpl that ) {
				return this.lockId == that.lockId
					&& this.sourceUuid.equals( that.sourceUuid );
			}
			else {
				return false;
			}
		}

		@Override
		public int hashCode() {
			int hash = ( sourceUuid != null ? sourceUuid.hashCode() : 0 );
			int temp = (int) lockId;
			for ( int i = 1; i < Long.SIZE / Integer.SIZE; i++ ) {
				temp ^= ( lockId >>> ( i * Integer.SIZE ) );
			}
			return hash + temp;
		}

		/**
		 * Returns true if this Lock has been concurrently locked by more than one transaction.
		 */
		public boolean wasLockedConcurrently() {
			return concurrent;
		}

		@Override
		@Nonnull
		public SoftLockImpl lock(long timeout, @Nonnull UUID uuid, long lockId) {
			concurrent = true;
			multiplicity++;
			this.timeout = timeout;
			return this;
		}

		/**
		 * Unlocks this Lock, and timestamps the unlock event.
		 */
		public void unlock(long timestamp) {
			if ( --multiplicity == 0 ) {
				refreshTransaction = null;
				unlockTimestamp = timestamp;
			}
		}

		@Override
		public String toString() {
			return "Lock Source-UUID:" + sourceUuid + " Lock-ID:" + lockId;
		}
	}
}
