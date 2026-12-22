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

/// Handling of multiple representations of the same entity during a merge.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 512100, max = 512199)
@ValidIdRange(min = 512101, max = 512199)
@SubSystemLogging(
		name = EntityCopyLogging.NAME,
		description = "Handling of multiple representations of the same entity during a merge"
)
@Internal
public interface EntityCopyLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".lifecycle.merge.copy";

	EntityCopyLogging ENTITY_COPY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			EntityCopyLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Configured EntityCopyObserver strategy: %s")
	void entityCopyObserverStrategyConfigured(String strategyName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Configured EntityCopyObserver is a custom implementation of type '%s'")
	void customEntityCopyObserverConfigured(String typeName);

	@LogMessage(level = TRACE)
	@Message(id = 512101, value = "More than one representation of the same persistent entity being merged: %s")
	void multipleEntityRepresentationsDetected(String infoString);

	@LogMessage(level = DEBUG)
	@Message(id = 512102, value = "Summary: number of %s entities with multiple representations merged: %d")
	void entityCopyMergeSummary(String entityName, int count);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "No entity copies merged")
	void noEntityCopiesMerged();

	@LogMessage(level = DEBUG)
	@Message(
			id = NONE,
			value = "Details: merged %d representations of the same entity %s being merged: %s; resulting managed entity: [%s]"
	)
	void entityCopyMergeDetails(int numberOfRepresentations, String entityInfo, String mergedEntitiesList, String managedEntityString);
}
