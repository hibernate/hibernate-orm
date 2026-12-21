package org.hibernate.engine.internal;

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

/// Seeding, reading and incrementing entity versions.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 330000, max = 334999)
@ValidIdRange(min = 330001, max = 330099)
@SubSystemLogging(
		name = VersionLogging.NAME,
		description = "Seeding, reading and incrementing entity versions"
)
@Internal
public interface VersionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".versioning";

	VersionLogging VERSION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			VersionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Using initial version: %s")
	void usingInitialVersion(Object initialVersion);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Seeding version: %s")
	void versionSeeded(Object seededVersion);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Reading entity version: %s")
	void readingEntityVersion(String info);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Incrementing version: %s to: %s")
	void versionIncremented(Object oldVersion, Object newVersion);

	@LogMessage(level = TRACE)
	@Message(id = 330001, value = "Forcing version increment [%s]")
	void forcingVersionIncrement(String info);
}
