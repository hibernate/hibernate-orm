package org.hibernate.boot.registry.selector.internal;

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

/// Registering, replacing and unregistering named strategies.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 221000, max = 221999)
@ValidIdRange(min = 221001, max = 221099)
@SubSystemLogging(
		name = StrategySelectorLogging.NAME,
		description = "Registering, replacing and unregistering named strategies"
)
@Internal
public interface StrategySelectorLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".service.strategy";

	StrategySelectorLogging STRATEGY_SELECTOR_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			StrategySelectorLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registering non-interface strategy : %s")
	void registeringNonInterfaceStrategy(String roleName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Strategy selector for %s: '%s' -> %s")
	void strategyMapping(String strategySimpleName, String name, String implementationName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Strategy selector for %s: '%s' -> %s (replacing %s)")
	void replacingStrategyMapping(String strategySimpleName, String name, String implementationName, String oldImplementationName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Named strategy map did not exist on call to unregister")
	void strategyMapMissingOnUnregister();
}
