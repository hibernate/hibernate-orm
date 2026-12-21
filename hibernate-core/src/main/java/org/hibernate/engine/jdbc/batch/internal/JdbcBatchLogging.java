package org.hibernate.engine.jdbc.batch.internal;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// JDBC statement batching, including batch creation, additions, execution and release.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 421000, max = 421999)
@ValidIdRange(min = 421001, max = 421099)
@SubSystemLogging(
		name = JdbcBatchLogging.NAME,
		description = "JDBC statement batching, including batch creation, additions, execution and release"
)
@Internal
public interface JdbcBatchLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.batch";

	JdbcBatchLogging JDBC_BATCH_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JdbcBatchLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 421001, value = "Automatic JDBC statement batching enabled (maximum batch size %s)")
	void jdbcBatchingEnabled(int batchSize);

	@LogMessage(level = WARN)
	@Message(
			id = 421002,
			value = "JDBC driver did not return the expected number of row counts (%s) - expected %s, but received %s"
	)
	void unexpectedBatchResultCount(String tableName, int expected, int actual);

	@LogMessage(level = INFO)
	@Message(id = 421003, value = "JDBC batch still contained JDBC statements on release")
	void batchContainedStatementsOnRelease();

	@LogMessage(level = WARN)
	@Message(id = 421004, value = "Unable to release JDBC batch statement")
	void unableToReleaseBatchStatement();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Closing unreleased batch in JdbcCoordinator @%s")
	void closingUnreleasedBatch(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Created JDBC batch (%s) - [%s]")
	void jdbcBatchCreated(int batchSize, String batchKey);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Adding to JDBC batch (%s / %s) - [%s]")
	void addingToBatch(int batchPosition, int batchSize, String batchKey);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Executing JDBC batch (%s / %s) - [%s]")
	void executingBatch(int batchPosition, int batchSize, String batchKey);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Conditionally executing JDBC batch - [%s]")
	void conditionallyExecutingBatch(String batchKey);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Aborting JDBC batch - [%s]")
	void abortingBatch(String batchKey);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Using standard JDBC batch builder")
	void usingStandardBatchBuilder();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "No statements to execute in JDBC batch - [%s]")
	void noBatchStatementsToExecute(String batchKey);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "PreparedStatementDetails did not contain PreparedStatement on releaseStatements: %s")
	void missingPreparedStatementOnRelease(String sqlString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Batch update succeeded with unknown row count at position %s")
	void batchUpdateRowCountUnknown(int batchPosition);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Retrying partially failed JDBC batch - [%s]")
	void retryingBatch(String batchKey);
}
