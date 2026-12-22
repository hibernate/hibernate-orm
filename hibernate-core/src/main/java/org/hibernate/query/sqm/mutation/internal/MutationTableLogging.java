package org.hibernate.query.sqm.mutation.internal;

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
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;

/// Creation, use and removal of the temporary and persistent tables which support bulk mutation queries.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 702100, max = 702199)
@ValidIdRange(min = 702101, max = 702199)
@SubSystemLogging(
		name = MutationTableLogging.NAME,
		description = "Creation, use and removal of the temporary and persistent tables which support bulk mutation queries"
)
@Internal
public interface MutationTableLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".query.mutation.table";

	MutationTableLogging MUTATION_TABLE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			MutationTableLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = 702101, value = "Creating global-temp ID table: %s")
	void creatingGlobalTemporaryIdTable(String tableName);

	@LogMessage(level = DEBUG)
	@Message(id = 702102, value = "Creating persistent ID table : %s")
	void creatingPersistentIdTable(String tableName);

	@LogMessage(level = DEBUG)
	@Message(id = 702103, value = "Skipping ID table creation because a connection for isolated DDL is unavailable")
	void skippingIdTableCreation();

	@LogMessage(level = ERROR)
	@Message(id = 702104, value = "Unable to obtain a JDBC connection for ID table DDL")
	void unableToObtainIdTableConnection(@Cause SQLException exception);

	@LogMessage(level = DEBUG)
	@Message(id = 702105, value = "SQL exception during creation of temporary table [%s] with command [%s]")
	void sqlExceptionDuringTemporaryTableCreation(String qualifiedTableName, String creationCommand, @Cause SQLException e);

	@LogMessage(level = WARN)
	@Message(id = 702106, value = "Warnings during temporary table %s: %s")
	void temporaryTableWarnings(String operation, SQLWarning warning);

	@LogMessage(level = DEBUG)
	@Message(id = 702107, value = "Unable to create temporary table")
	void unableToCreateTemporaryTable(@Cause Exception e);

	@LogMessage(level = WARN)
	@Message(id = 702108, value = "Unable to clean up temporary id table after use")
	void unableToCleanUpTemporaryIdTable(@Cause Throwable t);

	@LogMessage(level = TRACE)
	@Message(id = 702109, value = "Dropping global-temp ID table: %s")
	void droppingGlobalTemporaryIdTable(String tableName);

	@LogMessage(level = DEBUG)
	@Message(
			id = 702110,
			value = "Skipping drop of global temporary ID table [%s] because a connection for isolated DDL is unavailable"
	)
	void skippingGlobalTemporaryIdTableDrop(String tableName);

	@LogMessage(level = TRACE)
	@Message(id = 702111, value = "Dropping persistent ID table: %s")
	void droppingPersistentIdTable(String tableName);

	@LogMessage(level = DEBUG)
	@Message(
			id = 702112,
			value = "Skipping drop of persistent ID table [%s] because a connection for isolated DDL is unavailable"
	)
	void skippingPersistentIdTableDrop(String tableName);

	@LogMessage(level = DEBUG)
	@Message(id = 702113, value = "SQL exception during drop of temporary table [%s] with command [%s]")
	void sqlExceptionDuringTemporaryTableDrop(String qualifiedTableName, String creationCommand, @Cause SQLException e);

	@LogMessage(level = DEBUG)
	@Message(id = 702114, value = "Unable to drop temporary table")
	void unableToDropTemporaryTable(@Cause Exception e);
}
