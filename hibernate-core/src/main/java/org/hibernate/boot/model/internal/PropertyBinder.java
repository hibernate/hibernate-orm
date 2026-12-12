package org.hibernate.boot.model.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.Basic;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Enumerated;
import jakarta.persistence.ExcludedFromVersioning;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyClass;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyEnumerated;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.MapKeyJoinColumns;
import jakarta.persistence.MapKeyTemporal;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Temporal;
import jakarta.persistence.Version;
import jakarta.persistence.CascadeType;
import org.hibernate.AnnotationException;
import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.annotations.Any;
import org.hibernate.annotations.AttributeBinderType;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.IdGeneratorType;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.LazyGroup;
import org.hibernate.annotations.ManyToAny;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.OptimisticLock;
import org.hibernate.annotations.Parent;
import org.hibernate.annotations.Temporal.Excluded;
import org.hibernate.boot.spi.AccessType;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.PropertyData;
import org.hibernate.engine.OptimisticLockStyle;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.EventType;
import org.hibernate.generator.EventTypeSets;
import org.hibernate.generator.GenerationRequests;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.spi.NavigablePath;
import org.hibernate.models.spi.ArrayTypeDetails;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.models.spi.TypeDetails;
import org.hibernate.persister.state.internal.HistoryStateManagement;
import org.hibernate.temporal.TemporalTableStrategy;
import org.hibernate.usertype.CompositeUserType;

import java.lang.annotation.Annotation;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static jakarta.persistence.FetchType.LAZY;
import static org.hibernate.boot.model.internal.DuplicateAttributeWarnings.duplicateCollected;
import static org.hibernate.boot.model.internal.DuplicateAttributeWarnings.duplicateOfSuperEntityAttribute;
import static org.hibernate.boot.model.internal.AnyBinder.bindAny;
import static org.hibernate.boot.model.internal.BasicValueBinder.Kind.ATTRIBUTE;
import static org.hibernate.boot.model.internal.BinderHelper.getMappedSuperclassOrNull;
import static org.hibernate.boot.model.internal.BinderHelper.getPath;
import static org.hibernate.boot.model.internal.BinderHelper.hasToOneAnnotation;
import static org.hibernate.boot.model.internal.Binders.callPropertyBinder;
import static org.hibernate.boot.model.internal.ClassPropertyHolder.handleGenericComponentProperty;
import static org.hibernate.boot.model.internal.ClassPropertyHolder.prepareActualProperty;
import static org.hibernate.boot.model.internal.CollectionBinder.bindCollection;
import static org.hibernate.boot.model.internal.EmbeddableBinder.bindEmbeddable;
import static org.hibernate.boot.model.internal.EmbeddableBinder.createCompositeBinder;
import static org.hibernate.boot.model.internal.EmbeddableBinder.createEmbeddable;
import static org.hibernate.boot.model.internal.EmbeddableBinder.determineCustomInstantiator;
import static org.hibernate.boot.model.internal.EmbeddableBinder.hasCompatibleType;
import static org.hibernate.boot.model.internal.EmbeddableBinder.isEmbedded;
import static org.hibernate.boot.model.internal.GeneratorBinder.createIdGeneratorsFromGeneratorAnnotations;
import static org.hibernate.boot.model.internal.GeneratorBinder.createValueGeneratorFromAnnotations;
import static org.hibernate.boot.model.internal.NaturalIdBinder.addNaturalIds;
import static org.hibernate.boot.model.internal.TimeZoneStorageHelper.resolveTimeZoneStorageCompositeUserType;
import static org.hibernate.boot.model.internal.ToOneBinder.bindManyToOne;
import static org.hibernate.boot.model.internal.ToOneBinder.bindOneToOne;
import static org.hibernate.id.IdentifierGeneratorHelper.getForeignId;
import static org.hibernate.id.IdentifierGeneratorHelper.getForeignIds;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static org.hibernate.internal.util.StringHelper.isEmpty;
import static org.hibernate.internal.util.StringHelper.qualify;

/**
 * A stateful binder responsible for creating {@link Property} objects.
 *
 * @author Emmanuel Bernard
 */
public class PropertyBinder {

	private MetadataBuildingContext buildingContext;

	private String name;
	private String returnedClassName;
	private boolean generic;
	private boolean genericSpecialization;
	private boolean lazy;
	private String lazyGroup;
	private AccessType accessType;
	private AnnotatedColumns columns;
	private PropertyHolder holder;
	private Value value;
	private boolean insertable = true;
	private boolean updatable = true;
	private EnumSet<CascadeType> cascadeTypes;
	private boolean orphanRemoval;
	private BasicValueBinder basicValueBinder;
	private ClassDetails declaringClass;
	private boolean declaringClassSet;
	private boolean embedded;
	private EntityBinder entityBinder;
	private boolean toMany;
	private String referencedEntityName; // only used for @MapsId or @IdClass

	protected ModelsContext getSourceModelContext() {
		return buildingContext.getBootstrapContext().getModelsContext();
	}

	private void setReferencedEntityName(String referencedEntityName) {
		this.referencedEntityName = referencedEntityName;
	}

	public void setEmbedded(boolean embedded) {
		this.embedded = embedded;
	}

	public void setEntityBinder(EntityBinder entityBinder) {
		this.entityBinder = entityBinder;
	}

	// property can be null
	// prefer propertyName to property.getName() since some are overloaded
	private MemberDetails memberDetails;
	private TypeDetails returnedClass;
	private boolean isId;
	private Map<ClassDetails, InheritanceState> inheritanceStatePerClass;

	public void setInsertable(boolean insertable) {
		this.insertable = insertable;
	}

	public void setUpdatable(boolean updatable) {
		this.updatable = updatable;
	}

	public void setName(String name) {
		this.name = name;
	}

	private void setReturnedClassName(String returnedClassName) {
		this.returnedClassName = returnedClassName;
	}

	public void setGeneric(boolean generic) {
		this.generic = generic;
	}

	public void setGenericSpecialization(boolean genericSpecialization) {
		this.genericSpecialization = genericSpecialization;
	}

	public void setLazy(boolean lazy) {
		this.lazy = lazy;
	}

	public void setLazyGroup(String lazyGroup) {
		this.lazyGroup = lazyGroup;
	}

	public void setAccessType(AccessType accessType) {
		this.accessType = accessType;
	}

	public void setColumns(AnnotatedColumns columns) {
		//consistency is checked later when we know the property name
		this.columns = columns;
	}

	public void setHolder(PropertyHolder holder) {
		this.holder = holder;
	}

	public void setValue(Value value) {
		this.value = value;
	}

	private void setComponentElement(Component componentElement) {
	}

	public void setCascade(EnumSet<CascadeType> cascadeTypes) {
		this.cascadeTypes = cascadeTypes;
	}

	public void setOrphanRemoval(boolean orphanRemoval) {
		this.orphanRemoval = orphanRemoval;
	}

