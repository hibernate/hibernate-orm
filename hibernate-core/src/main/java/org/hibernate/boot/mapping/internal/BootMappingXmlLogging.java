package org.hibernate.boot.mapping.internal;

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

import static org.jboss.logging.Logger.Level.DEBUG;

/// Applying XML mapping overrides and defaults.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 215500, max = 215599)
@ValidIdRange(min = 215501, max = 215599)
@SubSystemLogging(
		name = BootMappingXmlLogging.NAME,
		description = "Applying XML mapping overrides and defaults"
)
@Internal
public interface BootMappingXmlLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.mapping.xml";

	BootMappingXmlLogging BOOT_MAPPING_XML_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BootMappingXmlLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 215501, value = "Ignoring %s XML mappings due to '%s'")
	void ignoringXmlMappings(int count, String setting);
}
