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

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;

/// Schema validation, including the tooling which runs it.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 813000, max = 813999)
@ValidIdRange(min = 813001, max = 813099)
@SubSystemLogging(
		name = SchemaValidateLogging.NAME,
		description = "Schema validation, including the tooling which runs it"
)
@Internal
public interface SchemaValidateLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".schema.validate";

	SchemaValidateLogging SCHEMA_VALIDATE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SchemaValidateLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 813001, value = "Running schema validator")
	void runningSchemaValidation();

	@LogMessage(level = ERROR)
	@Message(id = 813002, value = "Error running schema validation")
	void unableToRunSchemaValidation(@Cause Exception e);
}