	public void setBuildingContext(MetadataBuildingContext buildingContext) {
		this.buildingContext = buildingContext;
	}

	public void setDeclaringClass(ClassDetails declaringClassDetails) {
		this.declaringClass = declaringClassDetails;
		this.declaringClassSet = true;
	}

	private boolean isToOneValue(Value value) {
		return value instanceof ToOne;
	}

	public void setMemberDetails(MemberDetails memberDetails) {
		this.memberDetails = memberDetails;
	}

	private void setReturnedClass(TypeDetails returnedClass) {
		this.returnedClass = returnedClass;
	}

	private BasicValueBinder getBasicValueBinder() {
		return basicValueBinder;
	}

	private Value getValue() {
		return value;
	}

	public void setId(boolean id) {
		this.isId = id;
	}

	public boolean isId() {
		return isId;
	}

	public void setInheritanceStatePerClass(Map<ClassDetails, InheritanceState> inheritanceStatePerClass) {
		this.inheritanceStatePerClass = inheritanceStatePerClass;
	}

	private void validateBind() {
		if ( !declaringClassSet ) {
			throw new AssertionFailure( "declaringClass has not been set before a bind" );
		}
	}

	private void validateMake() {
		//TODO check necessary params for a make
	}

	private Property makePropertyAndValue() {
		validateBind();

		final String containerClassName = holder.getClassName();
		holder.startingProperty( memberDetails );

		basicValueBinder = new BasicValueBinder( ATTRIBUTE, buildingContext );
		basicValueBinder.setReturnedClassName( returnedClassName );
		basicValueBinder.setColumns( columns );
		basicValueBinder.setPersistentClassName( containerClassName );
		basicValueBinder.setType(
				memberDetails,
				returnedClass,
				containerClassName,
				holder.resolveAttributeConverterDescriptor( memberDetails, autoApplyConverters() )
		);
		basicValueBinder.setReferencedEntityName( referencedEntityName );
		basicValueBinder.setAccessType( accessType );

		if ( holder instanceof ComponentPropertyHolder embeddableTypedContainer ) {
			final var component = embeddableTypedContainer.getComponent();
			if ( component.wasTableExplicitlyDefined() ) {
				basicValueBinder.setTable( component.getTable() );
			}
		}

		value = basicValueBinder.make();

		return makeProperty();
	}

	private boolean autoApplyConverters() {
		// JPA 3.2 section 3.9 says there are exceptions where to auto-apply converters, citing:
		// The conversion of all basic types is supported except for the following:
		// Id attributes (including the attributes of embedded ids and derived identities),
		// version attributes, relationship attributes,
		// and attributes explicitly annotated as Enumerated or Temporal
		return !isId
			&& !isVersion( memberDetails )
			&& !memberDetails.hasDirectAnnotationUsage( Enumerated.class )
			&& !memberDetails.hasDirectAnnotationUsage( Temporal.class );
	}

	private void callAttributeBinders(Property property, Map<String, PersistentClass> persistentClasses) {
		// The version property and temporal strategy are both known in the second pass.
		validateTemporalVersionExclusion( property );
		final var metaAnnotatedTargets =
				memberDetails.getMetaAnnotated( AttributeBinderType.class, getSourceModelContext() );
		for ( final var metaAnnotatedTarget : metaAnnotatedTargets ) {
			final var annotationType = metaAnnotatedTarget.annotationType();
			final var persistentClass =
					entityBinder != null
							? entityBinder.getPersistentClass()
							: persistentClasses.get( holder.getEntityName() );
			callPropertyBinder( metaAnnotatedTarget, annotationType, persistentClass, property, buildingContext );
		}
	}

	//used when value is provided
	public Property makePropertyAndBind() {
		return bind( makeProperty() );
	}

	//used to build everything from scratch
	private Property makePropertyValueAndBind() {
		return bind( makePropertyAndValue() );
	}

	public void setToMany(boolean toMany) {
		this.toMany = toMany;
	}

	private Property bind(Property property) {
		if ( isId ) {
			bindId( property );
		}
		else {
			holder.addProperty( property, memberDetails, columns, declaringClass );
		}
		callAttributeBindersInSecondPass( property );
		return property;
	}

	void callAttributeBindersInSecondPass(Property property) {
		final var metadataCollector = buildingContext.getMetadataCollector();
		if ( metadataCollector.isInSecondPass() ) {
			callAttributeBinders( property, metadataCollector.getEntityBindingMap() );
		}
		else {
			metadataCollector.addSecondPass( persistentClasses -> callAttributeBinders( property, persistentClasses ) );
		}
	}

	private void bindId(Property property) {
		final var rootClass = (RootClass) holder.getPersistentClass();
		if ( toMany || entityBinder.wrapIdsInEmbeddedComponents() ) {
			// If an XxxToMany, it has to be wrapped today.
			// This poses a problem as the PK is the class instead of the
			// associated class which is not really compliant with the spec
			//FIXME is it good enough?
			getOrCreateCompositeId( rootClass ).addProperty( property );
		}
		else {
			rootClass.setIdentifier( (KeyValue) getValue() );
			if ( embedded ) {
				rootClass.setEmbeddedIdentifier( true );
			}
			else {
				rootClass.setIdentifierProperty( property );
				final var superclass =
						getMappedSuperclassOrNull( declaringClass, inheritanceStatePerClass, buildingContext );
				setDeclaredIdentifier( rootClass, superclass, property );
			}
		}
	}

	private void setDeclaredIdentifier(RootClass rootClass, MappedSuperclass superclass, Property prop) {
		handleGenericComponentProperty( prop, memberDetails, buildingContext );
		if ( superclass == null ) {
			rootClass.setDeclaredIdentifierProperty( prop );
		}
		else {
			prepareActualProperty( prop, memberDetails, false, buildingContext,
					superclass::setDeclaredIdentifierProperty );
		}
	}

	private Component getOrCreateCompositeId(RootClass rootClass) {
		final Component id = (Component) rootClass.getIdentifier();
		if ( id == null ) {
			final Component identifier = createEmbeddable(
					holder,
					new PropertyPreloadedData(),
					true,
					false,
					resolveCustomInstantiator( memberDetails, returnedClass.determineRawClass() ),
					buildingContext
			);
			rootClass.setIdentifier( identifier );
			identifier.setNullValueUndefined();
			rootClass.setEmbeddedIdentifier( true );
			rootClass.setIdentifierMapper( identifier );
			return identifier;
		}
		else {
			return id;
		}
	}

	private Class<? extends EmbeddableInstantiator> resolveCustomInstantiator(
			MemberDetails property,
			ClassDetails embeddableClass) {
		final var onEmbedded =
				property.getDirectAnnotationUsage( org.hibernate.annotations.EmbeddableInstantiator.class );
		if ( onEmbedded != null ) {
			return onEmbedded.value();
		}

		final var onEmbeddable =
				embeddableClass.getDirectAnnotationUsage( org.hibernate.annotations.EmbeddableInstantiator.class );
		if ( onEmbeddable != null ) {
			return onEmbeddable.value();
		}

		return null;
	}

