package org.hibernate.cache.internal;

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
import java.util.Set;

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Reads from and writes to the query results cache, including the reason a read was skipped.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 733100, max = 733199)
@ValidIdRange(min = 733101, max = 733199)
@SubSystemLogging(
		name = QueryResultsCacheLogging.NAME,
		description = "Reads from and writes to the query results cache, including the reason a read was skipped"
)
@Internal
public interface QueryResultsCacheLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".cache.query.results";

	QueryResultsCacheLogging QUERY_RESULTS_CACHE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			QueryResultsCacheLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = 733101, value = "Skipping query results cache read: %s (cache mode %s)")
	void skippingQueryResultsCacheRead(String queryCacheStatus, String cacheModeName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Reading query result cache data [%s]")
	void readingQueryResultsCache(String cacheModeName);

	@LogMessage(level = TRACE)
	@Message(id = 733102, value = "Affected query spaces unexpectedly empty")
	void affectedQuerySpacesUnexpectedlyEmpty();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Affected query spaces %s")
	void affectedQuerySpaces(Set<String> querySpaces);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Checking cached query results in region '%s'")
	void checkingCachedQueryResults(String regionName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Query results were not found in cache")
	void cachedQueryResultsNotFound();

	@LogMessage(level = TRACE)
	@Message(id = 733103, value = "Cached query results were stale")
	void cachedQueryResultsStale();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Returning cached query results")
	void returningCachedQueryResults();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Caching query results in region '%s' with timestamp %s")
	void cachingQueryResults(String regionName, long timestamp);
}
