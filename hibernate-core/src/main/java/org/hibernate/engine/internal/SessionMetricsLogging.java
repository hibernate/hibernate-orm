package org.hibernate.engine.internal;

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

/// Metrics collected for a session and reported when it closes.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 840000, max = 844999)
@ValidIdRange(min = 840001, max = 840099)
@SubSystemLogging(
		name = SessionMetricsLogging.NAME,
		description = "Metrics collected for a session and reported when it closes"
)
@Internal
public interface SessionMetricsLogging extends BasicLogger {
	String NAME = "org.hibernate.session.metrics";

	SessionMetricsLogging SESSION_METRICS_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionMetricsLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(
			id = 840001,
			value = "Logging session metrics:\n\t%s ns acquiring %s JDBC connections\n\t%s ns releasing %s JDBC connections\n\t%s ns preparing %s JDBC statements\n\t%s ns executing %s JDBC statements\n\t%s ns executing %s JDBC batches\n\t%s ns performing %s second-level cache puts\n\t%s ns performing %s second-level cache hits\n\t%s ns performing %s second-level cache misses\n\t%s ns executing %s flushes (flushing a total of %s entities and %s collections)\n\t%s ns executing %s pre-partial-flushes\n\t%s ns executing %s partial-flushes (flushing a total of %s entities and %s collections)\n"
	)
	void sessionMetrics( long jdbcConnectionAcquisitionTime, int jdbcConnectionAcquisitionCount, long jdbcConnectionReleaseTime, int jdbcConnectionReleaseCount, long jdbcPrepareStatementTime, int jdbcPrepareStatementCount, long jdbcExecuteStatementTime, int jdbcExecuteStatementCount, long jdbcExecuteBatchTime, int jdbcExecuteBatchCount, long cachePutTime, int cachePutCount, long cacheHitTime, int cacheHitCount, long cacheMissTime, int cacheMissCount, long flushTime, int flushCount, long flushEntityCount, long flushCollectionCount, long prePartialFlushTime, int prePartialFlushCount, long partialFlushTime, int partialFlushCount, long partialFlushEntityCount, long partialFlushCollectionCount);
}
