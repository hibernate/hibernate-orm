package org.hibernate.collection.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.WARN;

/**
 * Subsystem logging related to PersistentCollection runtime events
 */
@SubSystemLogging(
		name = CollectionLogger.NAME,
		description = "Logging related to persistent collection lifecycle and operations"
)
@MessageLogger(projectCode = "HHH")
@ValidIdRange(min = 90030001, max = 90031000)
@Internal
public interface CollectionLogger extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".collection";

	CollectionLogger COLLECTION_LOGGER = Logger.getMessageLogger( MethodHandles.lookup(), CollectionLogger.class, NAME, Locale.ROOT );

	@LogMessage(level = WARN)
	@Message(id = 90030001, value = "Unable to close temporary session used to load lazy collection associated to no session")
	void unableToCloseTemporarySession();

}
