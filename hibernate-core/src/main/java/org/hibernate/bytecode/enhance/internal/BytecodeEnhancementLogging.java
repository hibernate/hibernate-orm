package org.hibernate.bytecode.enhance.internal;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Deciding which classes to enhance and how they are enhanced.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 341000, max = 341999)
@ValidIdRange(min = 341001, max = 341099)
@SubSystemLogging(
		name = BytecodeEnhancementLogging.NAME,
		description = "Deciding which classes to enhance and how they are enhanced"
)
@Internal
public interface BytecodeEnhancementLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".bytecode.enhancement";

	BytecodeEnhancementLogging ENHANCEMENT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BytecodeEnhancementLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = 341001, value = "Skipping enhancement version check for '%s' due to 'ignore'")
	void skippingReEnhancementVersionCheck(String className);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Skipping enhancement of [%s] because it already implements org.hibernate.engine.spi.Managed"
	)
	void skippingEnhancementForManagedImplementor(String className);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Skipping enhancement of [%s]: it's an interface")
	void skippingEnhancementForInterface(String className);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Skipping enhancement of [%s]: it's a record")
	void skippingEnhancementForRecord(String className);

	@LogMessage(level = DEBUG)
	@Message(
			id = 341002,
			value = "Skipping enhancement of [%s] because no field named [%s] could be found for property accessor method [%s]. To fix this, make sure all property accessor methods have a matching field."
	)
	void skippingEnhancementForMissingBackingField(String className, String fieldName, String methodName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Enhancing [%s] as Entity")
	void enhancingAsEntity(String className);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Enhancing [%s] as Composite")
	void enhancingAsComposite(String className);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Enhancing [%s] as MappedSuperclass")
	void enhancingAsMappedSuperclass(String className);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Extended enhancement of [%s]")
	void applyingExtendedEnhancement(String className);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Skipping enhancement of [%s]: not entity or composite")
	void skippingEnhancementForNonPersistentClass(String className);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Found @MappedSuperclass '%s' to collectPersistenceFields")
	void mappedSuperclassFound(String superClassName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Persistent fields for entity %s: %s")
	void persistentFieldsForEntity(String entityName, String orderedFields);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Weaving in PersistentAttributeInterceptable implementation on [%s]")
	void weavingPersistentAttributeInterceptable(String className);

	@LogMessage(level = DEBUG)
	@Message(
			id = 341003,
			value = "Embedded attribute [%s.%s] holds values which do not track their own changes; it is compared with the loaded state on flush"
	)
	void embeddedValueNotTracked(String entityName, String attributeName);

	@LogMessage(level = INFO)
	@Message(
			id = 341004,
			value = "Bidirectional association not managed for field [%s.%s]: Could not find target type"
	)
	void unableToResolveAssociationTargetType(String ownerName, String fieldName);

	@LogMessage(level = INFO)
	@Message(
			id = 341005,
			value = "Bidirectional association not managed for field [%s.%s]: Could not find target field in [%s]"
	)
	void unableToResolveAssociationTargetField(String ownerName, String fieldName, String targetEntityCanonicalName);

	@LogMessage(level = INFO)
	@Message(
			id = 341006,
			value = "Bidirectional association not managed for field [%s.%s]: @ManyToMany in java.util.Map attribute not supported "
	)
	void unsupportedManyToManyMap(String ownerName, String fieldName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Managing bidirectional association %s.%s <-> %s.%s")
	void mappedByAssociation(String ownerName, String fieldName, String targetEntityName, String targetFieldName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Extended enhancement: Transforming access to field [%s.%s] from method [%s.%s()]")
	void transformingFieldAccess(String ownerType, String fieldName, String methodOwner, String methodName);
}
