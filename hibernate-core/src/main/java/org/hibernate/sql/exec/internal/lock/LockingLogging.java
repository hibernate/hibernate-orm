package org.hibernate.sql.exec.internal.lock;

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
import static org.jboss.logging.annotations.Message.NONE;

/// Pessimistic locking, including follow-on locking.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 740000, max = 744999)
@ValidIdRange(min = 740001, max = 740099)
@SubSystemLogging(
		name = LockingLogging.NAME,
		description = "Pessimistic locking, including follow-on locking"
)
@Internal
public interface LockingLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".locking";

	LockingLogging LOCKING_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			LockingLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Loaded values collected for locking:\n%s")
	void loadedValuesCollectedForLocking(String summary);

	@LogMessage(level = DEBUG)
	@Message(id = 740001, value = "Starting follow-on locking process - %s")
	void startingFollowOnLocking(String entityName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Adding table '%s' for follow-on locking - %s")
	void addingTableForFollowOnLocking(String tableName, String entityName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Follow-on locking for collection table '%s' - %s")
	void followOnLockingForCollectionTable(String keyTableName, String rootPathName);

	@LogMessage(level = DEBUG)
	@Message(id = 740002, value = "Starting include-collections locking process - %s")
	void startingCollectionLocking(String entityName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Collection locking for collection table '%s' - %s")
	void collectionLockingForCollectionTable(String keyTableName, String rootPathName);
}
