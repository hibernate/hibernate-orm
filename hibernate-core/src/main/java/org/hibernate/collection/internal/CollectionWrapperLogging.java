package org.hibernate.collection.internal;

import org.hibernate.Internal;
import org.hibernate.engine.spi.CollectionEntry;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.io.Serializable;
import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Creation and replacement of persistent collection wrappers.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 543000, max = 543999)
@ValidIdRange(min = 543001, max = 543099)
@SubSystemLogging(
		name = CollectionWrapperLogging.NAME,
		description = "Creation and replacement of persistent collection wrappers"
)
@Internal
public interface CollectionWrapperLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".collection.wrapper";

	CollectionWrapperLogging COLLECTION_WRAPPER_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CollectionWrapperLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Created collection wrapper for: %s")
	void collectionWrapperCreated(String s);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Wrapped collection in role: %s")
	void collectionWrappedForRole(String role);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Requested stored snapshot reset to %s for %s")
	void collectionSnapshotResetRequested(Serializable storedSnapshot, CollectionEntry collectionEntry);
}
