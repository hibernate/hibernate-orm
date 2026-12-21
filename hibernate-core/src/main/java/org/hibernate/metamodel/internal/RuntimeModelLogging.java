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

/// Composite identifier equality and hash code, and abstract entity mapping.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 304000, max = 304999)
@ValidIdRange(min = 304001, max = 304099)
@SubSystemLogging(
		name = RuntimeModelLogging.NAME,
		description = "Composite identifier equality and hash code, and abstract entity mapping"
)
@Internal
public interface RuntimeModelLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".model.runtime";

	RuntimeModelLogging RUNTIME_MODEL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			RuntimeModelLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 304001, value = "Composite id class does not override equals(): %s")
	void compositeIdClassDoesNotOverrideEquals(String name);

	@LogMessage(level = WARN)
	@Message(id = 304002, value = "Composite id class does not override hashCode(): %s")
	void compositeIdClassDoesNotOverrideHashCode(String name);

	@LogMessage(level = WARN)
	@Message(
			id = 304003,
			value = "Entity [%s] is abstract-class/interface explicitly mapped as non-abstract; be sure to supply entity-names"
	)
	void abstractEntityMappedAsNonAbstract(String name);
}
