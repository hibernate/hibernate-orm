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
import java.util.UUID;

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Serialization and deserialization of a session and its persistence context.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 504000, max = 504999)
@ValidIdRange(min = 504001, max = 504099)
@SubSystemLogging(
		name = SessionSerializationLogging.NAME,
		description = "Serialization and deserialization of a session and its persistence context"
)
@Internal
public interface SessionSerializationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".session.serialization";

	SessionSerializationLogging SESSION_SERIALIZATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionSerializationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting serialization of [%s] EntityEntry entries")
	void serializingEntityEntries(int count);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting deserialization of [%s] EntityEntry entries")
	void deserializingEntityEntries(int count);

	@LogMessage(level = ERROR)
	@Message(id = 504001, value = "Unable to deserialize [%s]")
	void unableToDeserializeEntityEntry(String entityEntryClassName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deserializing persistence context")
	void deserializingPersistenceContext();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Deserializing Session [%s]")
	void deserializingSession(UUID sessionIdentifier);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Encountered pruned proxy")
	void prunedProxyEncountered();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Serializing persistence context")
	void serializingPersistenceContext();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Serializing Session [%s]")
	void serializingSession(UUID sessionIdentifier);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting deserialization of [%s] %s entries")
	void deserializingPersistenceContextEntries(int count, String keysName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting serialization of [%s] %s entries")
	void serializingPersistenceContextEntries(int count, String keysName);
}
