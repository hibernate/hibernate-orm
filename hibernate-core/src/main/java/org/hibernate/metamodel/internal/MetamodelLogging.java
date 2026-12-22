package org.hibernate.metamodel.internal;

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
import static org.jboss.logging.annotations.Message.NONE;

/// Building the JPA metamodel for managed types, mapped superclasses and composite identifiers.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 303000, max = 303999)
@ValidIdRange(min = 303001, max = 303099)
@SubSystemLogging(
		name = MetamodelLogging.NAME,
		description = "Building the JPA metamodel for managed types, mapped superclasses and composite identifiers"
)
@Internal
public interface MetamodelLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".model.metamodel";

	MetamodelLogging METAMODEL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			MetamodelLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Encountered a MappedSuperclass [%s] not used in any entity hierarchy")
	void unusedMappedSuperclass(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Wrapping up metadata context...")
	void wrappingUpMetadataContext();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting mapped superclass [%s]")
	void processingMappedSuperclass(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Completed mapped superclass [%s]")
	void mappedSuperclassProcessed(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting entity [%s]")
	void processingEntity(String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Building id class attributes for [%s]")
	void buildingIdClassAttributes(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Completed entity [%s]")
	void entityProcessed(String entityName);
}
