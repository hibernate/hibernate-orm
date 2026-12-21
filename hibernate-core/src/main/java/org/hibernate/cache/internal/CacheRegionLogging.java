package org.hibernate.cache.internal;

import org.hibernate.Internal;
import org.hibernate.cache.spi.CacheKeysFactory;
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
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Cache region factories and regions, including their configuration and startup.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 734000, max = 734999)
@ValidIdRange(min = 734001, max = 734099)
@SubSystemLogging(
		name = CacheRegionLogging.NAME,
		description = "Cache region factories and regions, including their configuration and startup"
)
@Internal
public interface CacheRegionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".cache.region";

	CacheRegionLogging CACHE_REGION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CacheRegionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 734001, value = "Cannot default RegionFactory since no RegionFactory strategies were registered")
	void noRegionFactoryStrategiesRegistered();

	@LogMessage(level = DEBUG)
	@Message(
			id = 734002,
			value = "Cannot default RegionFactory based on registered strategies as %s RegionFactory strategies were registered (explicitly set 'hibernate.cache.region.factory_class')"
	)
	void multipleRegionFactoryStrategiesRegistered(int size);

	@LogMessage(level = DEBUG)
	@Message(id = 734003, value = "Second-level cache disabled")
	void secondLevelCacheDisabled();

	@LogMessage(level = INFO)
	@Message(id = 734004, value = "Second-level cache region factory [%s]")
	void secondLevelCacheRegionFactory(String name);

	@LogMessage(level = WARN)
	@Message(
			id = 734005,
			value = "Attempt to start an already-started RegionFactory, probably because a SessionFactory was not closed. Using previously created RegionFactory."
	)
	void regionFactoryAlreadyStarted();

	@LogMessage(level = WARN)
	@Message(
			id = 734006,
			value = "Using legacy cache name [%2$s] because configuration could not be found for cache [%1$s]. Update configuration to rename cache [%2$s] to [%1$s]."
	)
	void usingLegacyCacheName(String currentName, String legacyName);

	@LogMessage(level = WARN)
	@Message(
			id = 734007,
			value = "Missing cache region [%1$s] was created with provider-specific default policies. Explicitly configure the region and its policies, or disable this warning by setting '%2$s' to '%3$s'."
	)
	void missingCacheCreated(String regionName, String configurationPropertyToDisableKey, String configurationPropertyToDisableValue);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "DomainDataRegion created [%s]; key-factory = %s")
	void domainDataRegionCreated(String regionName, CacheKeysFactory keyFactory);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Generating entity cache access: %s [%s]")
	void generatingEntityCacheAccess(String entityName, String accessType);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Generating natural id access: %s [%s]")
	void generatingNaturalIdCacheAccess(String role, String accessType);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Generating collection cache access: %s [%s]")
	void generatingCollectionCacheAccess(String role, String accessType);

	@LogMessage(level = WARN)
	@Message(
			id = 734008,
			value = "Cache region [%1$s] has the access type '%2$s' which is not supported by [%3$s]. Ensure cache implementation supports JTA transactions."
	)
	void unsupportedCacheAccessType(String regionName, String accessType, String regionFactoryClass);

	@LogMessage(level = DEBUG)
	@Message(id = 734009, value = "Attempt to stop an already-stopped RegionFactory.")
	void regionFactoryAlreadyStopped();
}