	//used when the value is provided and the binding is done elsewhere
	public Property makeProperty() {
		validateMake();
		validateAnnotationsAgainstType();
		Property property = new Property();
		property.setName( name );
		property.setValue( value );
		property.setLazy( lazy );
		property.setLazyGroup( lazyGroup );
		property.setCascade( cascadeTypes, orphanRemoval );
		property.setPropertyAccessorName( accessType.getType() );
		property.setReturnedClassName( returnedClassName );
		property.setGeneric( generic );
		property.setGenericSpecialization( genericSpecialization );
//		property.setPropertyAccessStrategy( propertyAccessStrategy );
		handleValueGeneration( property );
		handleNaturalId( property );
		handleLob( property );
		handleMutability( property );
		handleOptional( property );
		inferOptimisticLocking( property );
		handleTemporalExcluded( property );
		handleAuditedExcluded( property );
		return property;
	}

	private void handleValueGeneration(Property property) {
		if ( memberDetails != null ) {
			property.setValueGeneratorCreator(
					createValueGeneratorFromAnnotations( holder, name, value, memberDetails, buildingContext ) );
		}
	}

	private void handleLob(Property property) {
		if ( memberDetails != null ) {
			// HHH-4635 -- needed for dialect-specific property ordering
			property.setLob( memberDetails.hasDirectAnnotationUsage( Lob.class ) );
		}
	}

	private void handleMutability(Property property) {
		final var collector = buildingContext.getMetadataCollector();
		if ( collector.isInSecondPass() || canShortcutImmutability() ) {
			initMutability( property );
		}
		else {
			// we need the information in the MutabilityPlan
			collector.addSecondPass( persistentClasses -> initMutability( property ) );
		}
	}

	/**
	 * Determine if we need to initialize mutability
	 * in a second pass, making use of information
	 * available in the {@code MutabilityPlan}.
	 *
	 */
	private boolean canShortcutImmutability() {
		return isAnnotatedImmutable()
			|| !isFinalField()
			|| holder.isModifiable()
			|| !(value instanceof SimpleValue);
	}

	private void initMutability(Property property) {
		if ( memberDetails != null && isEffectivelyImmutable() ) {
			updatable = false;
		}
		property.resetInsertable( insertable );
		property.resetUpdateable( updatable );
		// FOR NOW: only mark it as immutable if it's
		//          final and not if it's @Immutable
//		property.setMutable( !isEffectivelyImmutable() );
		property.setMutable( !isFinalField() );
	}

	/**
	 * Is this property explicitly annotated {@link Immutable},
	 * or can it be inferred immutable because it is final and
	 * has an immutable type (based on {@code MutabilityPlan}).
	 */
	private boolean isEffectivelyImmutable() {
		if ( isAnnotatedImmutable() ) {
			return true;
		}
		else if ( isFinalField() && !holder.isModifiable()
				&& value instanceof SimpleValue simpleValue ) {
			final var type = simpleValue.getType();
			return type != null && !type.isMutable();
		}
		else {
			return false;
		}
	}

	private boolean isFinalField() {
		return memberDetails.isField() && memberDetails.isFinal();
	}

	private boolean isAnnotatedImmutable() {
		return memberDetails.hasDirectAnnotationUsage( Immutable.class );
	}

	private void handleOptional(Property property) {
		if ( memberDetails != null ) {
			property.setOptional( !isId && isOptional( memberDetails, holder ) );
			if ( property.isOptional() ) {
				final OptionalDeterminationSecondPass secondPass = persistentClasses -> {
					// Defer determining whether a property and its columns are nullable,
					// as handleOptional might be called when the value is not yet fully initialized
					if ( property.getPersistentClass() != null ) {
						for ( var join : property.getPersistentClass().getJoins() ) {
							if ( join.getProperties().contains( property ) ) {
								// If this property is part of a join, it is inherently optional
								return;
							}
						}
					}

					if ( !property.getValue().isNullable() ) {
						property.setOptional( false );
					}
				};
				// Always register this as a second pass and never execute it directly,
				// even if we are in a second pass already. If we are in a second pass,
				// then we are currently processing the generalSecondPassList
				// to which the following call will add the second pass to,
				// so it will be executed within that second pass, just a bit later
				buildingContext.getMetadataCollector().addSecondPass( secondPass );
			}
		}
	}

	private void handleNaturalId(Property property) {
		if ( memberDetails != null && entityBinder != null ) {
			final var naturalId = memberDetails.getDirectAnnotationUsage( NaturalId.class );
			if ( naturalId != null ) {
				if ( !entityBinder.isRootEntity() ) {
					throw new AnnotationException( "Property '" + qualify( holder.getPath(), name )
							+ "' belongs to an entity subclass and may not be annotated '@NaturalId'" +
							" (only a property of a root '@Entity' or a '@MappedSuperclass' may be a '@NaturalId')" );
				}
				if ( !naturalId.mutable() ) {
					updatable = false;
				}
				property.setNaturalIdentifier( true );
			}
		}
	}

	private void inferOptimisticLocking(Property property) {
		// this is already handled for collections in CollectionBinder...
		if ( value instanceof org.hibernate.mapping.Collection collection ) {
			property.setOptimisticLocked( collection.isOptimisticLocked() );
		}
		else if ( memberDetails != null && memberDetails.hasDirectAnnotationUsage( OptimisticLock.class ) ) {
			final var optimisticLock = memberDetails.getDirectAnnotationUsage( OptimisticLock.class );
			final boolean excluded = optimisticLock.excluded();
			validateOptimisticLock( excluded );
			property.setOptimisticLocked( !excluded );
		}
		else if ( memberDetails != null && memberDetails.hasDirectAnnotationUsage( ExcludedFromVersioning.class ) ) {
			validateOptimisticLock( true );
			property.setOptimisticLocked( false );
		}
		else {
			property.setOptimisticLocked( !isToOneValue(value) || insertable ); // && updatable as well???
		}
	}

	private void handleTemporalExcluded(Property property) {
		if ( memberDetails != null && memberDetails.hasDirectAnnotationUsage( Excluded.class ) ) {
			property.setTemporalExcluded( true );
			property.setOptimisticLocked( false );
			addTemporalExcludedColumnOptions( property );
		}
	}

	private void validateTemporalVersionExclusion(Property property) {
		if ( !property.isTemporalExcluded() ) {
			final String exclusion = versionExclusion();
			final var entity = holder.getPersistentClass();
			if ( exclusion != null && entity != null && entity.isVersioned()
					&& entity.getRootClass().getStateManagementType() == HistoryStateManagement.class ) {
				throw new AnnotationException( "Property '" + qualify( holder.getPath(), property.getName() )
						+ "' is annotated '" + exclusion + "' and must also be annotated '@Temporal.Excluded'"
						+ " for a versioned entity using HISTORY_TABLE" );
			}
		}
	}

