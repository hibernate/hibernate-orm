package org.hibernate.resource.transaction.backend.jta.internal;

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

import jakarta.transaction.Transaction;
import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// JTA transaction joining, suspension and resumption.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 431000, max = 431999)
@ValidIdRange(min = 431001, max = 431099)
@SubSystemLogging(
		name = JtaLogging.NAME,
		description = "JTA transaction joining, suspension and resumption"
)
@Internal
public interface JtaLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction.jta";

	JtaLogging JTA_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JtaLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "JTA transaction was already joined (RegisteredSynchronization already registered)")
	void jtaTransactionAlreadyJoined();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Surrounding JTA transaction suspended [%s]")
	void transactionSuspended(Object transaction);

	@LogMessage(level = INFO)
	@Message(id = 431001, value = "Unable to roll back isolated transaction on error [%s]")
	void unableToRollBackIsolatedTransaction(Exception original, @Cause Exception ignore);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Surrounding JTA transaction resumed [%s]")
	void transactionResumed(Object transaction);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Suspended transaction to isolate DDL execution [%s]")
	void transactionSuspendedForDdlIsolation(Transaction suspendedTransaction);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resumed transaction after isolated DDL execution")
	void transactionResumedAfterDdlIsolation();
}
