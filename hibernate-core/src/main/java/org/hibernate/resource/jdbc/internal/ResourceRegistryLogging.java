package org.hibernate.resource.jdbc.internal;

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
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Registration and release of JDBC statements, result sets and LOBs.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 424200, max = 424299)
@ValidIdRange(min = 424201, max = 424299)
@SubSystemLogging(
		name = ResourceRegistryLogging.NAME,
		description = "Registration and release of JDBC statements, result sets and LOBs"
)
@Internal
public interface ResourceRegistryLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.resource.registry";

	ResourceRegistryLogging RESOURCE_REGISTRY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ResourceRegistryLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registering statement [%s]")
	void registeringStatement(Statement statement);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registering result set [%s]")
	void registeringResultSet(ResultSet resultSet);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Statement was not registered during result set tracking")
	void unregisteredStatementDuringResultSetTracking();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Releasing registered JDBC resources")
	void releasingJdbcResources();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Releasing result set [%s]")
	void releasingResultSet(ResultSet resultSet);

	@LogMessage(level = WARN)
	@Message(id = 424201, value = "ResultSet had no statement associated with it, but was not yet registered")
	void unregisteredResultSetWithoutStatement();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closing result set [%s]")
	void closingResultSet(ResultSet resultSet);

	@LogMessage(level = DEBUG)
	@Message(id = 424202, value = "Unable to release JDBC result set [%s]")
	void unableToReleaseResultSet(String message);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Releasing statement [%s]")
	void releasingStatement(Statement statement);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Statement was not registered at release")
	void unregisteredStatementOnRelease();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closing JDBC statement [%s]")
	void closingStatement(Statement statement);

	@LogMessage(level = DEBUG)
	@Message(id = 424203, value = "Exception clearing maxRows or queryTimeout for JDBC Statement [%s]")
	void unableToResetMaxRowsOrQueryTimeout(String message);

	@LogMessage(level = DEBUG)
	@Message(id = 424204, value = "Unable to release JDBC statement [%s]")
	void unableToReleaseStatement(String message);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Request to release '%s', but none have ever been registered")
	void noRegisteredLobs(String lobType);

	@LogMessage(level = DEBUG)
	@Message(id = 424205, value = "Unable to free '%s' reference [%s]")
	void unableToFreeLob(String lobType, String message);
}
