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

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;

/// Attachment of a persistent collection to a session and detachment from it.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 542000, max = 542999)
@ValidIdRange(min = 542001, max = 542099)
@SubSystemLogging(
		name = CollectionSessionLogging.NAME,
		description = "Attachment of a persistent collection to a session and detachment from it"
)
@Internal
public interface CollectionSessionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".collection.session";

	CollectionSessionLogging COLLECTION_SESSION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CollectionSessionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 542001,
			value = "An unexpected session is defined for a collection, but the collection is not connected to that session. A persistent collection may only be associated with one session at a time. Overwriting session. %s"
	)
	void unexpectedDisconnectedSessionInCollection(String msg);

	@LogMessage(level = TRACE)
	@Message(id = 542002, value = "Scheduling collection removal during reattachment: %s")
	void schedulingCollectionRemovalOnReattachment(String infoString);

	@LogMessage(level = WARN)
	@Message(id = 542003, value = "Detaching an uninitialized collection with enabled filters from a session: %s")
	void enabledFiltersOnSessionDetachment(String collectionInfoString);

	@LogMessage(level = WARN)
	@Message(
			id = 542004,
			value = "Cannot unset session in a collection because an unexpected session is defined. A persistent collection may only be associated with one session at a time. %s"
	)
	void cannotUnsetUnexpectedSessionInCollection(String msg);
}
