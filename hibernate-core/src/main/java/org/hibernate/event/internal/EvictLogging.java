package org.hibernate.event.internal;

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

/// Evicting entities and their collections from the session.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 514000, max = 514999)
@ValidIdRange(min = 514001, max = 514099)
@SubSystemLogging(
		name = EvictLogging.NAME,
		description = "Evicting entities and their collections from the session"
)
@Internal
public interface EvictLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".lifecycle.evict";

	EvictLogging EVICT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			EvictLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Evicting %s")
	void evictingEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Evicting collection %s")
	void evictingCollection(String collectionInfo);
}
