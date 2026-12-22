package org.hibernate.event.internal;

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
import static org.jboss.logging.annotations.Message.NONE;

/// Collection state found during a flush, such as dereferenced, unreferenced and updated collections.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 601000, max = 601999)
@ValidIdRange(min = 601001, max = 601099)
@SubSystemLogging(
		name = FlushCollectionLogging.NAME,
		description = "Collection state found during a flush, such as dereferenced, unreferenced and updated collections"
)
@Internal
public interface FlushCollectionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.collection";

	FlushCollectionLogging FLUSH_COLLECTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			FlushCollectionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Skipping uninitialized bytecode-lazy collection: %s")
	void skippingUninitializedBytecodeLazyCollection(String info);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection found: %s, was: %s (initialized)")
	void initializedCollectionReached(String is, String was);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Collection found: %s, was: %s (uninitialized)")
	void uninitializedCollectionReached(String is, String was);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Processing unreferenced collections")
	void processingUnreferencedCollections();

	@LogMessage(level = TRACE)
	@Message(id = 601001, value = "Collection dereferenced: %s")
	void collectionDereferenced(String info);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Found collection with unloaded owner: %s")
	void collectionWithUnloadedOwnerFound(String info);

	@LogMessage(level = TRACE)
	@Message(id = 601002, value = "Forcing initialization of collection [%s] because its role or key changed")
	void forcingCollectionInitialization(String role);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Scheduling collection removes, (re)creates, and updates")
	void schedulingCollectionOperations();
}