	/// The annotation which excludes the property from optimistic locking, as
	/// determined by [#inferOptimisticLocking], or `null` if it is not excluded.
	private String versionExclusion() {
		final var optimisticLock = memberDetails.getDirectAnnotationUsage( OptimisticLock.class );
		if ( optimisticLock != null ) {
			return optimisticLock.excluded() ? "@OptimisticLock(excluded=true)" : null;
		}
		else {
			return memberDetails.hasDirectAnnotationUsage( ExcludedFromVersioning.class ) ? "@ExcludedFromVersioning" : null;
		}
	}

	private void handleAuditedExcluded(Property property) {
		if ( memberDetails != null && memberDetails.hasDirectAnnotationUsage( Audited.Excluded.class ) ) {
			property.setAuditedExcluded( true );
			property.setOptimisticLocked( false );
		}
	}

	private void addTemporalExcludedColumnOptions(Property property) {
		if ( buildingContext.getTemporalTableStrategy() == TemporalTableStrategy.NATIVE ) {
			for ( var selectable : property.getSelectables() ) {
				if ( selectable instanceof Column column ) {
					final String existing = column.getOptions();
					final String exclusion =
							buildingContext.getMetadataCollector()
									.getDatabase().getDialect().getTemporalTableSupport()
									.getTemporalExclusionColumnOption();
					final String options =
							isBlank( existing )
									? exclusion
									: existing + " " + exclusion;
					column.setOptions( options );
				}
			}
		}
	}

	private void validateAnnotationsAgainstType() {
		if ( memberDetails != null ) {
			final var type = memberDetails.getType();
			if ( !(type instanceof ArrayTypeDetails) ) {
				checkAnnotation( OrderColumn.class, List.class );
				if ( memberDetails.hasDirectAnnotationUsage( OrderBy.class )
						&& !type.isImplementor( Collection.class )
						&& !type.isImplementor( Map.class ) ) {
					throw new AnnotationException( "Property '" + qualify( holder.getPath(), name )
							+ "' is annotated '@OrderBy' but is not of type 'Collection' or 'Map'" );
				}
			}
			checkAnnotation( MapKey.class, Map.class );
			checkAnnotation( MapKeyColumn.class, Map.class );
			checkAnnotation( MapKeyClass.class, Map.class );
			checkAnnotation( MapKeyEnumerated.class, Map.class );
			checkAnnotation( MapKeyTemporal.class, Map.class );
			checkAnnotation( MapKeyColumn.class, Map.class );
			checkAnnotation( MapKeyJoinColumn.class, Map.class );
			checkAnnotation( MapKeyJoinColumns.class, Map.class );
		}
	}

	private void checkAnnotation(Class<? extends Annotation> annotationClass, Class<?> propertyType) {
		if ( memberDetails.hasDirectAnnotationUsage( annotationClass )
				&& !memberDetails.getType().isImplementor( propertyType ) ) {
			throw new AnnotationException( "Property '" + qualify( holder.getPath(), name )
					+ "' is annotated '@" + annotationClass.getSimpleName()
					+ "' but is not of type '" + propertyType.getTypeName() + "'" );
		}
	}

	private void validateOptimisticLock(boolean excluded) {
		if ( excluded ) {
			if ( isVersion( memberDetails ) ) {
				throw new AnnotationException("Property '" + qualify( holder.getPath(), name )
						+ "' is annotated '@OptimisticLock(excluded=true)' and '@Version'" );
			}
			if ( isSimpleId( memberDetails ) ) {
				throw new AnnotationException("Property '" + qualify( holder.getPath(), name )
						+ "' is annotated '@OptimisticLock(excluded=true)' and '@Id'" );
			}
			if ( isEmbeddedId( memberDetails ) ) {
				throw new AnnotationException( "Property '" + qualify( holder.getPath(), name )
						+ "' is annotated '@OptimisticLock(excluded=true)' and '@EmbeddedId'" );
			}
		}
	}

	/**
	 * @param elements List of {@link PropertyData} instances
	 * @param propertyContainer Metadata about a class and its properties
	 * @param idPropertyCounter number of id properties already present in list of {@link PropertyData} instances
	 *
	 * @return total number of id properties found after iterating the elements of {@code annotatedClass}
	 * using the determined access strategy (starting from the provided {@code idPropertyCounter})
	 */
	static int addElementsOfClass(
			List<PropertyData> elements,
			PropertyContainer propertyContainer,
			MetadataBuildingContext context,
			int idPropertyCounter) {
		for ( var property : propertyContainer.propertyIterator() ) {
			idPropertyCounter = addProperty( propertyContainer, property, elements, context, idPropertyCounter );
		}
		return idPropertyCounter;
	}

	private static int addProperty(
			PropertyContainer propertyContainer,
			MemberDetails property,
			List<PropertyData> inFlightPropertyDataList,
			MetadataBuildingContext context,
			int idPropertyCounter) {
		final var collector = context.getMetadataCollector();

		// see if inFlightPropertyDataList already contains a PropertyData for this name,
		// and if so, skip it...
		for ( var propertyData : inFlightPropertyDataList ) {
			if ( propertyData.getPropertyName().equals( property.resolveAttributeName() ) ) {
				checkIdProperty( property, propertyData, context.getBootstrapContext().getModelsContext() );
				duplicateCollected( propertyData.getAttributeMember(), property );
				// EARLY EXIT!!!
				return idPropertyCounter;
			}
		}

		final var ownerType = propertyContainer.getTypeAtStake();

		final var propertyAnnotatedElement = new PropertyInferredData(
				propertyContainer.getDeclaringClass(),
				ownerType,
				property,
				propertyContainer.getClassLevelAccessType().getType(),
				context
		);

		// put element annotated by @Id in front, since it has to be parsed
		// before any association by Hibernate
		final var element = propertyAnnotatedElement.getAttributeMember();
		if ( hasIdAnnotation( element ) ) {
			inFlightPropertyDataList.add( idPropertyCounter, propertyAnnotatedElement );
			if ( hasToOneAnnotation( element ) ) {
				collector.addToOneAndIdProperty( ownerType.determineRawClass(), propertyAnnotatedElement );
			}
			idPropertyCounter++;
		}
		else {
			inFlightPropertyDataList.add( propertyAnnotatedElement );
		}
		if ( element.hasDirectAnnotationUsage( MapsId.class ) ) {
			collector.addPropertyAnnotatedWithMapsId( ownerType.determineRawClass(), propertyAnnotatedElement );
		}

		return idPropertyCounter;
	}

