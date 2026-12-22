package org.hibernate.stat.internal;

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

/// Execution of individual queries as seen by statistics.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 831000, max = 831999)
@ValidIdRange(min = 831001, max = 831099)
@SubSystemLogging(
		name = QueryStatisticsLogging.NAME,
		description = "Execution of individual queries as seen by statistics"
)
@Internal
public interface QueryStatisticsLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".statistics.query";

	QueryStatisticsLogging QUERY_STATISTICS_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			QueryStatisticsLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 831001, value = "Query: %s, time: %sms, rows: %s")
	void queryExecuted(String query, Long time, Long rows);
}
