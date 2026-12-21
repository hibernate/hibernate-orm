package org.hibernate.loader.internal;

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
import static org.jboss.logging.annotations.Message.NONE;

/// Loading of entities by identifier or natural id, including resolution from the session and the cache.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 722000, max = 722999)
@ValidIdRange(min = 722001, max = 722099)
@SubSystemLogging(
		name = EntityLoadLogging.NAME,
		description = "Loading of entities by identifier or natural id, including resolution from the session and the cache"
)
@Internal
public interface EntityLoadLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".loader.entity";

	EntityLoadLogging ENTITY_LOAD_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			EntityLoadLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolving unique key [%s] to identifier for entity [%s]")
	void resolvingUniqueKeyToIdentifier(Object key, String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Loading entity %s")
	void loadingEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Searching caches for entity %s")
	void resolvingEntity(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Entity found in persistence context")
	void entityResolvedInPersistenceContext();

	@LogMessage(level = DEBUG)
	@Message(id = 722001, value = "Found matching entity in context, but it is scheduled for removal (returning null)")
	void entityScheduledForRemoval();

	@LogMessage(level = DEBUG)
	@Message(id = 722002, value = "Found matching entity in context, but the matched entity had an inconsistent type")
	void entityTypeMismatch();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Entity found in second-level cache %s")
	void entityResolvedInSecondLevelCache(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Loading entity from datastore: %s")
	void loadingEntityFromDatastore(String infoString);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Fetching entity: %s")
	void fetchingEntity(String info);

	@LogMessage(level = DEBUG)
	@Message(id = 722003, value = "Ignoring EntityNotFoundException for '%s.%s'")
	void ignoringEntityNotFound(String entityName, Object id);

	@LogMessage(level = ERROR)
	@Message(id = 722004, value = "JDBC exception loading entity while transaction is marked rollback-only")
	void jdbcExceptionWithTransactionMarkedRollbackOnly(@Cause Exception e);
}
