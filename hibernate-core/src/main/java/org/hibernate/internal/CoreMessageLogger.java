package org.hibernate.internal;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;

/**
 * Miscellaneous logging related to Hibernate ORM Core.
 */
@SubSystemLogging(
		name = CoreMessageLogger.NAME,
		description = "Miscellaneous logging related to Hibernate ORM Core"
)
@MessageLogger(projectCode = "HHH")
@ValidIdRange(min = 1, max = 8000)
@Internal
public interface CoreMessageLogger extends BasicLogger {

	String NAME = SubSystemLogging.BASE + ".core";

	CoreMessageLogger CORE_LOGGER = Logger.getMessageLogger( MethodHandles.lookup(), CoreMessageLogger.class, NAME, Locale.ROOT );

	@LogMessage(level = ERROR)
	@Message(value = "an assertion failure occurred" + " (this may indicate a bug in Hibernate, but is more likely due"
			+ " to unsafe use of the session): %s", id = 99)
	void failed(Throwable throwable);

	@LogMessage(level = WARN)
	@Message(
			value = """
					Recognized obsolete hibernate namespace %s.\
					Use namespace %s instead. Refer to Hibernate 3.6 Migration Guide""",
			id = 223)
	void recognizedObsoleteHibernateNamespace(String oldHibernateNamespace, String hibernateNamespace);

//	@LogMessage(level = WARN)
//	@Message(value = "Scoping types to session factory %s after already scoped %s", id = 233)
//	void scopingTypesToSessionFactoryAfterAlreadyScoped(
//			SessionFactoryImplementor factory,
//			SessionFactoryImplementor factory2);

//	@LogMessage(level = WARN)
//	@Message(value = "SQL Error: %s, SQLState: %s", id = 247)
//	void sqlWarning(int errorCode, String sqlState);

	@LogMessage(level = INFO)
	@Message(value = "Start time: %s", id = 251)
	void startTime(long startTime);

	@LogMessage(level = INFO)
	@Message(value = "Transactions: %s", id = 266)
	void transactions(long transactionCount);

	@LogMessage(level = WARN)
	@Message(value = "Error accessing type info result set: %s", id = 273)
	void unableToAccessTypeInfoResultSet(String string);

	@LogMessage(level = WARN)
	@Message(value = "Unable to release type info result set", id = 357)
	void unableToReleaseTypeInfoResultSet();

	@LogMessage(level = WARN)
	@Message(value = "Unable to retrieve type info result set: %s", id = 362)
	void unableToRetrieveTypeInfoResultSet(String string);

	@LogMessage(level = ERROR)
	@Message(value = "Don't use old DTDs, read the Hibernate 3.x Migration Guide", id = 404)
	void usingOldDtd();

	@LogMessage(level = WARN)
	@Message(
			value = """
					Encountered request for locking however dialect reports that database prefers locking be done in a \
					separate select (follow-on locking); results will be locked after initial query executes""",
			id = 444
	)
	void usingFollowOnLocking();

	@LogMessage(level = DEBUG)
	@Message(value = "Unable to create the ReflectionOptimizer for [%s]: %s",
			id = 513)
	void unableToGenerateReflectionOptimizer(String className, String cause);

	@LogMessage(level = WARN)
	@Message(
			id = 5002,
			value = "Unable to locate static metamodel field: %s#%s; this may or may not indicate a problem with the static metamodel"
	)
	void unableToLocateStaticMetamodelField(
			String name,
			String name2);

	// AbstractEntityPersister

	// TransactionImpl

	// session builders

}
