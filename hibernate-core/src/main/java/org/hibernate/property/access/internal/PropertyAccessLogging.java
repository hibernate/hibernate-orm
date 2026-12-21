package org.hibernate.property.access.internal;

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

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;

/// Property access, constructor availability and final persistent fields.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 301000, max = 301999)
@ValidIdRange(min = 301001, max = 301099)
@SubSystemLogging(
		name = PropertyAccessLogging.NAME,
		description = "Property access, constructor availability and final persistent fields"
)
@Internal
public interface PropertyAccessLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".model.access";

	PropertyAccessLogging PROPERTY_ACCESS_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			PropertyAccessLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 301001,
			value = "Persistent fields %s in %s class '%s' are declared 'final'. Hibernate uses reflection to set these fields, which is deprecated starting with JDK 26 and will be denied in a future JDK version. To resolve this, enable bytecode enhancement, which automatically removes the 'final' modifier from persistent fields, or remove 'final' from these fields. To suppress this warning, set '%s' to 'ignore'."
	)
	void finalPersistentFields(Object fieldNames, String classKind, String className, String settingName);

	@LogMessage(level = ERROR)
	@Message(id = 301002, value = "IllegalArgumentException in class: %s, getter method of property: %s")
	void illegalPropertyGetterArgument(String name, String propertyName);

	@LogMessage(level = ERROR)
	@Message(
			id = 301003,
			value = "IllegalArgumentException in class: %s, setter method of property: %s. Expected type: %s, actual type: %s"
	)
	void illegalPropertySetterArgument(String className, String propertyName, String expectedType, String actualType);

	@LogMessage(level = INFO)
	@Message(
			id = 301004,
			value = "No default (no-argument) constructor for class [%s] (class must be instantiated by Interceptor)"
	)
	void noDefaultConstructor(String name);
}
