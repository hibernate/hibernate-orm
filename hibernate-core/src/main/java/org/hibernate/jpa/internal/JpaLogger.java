package org.hibernate.jpa.internal;

import org.hibernate.Internal;
import org.hibernate.internal.SessionLogging;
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

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;

/**
 * Miscellaneous logging related to Jakarta Persistence compatibility.
 */
@SubSystemLogging(
		name = SessionLogging.NAME,
		description = "Logging related to Jakarta Persistence compatibility"
)
@MessageLogger(projectCode = "HHH")
@ValidIdRange(min=8001,max = 10000)
@Internal
public interface JpaLogger extends BasicLogger {

	String NAME = SubSystemLogging.BASE + ".jpa";

	JpaLogger JPA_LOGGER = Logger.getMessageLogger( MethodHandles.lookup(), JpaLogger.class, NAME, Locale.ROOT );

	@LogMessage(level = WARN)
	@Message(id = 8193, value = "Overriding %s is dangerous, this might break the JPA specification implementation")
	void overridingTransactionStrategyDangerous(String transactionStrategy);

	@LogMessage(level = WARN)
	@Message(id = 8516, value = "Failed to discover types for enhancement from class: %s")
	void enhancementDiscoveryFailed(String className, @Cause Throwable cause);

	@LogMessage(level = DEBUG)
	@Message(id = 8520, value = "Removed integration override setting [%s] due to normalization")
	void removedIntegrationOverride(String key);

	@LogMessage(level = DEBUG)
	@Message(id = 8521, value = "Removed merged setting [%s] due to normalization")
	void removedMergedSetting(String key);

	@LogMessage(level = DEBUG)
	@Message(id = 8538, value = "PersistenceUnitTransactionType defaulting to RESOURCE_LOCAL")
	void fallingBackToResourceLocal();

	// ProviderChecker

	// FlushModeTypeHelper

	@LogMessage(level = DEBUG)
	@Message(id = 8546,
			value = """
					Interpreting Hibernate 'FlushMode.ALWAYS' as JPA 'FlushModeType.AUTO'\
					(may cause problems if relying on FlushMode.ALWAYS-specific behavior)""")
	void interpretingFlushModeAlwaysAsJpaAuto();

	@LogMessage(level = DEBUG)
	@Message(id = 8547,
			value = """
					Interpreting Hibernate 'FlushMode.MANUAL' as JPA 'FlushModeType.COMMIT'\
					(may cause problems if relying on FlushMode.MANUAL-specific behavior)""")
	void interpretingFlushModeManualAsJpaCommit();

	@LogMessage(level = TRACE)
	@Message(id = 8548, value = "Attempting to interpret external setting [%s] as FlushMode name")
	void attemptingToInterpretExternalSettingAsFlushModeName(String externalName);

	@LogMessage(level = TRACE)
	@Message(id = 8549, value = "Attempting to interpret external setting [%s] as FlushModeType name")
	void attemptingToInterpretExternalSettingAsFlushModeTypeName(String externalName);

}
