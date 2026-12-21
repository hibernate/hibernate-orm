package org.hibernate.internal;

import org.hibernate.Internal;
import org.hibernate.engine.jndi.JndiException;
import org.hibernate.engine.jndi.JndiNameException;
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
import javax.naming.NamingException;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// SessionFactory references, JNDI bindings, listeners, rename and unbind events.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 261000, max = 261999)
@ValidIdRange(min = 261001, max = 261099)
@SubSystemLogging(
		name = SessionFactoryJndiLogging.NAME,
		description = "SessionFactory references, JNDI bindings, listeners, rename and unbind events"
)
@Internal
public interface SessionFactoryJndiLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".jndi.factory";

	SessionFactoryJndiLogging SESSION_FACTORY_JNDI_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SessionFactoryJndiLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Not binding SessionFactory to JNDI, no JNDI name configured")
	void skippingSessionFactoryBindingWithoutJndiName();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Attempting to bind SessionFactory [%s] to JNDI")
	void bindingSessionFactoryToJndi(String name);

	@LogMessage(level = ERROR)
	@Message(id = 261001, value = "Invalid JNDI name: '%s'")
	void invalidJndiName(String name, @Cause JndiNameException e);

	@LogMessage(level = WARN)
	@Message(id = 261002, value = "Could not bind factory to JNDI")
	void unableToBindSessionFactoryToJndi(@Cause JndiException e);

	@LogMessage(level = DEBUG)
	@Message(id = 261003, value = "A SessionFactory was successfully bound to name '%s'")
	void sessionFactoryBindingObserved(String name);

	@LogMessage(level = INFO)
	@Message(id = 261004, value = "Bound factory to JNDI name: '%s'")
	void sessionFactoryBoundToJndi(String name);

	@LogMessage(level = DEBUG)
	@Message(id = 261005, value = "Could not bind JNDI listener")
	void unableToBindJndiListener();

	@LogMessage(level = INFO)
	@Message(id = 261006, value = "A factory was renamed from [%s] to [%s] in JNDI")
	void sessionFactoryRenameObserved(String oldName, String newName);

	@LogMessage(level = WARN)
	@Message(id = 261007, value = "Naming exception occurred accessing factory")
	void namingExceptionAccessingSessionFactory(@Cause NamingException exception);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Attempting to unbind SessionFactory [%s] from JNDI")
	void unbindingSessionFactoryFromJndi(String name);

	@LogMessage(level = WARN)
	@Message(id = 261008, value = "Could not unbind factory from JNDI")
	void unableToUnbindSessionFactoryFromJndi(@Cause JndiException e);

	@LogMessage(level = INFO)
	@Message(id = 261009, value = "Unbound factory from JNDI name: '%s'")
	void sessionFactoryUnboundFromJndi(String name);

	@LogMessage(level = INFO)
	@Message(id = 261010, value = "A factory was unbound from name: '%s'")
	void sessionFactoryUnbindingObserved(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolved to UUID [%s]")
	void sessionFactoryReferenceResolvedToUuid(String uuid);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Returning a Reference to the factory")
	void returningSessionFactoryReference();
}
