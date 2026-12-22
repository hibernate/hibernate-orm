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
import java.util.Locale;

import static org.hibernate.cfg.JdbcSettings.DRIVER;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_JDBC_DRIVER;
import static org.hibernate.cfg.JdbcSettings.JPA_JDBC_DRIVER;
import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Configuration, creation and cleanup of connection pools, common to every pool integration.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 403000, max = 403999)
@ValidIdRange(min = 403001, max = 403099)
@SubSystemLogging(
		name = ConnectionPoolLogging.NAME,
		description = "Configuration, creation and cleanup of connection pools, common to every pool integration"
)
@Internal
public interface ConnectionPoolLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".connections.pooling";

	ConnectionPoolLogging CONNECTION_POOL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ConnectionPoolLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Configuring connection pool [%s]")
	void configuringConnectionPool(String type);

	@LogMessage(level = WARN)
	@Message(
			id = 403001,
			value = "No JDBC Driver class was specified by property '" + JAKARTA_JDBC_DRIVER + "', '" + JPA_JDBC_DRIVER + "', or '" + DRIVER + "'"
	)
	void jdbcDriverClassNotSpecified();

	@LogMessage(level = DEBUG)
	@Message(id = 403002, value = "Could not create connection pool")
	void unableToInstantiateConnectionPool(@Cause Exception e);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Cleaning up connection pool [%s]")
	void cleaningUpConnectionPool(String info);

	@LogMessage(level = WARN)
	@Message(id = 403003, value = "Could not destroy connection pool")
	void unableToDestroyConnectionPool(@Cause Exception e);
}
