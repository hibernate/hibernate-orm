package org.hibernate.action.queue.internal;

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
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// The graph-based action queue.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 607000, max = 607999)
@ValidIdRange(min = 607001, max = 607099)
@SubSystemLogging(
		name = GraphActionQueueLogging.NAME,
		description = "The graph-based action queue"
)
@Internal
public interface GraphActionQueueLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.queue.graph";

	GraphActionQueueLogging GRAPH_ACTION_QUEUE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			GraphActionQueueLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 607001, value = "Custom MutationExecutorService [%s] is unused with the graph-based ActionQueue")
	void customMutationExecutorServiceUnused(String serviceClassName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Unscheduled deletion for entity %s")
	void entityDeletionUnscheduled(Object entity);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "executeActions: no pending actions to execute")
	void noPendingActionsToExecute();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "GraphBasedActionQueue.executeActions() - %d total actions")
	void executingQueuedActions(int totalActions);
}
