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

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// JDBC coordination, covering batching, statements, LOBs, metadata, resources, errors and warnings.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 420000, max = 429999)
@ValidIdRange(min = 420001, max = 420099)
@SubSystemLogging(
		name = JdbcLogging.NAME,
		description = "JDBC coordination, covering batching, statements, LOBs, metadata, resources, errors and warnings"
)
@Internal
public interface JdbcLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc";

	JdbcLogging JDBC_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JdbcLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Created JdbcCoordinator @%s")
	void jdbcCoordinatorCreated(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Transaction after begin in JdbcCoordinator @%s")
	void jdbcCoordinatorAfterTransactionBegin(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Current timestamp retrieved from database: %s (nanos=%s, time=%s)")
	void currentTimestampRetrievedFromDatabase(Object timestamp, int nanos, long time);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Transaction before completion in JdbcCoordinator @%s")
	void jdbcCoordinatorBeforeTransactionCompletion(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Transaction after %s completion in JdbcCoordinator @%s")
	void jdbcCoordinatorAfterTransactionCompletion(String completionStatus, int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Closing JdbcCoordinator @%s")
	void closingJdbcCoordinator(int hashCode);
}
