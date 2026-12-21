package org.hibernate.loader.internal;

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
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Initialization of collections, from the cache or from the database.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 721000, max = 721999)
@ValidIdRange(min = 721001, max = 721099)
@SubSystemLogging(
		name = CollectionLoadLogging.NAME,
		description = "Initialization of collections, from the cache or from the database"
)
@Internal
public interface CollectionLoadLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".loader.collection";

	CollectionLoadLogging COLLECTION_LOAD_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CollectionLoadLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initializing collection %s")
	void initializingCollection(String collectionInfo);

	@LogMessage(level = TRACE)
	@Message(id = 721001, value = "Disregarding cached version (if any) of collection due to enabled filters")
	void bypassingCollectionCacheDueToEnabledFilters();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection initialized from cache")
	void collectionInitializedFromCache();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection was not initialized from cache")
	void collectionNotInitializedFromCache();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection initialized")
	void collectionInitialized();

	@LogMessage(level = WARN)
	@Message(id = 721002, value = "Unable to clean up temporary session after lazy collection loading")
	void unableToCleanUpTemporarySession();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection fetched")
	void collectionFetched();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection fetched from cache")
	void collectionFetchedFromCache();
}
