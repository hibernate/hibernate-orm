package org.hibernate.resource.beans.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.resource.beans.container.spi.BeanContainer;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.INHERIT;
import static org.jboss.logging.annotations.Message.NONE;

/// Managed bean construction, CDI selection, fallback and destruction.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 230000, max = 234999)
@ValidIdRange(min = 230001, max = 230099)
@SubSystemLogging(
		name = BeansLogging.NAME,
		description = "Managed bean construction, CDI selection, fallback and destruction"
)
@Internal
public interface BeansLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".beans";

	BeansLogging BEANS_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BeansLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(
			id = 230001,
			value = "No explicit CDI BeanManager reference was passed to Hibernate, but CDI is available on the Hibernate class loader"
	)
	void cdiAvailableWithoutExplicitBeanManager();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Extended access to BeanManager")
	void extendedBeanManagerAccess();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Standard access to BeanManager")
	void standardBeanManagerAccess();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Creating ManagedBean [%s] using direct instantiation")
	void instantiatingManagedBeanDirectly(String beanName);

	@LogMessage(level = DEBUG)
	@Message(id = 230002, value = "Error resolving CDI bean - using fallback")
	void usingFallbackAfterCdiBeanResolutionFailure();

	@LogMessage(level = DEBUG)
	@Message(id = INHERIT, value = "Error resolving CDI bean [%s] - using fallback")
	void usingFallbackAfterCdiBeanResolutionFailure(String identifier);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Stopping BeanContainer: %s")
	void stoppingBeanContainer(BeanContainer beanContainer);

	@LogMessage(level = DEBUG)
	@Message(
			id = 230003,
			value = "Error destroying managed bean instance [%s] - the context is not active anymore. The instance must have been destroyed already - ignoring."
	)
	void unableToDestroyManagedBeanInInactiveContext(Object instance, @Cause Throwable e);
}
