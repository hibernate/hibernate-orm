package org.hibernate.cache.internal;

import org.hibernate.Internal;
import org.hibernate.cache.CacheException;
import org.hibernate.cache.spi.access.AccessType;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;
import java.util.UUID;

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Reads from and writes to the entity, collection and natural id caches, including locking of cache items.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 731000, max = 731999)
@ValidIdRange(min = 731001, max = 731099)
@SubSystemLogging(
		name = CacheAccessLogging.NAME,
		description = "Reads from and writes to the entity, collection and natural id caches, including locking of cache items",
		related = { SubSystemLogging.BASE + ".loader.entity", SubSystemLogging.BASE + ".loader.collection" }
)
@Internal
public interface CacheAccessLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".cache.access";

	CacheAccessLogging CACHE_ACCESS_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CacheAccessLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 731001, value = "Read-only caching was requested for mutable entity [%s]")
	void readOnlyCachingRequestedForMutableEntity(String entity);

	@LogMessage(level = WARN)
	@Message(id = 731002, value = "Read-only caching was requested for entity [%s] with mutable natural id")
	void readOnlyCachingRequestedForMutableNaturalId(String entity);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Getting cached data from region ['%s' (%s)] by key [%s]")
	void gettingCachedData(String regionName, AccessType accessType, Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Cache miss: region = '%s', key = '%s'")
	void cacheMiss(String regionName, Object key);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Checking readability of read-write cache item [timestamp='%s', version='%s'] : txTimestamp='%s'"
	)
	void checkingReadWriteItemReadability(long timestamp, Object version, long txTimestamp);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Cache hit: region = '%s', key = '%s'")
	void cacheHit(String regionName, Object key);

	@LogMessage(level = TRACE)
	@Message(id = 731003, value = "Cache hit, but item is unreadable/invalid: region = '%s', key = '%s'")
	void cachedItemUnreadable(String regionName, Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Caching data from load [region='%s' (%s)] : key[%s] -> value[%s]")
	void cachingDataFromLoad(String regionName, AccessType accessType, Object key, Object value);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Cache put-from-load skipped due to minimal-put [region='%s' (%s), key='%s']")
	void cachePutFromLoadSkippedDueToMinimalPut(String regionName, AccessType accessType, Object key);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Checking writeability of read-write cache item [timestamp='%s', version='%s'] : txTimestamp='%s', newVersion='%s'"
	)
	void checkingReadWriteItemWritability(long timestamp, Object version, long txTimestamp, Object newVersion);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Checking writeability of read-write cache lock [timeout='%s', lockId='%s', version='%s', sourceUuid=%s, multiplicity='%s', unlockTimestamp='%s'] : txTimestamp='%s', newVersion='%s'"
	)
	void checkingReadWriteLockWritability( long timeout, long lockId, Object version, UUID sourceUuid, int multiplicity, long unlockTimestamp, long txTimestamp, Object newVersion);

	@LogMessage(level = TRACE)
	@Message(
			id = 731004,
			value = "Cache put-from-load [region='%s' (%s), key='%s', value='%s'] failed due to being non-writable"
	)
	void cachePutFromLoadRejectedForNonWritableItem(String regionName, AccessType accessType, Object key, Object value);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Locking cache item [region='%s' (%s)] : '%s' (timeout=%s, version=%s)")
	void lockingCacheItem(String regionName, AccessType accessType, Object key, long timeout, Object version);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Unlocking cache item [region='%s' (%s)] : %s")
	void unlockingCacheItem(String regionName, AccessType accessType, Object key);

	@LogMessage(level = INFO)
	@Message(
			id = 731005,
			value = "A soft-locked cache entry in region [%s] with key [%s] was expired by the underlying cache. If this happens regularly, consider increasing the cache timeouts and/or capacity limits."
	)
	void softLockedCacheEntryExpired(String regionName, Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Cached entry expired: %s")
	void cachedEntryExpired(Object key);

	@LogMessage(level = ERROR)
	@Message(id = 731006, value = "Cache failure in an after-transaction completion callback")
	void cacheFailureDuringTransactionCompletion(@Cause CacheException ce);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Clearing cache data map [region='%s']")
	void clearingCacheDataMap(String regionName);
}