	private static void checkIdProperty(MemberDetails property, PropertyData propertyData, ModelsContext context) {
		final boolean incomingIdProperty = hasIdAnnotation( property );
		if ( incomingIdProperty ) {
			final var memberDetails = propertyData.getAttributeMember();
			final boolean existingIdProperty = hasIdAnnotation( memberDetails );
			if ( existingIdProperty ) {
				if ( property.hasDirectAnnotationUsage( GeneratedValue.class )
						|| !property.getMetaAnnotated( IdGeneratorType.class, context ).isEmpty() ) {
					//TODO: it would be nice to allow a root @Entity to override an
					//      @Id field declared by a @MappedSuperclass and change the
					//      generator, but for now we don't seem to be able to detect
					//      that case here
					throw new AnnotationException(
							"Attribute '" + memberDetails.getName()
							+ "' is declared as an '@Id' or '@EmbeddedId' property by '"
							+ memberDetails.getDeclaringType().getName()
							+ "' and so '" + property.getDeclaringType().getName()
							+ "' may not respecify the generation strategy" );
				}
			}
			else {
				//TODO: it would be nice to allow a root @Entity to override a
				//      field declared by a @MappedSuperclass, redeclaring it
				//      as an @Id field, but for now we don't seem to be able
				//      to detect that case here
				throw new AnnotationException(
						"Attribute '" + memberDetails.getName()
						+ "' is declared by '" + memberDetails.getDeclaringType().getName()
						+ "' and may not be redeclared as an '@Id' or '@EmbeddedId' by '"
						+ property.getDeclaringType().getName() + "'" );
			}
		}
	}

	static boolean hasIdAnnotation(MemberDetails element) {
		return isSimpleId( element ) || isEmbeddedId( element );
	}

	/**
	 * Process annotation of a particular property or field.
	 */
	public static void processElementAnnotations(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isIdentifierMapper,
			boolean isComponentEmbedded,
			boolean inSecondPass,
			MetadataBuildingContext context,
			Map<ClassDetails, InheritanceState> inheritanceStatePerClass)
					throws MappingException {

		if ( alreadyProcessedBySuper( propertyHolder, inferredData, entityBinder ) ) {
			duplicateOfSuperEntityAttribute( inferredData.getAttributeMember(), inheritanceStatePerClass );
		}
		else {
			// inSecondPass can only be used to apply right away the second pass of a composite-element
			// Because it's a value type, there is no bidirectional association, hence second pass
			// ordering does not matter
			final var memberDetails = inferredData.getAttributeMember();
			if ( memberDetails.hasDirectAnnotationUsage( Parent.class ) ) {
				handleParentProperty( propertyHolder, inferredData, memberDetails );
			}
			else {
				//prepare PropertyBinder
				buildProperty(
						propertyHolder,
						nullability,
						inferredData,
						entityBinder,
						isIdentifierMapper,
						isComponentEmbedded,
						inSecondPass,
						context,
						inheritanceStatePerClass
				);
			}
		}
	}

	private static boolean alreadyProcessedBySuper(PropertyHolder holder, PropertyData data, EntityBinder binder) {
		return !holder.isComponent()
			&& binder.isPropertyDefinedInSuperHierarchy( data.getPropertyName() );
	}

	private static void handleParentProperty(PropertyHolder holder, PropertyData data, MemberDetails property) {
		if ( holder.isComponent() ) {
			holder.setParentProperty( property.resolveAttributeName() );
		}
		else {
			throw new AnnotationException( "Property '" + getPath( holder, data )
					+ "' is annotated '@Parent' but is not a member of an embeddable class" );
		}
	}

	private static void buildProperty(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isIdentifierMapper,
			boolean isComponentEmbedded,
			boolean inSecondPass,
			MetadataBuildingContext context,
			Map<ClassDetails, InheritanceState> inheritanceStatePerClass) {

		final var memberDetails = inferredData.getAttributeMember();

		if ( isPropertyOfRegularEmbeddable( propertyHolder, isComponentEmbedded )
				&& isSimpleId( memberDetails ) ) {
			throw new AnnotationException("Member '" + memberDetails.getName()
					+ "' of embeddable class '" + propertyHolder.getClassName() + "' is annotated '@Id'");
		}

		final var attributeTypeDetails =
				memberDetails.isPlural()
						? memberDetails.getType()
						: inferredData.getClassOrElementType();

		if ( memberDetails.hasDirectAnnotationUsage( Cache.class ) && !isCollection( memberDetails ) ) {
			// only a collection has a second-level cache of its own
			throw new AnnotationException( "Property '" + getPath( propertyHolder, inferredData )
					+ "' is annotated '@Cache' but is not a collection"
					+ " (only a root entity class or a collection may be annotated '@Cache')" );
		}

		final var propertyBinder = propertyBinder(
				propertyHolder,
				inferredData,
				entityBinder,
				isIdentifierMapper,
				context,
				inheritanceStatePerClass,
				attributeTypeDetails
		);

		final var lazyGroupAnnotation = memberDetails.getDirectAnnotationUsage( LazyGroup.class );
		if ( lazyGroupAnnotation != null ) {
			propertyBinder.setLazyGroup( lazyGroupAnnotation.value() );
		}

		final var columnsBuilder =
				new ColumnsBuilder( propertyHolder, nullability, memberDetails, inferredData, entityBinder, context )
						.extractMetadata();
		final var joinColumns = columnsBuilder.getJoinColumns();
		final var columns = propertyBinder.bindProperty(
				propertyHolder,
				nullability,
				inferredData,
				entityBinder,
				isIdentifierMapper,
				isComponentEmbedded,
				inSecondPass,
				attributeTypeDetails.determineRawClass(),
				columnsBuilder
		);
		addNaturalIds( inSecondPass, memberDetails, columns, joinColumns, context );
	}

	private static PropertyBinder propertyBinder(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isIdentifierMapper,
			MetadataBuildingContext context,
			Map<ClassDetails, InheritanceState> inheritanceStatePerClass,
			TypeDetails attributeTypeDetails) {
		final var memberDetails = inferredData.getAttributeMember();
		final var propertyBinder = new PropertyBinder();
		propertyBinder.setName( inferredData.getPropertyName() );
		propertyBinder.setReturnedClassName( inferredData.getTypeName() );
		propertyBinder.setAccessType( inferredData.getDefaultAccess() );
		propertyBinder.setHolder( propertyHolder );
		propertyBinder.setMemberDetails( memberDetails );
		propertyBinder.setReturnedClass( attributeTypeDetails );
		propertyBinder.setBuildingContext( context );
		if ( isIdentifierMapper ) {
			propertyBinder.setInsertable( false );
			propertyBinder.setUpdatable( false );
		}
		propertyBinder.setDeclaringClass( inferredData.getDeclaringClass() );
		propertyBinder.setEntityBinder( entityBinder );
		propertyBinder.setInheritanceStatePerClass( inheritanceStatePerClass );
		propertyBinder.setId( !entityBinder.isIgnoreIdAnnotations() && hasIdAnnotation( memberDetails ) );
		return propertyBinder;
	}

	private static boolean isPropertyOfRegularEmbeddable(PropertyHolder propertyHolder, boolean isComponentEmbedded) {
		return propertyHolder.isComponent() // it's a field of some sort of composite value
			&& !propertyHolder.isInIdClass() // it's not a field of an id class
			&& !isComponentEmbedded; // it's not an entity field matching a field of the id class
	}

