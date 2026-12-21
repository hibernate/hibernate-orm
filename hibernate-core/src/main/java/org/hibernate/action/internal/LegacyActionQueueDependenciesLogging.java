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
import java.util.Set;

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Inserts held back by the legacy action queue until the transient entities they depend on are resolved.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 606100, max = 606199)
@ValidIdRange(min = 606101, max = 606199)
@SubSystemLogging(
		name = LegacyActionQueueDependenciesLogging.NAME,
		description = "Inserts held back by the legacy action queue until the transient entities they depend on are resolved"
)
@Internal
public interface LegacyActionQueueDependenciesLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.queue.legacy.dependencies";

	LegacyActionQueueDependenciesLogging LEGACY_ACTION_QUEUE_DEPENDENCIES_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			LegacyActionQueueDependenciesLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Adding insert with non-nullable, transient entities; insert=[%s], dependencies=[%s]")
	void registeringUnresolvedInsert(Object insert, String dependenciesLoggableString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "No unresolved entity inserts that depended on [%s]")
	void noDependentUnresolvedInserts(String entityInfoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Unresolved inserts before resolving [%s]: [%s]")
	void unresolvedInsertsBeforeDependencyResolution(String entityInfoString, String unresolvedState);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving insert [%s] dependency on [%s]")
	void resolvingInsertDependency(String dependentInfo, String entityInfo);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolved final dependency of insert [%s] on [%s]")
	void finalInsertDependencyResolved(Object dependentAction, String entityInfo);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Unresolved inserts after resolving [%s]: [%s]")
	void unresolvedInsertsAfterDependencyResolution(String entityInfo, String unresolvedState);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "No entity insert actions have non-nullable, transient entity dependencies")
	void noUnresolvedInserts();

	@LogMessage(level = WARN)
	@Message(
			id = 606101,
			value = "Attempting to save one or more entities that have a non-nullable association with an unsaved transient entity.\nThe unsaved transient entity must be saved in an operation prior to saving these dependent entities.\n\tUnsaved transient entity: %s\n\tDependent entities: %s\n\tNon-nullable associations: %s"
	)
	void unableToResolveNonNullableTransientDependencies( String transientEntityString, Set<String> dependentEntityStrings, Set<String> nonNullableAssociationPaths);
}
