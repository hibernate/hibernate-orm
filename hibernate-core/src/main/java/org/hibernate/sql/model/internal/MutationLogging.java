package org.hibernate.sql.model.internal;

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

/// Execution of entity and collection mutations, including batching decisions and affected row counts.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 620000, max = 624999)
@ValidIdRange(min = 620001, max = 620099)
@SubSystemLogging(
		name = MutationLogging.NAME,
		description = "Execution of entity and collection mutations, including batching decisions and affected row counts"
)
@Internal
public interface MutationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".mutation";

	MutationLogging MUTATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			MutationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 620001,
			value = "The [%s] property of the [%s] entity was modified, but it won't be updated because the property is immutable."
	)
	void ignoringImmutablePropertyModification(String propertyName, String entityName);

	@LogMessage(level = TRACE)
	@Message(id = 620003, value = "Skipping non-batched mutation of '%s'")
	void skippingNonBatchedTableMutation(String tableName);

	@LogMessage(level = TRACE)
	@Message(id = 620002, value = "Skipping mutation of '%s'")
	void skippingTableMutationCreation(String tableName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Performing update of '%s'")
	void updatingOptionalTable(String tableName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Attempting insert into optional table '%s'")
	void insertingIntoOptionalTable(String tableName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Performing upsert of '%s'")
	void upsertingOptionalTableRow(String tableName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "%s rows upserted in '%s'")
	void optionalTableUpsertRowCount(int rowCount, String tableName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Performing delete (%s)")
	void deletingOptionalTableRow(String tableName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "%s rows deleted from '%s'")
	void optionalTableDeleteRowCount(int rowCount, String tableName);

	@LogMessage(level = TRACE)
	@Message(id = 620004, value = "Skipping batch add for table '%s' (batch position %s)")
	void skippingTableMutationForBatch(String tableName, int batchPosition);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Batch add for table '%s' (batch position %s)")
	void addingTableMutationToBatch(String tableName, int batchPosition);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Extracted generated values for entity %s - %s")
	void generatedValuesExtracted(String info, String results);
}
