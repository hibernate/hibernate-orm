package org.hibernate.resource.transaction.backend.jta.internal;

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

/// Transaction control through the JTA UserTransaction.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 431400, max = 431499)
@ValidIdRange(min = 431401, max = 431499)
@SubSystemLogging(
		name = JtaUserTransactionLogging.NAME,
		description = "Transaction control through the JTA UserTransaction"
)
@Internal
public interface JtaUserTransactionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction.jta.user";

	JtaUserTransactionLogging JTA_USER_TRANSACTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JtaUserTransactionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Calling UserTransaction.begin() to start a new JTA transaction")
	void callingUserTransactionBegin();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Successfully called UserTransaction.begin()")
	void userTransactionBeginReturned();

	@LogMessage(level = TRACE)
	@Message(id = 431401, value = "Skipping UserTransaction.begin() since there is an active transaction")
	void skippingUserTransactionBegin();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Calling UserTransaction.commit() to commit the JTA transaction")
	void callingUserTransactionCommit();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Successfully called UserTransaction.commit()")
	void userTransactionCommitReturned();

	@LogMessage(level = TRACE)
	@Message(id = 431402, value = "Skipping UserTransaction.commit() since the transaction was not initiated here")
	void skippingUserTransactionCommit();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Calling UserTransaction.rollback() to roll back the JTA transaction")
	void callingUserTransactionRollback();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Successfully called UserTransaction.rollback()")
	void userTransactionRollbackReturned();
}
