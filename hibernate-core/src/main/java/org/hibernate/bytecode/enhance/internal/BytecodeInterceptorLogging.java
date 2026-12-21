package org.hibernate.bytecode.enhance.internal;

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
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Lazy attribute interception on enhanced entities, including temporary sessions.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 342000, max = 342999)
@ValidIdRange(min = 342001, max = 342099)
@SubSystemLogging(
		name = BytecodeInterceptorLogging.NAME,
		description = "Lazy attribute interception on enhanced entities, including temporary sessions"
)
@Internal
public interface BytecodeInterceptorLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".bytecode.interceptor";

	BytecodeInterceptorLogging BYTECODE_INTERCEPTOR_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BytecodeInterceptorLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 342001,
			value = "Ignoring explicit lazy group '%s' specified for association '%s.%s' (a lazy group for a to-one association would lead to two separate SELECTs to initialize the association)"
	)
	void lazyGroupIgnoredForToOne(String requestedLazyGroup, String ownerName, String attributeName);

	@LogMessage(level = DEBUG)
	@Message(
			id = 342002,
			value = "'%s.%s' was mapped with LAZY and explicit NO_PROXY but the associated entity ('%s') has subclasses"
	)
	void noProxyRequestedForTargetWithSubclasses(String ownerName, String attributeName, String associatedEntityName);

	@LogMessage(level = DEBUG)
	@Message(
			id = 342003,
			value = "'%s.%s' specified NotFoundAction.IGNORE & LazyToOneOption.NO_PROXY; skipping foreign key selection to more efficiently handle NotFoundAction.IGNORE"
	)
	void skippingForeignKeySelectionForNoProxyWithNotFoundIgnore(String ownerName, String attributeName);

	@LogMessage(level = DEBUG)
	@Message(
			id = 342004,
			value = "To-one property '%s.%s' was mapped with LAZY + NO_PROXY but the class was not enhanced"
	)
	void noProxyRequestedWithoutEnhancement(String ownerName, String attributeName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Forcing initialization: %s.%s -> %s")
	void forcingEnhancedProxyInitialization(String entityName, Object identifier, String attributeName);

	@LogMessage(level = DEBUG)
	@Message(id = 342005, value = "Enhancement interception started temporary Session")
	void temporarySessionOpened();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Enhancement interception starting transaction on temporary Session")
	void startingTemporarySessionTransaction();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Enhancement interception committing transaction on temporary Session")
	void committingTemporarySessionTransaction();

	@LogMessage(level = WARN)
	@Message(id = 342006, value = "Unable to commit JDBC transaction on temporary session used for lazy loading")
	void unableToCommitTemporarySessionTransaction();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Enhancement interception closing temporary Session")
	void closingTemporarySession();

	@LogMessage(level = WARN)
	@Message(id = 342007, value = "Unable to close temporary session used for lazy loading")
	void unableToCloseTemporarySession();
}
