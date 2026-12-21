package org.hibernate.id.enhanced;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Selection and creation of identifier generator optimizers.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 321100, max = 321199)
@ValidIdRange(min = 321101, max = 321199)
@SubSystemLogging(
		name = OptimizerLogging.NAME,
		description = "Selection and creation of identifier generator optimizers"
)
@Internal
public interface OptimizerLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".id.generation.optimizer";

	OptimizerLogging OPTIMIZER_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			OptimizerLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 321101, value = "Unable to interpret specified optimizer [%s], falling back to noop optimizer")
	void unableToResolveOptimizerClass(String type);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Creating hilo optimizer with [incrementSize=%s, returnClass=%s]")
	void creatingHiLoOptimizer(int incrementSize, String returnClassName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Creating hilo optimizer (legacy) with [incrementSize=%s, returnClass=%s]")
	void creatingLegacyHiLoOptimizer(int incrementSize, String returnClassName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Creating pooled optimizer (lo) with [incrementSize=%s, returnClass=%s]")
	void creatingPooledLoOptimizer(int incrementSize, String returnClassName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Creating pooled optimizer with [incrementSize=%s, returnClass=%s]")
	void creatingPooledOptimizer(int incrementSize, String returnClassName);

	@LogMessage(level = WARN)
	@Message(id = 321102, value = "Unable to instantiate specified optimizer [%s], falling back to noop optimizer")
	void unableToInstantiateOptimizer(String type);

	@LogMessage(level = INFO)
	@Message(
			id = 321103,
			value = "Pooled optimizer source reported [%s] as the initial value; use of 1 or greater highly recommended"
	)
	void nonPositivePooledOptimizerInitialValue(long value);
}
