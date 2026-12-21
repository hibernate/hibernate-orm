package org.hibernate.event.internal;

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

/// Refreshing entity state from the database.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 513000, max = 513999)
@ValidIdRange(min = 513001, max = 513099)
@SubSystemLogging(
		name = RefreshLogging.NAME,
		description = "Refreshing entity state from the database"
)
@Internal
public interface RefreshLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".lifecycle.refresh";

	RefreshLogging REFRESH_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			RefreshLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Already refreshed")
	void entityAlreadyInRefreshContext();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Refreshing %s")
	void refreshingManagedEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Refreshing %s in a stateless session")
	void refreshingEntityInStatelessSession(String entityInfo);
}
