package org.hibernate.internal;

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
import java.util.UUID;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Opening and closing sessions and stateless sessions, and session creation options.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 500000, max = 509999)
@ValidIdRange(min = 500001, max = 500099)
@SubSystemLogging(
		name = SessionLogging.NAME,
		description = "Opening and closing sessions and stateless sessions, and session creation options"
)
@Internal
public interface SessionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".session";

	SessionLogging SESSION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Opening session [tenant=%s]")
	void openingSession(Object tenantIdentifier);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Opening stateless session [tenant=%s]")
	void openingStatelessSession(Object tenantIdentifier);

	@LogMessage(level = WARN)
	@Message(id = 500001, value = "Property '%s' is not serializable, value won't be set")
	void ignoringNonSerializableSessionProperty(String propertyName);

	@LogMessage(level = WARN)
	@Message(
			id = 500002,
			value = "Closing session with pending after-transaction work, checking for bulk operations to clean up"
	)
	void checkingForBulkCleanupAtSessionClose();

	@LogMessage(level = WARN)
	@Message(id = 500003, value = "Closing JDBC coordinator with pending transaction completion actions")
	void closingJdbcCoordinatorWithPendingTransactionActions();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Already closed")
	void sessionAlreadyClosed();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Automatically closing child session")
	void automaticallyClosingChildSession();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Automatically closing session")
	void automaticallyClosingSession();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Clearing effective entity graph for subsequent select")
	void clearingEffectiveEntityGraph();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closing session [%s]")
	void closingSession(UUID sessionIdentifier);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Forcing-closing session since factory is already closed")
	void forcingSessionCloseAfterSessionFactoryClosure();

	@LogMessage(level = DEBUG)
	@Message(
			id = NONE,
			value = "Session creation specified 'autoJoinTransactions', which is invalid in conjunction with sharing JDBC connection between sessions; ignoring"
	)
	void ignoringAutoJoinTransactionsWithSharedConnection();

	@LogMessage(level = DEBUG)
	@Message(
			id = NONE,
			value = "Session creation specified a 'PhysicalConnectionHandlingMode', which is invalid in conjunction with sharing JDBC connection between sessions; ignoring"
	)
	void ignoringConnectionHandlingModeWithSharedConnection();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Opened Session [%s] at timestamp: %s")
	void sessionOpened(UUID sessionIdentifier, long timestamp);
}
