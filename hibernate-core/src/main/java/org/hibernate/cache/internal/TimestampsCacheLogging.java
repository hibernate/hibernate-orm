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

/// The update timestamps cache used to decide whether cached query results are stale.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 733200, max = 733299)
@ValidIdRange(min = 733201, max = 733299)
@SubSystemLogging(
		name = TimestampsCacheLogging.NAME,
		description = "The update timestamps cache used to decide whether cached query results are stale"
)
@Internal
public interface TimestampsCacheLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".cache.query.timestamps";

	TimestampsCacheLogging TIMESTAMPS_CACHE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			TimestampsCacheLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Pre-invalidating space [%s], timestamp: %s")
	void preInvalidatingQuerySpace(String space, Long timestamp);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Invalidating space [%s], timestamp: %s")
	void invalidatingQuerySpace(String space, Long timestamp);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "[%s] last update timestamp: %s, result set timestamp: %s")
	void querySpaceTimestamps(String space, Long lastUpdate, Long timestamp);
}
