package org.hibernate.action.internal;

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
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// The legacy action queue.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 606000, max = 606999)
@ValidIdRange(min = 606001, max = 606099)
@SubSystemLogging(
		name = LegacyActionQueueLogging.NAME,
		description = "The legacy action queue"
)
@Internal
public interface LegacyActionQueueLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.queue.legacy";

	LegacyActionQueueLogging LEGACY_ACTION_QUEUE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			LegacyActionQueueLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Adding insert with no non-nullable, transient entities: [%s]")
	void addingInsertWithoutRequiredTransientDependencies(Object insertAction);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Executing insertions before resolved early insert")
	void executingInsertsBeforeResolvedEarlyInsert();

	@LogMessage(level = WARN)
	@Message(id = 606001, value = "Unable to sort all %s insert actions (possible circular entity relationship)")
	void unableToSortInsertActions(int count);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deserialized [%s] entries")
	void actionQueueEntriesDeserialized(int count);
}
