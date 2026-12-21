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

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Entity state transitions, covering persist, merge, refresh, evict and remove, and the transient-or-detached decision.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 510000, max = 519999)
@ValidIdRange(min = 510001, max = 510099)
@SubSystemLogging(
		name = LifecycleLogging.NAME,
		description = "Entity state transitions, covering persist, merge, refresh, evict and remove, and the transient-or-detached decision"
)
@Internal
public interface LifecycleLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".lifecycle";

	LifecycleLogging LIFECYCLE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			LifecycleLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Ignoring persistent instance %s")
	void ignoringPersistentInstance(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Generated identifier [%s] using generator '%s'")
	void entityIdentifierGenerated(String loggableString, String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Persisting %s")
	void persistingEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Identifier unsaved-value [%s]")
	void idUnsavedValue(Object value);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Identifier unsaved-value strategy %s")
	void idUnsavedValueStrategy(String strategy);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Version unsaved-value [%s]")
	void versionUnsavedValue(Object value);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Version unsaved-value strategy %s")
	void versionUnsavedValueStrategy(String strategy);
}