	private AnnotatedColumns bindProperty(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isIdentifierMapper,
			boolean isComponentEmbedded,
			boolean inSecondPass,
			ClassDetails returnedClass,
			ColumnsBuilder columnsBuilder) {
		final var property = inferredData.getAttributeMember();
		if ( isVersion( property ) ) {
			bindVersionProperty(
					propertyHolder,
					inferredData,
					isIdentifierMapper,
					columnsBuilder.getColumns()
			);
		}
		else if ( isManyToOne( property ) ) {
			bindManyToOne(
					propertyHolder,
					nullability,
					inferredData,
					isIdentifierMapper,
					inSecondPass,
					buildingContext,
					columnsBuilder.getJoinColumns(),
					this
			);
		}
		else if ( isOneToOne( property ) ) {
			bindOneToOne(
					propertyHolder,
					nullability,
					inferredData,
					isIdentifierMapper,
					inSecondPass,
					buildingContext,
					columnsBuilder.getJoinColumns(),
					this
			);
		}
		else if ( isAny( property ) ) {
			bindAny(
					propertyHolder,
					nullability,
					inferredData,
					entityBinder,
					isIdentifierMapper,
					buildingContext,
					columnsBuilder.getJoinColumns()
			);
		}
		else if ( isCollection( property ) ) {
			bindCollection(
					propertyHolder,
					nullability,
					inferredData,
					entityBinder,
					isIdentifierMapper,
					buildingContext,
					inheritanceStatePerClass,
					columnsBuilder.getJoinColumns()
			);
		}
		//Either a regular property or a basic @Id or @EmbeddedId while not ignoring id annotations
		else if ( !isId() || !entityBinder.isIgnoreIdAnnotations() ) {
			// returns overridden columns
			return bindBasicOrComposite(
					propertyHolder,
					nullability,
					inferredData,
					entityBinder,
					isIdentifierMapper,
					isComponentEmbedded,
					columnsBuilder,
					columnsBuilder.getColumns(),
					returnedClass
			);
		}
		return columnsBuilder.getColumns();
	}

	static boolean isEmbeddedId(MemberDetails property) {
		return property.hasDirectAnnotationUsage( EmbeddedId.class );
	}

	static boolean isSimpleId(MemberDetails property) {
		return property.hasDirectAnnotationUsage( Id.class );
	}

	static boolean isVersion(MemberDetails property) {
		return property.hasDirectAnnotationUsage( Version.class );
	}

	static boolean isOneToOne(MemberDetails property) {
		return property.hasDirectAnnotationUsage( OneToOne.class );
	}

	static boolean isManyToOne(MemberDetails property) {
		return property.hasDirectAnnotationUsage( ManyToOne.class );
	}

	private static boolean isAny(MemberDetails property) {
		return property.hasDirectAnnotationUsage( Any.class );
	}

	private static boolean isCollection(MemberDetails property) {
		return property.hasDirectAnnotationUsage( OneToMany.class )
			|| property.hasDirectAnnotationUsage( ManyToMany.class )
			|| property.hasDirectAnnotationUsage( ElementCollection.class )
			|| property.hasDirectAnnotationUsage( ManyToAny.class );
	}

	private void bindVersionProperty(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			boolean isIdentifierMapper,
			AnnotatedColumns columns) {
		checkVersionProperty( propertyHolder, isIdentifierMapper );
		final var rootClass = (RootClass) propertyHolder.getPersistentClass();
		setColumns( columns );
		final var property = makePropertyValueAndBind();
		getBasicValueBinder().setVersion( true );
		property.setOptional( false );
		rootClass.setVersion( property );

		//If version is on a mapped superclass, update the mapping
		final var declaringClass = inferredData.getDeclaringClass();
		final var mappedSuperclass =
				getMappedSuperclassOrNull( declaringClass,
						inheritanceStatePerClass, buildingContext );
		if ( mappedSuperclass != null ) {
			// Don't overwrite an existing version property
			if ( mappedSuperclass.getDeclaredVersion() == null ) {
				mappedSuperclass.setDeclaredVersion( property );
			}
		}
		else {
			//we know the property is on the actual entity
			rootClass.setDeclaredVersion( property );
		}

		rootClass.setOptimisticLockStyle( OptimisticLockStyle.VERSION );
	}

	private static void checkVersionProperty(PropertyHolder propertyHolder, boolean isIdentifierMapper) {
		if ( isIdentifierMapper ) {
			throw new AnnotationException( "Class '" + propertyHolder.getEntityName()
					+ "' is annotated '@IdClass' and may not have a property annotated '@Version'"
			);
		}
		if ( !( propertyHolder.getPersistentClass() instanceof RootClass ) ) {
			throw new AnnotationException( "Entity '" + propertyHolder.getEntityName()
					+ "' is a subclass in an entity class hierarchy and may not have a property annotated '@Version'" );
		}
		if ( !propertyHolder.isEntity() ) {
			throw new AnnotationException( "Embedded class '" + propertyHolder.getEntityName()
					+ "' may not have a property annotated '@Version'" );
		}
	}

	private AnnotatedColumns bindBasicOrComposite(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isIdentifierMapper,
			boolean isComponentEmbedded,
			ColumnsBuilder columnsBuilder,
			AnnotatedColumns columns,
			ClassDetails returnedClass) {
		final var memberDetails = inferredData.getAttributeMember();

		if ( propertyHolder.isEntity() && propertyHolder.getPersistentClass().isAbstract() ) {
			// When the type of the member is a type variable, we mark it as generic for abstract classes
			setGeneric( inferredData.getClassOrElementType().getTypeKind() == TypeDetails.Kind.TYPE_VARIABLE );
		}

		// overrides from @MapsId or @IdClass if needed
		final var overridingProperty =
				overridingProperty( propertyHolder, isIdentifierMapper, memberDetails );
		final AnnotatedColumns actualColumns;
		final boolean isComposite;
		if ( overridingProperty != null ) {
			setReferencedEntityName( overridingProperty.getClassOrElementName() );
			actualColumns = columnsBuilder.overrideColumnFromMapperOrMapsIdProperty( overridingProperty );
			isComposite = isComposite( memberDetails, returnedClass, overridingProperty );
		}
		else {
			actualColumns = columns;
			isComposite = isEmbedded( memberDetails, returnedClass );
		}

		final var propertyBinder = propertyBinder(
				propertyHolder,
				nullability,
				inferredData,
				entityBinder,
				isComposite,
				isIdentifierMapper,
				isComponentEmbedded,
				columns,
				returnedClass,
				actualColumns,
				overridingProperty
		);
		propertyBinder.handleGenerators(
				propertyHolder,
				inferredData,
				isIdentifierMapper,
				overridingProperty != null,
				overridingProperty
		);
		return actualColumns;
	}

