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

/// Detection of dirty entity state, including the properties found dirty.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 610000, max = 614999)
@ValidIdRange(min = 610001, max = 610099)
@SubSystemLogging(
		name = DirtyCheckingLogging.NAME,
		description = "Detection of dirty entity state, including the properties found dirty"
)
@Internal
public interface DirtyCheckingLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".dirtychecking";

	DirtyCheckingLogging DIRTY_CHECKING_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			DirtyCheckingLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Dirty checking collections")
	void dirtyCheckingCollections();

	@LogMessage(level = TRACE)
	@Message(id = 610001, value = "Collection dirty: %s")
	void dirtyCollectionDetected(String info);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "%s is dirty")
	void dirtyPropertyDetected(String qualifiedProperty);

	@LogMessage(level = TRACE)
	@Message(id = 610002, value = "Found dirty properties [%s] (%s)")
	void dirtyPropertiesDetected(String entityInfo, String dirtyPropertyNames);
}
