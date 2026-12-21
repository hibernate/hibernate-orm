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
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Converter registration, replacement and auto-apply decisions.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 215200, max = 215299)
@ValidIdRange(min = 215201, max = 215299)
@SubSystemLogging(
		name = BootMappingConverterLogging.NAME,
		description = "Converter registration, replacement and auto-apply decisions"
)
@Internal
public interface BootMappingConverterLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.mapping.converter";

	BootMappingConverterLogging BOOT_MAPPING_CONVERTER_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BootMappingConverterLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Checking auto-apply AttributeConverter [%s] (domain-type=%s) for match against %s : %s.%s (type=%s)"
	)
	void checkingAutoApplyAttributeConverter(String converterClass, String domainType, String siteDescriptor, String declaringType, String memberName, String memberTypeName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registering AttributeConverter '%s'")
	void registeringAttributeConverter(String converter);

	@LogMessage(level = DEBUG)
	@Message(id = 215201, value = "Removed potentially auto-applicable converter '%s' due to @ConverterRegistration")
	void autoApplyConverterRemovedByRegistration(String converter);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Skipping duplicate '@ConverterRegistration' for '%s'")
	void skippingDuplicateConverterRegistration(String converter);

	@LogMessage(level = DEBUG)
	@Message(id = 215202, value = "Skipping registration of discovered AttributeConverter '%s' for auto-apply")
	void skippingAutoApplyConverterRegistration(String converter);
}
