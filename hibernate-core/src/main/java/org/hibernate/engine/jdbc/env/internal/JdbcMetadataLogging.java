package org.hibernate.engine.jdbc.env.internal;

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
import java.sql.SQLException;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Access to JDBC database metadata, and the database and driver it reports.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 423000, max = 423999)
@ValidIdRange(min = 423001, max = 423099)
@SubSystemLogging(
		name = JdbcMetadataLogging.NAME,
		description = "Access to JDBC database metadata, and the database and driver it reports"
)
@Internal
public interface JdbcMetadataLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.metadata";

	JdbcMetadataLogging JDBC_METADATA_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JdbcMetadataLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 423001, value = "Could not obtain connection to query JDBC database metadata")
	void unableToObtainConnectionToQueryMetadata(@Cause Exception e);

	@LogMessage(level = WARN)
	@Message(id = 423002, value = "Could not obtain connection metadata: %s")
	void unableToObtainConnectionMetadata(SQLException error);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Database:\n\tname: %s\n\tversion: %s\n\tmajor: %s\n\tminor: %s")
	void databaseInfo(String name, String version, int major, int minor);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Driver:\n\tname: %s\n\tversion: %s\n\tmajor: %s\n\tminor: %s\n\tJDBC version: %s.%s")
	void driverInfo(String name, String version, int major, int minor, int jdbcMajor, int jdbcMinor);
}
