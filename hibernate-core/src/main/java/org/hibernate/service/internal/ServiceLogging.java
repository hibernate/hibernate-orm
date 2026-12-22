package org.hibernate.service.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.service.spi.ServiceRegistryImplementor;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;
import java.util.ServiceConfigurationError;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Service registry suitability, service creation and shutdown, registry hierarchy, integrators and service loading.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 220000, max = 224999)
@ValidIdRange(min = 220001, max = 220099)
@SubSystemLogging(
		name = ServiceLogging.NAME,
		description = "Service registry suitability, service creation and shutdown, registry hierarchy, integrators and service loading"
)
@Internal
public interface ServiceLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".service";

	ServiceLogging SERVICE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ServiceLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(
			id = 220001,
			value = "ServiceRegistry passed for metadata building was a BootstrapServiceRegistry; this likely won't end well if attempt is made to build SessionFactory"
	)
	void unexpectedBootstrapServiceRegistry();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Adding integrator: %s")
	void addingIntegrator(String name);

	@LogMessage(level = WARN)
	@Message(id = 220002, value = "Ignoring ServiceConfigurationError caught while instantiating service: %s")
	void ignoringServiceConfigurationError(String serviceContract, @Cause ServiceConfigurationError error);

	@LogMessage(level = WARN)
	@Message(id = 220003, value = "Encountered request for service by non-primary service role [%s -> %s]")
	void alternateServiceRoleRequested(String requestedRole, String targetRole);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Overriding existing service binding: %s")
	void overridingExistingBinding(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initializing service: %s")
	void initializingService(String serviceRole);

	@LogMessage(level = WARN)
	@Message(id = 220004, value = "Child registry [%s] was already registered; this will end badly later...")
	void childRegistryAlreadyRegistered(ServiceRegistryImplementor child);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Skipping destroying ServiceRegistry after deregistration of every child ServiceRegistry"
	)
	void skippingServiceRegistryDestruction();

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Automatically destroying ServiceRegistry after deregistration of every child ServiceRegistry"
	)
	void destroyingServiceRegistry();

	@LogMessage(level = INFO)
	@Message(id = 220005, value = "Error stopping service: %s")
	void unableToStopService(String serviceRole, @Cause Exception e);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Skipping destroying bootstrap registry after deregistration of every child ServiceRegistry"
	)
	void skippingBootstrapRegistryDestruction();

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Automatically destroying bootstrap registry after deregistration of every child ServiceRegistry"
	)
	void destroyingBootstrapRegistry();
}
