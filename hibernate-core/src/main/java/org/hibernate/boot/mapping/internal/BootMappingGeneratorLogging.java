package org.hibernate.boot.mapping.internal;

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
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Identifier generator definitions and registration during bootstrap.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 215300, max = 215399)
@ValidIdRange(min = 215301, max = 215399)
@SubSystemLogging(
		name = BootMappingGeneratorLogging.NAME,
		description = "Identifier generator definitions and registration during bootstrap"
)
@Internal
public interface BootMappingGeneratorLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.mapping.generator";

	BootMappingGeneratorLogging BOOT_MAPPING_GENERATOR_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BootMappingGeneratorLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Added sequence generator with name: %s")
	void sequenceGeneratorAdded(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Added table generator with name: %s")
	void tableGeneratorAdded(String name);

	@LogMessage(level = TRACE)
	@Message(id = 215301, value = "Resolved identifier generator for [%s]: %s (%s)")
	void identifierGeneratorResolved(String attributePath, String kind, String registrationName);

	@LogMessage(level = DEBUG)
	@Message(
			id = 215302,
			value = "Ignoring exception thrown when trying to build IdentifierGenerator as part of Metadata building"
	)
	void ignoringExceptionBuildingIdentifierGenerator(@Cause Throwable ex);

	@LogMessage(level = WARN)
	@Message(id = 215303, value = "Ignoring unique constraints specified on table generator [%s]")
	void ignoringTableGeneratorConstraints(String name);
}
