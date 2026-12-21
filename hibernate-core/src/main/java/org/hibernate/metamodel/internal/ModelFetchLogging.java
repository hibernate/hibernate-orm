package org.hibernate.metamodel.internal;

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

import static org.jboss.logging.Logger.Level.WARN;

/// Fetch profile conflicts and incompatible fetch options.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 302000, max = 302999)
@ValidIdRange(min = 302001, max = 302099)
@SubSystemLogging(
		name = ModelFetchLogging.NAME,
		description = "Fetch profile conflicts and incompatible fetch options"
)
@Internal
public interface ModelFetchLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".model.fetch";

	ModelFetchLogging MODEL_FETCH_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ModelFetchLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 302001, value = "Ignoring bag join fetch [%s] due to prior collection join fetch")
	void ignoringBagJoinFetchAfterCollectionJoinFetch(String role);

	@LogMessage(level = WARN)
	@Message(
			id = 302002,
			value = "Association with '@Fetch(JOIN)' and 'fetch=FetchType.LAZY' found. This is interpreted as lazy: %s"
	)
	void delayingJoinFetchForLazyAssociation(String role);

	@LogMessage(level = WARN)
	@Message(id = 302003, value = "Unable to erase previously added bag join fetch")
	void unableToRemoveBagJoinFetch();
}