	private PropertyData overridingProperty(
			PropertyHolder propertyHolder,
			boolean isIdentifierMapper,
			MemberDetails property) {
		if ( isIdentifierMapper
				|| isId
				|| propertyHolder.isOrWithinEmbeddedId()
				|| propertyHolder.isInIdClass() ) {
			// the associated entity could be using an @IdClass making the overridden property a component
			return getPropertyOverriddenByMapperOrMapsId( propertyHolder, property );
		}
		else {
			return null;
		}
	}

	private PropertyBinder propertyBinder(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isComposite,
			boolean isIdentifierMapper,
			boolean isComponentEmbedded,
			AnnotatedColumns columns,
			ClassDetails returnedClass,
			AnnotatedColumns actualColumns,
			PropertyData overridingProperty) {

		final var compositeUserType = resolveCompositeUserType( inferredData, buildingContext );

		final var memberDetails = inferredData.getAttributeMember();
		if ( isComposite || compositeUserType != null ) {
			if ( memberDetails.isArray() && isEmbedded( memberDetails ) ) {
				// This is a special kind of basic aggregate component array type
				aggregateBinder(
						propertyHolder,
						inferredData,
						entityBinder,
						isIdentifierMapper,
						isComponentEmbedded,
						memberDetails,
						columns,
						returnedClass,
						compositeUserType,
						actualColumns
				);
			}
			else {
				return createCompositeBinder(
						propertyHolder,
						inferredData,
						entityBinder,
						isIdentifierMapper,
						isComponentEmbedded,
						buildingContext,
						inheritanceStatePerClass,
						memberDetails,
						actualColumns,
						returnedClass,
						isId(),
						overridingProperty != null,
						overridingProperty,
						compositeUserType
				);
			}
		}
		else if ( memberDetails.isPlural() && isEmbedded( memberDetails ) ) {
			// This is a special kind of basic aggregate component array type
			aggregateBinder(
					propertyHolder,
					inferredData,
					entityBinder,
					isIdentifierMapper,
					isComponentEmbedded,
					memberDetails,
					columns,
					memberDetails.getElementType().determineRawClass(),
					null,
					actualColumns
			);
		}
		else {
			basicBinder(
					propertyHolder,
					inferredData,
					nullability,
					memberDetails,
					actualColumns
			);
		}
		return this;
	}

	private void handleGenerators(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			boolean isIdentifierMapper,
			boolean isOverridden,
			PropertyData overridingProperty) {
		if ( isOverridden ) {
			handleGeneratorsForOverriddenId( propertyHolder, overridingProperty );
		}
		else if ( isId() ) {
			if ( isIdentifierMapper ) {
				throw new AnnotationException( "Property '" + getPath( propertyHolder, inferredData )
						+ "' belongs to an '@IdClass' and may not be annotated '@Id' or '@EmbeddedId'" );
			}
			//components and regular basic types create SimpleValue objects
			createIdGeneratorsFromGeneratorAnnotations(
					propertyHolder,
					inferredData,
					(SimpleValue) getValue(),
					buildingContext
			);
		}
	}

	private void aggregateBinder(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isIdentifierMapper,
			boolean isComponentEmbedded,
			MemberDetails property,
			AnnotatedColumns columns,
			ClassDetails returnedClass,
			Class<? extends CompositeUserType<?>> compositeUserType,
			AnnotatedColumns actualColumns) {
		// This is a special kind of basic aggregate component array type
		setComponentElement(
				bindEmbeddable(
						inferredData,
						propertyHolder,
						entityBinder.getPropertyAccessor( property ),
						entityBinder,
						isIdentifierMapper,
						buildingContext,
						isComponentEmbedded,
						isId(),
						inheritanceStatePerClass,
						determineCustomInstantiator( property, returnedClass, buildingContext ),
						compositeUserType,
						columns
				)
		);
		setColumns( actualColumns );
		makePropertyValueAndBind();
	}

	private boolean isComposite(
			MemberDetails property,
			ClassDetails returnedClass,
			PropertyData overridingProperty) {
		final var state = inheritanceStatePerClass.get( overridingProperty.getClassOrElementType().determineRawClass() );
		return state != null ? state.hasIdClassOrEmbeddedId() : isEmbedded( property, returnedClass );
	}

	private void handleGeneratorsForOverriddenId(
			PropertyHolder propertyHolder,
			PropertyData mapsIdProperty) {
		final var idValue = (SimpleValue) getValue();
		final var rootClass = propertyHolder.getPersistentClass().getRootClass();
		final String propertyName = mapsIdProperty.getPropertyName();
		final String entityName = rootClass.getEntityName();
		idValue.setCustomIdGeneratorCreator( creationContext ->
				new BeforeExecutionGenerator() {
					@Override
					public @Nonnull Object generate(
							@Nonnull SharedSessionContractImplementor session,
							@Nullable Object owner,
							@Nullable Object currentValue,
							@Nonnull EventType eventType) {
						return getForeignId( entityName, propertyName, session, owner );
					}
					@Override
					public boolean supportsBatchGeneration() {
						return true;
					}
					@Override
					public boolean mayInsertAssociatedEntities() {
						return true;
					}
					@Override
					public List<BeforeExecutionGenerator> resolveGenerationDependencies(RuntimeModelCreationContext context) {
						final EntityPersister persister = context.getDomainModel().getEntityDescriptor( entityName );
						final var attributeMapping = persister.findAttributeMapping( propertyName );
						final EntityMappingType entityMappingType;
						if ( attributeMapping != null
							&& attributeMapping.getPartMappingType() instanceof EntityMappingType entity ) {
							entityMappingType = entity;
						}
						else {
							final var identifierMapper =
									persister.findAttributeMapping( NavigablePath.IDENTIFIER_MAPPER_PROPERTY );
							assert identifierMapper != null;
							entityMappingType = (EntityMappingType) identifierMapper.asEmbeddedAttributeMapping()
									.getEmbeddableTypeDescriptor()
									.findAttributeMapping( propertyName )
									.getPartMappingType();
						}
						final var referencedGenerator = entityMappingType.getEntityPersister().getGenerator();
						return referencedGenerator instanceof BeforeExecutionGenerator beforeExecutionGenerator
								? List.of( beforeExecutionGenerator )
								: List.of();
					}
					@Override
					public @Nonnull Object[] generateBatch(
							@Nonnull SharedSessionContractImplementor session,
							@Nonnull GenerationRequests requests,
							@Nonnull EventType eventType) {
						return getForeignIds( entityName, propertyName, session, requests );
					}
					@Override
					public EnumSet<EventType> getEventTypes() {
						return EventTypeSets.INSERT_ONLY;
					}
					@Override
					public boolean allowAssignedIdentifiers() {
						return true;
					}
				}
		);
	}

	private void basicBinder(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			Nullability nullability,
			MemberDetails property,
			AnnotatedColumns columns) {
		if ( shouldForceNotNull( nullability, isExplicitlyOptional( property ) ) ) {
			forceColumnsNotNull( propertyHolder, inferredData, columns );
		}

		setLazy( isLazy( property ) );
		setColumns( columns );
		makePropertyValueAndBind();
	}

