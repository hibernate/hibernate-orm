package org.hibernate.engine.jdbc.internal;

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

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// JDBC statement options, such as fetch size and query timeout.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 425000, max = 425999)
@ValidIdRange(min = 425001, max = 425099)
@SubSystemLogging(
		name = JdbcStatementLogging.NAME,
		description = "JDBC statement options, such as fetch size and query timeout"
)
@Internal
public interface JdbcStatementLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.statement";

	JdbcStatementLogging JDBC_STATEMENT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JdbcStatementLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "JDBC fetch size: %s")
	void statementFetchSize(int fetchSize);

	@LogMessage(level = DEBUG)
	@Message(id = 425001, value = "Low JDBC fetch size: %s (consider setting 'hibernate.jdbc.fetch_size')")
	void lowStatementFetchSize(int fetchSize);

	@LogMessage(level = WARN)
	@Message(id = 425002, value = "Low default JDBC fetch size: %s (consider setting 'hibernate.jdbc.fetch_size')")
	void lowDefaultFetchSize(int fetchSize);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Using default JDBC fetch size: %s")
	void usingDefaultFetchSize(int fetchSize);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Setting JDBC fetch size: %s")
	void settingFetchSize(int fetchSize);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Setting JDBC query timeout: %s")
	void settingQueryTimeout(int timeout);
}
