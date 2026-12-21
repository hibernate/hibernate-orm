package org.hibernate.bytecode.enhance.internal.agent;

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

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.WARN;

/// Enhancement performed by the Hibernate Java agent, including declined and failed classes.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 341100, max = 341199)
@ValidIdRange(min = 341101, max = 341199)
@SubSystemLogging(
		name = EnhancementAgentLogging.NAME,
		description = "Enhancement performed by the Hibernate Java agent, including declined and failed classes"
)
@Internal
public interface EnhancementAgentLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".bytecode.enhancement.agent";

	EnhancementAgentLogging ENHANCEMENT_AGENT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			EnhancementAgentLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 341101,
			value = "Ignoring Hibernate agent argument [%s], which this version of Hibernate does not know"
	)
	void ignoringUnknownAgentArgument(String key);

	@LogMessage(level = ERROR)
	@Message(id = 341102, value = "The Hibernate agent could not enhance [%s]; the class is used without enhancement")
	void agentEnhancementFailed(String className, @Cause Throwable failure);

	@LogMessage(level = DEBUG)
	@Message(
			id = 341103,
			value = "The Hibernate agent is active but did not enhance [%s]: the class was excluded from enhancement, is not annotated as an entity, embeddable or mapped superclass, or was loaded before the class which embeds it"
	)
	void noAgentEnhancementOutcome(String className);

	@LogMessage(level = DEBUG)
	@Message(
			id = 341104,
			value = "The Hibernate agent declined to enhance [%s]; the class is used without enhancement"
	)
	void agentEnhancementDeclined(String className);

	@LogMessage(level = WARN)
	@Message(
			id = 341105,
			value = "Class [%s] is used without enhancement, since the Hibernate agent could not enhance it"
	)
	void agentEnhancementFailureIgnored(String className, @Cause Throwable failure);
}
