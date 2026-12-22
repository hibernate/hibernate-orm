package org.hibernate.query.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// Query plans, covering the query plan cache.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 703000, max = 703999)
@SubSystemLogging(
		name = QueryPlanLogging.NAME,
		description = "Query plans, covering the query plan cache"
)
@Internal
public interface QueryPlanLogging {
	String NAME = SubSystemLogging.BASE + ".query.plan";
}
