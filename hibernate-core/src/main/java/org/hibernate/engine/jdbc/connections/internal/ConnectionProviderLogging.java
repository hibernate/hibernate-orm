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

import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.WARN;

/// Selection, instantiation and configuration of the connection provider.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 402000, max = 402999)
@ValidIdRange(min = 402001, max = 402099)
@SubSystemLogging(
		name = ConnectionProviderLogging.NAME,
		description = "Selection, instantiation and configuration of the connection provider"
)
@Internal
public interface ConnectionProviderLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".connections.provider";

	ConnectionProviderLogging CONNECTION_PROVIDER_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ConnectionProviderLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 402001, value = "Ignoring setting '%s' for connection provider [%s]")
	void ignoringConnectionProviderSetting(String setting, Class<?> provider);

	@LogMessage(level = INFO)
	@Message(id = 402002, value = "Instantiating explicit connection provider: %s")
	void instantiatingExplicitConnectionProvider(String providerClassName);

	@LogMessage(level = WARN)
	@Message(id = 402003, value = "Unable to instantiate connection provider '%s'")
	void unableToInstantiateConnectionProvider(String strategy);

	@LogMessage(level = WARN)
	@Message(id = 402004, value = "No appropriate connection provider encountered; client must supply connections")
	void noSuitableConnectionProvider();

	@LogMessage(level = WARN)
	@Message(id = 402005, value = "Could not set login timeout")
	void unableToSetLoginTimeout(@Cause SQLException e);
}
