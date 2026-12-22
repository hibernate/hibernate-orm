package org.hibernate.persister.internal;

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

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// The static SQL statements generated for each entity and collection at startup.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 711000, max = 711999)
@ValidIdRange(min = 711001, max = 711099)
@SubSystemLogging(
		name = StaticSqlLogging.NAME,
		description = "The static SQL statements generated for each entity and collection at startup"
)
@Internal
public interface StaticSqlLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".sql.static";

	StaticSqlLogging STATIC_SQL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			StaticSqlLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Static SQL for entity: %s")
	void entityStaticSql(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Lazy select (%s) : %s")
	void entityLazySelectSql(String fetchGroup, String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Version select: %s")
	void entityVersionSelectSql(String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Insert (%s): %s")
	void entityInsertSql(int index, String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Update (%s): %s")
	void entityUpdateSql(int index, String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Delete (%s): %s")
	void entityDeleteSql(int index, String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Static SQL for collection: %s")
	void collectionStaticSql(String role);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Row insert: %s")
	void collectionRowInsertSql(String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Row update: %s")
	void collectionRowUpdateSql(String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " Row delete: %s")
	void collectionRowDeleteSql(String sql);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = " One-shot delete: %s")
	void collectionOneShotDeleteSql(String sql);
}
