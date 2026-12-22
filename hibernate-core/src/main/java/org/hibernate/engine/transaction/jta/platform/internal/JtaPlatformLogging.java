package org.hibernate.engine.transaction.jta.platform.internal;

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
import static org.jboss.logging.Logger.Level.INFO;

/// Selection of the JTA platform and access to its TransactionManager and UserTransaction.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 431200, max = 431299)
@ValidIdRange(min = 431201, max = 431299)
@SubSystemLogging(
		name = JtaPlatformLogging.NAME,
		description = "Selection of the JTA platform and access to its TransactionManager and UserTransaction"
)
@Internal
public interface JtaPlatformLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".transaction.jta.platform";

	JtaPlatformLogging JTA_PLATFORM_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JtaPlatformLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(
			id = 431201,
			value = "No JTA platform available (set 'hibernate.transaction.jta.platform' to enable JTA platform integration)"
	)
	void noJtaPlatform();

	@LogMessage(level = INFO)
	@Message(id = 431202, value = "Using JTA platform [%s]")
	void usingJtaPlatform(String jtaPlatformClassName);

	@LogMessage(level = DEBUG)
	@Message(id = 431203, value = "JtaPlatform.retrieveTransactionManager() returned null")
	void transactionManagerLookupReturnedNull();

	@LogMessage(level = DEBUG)
	@Message(id = 431204, value = "JtaPlatform.retrieveTransactionManager() threw an exception [%s]")
	void unableToRetrieveTransactionManager(String message, @Cause Exception cause);

	@LogMessage(level = DEBUG)
	@Message(id = 431205, value = "Unable to access TransactionManager, attempting to use UserTransaction instead")
	void tryingUserTransactionAsFallback();

	@LogMessage(level = DEBUG)
	@Message(id = 431206, value = "JtaPlatform.retrieveUserTransaction() returned null")
	void userTransactionLookupReturnedNull();

	@LogMessage(level = DEBUG)
	@Message(id = 431207, value = "JtaPlatform.retrieveUserTransaction() threw an exception [%s]")
	void unableToRetrieveUserTransaction(String message, @Cause Exception cause);

	@LogMessage(level = DEBUG)
	@Message(id = 431208, value = "Unable to access UserTransaction, attempting to use TransactionManager instead")
	void tryingTransactionManagerAsFallback();
}
