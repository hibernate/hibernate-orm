package org.hibernate.id.enhanced;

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

import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Sequence-style generator decisions, increment size mismatches and sequence reads.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 321200, max = 321299)
@ValidIdRange(min = 321201, max = 321299)
@SubSystemLogging(
		name = SequenceGeneratorLogging.NAME,
		description = "Sequence-style generator decisions, increment size mismatches and sequence reads"
)
@Internal
public interface SequenceGeneratorLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".id.generation.sequence";

	SequenceGeneratorLogging SEQUENCE_GENERATOR_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SequenceGeneratorLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 321201,
			value = "The increment size of the sequence '%s' is set to [%d] in the entity mapping but the mapped database sequence increment size is [%d]"
	)
	void sequenceIncrementSizeMismatch(String sequenceName, int incrementSize, int databaseIncrementSize);

	@LogMessage(level = TRACE)
	@Message(
			id = 321202,
			value = "The increment size of the sequence '%s' is set to [%d] in the entity mapping but the mapped database sequence increment size is [%d] - the database sequence increment size will take precedence to avoid identifier allocation conflicts."
	)
	void sequenceIncrementSizeMismatchFixed(String sequenceName, int incrementSize, int databaseIncrementSize);

	@LogMessage(level = WARN)
	@Message(
			id = 321203,
			value = "Sequence-style generator configuration specified explicit optimizer [%s], but [%s=%s]; using optimizer [%s] increment default of [%s]"
	)
	void adjustingIncrementSizeForNoopOptimizer( String none, String incrementParam, int incrementSize, String positiveOrNegative, int defaultIncrementSize);

	@LogMessage(level = INFO)
	@Message(
			id = 321204,
			value = "Forcing table use for sequence-style generator due to pooled optimizer selection where db does not support pooled sequences"
	)
	void usingTableForUnsupportedPooledSequence();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Sequence value retrieved from database: %s")
	void sequenceValueRetrievedFromDatabase(Number sequenceValue);
}
