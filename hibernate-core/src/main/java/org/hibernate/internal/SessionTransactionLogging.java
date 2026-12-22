package org.hibernate.internal;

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

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Transaction joining and completion callbacks as seen by the session.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 505000, max = 505999)
@ValidIdRange(min = 505001, max = 505099)
@SubSystemLogging(
		name = SessionTransactionLogging.NAME,
		description = "Transaction joining and completion callbacks as seen by the session"
)
@Internal
public interface SessionTransactionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".session.transaction";

	SessionTransactionLogging SESSION_TRANSACTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionTransactionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = ERROR)
	@Message(id = 505001, value = "Exception in interceptor beforeTransactionCompletion()")
	void interceptorBeforeTransactionCompletionFailed(@Cause Throwable e);

	@LogMessage(level = ERROR)
	@Message(id = 505002, value = "Exception in interceptor afterTransactionCompletion()")
	void interceptorAfterTransactionCompletionFailed(@Cause Throwable e);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "After transaction completion processing (successful=%s, delayed=%s)")
	void afterTransactionCompletion(boolean successful, boolean delayed);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Before transaction completion processing")
	void beforeTransactionCompletion();
}
