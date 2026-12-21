package org.hibernate.event.internal;

import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;

/**
 * Subsystem logging related to event listeners
 */
@SubSystemLogging(
		name = EventListenerLogging.NAME,
		description = "Logging related to event listeners and event listener services"
)
@MessageLogger(projectCode = "HHH")
@ValidIdRange(min = 90060001, max = 90070000)
public interface EventListenerLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".event";

	EventListenerLogging EVENT_LISTENER_LOGGER = Logger.getMessageLogger( MethodHandles.lookup(), EventListenerLogging.class, NAME, Locale.ROOT );

	// Load

	@LogMessage(level = TRACE)
	@Message(id = 90060008, value = "Loading entity %s")
	void loadingEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060051, value = "Searching caches for entity %s")
	void resolving(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060006, value = "Entity found in persistence context")
	void entityResolvedInPersistenceContext();

	@LogMessage(level = TRACE)
	@Message(id = 90060052, value = "Entity found in second-level cache %s")
	void entityResolvedInCache(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060053, value = "Entity not found in any cache, loading from datastore %s")
	void entityNotResolvedInCache(String infoString);

	// Auto-flush

	@LogMessage(level = TRACE)
	@Message(id = 90060038, value = "Need to execute flush")
	void needToExecuteFlush();

	@LogMessage(level = TRACE)
	@Message(id = 90060039, value = "No need to execute flush")
	void noNeedToExecuteFlush();

	// Flush

	@LogMessage(level = DEBUG)
	@Message(id = 90060071, value = "Flushed: %s insertions, %s updates, %s deletions to %s objects")
	void flushedEntitiesSummary(int insertions, int updates, int deletions, int objects);

	@LogMessage(level = DEBUG)
	@Message(id = 90060072, value = "Flushed: %s (re)creations, %s updates, %s removals to %s collections")
	void flushedCollectionsSummary(int recreations, int updates, int removals, int collections);

	@LogMessage(level = TRACE)
	@Message(id = 90060011, value = "Flushing session")
	void flushingSession();

	@LogMessage(level = TRACE)
	@Message(id = 90060012, value = "Processing flush-time cascades")
	void processingFlushTimeCascades();

	@LogMessage(level = TRACE)
	@Message(id = 90060013, value = "Dirty checking collections")
	void dirtyCheckingCollections();

	@LogMessage(level = TRACE)
	@Message(id = 90060014, value = "Flushing entities and processing referenced collections")
	void flushingEntitiesAndProcessingReferencedCollections();

	@LogMessage(level = TRACE)
	@Message(id = 90060015, value = "Processing unreferenced collections")
	void processingUnreferencedCollections();

	@LogMessage(level = TRACE)
	@Message(id = 90060016, value = "Scheduling collection removes, (re)creates, and updates")
	void schedulingCollectionOperations();

	@LogMessage(level = TRACE)
	@Message(id = 90060017, value = "Executing flush")
	void executingFlush();

	@LogMessage(level = TRACE)
	@Message(id = 90060018, value = "Post flush")
	void postFlush();

	// Flush entity

	@LogMessage(level = TRACE)
	@Message(id = 90060059, value = "Updating immutable, deleted entity %s")
	void updatingImmutableDeletedEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060060, value = "Updating non-modifiable, deleted entity %s")
	void updatingNonModifiableDeletedEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060061, value = "Updating deleted entity %s")
	void updatingDeletedEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060062, value = "Updating entity %s")
	void updatingEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060063, value = "Found dirty properties [%s] (%s)")
	void foundDirtyProperties(String entityInfo, String dirtyPropertyNames);

	// Merge

	// Initialize collection

	@LogMessage(level = TRACE)
	@Message(id = 90060033, value = "Initializing collection %s")
	void initializingCollection(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 90060034, value = "Collection initialized from cache")
	void collectionInitializedFromCache();

	@LogMessage(level = TRACE)
	@Message(id = 90060035, value = "Collection not cached")
	void collectionNotCached();

	@LogMessage(level = TRACE)
	@Message(id = 90060036, value = "Collection initialized")
	void collectionInitialized();

	@LogMessage(level = TRACE)
	@Message(id = 90060037, value = "Disregarding cached version (if any) of collection due to enabled filters")
	void disregardingCachedVersionDueToEnabledFilters();

	// Persist

//	@LogMessage(level = TRACE)
//	@Message(id = 90060041, value = "Unscheduling entity deletion %s")
//	void unschedulingEntityDeletion(String infoString);

	// Refresh

	// Delete

	// Evict

	// Lock

	@LogMessage(level = TRACE)
	@Message(id = 90060064, value = "Reassociating transient instance: %s")
	void reassociatingTransientInstance(String infoString);

	// EntityState

//	@LogMessage(level = TRACE)
//	@Message(id = 90060054, value = "Persistent instance of: %s")
//	void persistentInstance(String loggableName);
//
//	@LogMessage(level = TRACE)
//	@Message(id = 90060055, value = "Deleted instance of: %s")
//	void deletedInstance(String loggableName);
//
//	@LogMessage(level = TRACE)
//	@Message(id = 90060056, value = "Transient instance of: %s")
//	void transientInstance(String loggableName);
//
//	@LogMessage(level = TRACE)
//	@Message(id = 90060057, value = "Detached instance of: %s")
//	void detachedInstance(String loggableName);

	// Reattach / wrap

}
