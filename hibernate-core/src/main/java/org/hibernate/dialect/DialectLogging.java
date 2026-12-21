package org.hibernate.dialect;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;

/// Dialect resolution and selection, and dialect-specific behavior.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 410000, max = 414999)
@ValidIdRange(min = 410001, max = 410099)
@SubSystemLogging(
		name = DialectLogging.NAME,
		description = "Dialect resolution and selection, and dialect-specific behavior"
)
@Internal
public interface DialectLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".dialect";

	DialectLogging DIALECT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			DialectLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 410001, value = "Sub-resolver threw unexpected exception, continuing to next: %s")
	void dialectResolverFailed(String message);

	@LogMessage(level = WARN)
	@Message(
			id = 410002,
			value = "The %2$s version for [%s] is no longer supported, hence certain features may not work properly.The minimum supported version is %3$s. Check the community dialects project for available legacy versions."
	)
	void unsupportedDatabaseVersion(String databaseName, String actualVersion, String minimumVersion);

	@LogMessage(level = DEBUG)
	@Message(id = 410003, value = "Using dialect: %s")
	void usingDialect(Dialect dialect);
}
