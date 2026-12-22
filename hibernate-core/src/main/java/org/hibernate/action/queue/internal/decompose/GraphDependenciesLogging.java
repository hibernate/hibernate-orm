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

/// Inserts deferred by the graph-based action queue until their dependencies are resolved.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 607200, max = 607299)
@ValidIdRange(min = 607201, max = 607299)
@SubSystemLogging(
		name = GraphDependenciesLogging.NAME,
		description = "Inserts deferred by the graph-based action queue until their dependencies are resolved"
)
@Internal
public interface GraphDependenciesLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.queue.graph.dependencies";

	GraphDependenciesLogging GRAPH_DEPENDENCIES_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			GraphDependenciesLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Excluding dependency on %s scheduled for insertion in this flush")
	void excludingDependencyScheduledForInsert(String entityClassName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deferring insert for %s due to unresolved dependencies")
	void deferringInsertWithUnresolvedDependencies(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Tracking unresolved insert for %s")
	void trackingUnresolvedInsert(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Unresolved insert dependency: %s@%s")
	void unresolvedInsertDependency(String entityClassName, int identityHashCode);
}
