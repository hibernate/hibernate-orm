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

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Ordering of planned operations by the graph-based action queue.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 607300, max = 607399)
@ValidIdRange(min = 607301, max = 607399)
@SubSystemLogging(
		name = GraphOrderingLogging.NAME,
		description = "Ordering of planned operations by the graph-based action queue"
)
@Internal
public interface GraphOrderingLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.queue.graph.ordering";

	GraphOrderingLogging GRAPH_ORDERING_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			GraphOrderingLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Skipping dependency graph construction")
	void skippingDependencyGraphConstruction();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Building dependency graph")
	void buildingDependencyGraph();
}
