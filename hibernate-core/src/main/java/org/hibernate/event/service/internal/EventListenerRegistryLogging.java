package org.hibernate.event.service.internal;

import org.hibernate.Internal;
import org.hibernate.event.service.spi.DuplicationStrategy;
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

/// Registration of event listeners, including duplicates and post-commit listeners.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 521000, max = 521999)
@ValidIdRange(min = 521001, max = 521099)
@SubSystemLogging(
		name = EventListenerRegistryLogging.NAME,
		description = "Registration of event listeners, including duplicates and post-commit listeners"
)
@Internal
public interface EventListenerRegistryLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".event.listener";

	EventListenerRegistryLogging EVENT_LISTENER_REGISTRY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			EventListenerRegistryLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Checking incoming listener [`%s`] for match against existing listener [`%s`]")
	void checkingListenerMatch(Object listener, Object existingListener);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Found listener match between `%s` and `%s`")
	void listenerMatchFound(Object listener, Object existingListener);

	@LogMessage(level = TRACE)
	@Message(id = 521001, value = "Skipping listener registration (%s) : `%s`")
	void skippingListenerRegistration(DuplicationStrategy.Action action, Object listener);

	@LogMessage(level = TRACE)
	@Message(id = 521002, value = "Replacing listener registration (%s) : `%s` -> `%s`")
	void replacingListenerRegistration(DuplicationStrategy.Action action, Object existingListener, Object listener);

	@LogMessage(level = WARN)
	@Message(
			id = 521003,
			value = "Encountered event listener [%s] for post-commit event [%s] which did not implement the corresponding extended listener contract [%s]"
	)
	void listenerMissingPostCommitContract(String listenerClassName, String eventName, String contractName);
}
