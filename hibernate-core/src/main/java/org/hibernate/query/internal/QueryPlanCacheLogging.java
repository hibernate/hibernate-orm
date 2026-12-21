package org.hibernate.query.internal;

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

/// The cache of query interpretations and query plans.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 703100, max = 703199)
@ValidIdRange(min = 703101, max = 703199)
@SubSystemLogging(
		name = QueryPlanCacheLogging.NAME,
		description = "The cache of query interpretations and query plans"
)
@Internal
public interface QueryPlanCacheLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".query.plan.cache";

	QueryPlanCacheLogging QUERY_PLAN_CACHE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			QueryPlanCacheLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = 703101, value = "Starting query interpretation cache (size %s)")
	void startingQueryInterpretationCache(int maxQueryPlanCount);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving HQL interpretation for [%s]")
	void resolvingHqlInterpretation(String queryString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving native query parameters for [%s]")
	void resolvingNativeQueryParameters(String queryString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving cached query plan for [%s]")
	void resolvingQueryPlan(Object key);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Destroying query interpretation cache")
	void destroyingQueryInterpretationCache();
}
