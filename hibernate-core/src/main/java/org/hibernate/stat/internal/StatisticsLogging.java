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

import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Statistics collection and the summary of collected statistics.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 830000, max = 834999)
@ValidIdRange(min = 830001, max = 830099)
@SubSystemLogging(
		name = StatisticsLogging.NAME,
		description = "Statistics collection and the summary of collected statistics"
)
@Internal
public interface StatisticsLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".statistics";

	StatisticsLogging STATISTICS_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			StatisticsLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Statistics initialized")
	void statisticsInitialized();

	@LogMessage(level = TRACE)
	@Message(id = 830001, value = "Statistics collection enabled")
	void statisticsEnabled();

	@LogMessage(level = TRACE)
	@Message(id = 830002, value = "Statistics collection disabled")
	void statisticsDisabled();

	@LogMessage(level = TRACE)
	@Message(id = 830003, value = "Statistics reset")
	void statisticsReset();

	@LogMessage(level = INFO)
	@Message(
			id = 830004,
			value = "Logging statistics:\n\tStart time: %s\n\tSessions opened (closed): %s (%s)\n\tTransactions started (successful): %s (%s)\n\tOptimistic lock failures: %s\n\tFlushes: %s\n\tConnections obtained: %s\n\tStatements prepared (closed): %s (%s)\n\tSecond-level cache puts: %s\n\tSecond-level cache hits (misses): %s (%s)\n\tEntities loaded: %s\n\tEntities fetched: %s (minimize this)\n\tEntities updated, upserted, inserted, deleted: %s, %s, %s, %s\n\tCollections loaded: %s\n\tCollections fetched: %s (minimize this)\n\tCollections updated, removed, recreated: %s, %s, %s\n\tNatural id queries executed on database: %s\n\tNatural id cache puts: %s\n\tNatural id cache hits (misses): %s (%s)\n\tMax natural id query execution time: %s ms\n\tQueries executed on database: %s\n\tQuery cache puts: %s\n\tQuery cache hits (misses): %s (%s)\n\tMax query execution time: %s ms\n\tUpdate timestamps cache puts: %s\n\tUpdate timestamps cache hits (misses): %s (%s)\n\tQuery plan cache hits (misses): %s (%s)\n"
	)
	void statisticsSummary( long startTime, long sessionOpenCount, long sessionCloseCount, long transactionCount, long committedTransactionCount, long optimisticFailureCount, long flushCount, long connectCount, long prepareStatementCount, long closeStatementCount, long secondLevelCachePutCount, long secondLevelCacheHitCount, long secondLevelCacheMissCount, long entityLoadCount, long entityFetchCount, long entityUpdateCount, long entityUpsertCount, long entityInsertCount, long entityDeleteCount, long collectionLoadCount, long collectionFetchCount, long collectionUpdateCount, long collectionRemoveCount, long collectionRecreateCount, long naturalIdQueryExecutionCount, long naturalIdCachePutCount, long naturalIdCacheHitCount, long naturalIdCacheMissCount, long naturalIdQueryExecutionMaxTime, long queryExecutionCount, long queryCachePutCount, long queryCacheHitCount, long queryCacheMissCount, long queryExecutionMaxTime, long updateTimestampsCachePutCount, long updateTimestampsCacheHitCount, long updateTimestampsCacheMissCount, long queryPlanCacheHitCount, long queryPlanCacheMissCount);
}
