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

/// Serialization of a SessionFactory and resolution of serialized factories or sessions.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 252000, max = 252999)
@ValidIdRange(min = 252001, max = 252099)
@SubSystemLogging(
		name = SessionFactorySerializationLogging.NAME,
		description = "Serialization of a SessionFactory and resolution of serialized factories or sessions"
)
@Internal
public interface SessionFactorySerializationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".factory.serialization";

	SessionFactorySerializationLogging SESSION_FACTORY_SERIALIZATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionFactorySerializationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Serializing factory [%s]")
	void serializingSessionFactory(String uuid);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Deserialized factory [%s]")
	void sessionFactoryDeserialized(String uuid);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deserializing factory")
	void deserializingSessionFactory();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolved factory by name: '%s'")
	void sessionFactoryResolvedByName(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolved factory by UUID: [%s]")
	void sessionFactoryResolvedByUuid(String uuid);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving factory from deserialized session")
	void resolvingSessionFactoryFromDeserializedSession();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving serialized factory")
	void resolvingSerializedSessionFactory();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Serialized factory")
	void sessionFactorySerialized();
}
