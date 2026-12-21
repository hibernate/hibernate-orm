package org.hibernate.engine.jdbc.internal;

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

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// LOB creation strategy and closing of LOB streams.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 422000, max = 422999)
@ValidIdRange(min = 422001, max = 422099)
@SubSystemLogging(
		name = JdbcLobLogging.NAME,
		description = "LOB creation strategy and closing of LOB streams"
)
@Internal
public interface JdbcLobLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jdbc.lob";

	JdbcLobLogging JDBC_LOB_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JdbcLobLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 422001, value = "Disabling contextual LOB creation as %s is true")
	void disablingContextualLobCreationBySetting(String settingName);

	@LogMessage(level = DEBUG)
	@Message(id = 422002, value = "Disabling contextual LOB creation as connection was null")
	void disablingContextualLobCreationWithoutConnection();

	@LogMessage(level = DEBUG)
	@Message(
			id = 422003,
			value = "Disabling contextual LOB creation as JDBC driver reported JDBC version [%s] less than 4"
	)
	void disablingContextualLobCreationForJdbcVersion(int jdbcMajorVersion);

	@LogMessage(level = DEBUG)
	@Message(id = 422004, value = "Disabling contextual LOB creation as Dialect reported it is not supported")
	void disablingContextualLobCreationForDialect();

	@LogMessage(level = DEBUG)
	@Message(id = 422005, value = "Disabling contextual LOB creation as createClob() method threw error: %s")
	void contextualClobCreationFailed(Throwable t);

	@LogMessage(level = DEBUG)
	@Message(id = 422006, value = "Disabling contextual NCLOB creation as createNClob() method threw error: %s")
	void contextualNClobCreationFailed(Throwable t);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Falling back to non-contextual LOB creation")
	void fallingBackToNonContextualLobCreation();

	@LogMessage(level = WARN)
	@Message(id = 422007, value = "Could not close input stream")
	void unableToCloseInputStream(@Cause IOException e);

	@LogMessage(level = WARN)
	@Message(id = 422008, value = "IOException occurred closing output stream")
	void unableToCloseOutputStream(@Cause IOException e);

	@LogMessage(level = WARN)
	@Message(id = 422009, value = "IOException occurred closing stream")
	void unableToCloseStream(@Cause IOException e);
}
