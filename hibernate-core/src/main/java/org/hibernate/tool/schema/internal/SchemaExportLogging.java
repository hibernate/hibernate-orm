package org.hibernate.tool.schema.internal;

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
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;

/// Schema export through the legacy schema export tooling.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 811000, max = 811999)
@ValidIdRange(min = 811001, max = 811099)
@SubSystemLogging(
		name = SchemaExportLogging.NAME,
		description = "Schema export through the legacy schema export tooling"
)
@Internal
public interface SchemaExportLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".schema.export";

	SchemaExportLogging SCHEMA_EXPORT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SchemaExportLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 811001, value = "Skipping SchemaExport as Action.NONE was passed")
	void skippingSchemaExportWithNoAction();

	@LogMessage(level = DEBUG)
	@Message(id = 811002, value = "Skipping SchemaExport as no targets were specified")
	void skippingSchemaExportWithNoTargets();

	@LogMessage(level = INFO)
	@Message(id = 811003, value = "Running hbm2ddl schema export")
	void runningSchemaExport();

	@LogMessage(level = ERROR)
	@Message(id = 811004, value = "Error running schema export")
	void unableToRunSchemaExport(@Cause Exception e);
}
