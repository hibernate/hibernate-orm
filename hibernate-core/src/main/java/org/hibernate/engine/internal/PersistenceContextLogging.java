package org.hibernate.engine.internal;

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

/// State of the persistence context, such as entity and collection entries and its cleanup.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 501000, max = 501999)
@ValidIdRange(min = 501001, max = 501099)
@SubSystemLogging(
		name = PersistenceContextLogging.NAME,
		description = "State of the persistence context, such as entity and collection entries and its cleanup"
)
@Internal
public interface PersistenceContextLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".session.context";

	PersistenceContextLogging PERSISTENCE_CONTEXT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			PersistenceContextLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 501001,
			value = "A ManagedEntity was associated with a stale PersistenceContext.A ManagedEntity may only be associated with one PersistenceContext at a time; %s"
	)
	void stalePersistenceContextInEntityEntry(String msg);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Detached object being merged (corresponding with a managed entity) has a collection that [%s] the detached child"
	)
	void detachedChildLookupForManagedEntity(String containsOrNot);

	@LogMessage(level = DEBUG)
	@Message(
			id = NONE,
			value = "A detached object being merged (corresponding to a managed entity) has an indexed collection that [%s] the detached child being merged. "
	)
	void detachedChildIndexLookupForManagedEntity(String containsOrNot);

	@LogMessage(level = DEBUG)
	@Message(
			id = NONE,
			value = "A detached object being merged (corresponding to a parent in parentsByChild) has an indexed collection that [%s] the detached child being merged. "
	)
	void detachedChildIndexLookupForCachedParent(String containsOrNot);

	@LogMessage(level = DEBUG)
	@Message(
			id = NONE,
			value = "Detached proxy being merged has a collection that [%s] the detached child being merged"
	)
	void detachedChildLookupForDetachedProxy(String containsOrNot);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Detached proxy being merged has a collection that [%s] the managed child")
	void managedChildLookupForDetachedProxy(String containsOrNot);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Setting proxy identifier: %s")
	void settingProxyIdentifier(Object id);
}
