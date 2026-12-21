package org.hibernate.engine.jdbc.connections.internal;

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
import java.sql.SQLException;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Activity of the built-in connection pool, which is not intended for production use.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 403100, max = 403199)
@ValidIdRange(min = 403101, max = 403199)
@SubSystemLogging(
		name = BuiltInConnectionPoolLogging.NAME,
		description = "Activity of the built-in connection pool, which is not intended for production use"
)
@Internal
public interface BuiltInConnectionPoolLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".connections.pooling.builtin";

	BuiltInConnectionPoolLogging BUILT_IN_CONNECTION_POOL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BuiltInConnectionPoolLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 403101, value = "Using built-in connection pool (not intended for production use)")
	void usingHibernateBuiltInConnectionPool();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "No driver class specified")
	void noExplicitDriverClass();

	@LogMessage(level = INFO)
	@Message(id = 403102, value = "Available JDBC drivers: [%s]")
	void availableJdbcDrivers(String availableDrivers);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "No connection creator factory class specified")
	void noExplicitConnectionCreatorFactoryClass();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Initializing connection pool with %s connections")
	void initializingConnectionPool(int size);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Adding %s connections to the pool")
	void addingConnectionsToPool(int numberToBeAdded);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Connection pool now considered primed; min-size will be maintained")
	void connectionPoolPrimed();

	@LogMessage(level = DEBUG)
	@Message(id = 403103, value = "Connection preparation failed, closing pooled connection")
	void pooledConnectionPreparationFailed(@Cause Throwable t);

	@LogMessage(level = DEBUG)
	@Message(id = 403104, value = "Connection release failed, closing pooled connection")
	void pooledConnectionReleaseFailed(@Cause Throwable t);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Removing %s connections from the pool")
	void removingConnectionsFromPool(int numberToBeRemoved);

	@LogMessage(level = DEBUG)
	@Message(id = 403105, value = "Connection remove failed")
	void unableToRemoveConnectionFromPool();

	@LogMessage(level = WARN)
	@Message(id = 403106, value = "Problem closing pooled connection")
	void unableToClosePooledConnection(@Cause SQLException e);

	@LogMessage(level = ERROR)
	@Message(id = 403107, value = "Connection leak detected: there are %s unclosed connections")
	void connectionLeakDetected(int allocationCount);
}
