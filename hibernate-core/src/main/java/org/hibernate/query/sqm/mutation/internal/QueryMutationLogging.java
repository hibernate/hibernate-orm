package org.hibernate.query.sqm.mutation.internal;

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
import static org.jboss.logging.Logger.Level.WARN;

/// Execution of bulk insert, update and delete queries.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 702000, max = 702999)
@ValidIdRange(min = 702001, max = 702099)
@SubSystemLogging(
		name = QueryMutationLogging.NAME,
		description = "Execution of bulk insert, update and delete queries"
)
@Internal
public interface QueryMutationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".query.mutation";

	QueryMutationLogging QUERY_MUTATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			QueryMutationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 702001,
			value = "Multi-table insert is not available due to missing identity and window function support for: %s"
	)
	void multiTableInsertUnavailable(String entityName);

	@LogMessage(level = WARN)
	@Message(id = 702002, value = "Query [%s] targets an immutable entity (query spaces: %s)")
	void immutableEntityUpdateDetected(String sourceQuery, String querySpaces);

	@LogMessage(level = DEBUG)
	@Message(id = 702003, value = "Query [%s] targets an immutable entity (query spaces: %s)")
	void immutableEntityUpdateAllowed(String sourceQuery, String querySpaces);
}
