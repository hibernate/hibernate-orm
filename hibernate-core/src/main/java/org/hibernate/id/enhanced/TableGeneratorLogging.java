package org.hibernate.id.enhanced;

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
import java.util.Locale;

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Table generator segments and reading, initializing and updating their values.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 321300, max = 321399)
@ValidIdRange(min = 321301, max = 321399)
@SubSystemLogging(
		name = TableGeneratorLogging.NAME,
		description = "Table generator segments and reading, initializing and updating their values"
)
@Internal
public interface TableGeneratorLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".id.generation.table";

	TableGeneratorLogging TABLE_GENERATOR_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			TableGeneratorLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 321301, value = "Explicit segment value for id generator [%s.%s] suggested; using default [%s]")
	void usingDefaultTableGeneratorSegmentValue(String tableName, String segmentColumnName, String defaultToUse);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Retrieving current value for table generator segment '%s'")
	void retrievingTableGeneratorSegmentValue(String segmentValue);

	@LogMessage(level = ERROR)
	@Message(id = 321302, value = "Could not read hi value in table: %s")
	void unableToReadHiValue(String tableName, @Cause SQLException e);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Inserting initial value '%s' for table generator segment '%s'")
	void insertingInitialTableGeneratorSegmentValue(Object value, String segmentValue);

	@LogMessage(level = ERROR)
	@Message(id = 321303, value = "Could not read or initialize hi value in table: %s")
	void unableToReadOrInitializeHiValue(String tableName, @Cause SQLException e);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Updating current value to '%s' for table generator segment '%s'")
	void updatingTableGeneratorSegmentValue(Object updateValue, String segmentValue);

	@LogMessage(level = ERROR)
	@Message(id = 321304, value = "Could not update hi value in table: %s")
	void unableToUpdateHiValue(String tableName, @Cause SQLException e);
}
