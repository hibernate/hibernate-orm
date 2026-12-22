package org.hibernate.tool.schema.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.tool.schema.spi.CommandAcceptanceException;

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
import static org.jboss.logging.annotations.Message.NONE;

/// Schema drop, including the delayed drop performed when the session factory closes.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 814000, max = 814999)
@ValidIdRange(min = 814001, max = 814099)
@SubSystemLogging(
		name = SchemaDropLogging.NAME,
		description = "Schema drop, including the delayed drop performed when the session factory closes"
)
@Internal
public interface SchemaDropLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".schema.drop";

	SchemaDropLogging SCHEMA_DROP_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SchemaDropLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 814001, value = "Starting delayed schema drop at SessionFactory shutdown")
	void startingDelayedSchemaDrop();

	@LogMessage(level = ERROR)
	@Message(id = 814002, value = "Delayed schema drop command failed: %s")
	void delayedDropCommandFailed(String command);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Error performing delayed DROP command")
	void delayedDropCommandFailureDetails(@Cause CommandAcceptanceException e);
}
