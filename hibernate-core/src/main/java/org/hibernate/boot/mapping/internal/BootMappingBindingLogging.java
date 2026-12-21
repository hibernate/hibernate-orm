package org.hibernate.boot.mapping.internal;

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

/// Building the boot-time mapping of attributes, columns, formulas and collections.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 215100, max = 215199)
@ValidIdRange(min = 215101, max = 215199)
@SubSystemLogging(
		name = BootMappingBindingLogging.NAME,
		description = "Building the boot-time mapping of attributes, columns, formulas and collections"
)
@Internal
public interface BootMappingBindingLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.mapping.binding";

	BootMappingBindingLogging BOOT_MAPPING_BINDING_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BootMappingBindingLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Bound collection [%s] (kind: %s, ownership: %s, storage: %s, table: %s)")
	void collectionBound(String role, String kind, String ownership, String storage, String table);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Bound attribute [%s] to column [%s.%s]")
	void columnBound(String attributePath, String table, String column);

	@LogMessage(level = TRACE)
	@Message(id = 215101, value = "Applied column override to attribute [%s]: %s")
	void columnOverrideApplied(String attributePath, String override);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Bound attribute [%s] to a formula on table [%s]")
	void formulaBound(String attributePath, String table);

	@LogMessage(level = TRACE)
	@Message(id = 215102, value = "Inferring implicit @DiscriminatorColumn using defaults for: %s")
	void inferringImplicitDiscriminatorForJoined(String className);
}
