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

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.URL;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Schema script sources and targets.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 816000, max = 816999)
@ValidIdRange(min = 816001, max = 816099)
@SubSystemLogging(
		name = SchemaScriptLogging.NAME,
		description = "Schema script sources and targets"
)
@Internal
public interface SchemaScriptLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".schema.script";

	SchemaScriptLogging SCHEMA_SCRIPT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SchemaScriptLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving schema script %s setting: %s")
	void resolvingScriptSetting(String role, String setting);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Locating schema script source")
	void locatingScriptSource();

	@LogMessage(level = WARN)
	@Message(id = 816001, value = "Specified schema generation script file [%s] did not exist for reading")
	void scriptSourceFileNotFound(File file);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Creating schema script target file [%s]")
	void creatingScriptTargetFile(String absolutePath);

	@LogMessage(level = DEBUG)
	@Message(id = 816002, value = "Unable to create schema script target file")
	void unableToCreateScriptTargetFile(@Cause Exception e);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Opening schema script writer for URL [%s]")
	void openingScriptTargetWriter(URL url);

	@LogMessage(level = DEBUG)
	@Message(id = 816003, value = "Processing schema script [%s]")
	void processingSchemaScript(String scriptName);

	@LogMessage(level = WARN)
	@Message(id = 816004, value = "Unable to close schema script reader")
	void unableToCloseScriptReader(@Cause IOException exception);
}
