package org.hibernate.c3p0.internal;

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

import static org.jboss.logging.Logger.Level.WARN;

/// Configuration of the c3p0 connection pool integration.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 403200, max = 403299)
@ValidIdRange(min = 403201, max = 403299)
@SubSystemLogging(
		name = C3P0Logging.NAME,
		description = "Configuration of the c3p0 connection pool integration"
)
@Internal
public interface C3P0Logging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".connections.pooling.c3p0";

	C3P0Logging C3P0_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			C3P0Logging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 403201,
			value = "Both hibernate-style property '%1$s' and c3p0-style property '%2$s' have been set in Hibernate properties.\nHibernate-style property '%1$s' will be used and c3p0-style property '%2$s' will be ignored"
	)
	void duplicateHibernateAndC3p0Settings(String hibernateStyle,String c3p0Style);
}
