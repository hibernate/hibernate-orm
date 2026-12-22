package org.hibernate.loader.ast.internal;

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

/// Loading by multiple keys, covering batch loading, subselect loading and multi-id loading.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 724000, max = 724999)
@ValidIdRange(min = 724001, max = 724099)
@SubSystemLogging(
		name = MultiKeyLoadLogging.NAME,
		description = "Loading by multiple keys, covering batch loading, subselect loading and multi-id loading"
)
@Internal
public interface MultiKeyLoadLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".loader.multi";

	MultiKeyLoadLogging MULTI_KEY_LOAD_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			MultiKeyLoadLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = 724001, value = "Batch fetching enabled for entity '%s' using ARRAY strategy with batch size %s")
	void entityArrayBatchFetchingEnabled(String entityName, int domainBatchSize);

	@LogMessage(level = TRACE)
	@Message(id = 724002, value = "Batch fetching enabled for entity '%s' using IN-predicate with batch size %s (%s)")
	void entityInPredicateBatchFetchingEnabled(String entityName, int sqlBatchSize, int domainBatchSize);

	@LogMessage(level = TRACE)
	@Message(id = 724003, value = "Batch fetching enabled for collection '%s' using ARRAY strategy with batch size %s")
	void collectionArrayBatchFetchingEnabled(String role, int domainBatchSize);

	@LogMessage(level = TRACE)
	@Message(
			id = 724004,
			value = "Batch fetching enabled for collection '%s' using IN-predicate with batch size %s (%s)"
	)
	void collectionInPredicateBatchFetchingEnabled(String role, int sqlBatchSize, int domainBatchSize);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting ordered multi-load: %s")
	void startingOrderedMultiLoad(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting unordered multi-load: %s")
	void startingUnorderedMultiLoad(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Batch fetching entity: %s")
	void batchFetchingEntity(String entityInfoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Entity ids to initialize via batch fetching (%s) %s")
	void entityIdsToInitialize(String entityInfoString, Object[] idsToInitialize);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Processing entity batch-fetch chunk (%s) %s - %s")
	void processingEntityBatchFetchChunk(String entityInfoString, int startIndex, int endIndex);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Batch fetching collection: %s")
	void batchFetchingCollection(String collectionInfoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection keys to initialize via batch fetching (%s) %s")
	void collectionKeysToInitialize(String collectionInfoString, Object[] keysToInitialize);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Processing collection batch fetch chunk (%s) %s - %s")
	void processingCollectionBatchFetchChunk(String collectionInfoString, int startIndex, int endIndex);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Finishing collection batch fetch chunk (%s) %s - %s (%s)")
	void finishingCollectionBatchFetchChunk(String collectionInfoString, int startIndex, int endIndex, int nonNullElementCount);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Finishing initializing batch fetched collection: %s")
	void finishingBatchFetchedCollectionInitialization(String collectionInfoString);
}
