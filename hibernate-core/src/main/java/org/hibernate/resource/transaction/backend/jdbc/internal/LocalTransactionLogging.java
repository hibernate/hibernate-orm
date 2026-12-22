package org.hibernate.resource.transaction.backend.jdbc.internal;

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
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Resource-local transactions on the JDBC connection, including auto-commit handling.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 432000, max = 432999)
@ValidIdRange(min = 432001, max = 432099)
@SubSystemLogging(
		name = LocalTransactionLogging.NAME,
		description = "Resource-local transactions on the JDBC connection, including auto-commit handling"
)
@Internal
public interface LocalTransactionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction.local";

	LocalTransactionLogging LOCAL_TRANSACTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			LocalTransactionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 432001, value = "Called joinTransaction() on a non-JTA EntityManager (ignoring)")
	void ignoringJoinTransactionOnNonJtaEntityManager();

	@LogMessage(level = DEBUG)
	@Message(
			id = 432002,
			value = "Unable to ascertain initial auto-commit state of provided connection; assuming auto-commit"
	)
	void unableToDetermineInitialAutoCommit();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Preparing to begin transaction via JDBC Connection.setAutoCommit(false)")
	void disablingAutoCommitForTransaction();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Transaction begun via JDBC Connection.setAutoCommit(false)")
	void autoCommitDisabledForTransaction();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Notifying resource-local transaction observers after begin")
	void notifyingResourceLocalObserversAfterBegin();

	@LogMessage(level = TRACE)
	@Message(id = 432003, value = "JDBC transaction marked for rollback only (exception provided for stack trace)")
	void jdbcTransactionMarkedRollbackOnly(@Cause Throwable stackTraceHolder);

	@LogMessage(level = TRACE)
	@Message(id = 432004, value = "On commit, transaction was marked for rollback only, rolling back")
	void rollingBackInsteadOfCommitting();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Notifying resource-local transaction observers before completion")
	void notifyingResourceLocalObserversBeforeCompletion();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Preparing to commit transaction via JDBC Connection.commit()")
	void committingJdbcTransaction();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Transaction committed via JDBC Connection.commit()")
	void jdbcTransactionCommitted();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Preparing to roll back JDBC transaction")
	void rollingBackJdbcTransaction();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "JDBC transaction rolled back")
	void jdbcTransactionRolledBack();

	@LogMessage(level = DEBUG)
	@Message(id = 432005, value = "Encountered failure rolling back failed commit")
	void unableToRollBackAfterFailedCommit(@Cause Throwable cause);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Re-enabling auto-commit on JDBC Connection after completion of JDBC-based transaction"
	)
	void reenablingAutoCommitAfterJdbcTransaction();

	@LogMessage(level = DEBUG)
	@Message(
			id = 432006,
			value = "Could not re-enable auto-commit on JDBC Connection after completion of JDBC-based transaction"
	)
	void unableToReenableAutoCommit(@Cause Exception e);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Notifying resource-local transaction observers after completion")
	void notifyingResourceLocalObserversAfterCompletion();
}
