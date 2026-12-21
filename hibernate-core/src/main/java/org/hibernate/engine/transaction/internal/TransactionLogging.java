package org.hibernate.engine.transaction.internal;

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
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.annotations.Message.NONE;

/// Transaction demarcation through the Hibernate Transaction, including rollback-only marking.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 430000, max = 434999)
@ValidIdRange(min = 430001, max = 430099)
@SubSystemLogging(
		name = TransactionLogging.NAME,
		description = "Transaction demarcation through the Hibernate Transaction, including rollback-only marking"
)
@Internal
public interface TransactionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction";

	TransactionLogging TRANSACTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			TransactionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "TransactionImpl created on closed Session/EntityManager")
	void transactionCreatedOnClosedSession();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "TransactionImpl created in JPA compliant mode")
	void transactionCreatedInJpaCompliantMode();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Beginning transaction")
	void beginningTransaction();

	@LogMessage(level = DEBUG)
	@Message(id = 430001, value = "setRollbackOnly() called with inactive transaction")
	void setRollbackOnlyCalledOnInactiveTransaction();

	@LogMessage(level = ERROR)
	@Message(id = 430002, value = "Unable to mark for rollback on DetachedObjectException: ")
	void unableToMarkForRollbackOnDetachedObjectException(@Cause Exception e);

	@LogMessage(level = ERROR)
	@Message(id = 430003, value = "Unable to mark for rollback on PersistenceException: ")
	void unableToMarkForRollbackOnPersistenceException(@Cause Exception e);

	@LogMessage(level = ERROR)
	@Message(id = 430004, value = "Unable to mark for rollback on TransientObjectException: ")
	void unableToMarkForRollbackOnTransientObjectException(@Cause Exception e);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Committing transaction")
	void committingTransaction();

	@LogMessage(level = DEBUG)
	@Message(id = 430005, value = "rollback() called with inactive transaction")
	void rollbackCalledOnInactiveTransaction();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Rolling back transaction")
	void rollingBackTransaction();
}
