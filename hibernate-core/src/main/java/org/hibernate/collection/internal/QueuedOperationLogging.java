package org.hibernate.collection.internal;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;

/// Operations queued against an uninitialized collection.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 541000, max = 541999)
@ValidIdRange(min = 541001, max = 541099)
@SubSystemLogging(
		name = QueuedOperationLogging.NAME,
		description = "Operations queued against an uninitialized collection"
)
@Internal
public interface QueuedOperationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".collection.queued";

	QueuedOperationLogging QUEUED_OPERATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			QueuedOperationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 541001, value = "Attaching an uninitialized collection with queued operations to a session: %s")
	void queuedOperationOnSessionAttachment(String collectionInfoString);

	@LogMessage(level = WARN)
	@Message(
			id = 541002,
			value = "Attempt to merge an uninitialized collection with queued operations; queued operations will be ignored: %s"
	)
	void ignoringQueuedOperationsOnMerge(String collectionInfoString);

	@LogMessage(level = INFO)
	@Message(id = 541003, value = "Detaching an uninitialized collection with queued operations from a session: %s")
	void queuedOperationOnSessionDetachment(String collectionInfoString);

	@LogMessage(level = DEBUG)
	@Message(
			id = 541004,
			value = "Detaching an uninitialized collection with queued operations from a session due to rollback: %s"
	)
	void queuedOperationOnSessionDetachmentAfterRollback(String collectionInfoString);
}
