package org.hibernate.tool.schema.extract.internal;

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

/// Extraction of existing tables, columns, keys, indexes and sequences from the database.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 815000, max = 815999)
@ValidIdRange(min = 815001, max = 815099)
@SubSystemLogging(
		name = SchemaMetadataLogging.NAME,
		description = "Extraction of existing tables, columns, keys, indexes and sequences from the database"
)
@Internal
public interface SchemaMetadataLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".schema.metadata";

	SchemaMetadataLogging SCHEMA_METADATA_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SchemaMetadataLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 815001, value = "Multiple schemas found with that name [%s.%s]")
	void multipleSchemasFound(String catalogName, String schemaName);

	@LogMessage(level = INFO)
	@Message(id = 815002, value = "More than one table found: %s")
	void multipleTablesFound(String name);

	@LogMessage(level = INFO)
	@Message(id = 815005, value = "Table not found: %s")
	void tableNotFound(String name);

	@LogMessage(level = INFO)
	@Message(id = 815003, value = "Unable to resolve column [%s] for index [%s]")
	void unableToResolveIndexColumn(String columnIdentifierText, String indexIdentifierText);

	@LogMessage(level = DEBUG)
	@Message(id = 815004, value = "Problem releasing DatabaseInformation")
	void unableToReleaseDatabaseInformation(@Cause Exception exception);
}
