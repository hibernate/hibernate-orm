package org.hibernate.jpa.internal;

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

/// Requesting and installing class transformers through the persistence unit.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 214100, max = 214199)
@ValidIdRange(min = 214101, max = 214199)
@SubSystemLogging(
		name = ClassTransformerLogging.NAME,
		description = "Requesting and installing class transformers through the persistence unit"
)
@Internal
public interface ClassTransformerLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.jpa.transformer";

	ClassTransformerLogging CLASS_TRANSFORMER_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ClassTransformerLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "PersistenceProvider#getClassTransformer called for PU named '%s' on classloader %s")
	void classTransformerRequested(String persistenceUnitName, String loadingClassLoader);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "PersistenceProvider#getClassTransformer called multiple times for PU named '%s' on classloader %s"
	)
	void duplicateClassTransformerRequest(String persistenceUnitName, String loadingClassLoader);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Pushing class transformers for PU named '%s' on loading classloader %s")
	void pushingClassTransformers(String persistenceUnitName, String loadingClassLoader);

	@LogMessage(level = DEBUG)
	@Message(id = 214101, value = "Pushing class transformers not supported for PU named '%s'")
	void classTransformerPushUnsupported(String persistenceUnitName);
}
