package org.hibernate.engine.jdbc.connections.internal;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Obtaining and releasing connections outside the session, such as isolated work and schema tooling.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 401000, max = 401999)
@ValidIdRange(min = 401001, max = 401099)
@SubSystemLogging(
		name = ConnectionAccessLogging.NAME,
		description = "Obtaining and releasing connections outside the session, such as isolated work and schema tooling"
)
@Internal
public interface ConnectionAccessLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".connections.access";

	ConnectionAccessLogging CONNECTION_ACCESS_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ConnectionAccessLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "AutoCommit was initially %s")
	void initialAutoCommitState(boolean wasInitiallyAutoCommit);

	@LogMessage(level = TRACE)
	@Message(
			id = 401001,
			value = "Connection obtained from JdbcConnectionAccess for (non-JTA) DDL execution was not in auto-commit mode; the Connection 'local transaction' will be committed and the Connection will be set into auto-commit mode."
	)
	void committingLocalTransactionForNonJtaDdl();

	@LogMessage(level = INFO)
	@Message(id = 401002, value = "Unable to roll back isolated connection on exception ")
	void unableToRollBackIsolatedConnection(@Cause Exception ignored);

	@LogMessage(level = TRACE)
	@Message(id = 401003, value = "Unable to reset connection back to auto-commit disabled")
	void unableToRestoreDisabledAutoCommit(@Cause Exception ignored);

	@LogMessage(level = TRACE)
	@Message(id = 401004, value = "Unable to reset connection back to auto-commit enabled")
	void unableToRestoreEnabledAutoCommit(@Cause Exception ignored);

	@LogMessage(level = INFO)
	@Message(id = 401005, value = "Unable to release isolated connection")
	void unableToReleaseIsolatedConnection(@Cause Throwable ignored);

	@LogMessage(level = DEBUG)
	@Message(id = 401006, value = "Unable to release connection")
	void unableToReleaseConnection(@Cause Exception ignored);
}
