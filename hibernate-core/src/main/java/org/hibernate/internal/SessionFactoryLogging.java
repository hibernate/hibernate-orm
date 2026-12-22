package org.hibernate.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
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
import java.util.Map;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// SessionFactory creation, initialization, current-session setup and closing.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 250000, max = 254999)
@ValidIdRange(min = 250001, max = 250099)
@SubSystemLogging(
		name = SessionFactoryLogging.NAME,
		description = "SessionFactory creation, initialization, current-session setup and closing"
)
@Internal
public interface SessionFactoryLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".factory";

	SessionFactoryLogging SESSION_FACTORY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionFactoryLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Building session factory using internal StandardServiceRegistryBuilder")
	void buildingSessionFactoryWithInternalRegistryBuilder();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Building session factory using provided StandardServiceRegistry")
	void buildingSessionFactoryWithProvidedRegistry();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Instantiating factory [%s] with settings: %s")
	void instantiatingSessionFactory(String uuid, Map<String, Object> settings);

	@LogMessage(level = WARN)
	@Message(id = 250001, value = "Unable to construct current session context [%s]")
	void unableToConstructCurrentSessionContext(String sessionContextType, @Cause Throwable throwable);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Closing factory [%s]")
	void closingSessionFactory(String uuid);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Already closed")
	void sessionFactoryAlreadyClosed();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Building session factory")
	void buildingSessionFactory();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Eating error closing factory after failed instantiation")
	void ignoringSessionFactoryCloseFailureDuringCleanup();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Instantiated factory: %s")
	void sessionFactoryInstantiated(String uuid);
}
