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

import static org.jboss.logging.Logger.Level.ERROR;

/// Assertion failures, which indicate a bug in Hibernate.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 870000, max = 874999)
@ValidIdRange(min = 870001, max = 870099)
@SubSystemLogging(
		name = AssertionLogging.NAME,
		description = "Assertion failures, which indicate a bug in Hibernate"
)
@Internal
public interface AssertionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".assertion";

	AssertionLogging ASSERTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			AssertionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = ERROR)
	@Message(id = 870001, value = "Assertion failure (possible Hibernate bug or unsafe session usage): %s")
	void assertionFailed(Throwable throwable);
}
