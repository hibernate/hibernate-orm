package org.hibernate.query.spi;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.ScrollMode;
import org.hibernate.ScrollableResults;
import org.hibernate.query.Query;
import org.hibernate.sql.results.spi.ResultsConsumer;

/**
 * General contract for performing execution of a query returning results.  These
 * are the methods delegated to by the Query impls in response to {@link Query#list()},
 * {@link Query#uniqueResult}, {@link Query#uniqueResultOptional},
 * {@link Query#getResultList}, {@link Query#getSingleResult} and
 * {@link Query#scroll}.
 *
 * todo (6.0) : ? - can this be re-used for handling entity and collection loads as well?
 *
 * todo (6.0) : Stream/Spliterator version as well?  depends on answer to ^^
 * 		short term it makes no sense to return a Stream/Spliterator for entity
 * 		or collection loads.  Long term it might if/when we start to define
 * 		Session#stream(Class entityClass) style API
 *
 * @since 6.0
 *
 * @author Steve Ebersole
 */
@Incubating(since = "6.0")
public interface SelectQueryPlan<R> extends QueryPlan {
	/**
	 * Execute the query
	 *
	 * @since 6.4
	 */
	@org.hibernate.SPI(org.hibernate.SPI.Role.SUPPLY)
	<T> T executeQuery(DomainQueryExecutionContext executionContext, ResultsConsumer<T, R> resultsConsumer);
	/**
	 * Perform (execute) the query returning a List
	 */
	List<R> performList(DomainQueryExecutionContext executionContext);

	/**
	 * Perform (execute) the query returning a ScrollableResults.
	 * Returns {@code null}, without executing the SQL query, if the caller must
	 * fall back to materializing the result list.
	 */
	@Nullable
	ScrollableResults<R> performScroll(ScrollMode scrollMode, DomainQueryExecutionContext executionContext);

}
