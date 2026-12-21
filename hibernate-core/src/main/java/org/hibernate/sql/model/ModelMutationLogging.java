package org.hibernate.sql.model;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import static org.jboss.logging.Logger.Level.TRACE;

/**
 * Logging related to entity and collection mutations stemming from persistence-context events
 *
 * @author Steve Ebersole
 */
@SubSystemLogging(
		name = ModelMutationLogging.NAME,
		description = "Logging related to entity and collection mutations stemming from persistence context events"
)
@MessageLogger(projectCode = "HHH")
@ValidIdRange(min = 90005101, max = 90005300)
@Internal
public interface ModelMutationLogging extends BasicLogger {

	String NAME = SubSystemLogging.BASE + ".jdbc.mutation";

	ModelMutationLogging MODEL_MUTATION_LOGGER = Logger.getMessageLogger( MethodHandles.lookup(), ModelMutationLogging.class, NAME, Locale.ROOT );

	@LogMessage(level = TRACE)
	@Message(id = 90005101, value = "Static SQL for entity: %s")
	void staticSqlForEntity(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = 90005102, value = " Lazy select (%s) : %s")
	void lazySelect(String fetchGroup, String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005103, value = " Version select: %s")
	void versionSelect(String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005104, value = " Insert (%s): %s")
	void insertOperationSql(int index, String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005105, value = " Update (%s): %s")
	void updateOperationSql(int index, String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005106, value = " Delete (%s): %s")
	void deleteOperationSql(int index, String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005107, value = "Static SQL for collection: %s")
	void staticSqlForCollection(String role);

	@LogMessage(level = TRACE)
	@Message(id = 90005108, value = " Row insert: %s")
	void collectionRowInsert(String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005109, value = " Row update: %s")
	void collectionRowUpdate(String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005110, value = " Row delete: %s")
	void collectionRowDelete(String sql);

	@LogMessage(level = TRACE)
	@Message(id = 90005111, value = " One-shot delete: %s")
	void collectionOneShotDelete(String sql);

}
