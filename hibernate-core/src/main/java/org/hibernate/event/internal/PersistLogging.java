package org.hibernate.event.internal;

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

/// Persisting transient entities.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 511000, max = 511999)
@ValidIdRange(min = 511001, max = 511099)
@SubSystemLogging(
		name = PersistLogging.NAME,
		description = "Persisting transient entities"
)
@Internal
public interface PersistLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".lifecycle.persist";

	PersistLogging PERSIST_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			PersistLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Persisting transient instance")
	void persistingTransientInstance();
}
