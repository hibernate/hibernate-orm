package org.hibernate.bytecode.enhance.internal;

import org.hibernate.Internal;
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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;


/**
 * @author Steve Ebersole
 */
@MessageLogger(projectCode = "HHH")
@ValidIdRange(min = 90009001, max = 90009900)
@SubSystemLogging(
		name = BytecodeEnhancementLogging.LOGGER_NAME,
		description = "Logging related to bytecode handling"
)
@Internal
public interface BytecodeEnhancementLogging extends BasicLogger {
	String LOGGER_NAME = SubSystemLogging.BASE + ".bytecode.enhancement";
	BytecodeEnhancementLogging ENHANCEMENT_LOGGER = Logger.getMessageLogger( MethodHandles.lookup(), BytecodeEnhancementLogging.class, LOGGER_NAME, Locale.ROOT );

	// ---- trace messages ----
	@LogMessage(level = TRACE)
	@Message(id = 90009001, value = "Skipping enhancement of [%s]: it's already annotated with @EnhancementInfo")
	void skippingAlreadyAnnotated(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009002, value = "Skipping enhancement of [%s]: it's an interface")
	void skippingInterface(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009003, value = "Skipping enhancement of [%s]: it's a record")
	void skippingRecord(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009004, value = "Enhancing [%s] as Entity")
	void enhancingAsEntity(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009005, value = "Enhancing [%s] as Composite")
	void enhancingAsComposite(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009006, value = "Enhancing [%s] as MappedSuperclass")
	void enhancingAsMappedSuperclass(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009007, value = "Extended enhancement of [%s]")
	void extendedEnhancement(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009008, value = "Skipping enhancement of [%s]: not entity or composite")
	void skippingNotEntityOrComposite(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009009, value = "Weaving in PersistentAttributeInterceptable implementation on [%s]")
	void weavingPersistentAttributeInterceptable(String className);

	@LogMessage(level = TRACE)
	@Message(id = 90009010, value = "mappedBy association for field [%s.%s] is [%s.%s]")
	void mappedByAssociation(String ownerName, String fieldName, String targetEntityName, String targetFieldName);

	@LogMessage(level = TRACE)
	@Message(id = 90009011, value = "Persistent fields for entity %s: %s")
	void persistentFieldsForEntity(String entityName, String orderedFields);

	@LogMessage(level = TRACE)
	@Message(id = 90009012, value = "Found @MappedSuperclass '%s' to collectPersistenceFields")
	void foundMappedSuperclass(String superClassName);

	@LogMessage(level = TRACE)
	@Message(id = 90009013, value = "Extended enhancement: Transforming access to field [%s.%s] from method [%s.%s()]")
	void extendedTransformingFieldAccess(String ownerType, String fieldName, String methodOwner, String methodName);

	// ---- debug messages ----
	@LogMessage(level = DEBUG)
	@Message(id = 90009020, value = "Skipping enhancement version check for '%s' due to 'ignore'")
	void skippingReEnhancementVersionCheck(String className);

	@LogMessage(level = DEBUG)
	@Message(id = 90009021, value = "Skipping enhancement of [%s] because no field named [%s] could be found for property accessor method [%s]."
									+ " To fix this, make sure all property accessor methods have a matching field.")
	void propertyAccessorNoFieldSkip(String className, String fieldName, String methodName);

	@LogMessage(level = DEBUG)
	@Message(id = 90009022, value = "Embedded attribute [%s.%s] holds values which do not track their own changes;"
			+ " it is compared with the loaded state on flush")
	void embeddedValueNotTracked(String entityName, String attributeName);

	// ---- info messages ----
	@LogMessage(level = INFO)
	@Message(id = 90009030, value = "Bidirectional association not managed for field [%s.%s]: Could not find target field in [%s]")
	void bidirectionalNotManagedCouldNotFindTargetField(String ownerName, String fieldName, String targetEntityCanonicalName);

	@LogMessage(level = INFO)
	@Message(id = 90009031, value = "Bidirectional association not managed for field [%s.%s]: @ManyToMany in java.util.Map attribute not supported ")
	void manyToManyInMapNotSupported(String ownerName, String fieldName);

	@LogMessage(level = INFO)
	@Message(id = 90009032, value = "Bidirectional association not managed for field [%s.%s]: Could not find target type")
	void bidirectionalNotManagedCouldNotFindTargetType(String ownerName, String fieldName);

	// ---- Java agent ----
	@LogMessage(level = ERROR)
	@Message(id = 90009040, value = "The Hibernate agent could not enhance [%s]; the class is used without enhancement")
	void agentEnhancementFailed(String className, @Cause Throwable failure);

	@LogMessage(level = WARN)
	@Message(id = 90009041, value = "Class [%s] is used without enhancement, since the Hibernate agent could not enhance it")
	void agentEnhancementFailureIgnored(String className, @Cause Throwable failure);

	@LogMessage(level = DEBUG)
	@Message(id = 90009042, value = "The Hibernate agent declined to enhance [%s]; the class is used without enhancement")
	void agentEnhancementDeclined(String className);

	@LogMessage(level = DEBUG)
	@Message(id = 90009043, value = "The Hibernate agent is active but did not enhance [%s]: the class was excluded from enhancement,"
			+ " is not annotated as an entity, embeddable or mapped superclass, or was loaded before the class which embeds it")
	void agentDidNotEnhance(String className);

	@LogMessage(level = WARN)
	@Message(id = 90009044, value = "Ignoring Hibernate agent argument [%s], which this version of Hibernate does not know")
	void agentArgumentUnknown(String key);
}
