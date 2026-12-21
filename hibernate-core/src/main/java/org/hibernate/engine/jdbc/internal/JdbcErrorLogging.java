package org.hibernate.engine.jdbc.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.Pos;
import org.jboss.logging.annotations.ValidIdRange;

import jakarta.annotation.Nullable;
import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.WARN;

/// Error code and SQL state of each SQLException reported by the JDBC driver.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 426000, max = 426999)
@ValidIdRange(min = 426001, max = 426099)
@SubSystemLogging(
		name = JdbcErrorLogging.NAME,
		description = "Error code and SQL state of each SQLException reported by the JDBC driver"
)
@Internal
public interface JdbcErrorLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.error";

	JdbcErrorLogging JDBC_ERROR_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JdbcErrorLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 426001, value = "ErrorCode: %s, SQLState: %s")
	void sqlErrorCodeAndState(@Pos(1) int errorCode, @Pos(2) @Nullable String sqlState);
}
