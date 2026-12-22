package org.hibernate.internal.log;

import org.hibernate.Internal;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.INFO;

/// Use of incubating settings and features.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 860000, max = 864999)
@ValidIdRange(min = 860001, max = 860099)
@SubSystemLogging(
		name = IncubationLogging.NAME,
		description = "Use of incubating settings and features"
)
@Internal
public interface IncubationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".incubating";

	IncubationLogging INCUBATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			IncubationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(
			id = 860001,
			value = "Setting '%s' is still incubating (see Javadoc of corresponding member of 'org.hibernate.cfg.AvailableSettings')"
	)
	void incubatingSetting(String settingName);
}
