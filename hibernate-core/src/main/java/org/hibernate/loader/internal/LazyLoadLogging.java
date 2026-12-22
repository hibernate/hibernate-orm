package org.hibernate.loader.internal;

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
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Lazy initialization of attributes and proxies.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 723000, max = 723999)
@ValidIdRange(min = 723001, max = 723099)
@SubSystemLogging(
		name = LazyLoadLogging.NAME,
		description = "Lazy initialization of attributes and proxies"
)
@Internal
public interface LazyLoadLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".loader.lazy";

	LazyLoadLogging LAZY_LOAD_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			LazyLoadLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Lazy property fetching available for: %s")
	void lazyPropertyFetchingAvailable(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initializing lazy properties of: %s, field access: %s")
	void initializingLazyProperties(String info, String fieldName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initializing lazy properties from second-level cache")
	void initializingLazyPropertiesFromSecondLevelCache();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initializing lazy properties from datastore (triggered for '%s')")
	void initializingLazyPropertiesFromDatastore(String fieldName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Done initializing lazy properties")
	void lazyPropertiesInitialized();

	@LogMessage(level = WARN)
	@Message(id = 723001, value = "Unable to clean up temporary session after proxy initialization")
	void unableToCleanUpTemporarySession();
}
