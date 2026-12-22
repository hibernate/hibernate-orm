package org.hibernate.cache.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// The second-level cache, covering cache access, eviction, regions and the query caches.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 730000, max = 739999)
@SubSystemLogging(
		name = CacheLogging.NAME,
		description = "The second-level cache, covering cache access, eviction, regions and the query caches"
)
@Internal
public interface CacheLogging {
	String NAME = SubSystemLogging.BASE + ".cache";
}
