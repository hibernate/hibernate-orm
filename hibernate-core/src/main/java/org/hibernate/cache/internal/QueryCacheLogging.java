package org.hibernate.cache.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// The query caches, covering cached query results and the update timestamps cache.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 733000, max = 733999)
@SubSystemLogging(
		name = QueryCacheLogging.NAME,
		description = "The query caches, covering cached query results and the update timestamps cache"
)
@Internal
public interface QueryCacheLogging {
	String NAME = SubSystemLogging.BASE + ".cache.query";
}
