package org.hibernate.persister.collection.mutation;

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

/// Insertion, update and removal of collection rows.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 621000, max = 621999)
@ValidIdRange(min = 621001, max = 621099)
@SubSystemLogging(
		name = CollectionMutationLogging.NAME,
		description = "Insertion, update and removal of collection rows"
)
@Internal
public interface CollectionMutationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".mutation.collection";

	CollectionMutationLogging COLLECTION_MUTATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CollectionMutationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deleting removed collection rows: %s#%s")
	void deletingRemovedCollectionRows(String rolePath, Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "No rows to delete")
	void noCollectionRowsToDelete();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Processed %s collection row deletions for %s")
	void collectionRowDeletionSummary(int rowCount, String rolePath);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Updating collection rows: %s#%s")
	void updatingCollectionRows(String rolePath, Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Finished processing collection row updates for %s#%s")
	void collectionRowUpdateCompleted(String rolePath, Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Inserting collection rows: %s#%s")
	void insertingCollectionRows(String rolePath, Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "No collection rows to insert: %s#%s")
	void noCollectionRowsToInsert(String rolePath, Object id);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Examined %s collection entries for insertion into %s")
	void collectionInsertEntriesExamined(int rowCount, String rolePath);

	@LogMessage(level = TRACE)
	@Message(id = 621001, value = "Deleting collection: %s#%s")
	void removingEntireCollection(String rolePath, Object key);
}
