package org.hibernate.context.internal;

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

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Resolution and lifecycle of the contextual current session.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 502000, max = 502999)
@ValidIdRange(min = 502001, max = 502099)
@SubSystemLogging(
		name = CurrentSessionLogging.NAME,
		description = "Resolution and lifecycle of the contextual current session"
)
@Internal
public interface CurrentSessionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".session.current";

	CurrentSessionLogging CURRENT_SESSION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CurrentSessionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 502001, value = "Session already bound on call to bind(); make sure you clean up your sessions")
	void sessionAlreadyBound();

	@LogMessage(level = DEBUG)
	@Message(id = 502002, value = "Unable to rollback transaction for orphaned session")
	void unableToRollBackOrphanedSessionTransaction(@Cause Throwable t);

	@LogMessage(level = DEBUG)
	@Message(id = 502003, value = "Unable to close orphaned session")
	void unableToCloseOrphanedSession(@Cause Throwable t);

	@LogMessage(level = DEBUG)
	@Message(id = 502004, value = "Unable to release generated current session on failed synchronization registration")
	void unableToCloseCurrentSessionAfterSynchronizationRegistrationFailure(@Cause Throwable t);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Allowing invocation [%s] to proceed to real session")
	void allowingSessionInvocation(String methodName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Allowing invocation [%s] to proceed to real (closed) session")
	void allowingInvocationOnClosedSession(String methodName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Allowing invocation [%s] to proceed to real (non-transacted) session")
	void allowingInvocationWithoutActiveTransaction(String methodName);
}
