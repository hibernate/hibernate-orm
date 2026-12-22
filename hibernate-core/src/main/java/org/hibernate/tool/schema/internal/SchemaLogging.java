package org.hibernate.tool.schema.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.tool.schema.spi.CommandAcceptanceException;
import org.hibernate.tool.schema.spi.GenerationTarget;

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
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Schema management, covering export, update, validation, drop, database metadata and scripts.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 810000, max = 819999)
@ValidIdRange(min = 810001, max = 810099)
@SubSystemLogging(
		name = SchemaLogging.NAME,
		description = "Schema management, covering export, update, validation, drop, database metadata and scripts"
)
@Internal
public interface SchemaLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".schema";

	SchemaLogging SCHEMA_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SchemaLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 810001,
			value = "Multiple schema creation settings specified. Specify at most one of 'jakarta.persistence.create-database-schemas', 'javax.persistence.create-database-schemas' and 'hibernate.hbm2ddl.create_namespaces'"
	)
	void multipleSchemaCreationSettingsDefined();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "No schema actions specified for contributor '%s'")
	void noSchemaActionsForContributor(String contributor);

	@LogMessage(level = DEBUG)
	@Message(id = 810002, value = "No schema management actions found")
	void noSchemaManagementActions();

	@LogMessage(level = DEBUG)
	@Message(id = 810003, value = "Unable to resolve indicated Dialect resolution info (%s, %s, %s)")
	void unableToResolveSchemaDialect(String databaseName, String majorVersion, String minorVersion);

	@LogMessage(level = WARN)
	@Message(id = 810004, value = "GenerationTarget encountered exception accepting command : %s")
	void unableToAcceptSchemaCommand(String message, @Cause CommandAcceptanceException exception);

	@LogMessage(level = DEBUG)
	@Message(id = 810005, value = "Problem releasing GenerationTarget [%s]")
	void unableToReleaseGenerationTarget(GenerationTarget target, @Cause Exception e);
}
