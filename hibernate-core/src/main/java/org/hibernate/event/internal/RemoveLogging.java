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

/// Removing entities, including orphans and detached instances.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 515000, max = 515999)
@ValidIdRange(min = 515001, max = 515099)
@SubSystemLogging(
		name = RemoveLogging.NAME,
		description = "Removing entities, including orphans and detached instances"
)
@Internal
public interface RemoveLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".lifecycle.remove";

	RemoveLogging REMOVE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			RemoveLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Entity being removed is not associated with the current session")
	void removalTargetNotAssociatedWithSession();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Handling transient entity in delete processing")
	void processingTransientEntityRemoval();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Already handled transient entity; skipping")
	void transientEntityAlreadyProcessed();

	@LogMessage(level = DEBUG)
	@Message(
			id = 515001,
			value = "Flushing and evicting managed instance of type [%s] before removing detached instance with same id"
	)
	void flushingBeforeDetachedEntityRemoval(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deleting a persistent instance")
	void processingPersistentEntityRemoval();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Persistent instance was already deleted or scheduled for deletion")
	void entityAlreadyDeletedOrScheduledForDeletion();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deleting %s")
	void deletingEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "%s remove orphan before updates: [%s]")
	void orphanRemovalBeforeUpdates(String timing, String entityInfo);
}
