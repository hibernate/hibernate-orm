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

/// Transaction control through the JTA TransactionManager.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 431100, max = 431199)
@ValidIdRange(min = 431101, max = 431199)
@SubSystemLogging(
		name = JtaTransactionManagerLogging.NAME,
		description = "Transaction control through the JTA TransactionManager"
)
@Internal
public interface JtaTransactionManagerLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction.jta.manager";

	JtaTransactionManagerLogging JTA_TRANSACTION_MANAGER_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JtaTransactionManagerLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Calling TransactionManager.begin() to start a new JTA transaction")
	void callingTransactionManagerBegin();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Successfully called TransactionManager.begin()")
	void transactionManagerBeginReturned();

	@LogMessage(level = TRACE)
	@Message(id = 431101, value = "Skipping TransactionManager.begin() since there is an active transaction")
	void skippingTransactionManagerBegin();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Calling TransactionManager.commit() to commit the JTA transaction")
	void callingTransactionManagerCommit();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Successfully called TransactionManager.commit()")
	void transactionManagerCommitReturned();

	@LogMessage(level = TRACE)
	@Message(id = 431102, value = "Skipping TransactionManager.commit() since the transaction was not initiated here")
	void skippingTransactionManagerCommit();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Calling TransactionManager.rollback() to roll back the JTA transaction")
	void callingTransactionManagerRollback();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Successfully called TransactionManager.rollback()")
	void transactionManagerRollbackReturned();
}
