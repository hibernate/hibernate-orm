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

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Queueing and execution of entity and collection actions, common to both action queue implementations.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 605000, max = 609999)
@ValidIdRange(min = 605001, max = 605099)
@SubSystemLogging(
		name = ActionQueueLogging.NAME,
		description = "Queueing and execution of entity and collection actions, common to both action queue implementations"
)
@Internal
public interface ActionQueueLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.queue";

	ActionQueueLogging ACTION_QUEUE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ActionQueueLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Using %s ActionQueue implementation")
	void usingActionQueue(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Adding an EntityInsertAction for entity of type [%s]")
	void addingEntityInsertAction(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Adding an EntityIdentityInsertAction for entity of type [%s]")
	void addingEntityIdentityInsertAction(String entityName);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Executing inserts before finding non-nullable transient entities for early insert: [%s]"
	)
	void executingInsertsBeforeEarlyInsertDependencyCheck(Object insertAction);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Executing identity insert immediately")
	void executingIdentityInsertImmediately();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Adding resolved non-early insert action.")
	void addingResolvedNonEarlyInsertAction();

	@LogMessage(level = TRACE)
	@Message(id = 605001, value = "Changes must be flushed to space: %s")
	void querySpaceRequiresFlush(Object space);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Serializing action queue")
	void serializingActionQueue();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting serialization of [%s] unresolved insert entries")
	void serializingUnresolvedInsertEntries(int queueSize);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deserializing action queue")
	void deserializingActionQueue();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting deserialization of [%s] unresolved insert entries")
	void deserializingUnresolvedInsertEntries(int queueSize);
}
