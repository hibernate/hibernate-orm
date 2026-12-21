package org.hibernate.engine.jndi.internal;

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

import static org.jboss.logging.Logger.Level.INFO;

/// Shared naming context handling.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 260000, max = 264999)
@ValidIdRange(min = 260001, max = 260099)
@SubSystemLogging(
		name = JndiLogging.NAME,
		description = "Shared naming context handling"
)
@Internal
public interface JndiLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jndi";

	JndiLogging JNDI_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JndiLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 260001, value = "Error closing InitialContext [%s]")
	void unableToCloseInitialContext(String string);
}
