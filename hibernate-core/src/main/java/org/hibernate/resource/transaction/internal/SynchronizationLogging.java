package org.hibernate.resource.transaction.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import jakarta.transaction.Synchronization;
import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Registration and notification of local transaction synchronizations.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 433000, max = 433999)
@ValidIdRange(min = 433001, max = 433099)
@SubSystemLogging(
		name = SynchronizationLogging.NAME,
		description = "Registration and notification of local transaction synchronizations"
)
@Internal
public interface SynchronizationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction.synchronization";

	SynchronizationLogging SYNCHRONIZATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SynchronizationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 433001, value = "Synchronization [%s] was already registered")
	void synchronizationAlreadyRegistered(Synchronization synchronization);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Notifying Synchronizations (before completion)")
	void notifyingSynchronizationsBeforeCompletion();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Notifying Synchronizations (after completion with status %s)")
	void notifyingSynchronizationsAfterCompletion(int status);

	@LogMessage(level = ERROR)
	@Message(id = 433002, value = "Exception calling user Synchronization [%s]")
	void synchronizationCallbackFailed(Synchronization synchronization, @Cause Throwable t);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Clearing local Synchronizations")
	void clearingSynchronizations();
}
