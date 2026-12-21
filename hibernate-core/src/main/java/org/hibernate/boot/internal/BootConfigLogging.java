package org.hibernate.boot.internal;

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

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.Locale;
import java.util.Properties;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Configuration files, environment properties and system properties.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 212000, max = 212999)
@ValidIdRange(min = 212001, max = 212099)
@SubSystemLogging(
		name = BootConfigLogging.NAME,
		description = "Configuration files, environment properties and system properties"
)
@Internal
public interface BootConfigLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.config";

	BootConfigLogging BOOT_CONFIG_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BootConfigLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 212001, value = "Loaded properties from resource hibernate.properties: %s")
	void propertiesLoaded(Properties maskOut);

	@LogMessage(level = DEBUG)
	@Message(id = 212002, value = "'hibernate.properties' not found")
	void propertiesNotFound();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Unable to close properties file stream [%s]")
	void unableToClosePropertiesFileStream(String path, @Cause Throwable e);

	@LogMessage(level = ERROR)
	@Message(id = 212003, value = "Could not close stream on hibernate.properties")
	void unableToCloseHibernatePropertiesStream(@Cause IOException error);

	@LogMessage(level = WARN)
	@Message(id = 212004, value = "Could not copy system properties, system properties will be ignored")
	void unableToCopySystemProperties();

	@LogMessage(level = ERROR)
	@Message(id = 212005, value = "Problem loading properties from hibernate.properties")
	void unableToLoadProperties();
}
