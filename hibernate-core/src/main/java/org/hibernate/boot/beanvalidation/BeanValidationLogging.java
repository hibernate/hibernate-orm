package org.hibernate.boot.beanvalidation;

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

import static org.hibernate.cfg.ValidationSettings.JAKARTA_VALIDATION_MODE;
import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;

/// Jakarta Validation activation, constraints and DDL integration.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 240000, max = 244999)
@ValidIdRange(min = 240001, max = 240099)
@SubSystemLogging(
		name = BeanValidationLogging.NAME,
		description = "Jakarta Validation activation, constraints and DDL integration"
)
@Internal
public interface BeanValidationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".beanvalidation";

	BeanValidationLogging BEAN_VALIDATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BeanValidationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 240001, value = "ConstraintComposition type could not be determined. Assuming AND")
	void unknownConstraintCompositionType(@Cause Throwable ex);

	@LogMessage(level = INFO)
	@Message(id = 240002, value = "'" + JAKARTA_VALIDATION_MODE + "' named multiple values: %s")
	void multipleValidationModes(String modes);

	@LogMessage(level = DEBUG)
	@Message(
			id = 240003,
			value = "@NotNull was applied to attribute [%s] which is defined (at least partially) by formula(s); formula portions will be skipped"
	)
	void notNullOnFormulaPortion(String propertyName);

	@LogMessage(level = WARN)
	@Message(id = 240004, value = "Unable to apply constraints on DDL for %s")
	void unableToApplyConstraints(String className, @Cause Exception e);

	@LogMessage(level = DEBUG)
	@Message(id = 240005, value = "Unable to acquire Jakarta Validation ValidatorFactory, skipping activation")
	void validationSkippedWithoutValidatorFactory();
}
