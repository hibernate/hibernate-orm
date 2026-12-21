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

/// Entity state found during a flush and the decision to update an entity.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 602000, max = 602999)
@ValidIdRange(min = 602001, max = 602099)
@SubSystemLogging(
		name = FlushEntityLogging.NAME,
		description = "Entity state found during a flush and the decision to update an entity"
)
@Internal
public interface FlushEntityLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".flush.entity";

	FlushEntityLogging FLUSH_ENTITY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			FlushEntityLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Scheduling update for entity %s")
	void schedulingEntityUpdate(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 602001, value = "Scheduling update for immutable, deleted entity %s")
	void schedulingImmutableDeletedEntityUpdate(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 602002, value = "Scheduling update for non-modifiable, deleted entity %s")
	void schedulingNonModifiableDeletedEntityUpdate(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 602003, value = "Scheduling update for deleted entity %s")
	void schedulingDeletedEntityUpdate(String infoString);
}
