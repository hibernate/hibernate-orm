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
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Schema migration, including the tooling which runs it.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 812000, max = 812999)
@ValidIdRange(min = 812001, max = 812099)
@SubSystemLogging(
		name = SchemaUpdateLogging.NAME,
		description = "Schema migration, including the tooling which runs it"
)
@Internal
public interface SchemaUpdateLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".schema.update";

	SchemaUpdateLogging SCHEMA_UPDATE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SchemaUpdateLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 812001, value = "Skipping SchemaUpdate as no targets were specified")
	void skippingSchemaUpdateWithNoTargets();

	@LogMessage(level = INFO)
	@Message(id = 812002, value = "Running hbm2ddl schema update")
	void runningSchemaUpdate();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Interpreting UniqueConstraintSchemaUpdateStrategy from setting: %s")
	void interpretingUniqueConstraintUpdateStrategy(Object setting);

	@LogMessage(level = DEBUG)
	@Message(id = 812003, value = "Unable to interpret given setting [%s] as UniqueConstraintSchemaUpdateStrategy")
	void unableToInterpretUniqueConstraintUpdateStrategy(Object setting);

	@LogMessage(level = ERROR)
	@Message(id = 812004, value = "Error running schema update")
	void unableToRunSchemaUpdate(@Cause Exception e);
}
