package org.hibernate.internal.log;

import org.hibernate.Internal;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.INFO;

/// Startup banner and summary of the database connection.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 200000, max = 204999)
@ValidIdRange(min = 200001, max = 200099)
@SubSystemLogging(
		name = InfoLogging.NAME,
		description = "Startup banner and summary of the database connection"
)
@Internal
public interface InfoLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".info";

	InfoLogging INFO_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			InfoLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 200001, value = "Hibernate ORM core version %s")
	void hibernateVersion(String versionString);

	@LogMessage(level = INFO)
	@Message(id = 200002, value = "Database info:\n%s")
	void databaseConnectionInfo(String databaseConnectionInfo);
}