	private void forceColumnsNotNull(
			PropertyHolder holder,
			PropertyData data,
			AnnotatedColumns columns) {
		for ( AnnotatedColumn column : columns.getColumns() ) {
			if ( isId() && column.isFormula() ) {
				throw new CannotForceNonNullableException( "Identifier property '"
						+ getPath( holder, data ) + "' cannot map to a '@Formula'" );
			}
			column.forceNotNull();
		}
	}

	private boolean shouldForceNotNull(Nullability nullability, boolean optional) {
		return isId()
			|| !optional && nullability != Nullability.FORCED_NULL;
	}

	/**
	 * Should this property be considered optional, without considering
	 * whether it is primitive?
	 *
	 * @apiNote Poorly named to a degree.
	 *          The intention is really whether non-optional is explicit
	 */
	private static boolean isExplicitlyOptional(MemberDetails attributeMember) {
		if ( isNonnull( attributeMember ) ) {
			return false;
		}
		else {
			final var basic = attributeMember.getDirectAnnotationUsage( Basic.class );
			// things are optional (nullable) by default.
			// If there is no annotation, that cannot be altered
			return basic == null || basic.optional();
		}
	}

	/**
	 * Should this property be considered optional, taking into account
	 * whether it is primitive?
	 */
	public static boolean isOptional(MemberDetails attributeMember, PropertyHolder propertyHolder) {
		if ( isNonnull( attributeMember ) ) {
			return false;
		}
		else {
			final var basic = attributeMember.getDirectAnnotationUsage( Basic.class );
			if ( basic != null ) {
				return basic.optional()
					&& attributeMember.getType().getTypeKind() != TypeDetails.Kind.PRIMITIVE;
			}
			else if ( attributeMember.isArray() ) {
				return true;
			}
			else if ( propertyHolder != null && propertyHolder.isComponent() ) {
				return true;
			}
			else if ( attributeMember.isPlural() ) {
				return attributeMember.getElementType().getTypeKind() != TypeDetails.Kind.PRIMITIVE;
			}
			else {
				return attributeMember.getType().getTypeKind() != TypeDetails.Kind.PRIMITIVE;
			}
		}
	}

	static boolean isNonnull(MemberDetails attributeMember) {
		return attributeMember.hasDirectAnnotationUsage( Nonnull.class );
	}

	private static boolean isLazy(MemberDetails property) {
		final var annotationUsage = property.getDirectAnnotationUsage( Basic.class );
		return annotationUsage != null && annotationUsage.fetch() == LAZY;
	}

	private static Class<? extends CompositeUserType<?>> resolveCompositeUserType(
			PropertyData inferredData,
			MetadataBuildingContext buildingContext) {
		final var modelsContext = buildingContext.getBootstrapContext().getModelsContext();

		final var attributeMember = inferredData.getAttributeMember();
		final var classOrElementType = inferredData.getClassOrElementType();
		final var returnedClass = classOrElementType.determineRawClass();

		if ( attributeMember != null ) {
			final var compositeType = attributeMember.locateAnnotationUsage( CompositeType.class, modelsContext );
			if ( compositeType != null ) {
				return compositeType.value();
			}
			final var compositeUserType =
					resolveTimeZoneStorageCompositeUserType( attributeMember, returnedClass, buildingContext );
			if ( compositeUserType != null ) {
				return compositeUserType;
			}
		}

		if ( returnedClass != null && returnedClass.isRealClass() ) {
			final var embeddableClass = returnedClass.toJavaClass();
			if ( embeddableClass != null ) {
				return buildingContext.getMetadataCollector().findRegisteredCompositeUserType( embeddableClass );
			}
		}

		return null;
	}

	private PropertyData getPropertyOverriddenByMapperOrMapsId(
			PropertyHolder propertyHolder,
			MemberDetails property) {
		final var persistentClass = propertyHolder.getPersistentClass();
		final String name =
				isEmpty( persistentClass.getClassName() )
						? persistentClass.getEntityName()
						: persistentClass.getClassName();
		final var classDetails =
				buildingContext.getBootstrapContext().getModelsContext()
						.getClassDetailsRegistry().resolveClassDetails( name );
		final var collector = buildingContext.getMetadataCollector();
		final String propertyName = property.resolveAttributeName();
		if ( propertyHolder.isInIdClass() ) {
			final var toOnePropertyData =
					collector.getPropertyAnnotatedWithIdAndToOne( classDetails, propertyName );
			if ( toOnePropertyData != null ) {
				return toOnePropertyData;
			}
			else {
				final var mapsIdProperty = collector.getPropertyAnnotatedWithMapsId( classDetails, propertyName );
				if ( mapsIdProperty != null ) {
					checkMappedId( propertyHolder, property, propertyName, mapsIdProperty, collector );
				}
				return mapsIdProperty;
			}
		}
		else {
			return collector.getPropertyAnnotatedWithMapsId( classDetails, isId ? "" : propertyName );
		}
	}

	private static void checkMappedId(
			PropertyHolder propertyHolder,
			MemberDetails property,
			String propertyName, PropertyData mapsIdProperty,
			InFlightMetadataCollector collector) {
		final var referencedEntityName = mapsIdProperty.getClassOrElementName();
		final var referencedEntityBinding = collector.getEntityBinding( referencedEntityName );
		if ( referencedEntityBinding != null ) {
			if ( referencedEntityBinding.getIdentifier() instanceof Component compositeId ) {
				if ( !isEmbeddedId( property ) ) {
					throw new AnnotationException(
							"Attribute '%s' of entity '%s' is mapped by association '%s' but is not annotated '@EmbeddedId'"
									.formatted(
											propertyName,
											propertyHolder.getPersistentClass().getEntityName(),
											mapsIdProperty.getPropertyName()
									)
					);
				}
				final String expectedTypeName = compositeId.getComponentClassName();
				final String actualTypeName = property.getType().getName();
				if ( !hasCompatibleType( actualTypeName, expectedTypeName ) ) {
					throw new AnnotationException(
							"Identifier attribute '%s' of entity '%s' has type '%s' but is mapped by association '%s' to entity '%s' with composite identifier type '%s'"
									.formatted(
											propertyName,
											propertyHolder.getPersistentClass().getEntityName(),
											actualTypeName,
											mapsIdProperty.getPropertyName(),
											referencedEntityName,
											expectedTypeName
									)
					);
				}
			}
			else {
				if ( !isSimpleId( property ) ) {
					throw new AnnotationException(
							"Attribute '%s' of entity '%s' is mapped by association '%s' but is not annotated '@Id'"
									.formatted(
											propertyName,
											propertyHolder.getPersistentClass().getEntityName(),
											mapsIdProperty.getPropertyName()
									)
					);
				}
			}
		}
	}
}
