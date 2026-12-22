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

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Flush processing, covering entity and collection flushing and the action queue.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 600000, max = 609999)
@ValidIdRange(min = 600001, max = 600099)
@SubSystemLogging(
		name = FlushLogging.NAME,
		description = "Flush processing, covering entity and collection flushing and the action queue"
)
@Internal
public interface FlushLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush";

	FlushLogging FLUSH_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			FlushLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Executing flush")
	void executingFlush();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Flushing session")
	void preparingSessionFlush();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Processing flush-time cascades")
	void processingFlushTimeCascades();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Flushing entities and processing referenced collections")
	void flushingEntitiesAndProcessingReferencedCollections();

	@LogMessage(level = DEBUG)
	@Message(
			id = 600001,
			value = "Queued entity actions: %s insertions, %s updates, %s deletions (%s managed entities)"
	)
	void queuedEntityActionsSummary(int insertions, int updates, int deletions, int objects);

	@LogMessage(level = DEBUG)
	@Message(
			id = 600002,
			value = "Queued collection actions: %s (re)creations, %s updates, %s removals (%s collection entries)"
	)
	void queuedCollectionActionsSummary(int recreations, int updates, int removals, int collections);

	@LogMessage(level = TRACE)
	@Message(id = 600003, value = "Need to execute flush")
	void autoFlushRequired();

	@LogMessage(level = TRACE)
	@Message(id = 600004, value = "No need to execute flush")
	void autoFlushNotRequired();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Post flush")
	void startingPostFlushProcessing();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Automatically flushing child session")
	void automaticallyFlushingChildSession();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Automatically flushing session")
	void automaticallyFlushingSession();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Flushing to force deletion of re-saved object: %s")
	void flushingToForceEntityDeletion(String entityInfo);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Skipping auto-flush since the session is closed")
	void skippingAutoFlushForClosedSession();
}
