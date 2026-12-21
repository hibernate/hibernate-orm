package org.hibernate.resource.transaction.backend.jta.internal.synchronization;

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

/// Registration of the JTA Synchronization and its completion callbacks.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 431300, max = 431399)
@ValidIdRange(min = 431301, max = 431399)
@SubSystemLogging(
		name = JtaSynchronizationLogging.NAME,
		description = "Registration of the JTA Synchronization and its completion callbacks"
)
@Internal
public interface JtaSynchronizationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction.jta.synchronization";

	JtaSynchronizationLogging JTA_SYNCHRONIZATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JtaSynchronizationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "JTA platform says we cannot currently register synchronization; skipping")
	void skippingSynchronizationRegistration();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Hibernate RegisteredSynchronization successfully registered with JTA platform")
	void jtaSynchronizationRegistered();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registered JTA Synchronization: beforeCompletion()")
	void registeredSynchronizationBeforeCompletion();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Synchronization coordinator: beforeCompletion()")
	void synchronizationCoordinatorBeforeCompletion();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Notifying JTA transaction observers before completion")
	void notifyingJtaObserversBeforeCompletion();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registered JTA Synchronization: afterCompletion(%s)")
	void registeredSynchronizationAfterCompletion(int status);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Synchronization coordinator: afterCompletion(status=%s)")
	void synchronizationCoordinatorAfterCompletion(int status);

	@LogMessage(level = WARN)
	@Message(
			id = 431301,
			value = "Transaction afterCompletion called by a background thread; delaying afterCompletion processing until the original thread can handle it. [status=%s]"
	)
	void deferringRollbackCompletionFromBackgroundThread(int status);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Synchronization coordinator: doAfterCompletion(successful=%s, delayed=%s)")
	void processingSynchronizationAfterCompletion(boolean successful, boolean delayed);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Notifying JTA transaction observers after completion")
	void notifyingJtaObserversAfterCompletion();
}
