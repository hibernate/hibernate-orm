package org.hibernate.proxy;

import org.hibernate.HibernateException;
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
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Creation, narrowing and initialization of entity proxies.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 550000, max = 554999)
@ValidIdRange(min = 550001, max = 550099)
@SubSystemLogging(
		name = ProxyLogging.NAME,
		description = "Creation, narrowing and initialization of entity proxies"
)
@Internal
public interface ProxyLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".proxy";

	ProxyLogging PROXY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ProxyLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 550001, value = "Could not create proxy factory for:%s")
	void unableToCreateProxyFactory(String entityName, @Cause HibernateException e);

	@LogMessage(level = WARN)
	@Message(
			id = 550002,
			value = "Entity is missing a proxyable (public, protected, package-private) default constructor; runtime proxy creation will not be possible: %s"
	)
	void missingAccessibleDefaultConstructorForProxy(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Entity proxy found in session cache")
	void entityProxyFoundInSessionCache();

	@LogMessage(level = DEBUG)
	@Message(id = 550003, value = "Ignoring NO_PROXY to honor laziness")
	void ignoringNoProxyToHonorLaziness();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Creating new proxy for entity")
	void creatingEntityProxy();

	@LogMessage(level = WARN)
	@Message(id = 550004, value = "Narrowing proxy to %s - this operation breaks ==")
	void narrowingProxy(Class<?> concreteProxyClass);

	@LogMessage(level = ERROR)
	@Message(
			id = 550005,
			value = "Illegally attempted to associate a proxy for entity [%s] with id [%s] with two open sessions."
	)
	void rejectingProxyAssociationWithTwoOpenSessions(String entityName, Object id);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Creating a HibernateProxy for to-one association with subclasses to honor laziness")
	void creatingHibernateProxyToHonorLaziness();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Initializing proxy: %s")
	void initializingProxy(String entityInfo);
}
