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

/// Merging detached, transient and managed entity state.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 512000, max = 512999)
@ValidIdRange(min = 512001, max = 512099)
@SubSystemLogging(
		name = MergeLogging.NAME,
		description = "Merging detached, transient and managed entity state"
)
@Internal
public interface MergeLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".lifecycle.merge";

	MergeLogging MERGE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			MergeLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Ignoring uninitialized proxy in merge")
	void ignoringUninitializedProxy();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Ignoring uninitialized enhanced proxy in merge")
	void ignoringUninitializedEnhancedProxy();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Already in merge process")
	void entityAlreadyBeingMerged();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Already in merge context; adding to merge process")
	void entityAlreadyInMergeContext();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Merging transient instance %s")
	void mergingTransientInstance(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Merging detached instance %s")
	void mergingDetachedInstance(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = 512001, value = "No matching entity found during merge")
	void mergeTargetNotFound();
}
