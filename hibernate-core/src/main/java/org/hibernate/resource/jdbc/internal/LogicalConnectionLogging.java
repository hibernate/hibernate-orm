package org.hibernate.resource.jdbc.internal;

import org.hibernate.ConnectionReleaseMode;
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

import static org.hibernate.cfg.JdbcSettings.CONNECTION_PROVIDER_DISABLES_AUTOCOMMIT;
import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Acquisition, release and closing of the JDBC connection held by a session.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 424100, max = 424199)
@ValidIdRange(min = 424101, max = 424199)
@SubSystemLogging(
		name = LogicalConnectionLogging.NAME,
		description = "Acquisition, release and closing of the JDBC connection held by a session"
)
@Internal
public interface LogicalConnectionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.resource.connection";

	LogicalConnectionLogging LOGICAL_CONNECTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			LogicalConnectionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(
			id = 424101,
			value = "'" + CONNECTION_PROVIDER_DISABLES_AUTOCOMMIT + "' was enabled. This setting should only be enabled when JDBC Connections"
					+ " obtained by Hibernate from the ConnectionProvider have auto-commit disabled. Enabling this setting"
					+ " when connections have auto-commit enabled leads to execution of SQL operations outside of any"
					+ " JDBC transaction."
	)
	void providerDisablesAutoCommitSettingEnabled();

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Reconnecting the same connection that is already connected; should this connection have been disconnected?"
	)
	void reconnectingWithSameConnection();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Manually reconnected logical connection")
	void logicalConnectionManuallyReconnected();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Statement execution complete (connection release mode %s) in JdbcCoordinator @%s")
	void statementExecutionCompleted(ConnectionReleaseMode connectionReleaseMode, int hashCode);

	@LogMessage(level = DEBUG)
	@Message(id = 424102, value = "Skipping aggressive release in AFTER_STATEMENT mode (%s)")
	void skippingAggressiveConnectionRelease(String reason);

	@LogMessage(level = TRACE)
	@Message(
			id = 424103,
			value = "Skipping aggressive release of JDBC connection @%s from 'afterStatement' due to held resources"
	)
	void skippingConnectionReleaseWithRegisteredResources(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initiating release of JDBC connection @%s from 'afterStatement'")
	void releasingConnectionAfterStatement(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initiating release of JDBC connection @%s from 'beforeTransactionCompletion'")
	void releasingConnectionBeforeTransactionCompletion(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initiating release of JDBC connection @%s from 'afterTransaction'")
	void releasingConnectionAfterTransaction(int hashCode);

	@LogMessage(level = WARN)
	@Message(id = 424104, value = "Error before releasing JDBC connection @%s")
	void beforeReleaseConnectionCallbackFailed(int hashCode, @Cause Throwable e);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closing logical connection")
	void closingLogicalConnection();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closing logical connection @%s")
	void closingLogicalConnection(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closed logical connection")
	void logicalConnectionClosed();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closed logical connection @%s")
	void logicalConnectionClosed(int hashCode);
}
