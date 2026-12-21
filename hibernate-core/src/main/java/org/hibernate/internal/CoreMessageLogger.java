package org.hibernate.internal;

import java.lang.invoke.MethodHandles;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.Locale;

import org.hibernate.Internal;
import org.hibernate.cache.CacheException;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;

/**
 * Miscellaneous logging related to Hibernate ORM Core.
 */
@SubSystemLogging(
		name = LegacySessionLogging.NAME,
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

	@LogMessage(level = DEBUG)
	@Message(value = "Lazy property fetching available for: %s", id = 157)
	void lazyPropertyFetchingAvailable(String name);

	@LogMessage(level = WARN)
	@Message(value = "Function template anticipated %s arguments, but %s arguments encountered", id = 174)
	void missingArguments(
			int anticipatedNumberOfArguments,
			int numberOfArguments);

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
	@Message(value = "Unable to cleanup temporary id table after use [%s]", id = 283)
	void unableToCleanupTemporaryIdTable(Throwable t);

	@LogMessage(level = ERROR)
	@Message(value = "Could not release a cache lock: %s", id = 353)
	void unableToReleaseCacheLock(CacheException ce);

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
	@Message(value = "Warnings creating temp table: %s", id = 413)
	void warningsCreatingTempTable(SQLWarning warning);

	@LogMessage(level = WARN)
	@Message(
			value = """
					Dialect [%s] limits the number of elements in an IN predicate to %s entries.  \
					However, the given parameter list [%s] contained %s entries, which will likely cause failures \
					to execute the query in the database""",
			id = 443
	)
	void tooManyInExpressions(String dialectName, int limit, String paramName, int size);

	@LogMessage(level = WARN)
	@Message(
			value = """
					Encountered request for locking however dialect reports that database prefers locking be done in a \
					separate select (follow-on locking); results will be locked after initial query executes""",
			id = 444
	)
	void usingFollowOnLocking();

	@LogMessage(level = WARN)
	@Message(value = "The query [%s] updates an immutable entity: %s",
			id = 487)
	void immutableEntityUpdateQuery(String sourceQuery, String querySpaces);

	@LogMessage(level = DEBUG)
	@Message(value = "The query [%s] updates an immutable entity: %s",
			id = 488)
	void immutableEntityUpdateQueryAllowed(String sourceQuery, String querySpaces);

	@LogMessage(level = WARN)
	@Message(value = "The [%s] property of the [%s] entity was modified, but it won't be updated because the property is immutable.", id = 502)
	void ignoreImmutablePropertyModification(String propertyName, String entityName);

	@LogMessage(level = WARN)
	@Message(value = "Multi-table insert is not available due to missing identity and window function support for: %s", id = 509)
	void multiTableInsertNotAvailable(String entityName);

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

	@LogMessage(level = DEBUG)
	@Message( id = 6001, value = "Error creating temp table" )
	void errorCreatingTempTable(@Cause Exception e);

	@LogMessage(level = DEBUG)
	@Message( id = 6002, value = "Unable to create temporary table [%s]: '%s' failed" )
	void unableToCreateTempTable(String qualifiedTableName, String creationCommand, @Cause SQLException e);

	@LogMessage(level = DEBUG)
	@Message( id = 6003, value = "Error dropping temp table" )
	void errorDroppingTempTable(@Cause Exception e);

	@LogMessage(level = DEBUG)
	@Message( id = 6004, value = "Unable to drop temporary table [%s]: '%s' failed" )
	void unableToDropTempTable(String qualifiedTableName, String creationCommand, @Cause SQLException e);

	@LogMessage(level = TRACE)
	@Message( id = 6021, value = "Collection dirty: %s" )
	void collectionDirty(String info);

	@LogMessage(level = TRACE)
	@Message( id = 6043, value = "Found collection with unloaded owner: %s" )
	void collectionWithUnloadedOwner(String info);

	@LogMessage(level = TRACE)
	@Message( id = 6044, value = "Forcing collection initialization" )
	void forcingCollectionInitialization();

	@LogMessage(level = TRACE)
	@Message( id = 6045, value = "Collection dereferenced: %s" )
	void collectionDereferenced(String info);

	@LogMessage(level = TRACE)
	@Message( id = 6046, value = "Skipping uninitialized bytecode-lazy collection: %s" )
	void skippingUninitializedBytecodeLazyCollection(String info);

	@LogMessage(level = TRACE)
	@Message( id = 6047, value = "Collection found: %s, was: %s (initialized)" )
	void collectionFoundInitialized(String is, String was);

	@LogMessage(level = TRACE)
	@Message( id = 6048, value = "Collection found: %s, was: %s (uninitialized)" )
	void collectionFoundUninitialized(String is, String was);

	@LogMessage(level = TRACE)
	@Message( id = 6061, value = "Extracted generated values for entity %s - %s" )
	void extractedGeneratedValues(String info, String results);

	@LogMessage(level = WARN)
	@Message( id = 6064, value = "Unable to close temp session" )
	void unableToCLoseTempSession();

	// AbstractEntityPersister

	@LogMessage(level = TRACE)
	@Message( id = 6565, value = "Initializing lazy properties from datastore (triggered for '%s')" )
	void initializingLazyPropertiesFromDatastore(String fieldName);

	@LogMessage(level = TRACE)
	@Message( id = 6566, value = "Initializing lazy properties from second-level cache" )
	void initializingLazyPropertiesFromSecondLevelCache();

	@LogMessage(level = TRACE)
	@Message( id = 6567, value = "Done initializing lazy properties" )
	void doneInitializingLazyProperties();

	@LogMessage(level = TRACE)
	@Message( id = 6568, value = "Resolving unique key [%s] to identifier for entity [%s]" )
	void resolvingUniqueKeyToIdentifier(Object key, String entityName);

	@LogMessage(level = TRACE)
	@Message( id = 6570, value = "Fetching entity: %s" )
	void fetchingEntity(String info);

	@LogMessage(level = TRACE)
	@Message( id = 6571, value = "%s is dirty" )
	void propertyIsDirty(String qualifiedProperty);

	@LogMessage(level = TRACE)
	@Message( id = 6574, value = "Initializing lazy properties of: %s, field access: %s" )
	void initializingLazyPropertiesOf(String info, String fieldName);

	// TransactionImpl

	// session builders

}
