package org.hibernate.internal;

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

/// Local registration of SessionFactory instances and in-memory lookup by name or UUID.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 251000, max = 251999)
@ValidIdRange(min = 251001, max = 251099)
@SubSystemLogging(
		name = SessionFactoryRegistryLogging.NAME,
		description = "Local registration of SessionFactory instances and in-memory lookup by name or UUID"
)
@Internal
public interface SessionFactoryRegistryLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".factory.registry";

	SessionFactoryRegistryLogging SESSION_FACTORY_REGISTRY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionFactoryRegistryLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Registering SessionFactory [%s] (%s)")
	void registeringSessionFactory(String uuid, String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initializing SessionFactoryRegistry @%s")
	void initializingSessionFactoryRegistry(int hashCode);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Looking up SessionFactory by name '%s'")
	void lookingUpSessionFactoryByName(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Looking up SessionFactory by UUID [%s]")
	void lookingUpSessionFactoryByUuid(String uuid);
}
