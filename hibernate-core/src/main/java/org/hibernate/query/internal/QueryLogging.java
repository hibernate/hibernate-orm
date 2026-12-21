package org.hibernate.query.internal;

import org.hibernate.HibernateException;
import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;

/// Query handling, covering HQL interpretation, bulk mutation queries and query plans.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 700000, max = 704999)
@ValidIdRange(min = 700001, max = 700099)
@SubSystemLogging(
		name = QueryLogging.NAME,
		description = "Query handling, covering HQL interpretation, bulk mutation queries and query plans"
)
@Internal
public interface QueryLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".query";

	QueryLogging QUERY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			QueryLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = ERROR)
	@Message(id = 700001, value = "Error in named query: %s")
	void namedQueryValidationFailed(String queryName, @Cause HibernateException e);

	@LogMessage(level = INFO)
	@Message(id = 700002, value = "Ignoring unrecognized query hint [%s]")
	void ignoringUnrecognizedQueryHint(String hintName);

	@LogMessage(level = WARN)
	@Message(id = 700003, value = "Function template anticipated %s arguments, but %s arguments encountered")
	void tooFewFunctionArguments( int anticipatedNumberOfArguments, int numberOfArguments);

	@LogMessage(level = WARN)
	@Message(
			id = 700004,
			value = "Dialect [%s] limits the number of elements in an IN predicate to %s entries.  However, the given parameter list [%s] contained %s entries, which will likely cause failures to execute the query in the database"
	)
	void inPredicateLimitExceeded(String dialectName, int limit, String paramName, int size);

	@LogMessage(level = WARN)
	@Message(id = 700005, value = "firstResult/maxResults specified with collection fetch; applying in memory")
	void applyingInMemoryPaginationWithCollectionFetch();
}
