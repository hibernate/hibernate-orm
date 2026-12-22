package org.hibernate.engine.jdbc.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.Pos;
import org.jboss.logging.annotations.ValidIdRange;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import java.lang.invoke.MethodHandles;
import java.sql.SQLException;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.WARN;

/// Error code and SQL state of each SQLWarning reported by the JDBC driver.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 427000, max = 427999)
@ValidIdRange(min = 427001, max = 427099)
@SubSystemLogging(
		name = JdbcWarningLogging.NAME,
		description = "Error code and SQL state of each SQLWarning reported by the JDBC driver"
)
@Internal
public interface JdbcWarningLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.warn";

	JdbcWarningLogging JDBC_WARNING_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JdbcWarningLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 427001, value = "ErrorCode: %s, SQLState: %s")
	void sqlWarningCodeAndState(@Pos(1) int errorCode, @Pos(2) @Nullable String sqlState);

	@LogMessage(level = DEBUG)
	@Message(id = 427002, value = "Could not log SQL warnings")
	void unableToHandleSqlWarnings(@Cause @Nonnull SQLException sqle);

	@LogMessage(level = WARN)
	@Message(id = 427003, value = "Unable to log SQLWarnings: %s")
	void unableToRetrieveStatementWarnings(SQLException sqle);

	@LogMessage(level = DEBUG)
	@Message(id = 427004, value = "Could not clear SQL warnings")
	void unableToClearSqlWarnings(@Cause @Nonnull SQLException sqle);
}
