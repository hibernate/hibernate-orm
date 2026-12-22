package org.hibernate.cache.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Eviction of cached data, whether requested or automatic.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 732000, max = 732999)
@ValidIdRange(min = 732001, max = 732099)
@SubSystemLogging(
		name = CacheEvictionLogging.NAME,
		description = "Eviction of cached data, whether requested or automatic"
)
@Internal
public interface CacheEvictionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".cache.eviction";

	CacheEvictionLogging CACHE_EVICTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CacheEvictionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Evicting entity cache entry %s")
	void evictingEntityCacheEntry(String entityInfo);

	@LogMessage(level = TRACE)
	@Message(id = 732001, value = "Evicting entity cache region for role %s")
	void evictingEntityCacheRegionForRole(String role);

	@LogMessage(level = TRACE)
	@Message(id = 732002, value = "Evicting natural id cache region for role %s")
	void evictingNaturalIdCacheRegionForRole(String role);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Evicting collection cache entry %s")
	void evictingCollectionCacheEntry(String collectionInfo);

	@LogMessage(level = TRACE)
	@Message(id = 732003, value = "Evicting collection cache region for role %s")
	void evictingCollectionCacheRegionForRole(String role);

	@LogMessage(level = TRACE)
	@Message(
			id = 732004,
			value = "Auto-evicting collection cache entry %s (since 'hibernate.cache.auto_evict_collection_cache' is enabled)"
	)
	void autoEvictingCollectionCacheEntry(String collectionInfo);

	@LogMessage(level = TRACE)
	@Message(
			id = 732005,
			value = "Locking collection cache region for role %s for automatic eviction (since 'hibernate.cache.auto_evict_collection_cache' is enabled)"
	)
	void lockingCollectionCacheRegionForAutoEviction(String collectionRole);

	@LogMessage(level = TRACE)
	@Message(id = 732006, value = "Evicting query cache region: %s")
	void evictingQueryCacheRegion(String regionName);

	@LogMessage(level = TRACE)
	@Message(id = 732007, value = "Evicting cache of all query regions")
	void evictingAllQueryCacheRegions();
}
