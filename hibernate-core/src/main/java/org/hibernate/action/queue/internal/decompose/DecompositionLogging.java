package org.hibernate.action.queue.internal.decompose;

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

/// Decomposition of actions into planned operations by the graph-based action queue.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 607100, max = 607199)
@ValidIdRange(min = 607101, max = 607199)
@SubSystemLogging(
		name = DecompositionLogging.NAME,
		description = "Decomposition of actions into planned operations by the graph-based action queue"
)
@Internal
public interface DecompositionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.queue.graph.decomposition";

	DecompositionLogging DECOMPOSITION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			DecompositionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting flush decomposition with %d insert targets and %d delete targets")
	void startingFlushDecomposition(int insertCount, int deleteCount);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Preparing to decompose insert for %s")
	void preparingInsertDecomposition(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Decomposing insert for %s with no unresolved dependencies")
	void decomposingResolvedInsert(String entityName);
}
