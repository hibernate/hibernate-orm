package org.hibernate.internal;

import org.hibernate.Internal;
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
import static org.jboss.logging.Logger.Level.TRACE;

/**
 * Sub-system logging related to Session/StatelessSession runtime events
 */
@SubSystemLogging(
		name = LegacySessionLogging.NAME,
		description = "Logging related to session lifecycle and operations"
)
@MessageLogger(projectCode = "HHH")
@ValidIdRange(min = 90010001, max = 90020000)
@Internal
public interface LegacySessionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".session";

	LegacySessionLogging LEGACY_SESSION_LOGGER = Logger.getMessageLogger( MethodHandles.lookup(), LegacySessionLogging.class, NAME, Locale.ROOT );

	@LogMessage(level = TRACE)
	@Message("Skipping auto-flush since the session is closed")
	void skippingAutoFlushSessionClosed();

	@LogMessage(level = TRACE)
	@Message("Automatically flushing session")
	void automaticallyFlushingSession();

	@LogMessage(level = TRACE)
	@Message("Automatically flushing child session")
	void automaticallyFlushingChildSession();


	@LogMessage(level = TRACE)
	@Message("Flushing to force deletion of re-saved object: %s")
	void flushingToForceDeletion(String entityInfo);

	@LogMessage(level = ERROR)
	@Message(id = 90010102, value = "JDBC exception executing SQL; transaction rolled back")
	void jdbcExceptionThrownWithTransactionRolledBack(@Cause Exception e);

	@LogMessage(level = DEBUG)
	@Message(id = 90010103, value = "Ignoring EntityNotFoundException for '%s.%s'")
	void ignoringEntityNotFound(String entityName, Object id);

//	@LogMessage(level = WARN)
//	@Message(id = 90010105, value = "Property having key null is illegal, value won't be set")
//	void nullPropertyKey();

	// StatelessSession-specific

	@LogMessage(level = TRACE)
	@Message("Initializing collection %s")
	void initializingCollection(String collectionInfo);

	@LogMessage(level = TRACE)
	@Message("Collection initialized from cache")
	void collectionInitializedFromCache();

	@LogMessage(level = TRACE)
	@Message("Collection initialized")
	void collectionInitialized();

	@LogMessage(level = TRACE)
	@Message("Collection fetched from cache")
	void collectionFetchedFromCache();

	@LogMessage(level = TRACE)
	@Message("Collection fetched")
	void collectionFetched();
}
