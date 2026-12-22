package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.boot.model.naming.internal.ImplicitNamingContextImpl;
import org.hibernate.boot.model.naming.internal.ImplicitNamingHelper;
import org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper;
import org.hibernate.boot.model.naming.spi.DiscriminatorColumnNamingInput;
import org.hibernate.boot.model.naming.spi.EntityNamingInput;

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Cacheable;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;
import jakarta.persistence.SharedCacheMode;
import org.hibernate.MappingException;
import org.hibernate.AnnotationException;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.Checks;
import org.hibernate.annotations.ConcreteProxy;
import org.hibernate.annotations.DiscriminatorFormula;
import org.hibernate.annotations.DiscriminatorOptions;
import org.hibernate.annotations.HQLSelect;
import org.hibernate.annotations.NaturalIdClass;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Filters;
import org.hibernate.annotations.QueryCacheLayout;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLInsert;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.SQLSelect;
import org.hibernate.annotations.SQLUpdate;
import org.hibernate.annotations.SoftDelete;
import org.hibernate.annotations.SoftDeleteType;
import org.hibernate.annotations.SqlFragmentAlias;
import org.hibernate.annotations.Synchronize;
import org.hibernate.boot.model.convert.internal.ConverterDescriptors;
import org.hibernate.boot.model.convert.spi.ConverterDescriptor;
import org.hibernate.boot.model.internal.QueryBinder;
import org.hibernate.boot.mapping.internal.relational.SecondaryTable;
import org.hibernate.boot.mapping.internal.context.BindingContext;
import org.hibernate.boot.mapping.internal.context.BindingOptions;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.sources.BasicValueSource;
import org.hibernate.boot.mapping.internal.categorize.AttributeMetadataImplementor;
import org.hibernate.boot.mapping.internal.categorize.CacheRegion;
import org.hibernate.boot.mapping.internal.categorize.EntityHierarchyImpl;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.boot.mapping.internal.categorize.AbstractIdentifiableTypeMetadata;
import org.hibernate.boot.mapping.internal.categorize.JpaEventListener;
import org.hibernate.boot.mapping.internal.categorize.JpaEventListenerStyle;
import org.hibernate.boot.mapping.internal.categorize.AbstractManagedTypeMetadata;
import org.hibernate.boot.mapping.internal.categorize.NaturalIdCacheRegion;
import org.hibernate.dialect.Dialect;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.internal.util.collections.CollectionHelper;
import org.hibernate.jpa.boot.spi.CallbackDefinition;
import org.hibernate.jpa.boot.spi.EntityCallbackDefinition;
import org.hibernate.jpa.boot.spi.ListenerCallbackDefinition;
import org.hibernate.jpa.event.spi.CallbackType;
import org.hibernate.metamodel.UnsupportedMappingException;
import org.hibernate.mapping.BasicValue;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionDetails;
import org.hibernate.boot.model.convert.internal.AttributeConverterManager;
import org.hibernate.internal.util.GenericsHelper;
import org.hibernate.mapping.CheckConstraint;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.IdentifiableTypeClass;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.JoinedSubclass;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.SingleTableSubclass;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.mapping.Subclass;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.TableOwner;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.UnionSubclass;
import org.hibernate.models.ModelsException;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MethodDetails;
import org.hibernate.models.spi.TypeDetails;

import java.time.Instant;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.hibernate.boot.mapping.internal.BootMappingBindingLogging.BOOT_MAPPING_BINDING_LOGGER;
import static org.hibernate.boot.models.internal.DialectOverrideAnnotationHelper.getOverridableAnnotation;
import static org.hibernate.boot.models.internal.DialectOverrideAnnotationHelper.getOverridableAnnotationUsages;
import static org.hibernate.internal.util.ReflectHelper.ensureAccessibility;

/// Binder for binding an entity type to a {@link PersistentClass}.
///
/// Construction intentionally creates only the local {@link PersistentClass} shell.
/// The coordinator then drives the public binding phases across all types in a
/// hierarchy.  This split keeps construction from accidentally depending on tables,
/// identifiers, or super-type keys that are produced by later phases.
/// The current phases for entity binders are:
///
/// 1. Construction - create the local {@link PersistentClass} shell.
/// 2. {@link #bindTypeSkeleton()} - assign stable entity names, register this
/// binder with {@link BindingState}, publish the mapping shell to the metadata
/// collector, and add the entity import.
/// 3. {@link #bindTables()} - create and attach primary and secondary table shells.
/// 4. {@link #bindSuperType()} - wire the mapping type to its resolved super
/// entity or mapped-superclass.
/// 5. {@link #bindEntityMetadata()} - bind entity-level metadata such as caching,
/// filters, and callbacks.
/// 6. {@link #bindIdentifier()} - bind the root identifier shape for the hierarchy.
/// 7. {@link #bindAssociationIdentifiers()} - resolve identifier attributes that
/// are themselves associations.
/// 8. {@link #bindMembers()} - bind the remaining currently coarse member phase:
/// discriminator, version, tenant id, and persistent attributes.
/// 9. {@link #bindDiscriminatorValues()} - derive explicit and implicit
/// discriminator values after discriminator value resolution.
/// 10. {@link #bindCollectionIndexes()} - resolve collection indexes that depend
/// on fully-bound member state, such as property-derived map keys.
/// 11. {@link #bindAssociationTargets()} - resolve association target properties
/// for non-primary-key references.
/// 12. {@link #bindDerivedIdentifiers()} - resolve derived identifier
/// associations such as {@code @MapsId}.
/// 13. {@link #bindTableKeys()} - bind joined-subclass, secondary-table, and
/// association-table keys that depend on the root identifier shape and on joins
/// encountered while binding members.
/// 14. {@link #bindInverseAssociations()} - resolve inverse association values
/// from owning-side association mappings whose keys are now available.
/// 15. {@link #bindForeignKeys()} - create physical foreign-key constraints from
/// the association values and table keys prepared by earlier phases.
///
/// The implemented {@link TypeBindingPhase} contracts identify which phases this
/// binder participates in.  The coordinator owns the ordering while this class
/// documents what each phase makes available to later phases.
///
/// @since 9.0
/// @author Steve Ebersole
public class EntityTypeBinder extends IdentifiableTypeBinder
		implements TypeBindingPhase.TypeSkeleton,
				TypeBindingPhase.Tables,
				TypeBindingPhase.SuperType,
				TypeBindingPhase.EntityMetadata,
				TypeBindingPhase.Identifiers,
				TypeBindingPhase.AssociationIdentifiers,
				TypeBindingPhase.CollectionIndexes,
				TypeBindingPhase.AssociationTargets,
				TypeBindingPhase.DerivedIdentifiers,
				TypeBindingPhase.TableKeys,
				TypeBindingPhase.InverseAssociations,
				TypeBindingPhase.ForeignKeys,
				TypeBindingPhase.Members,
				TypeBindingPhase.CustomMapping,
				TypeBindingPhase.DiscriminatorValues,
				TypeBindingPhase.Finalization {
	private final PersistentClass binding;

	private final ModelBinders modelBinders;
	private IdentifierBinding entityIdentifierBinding;

	public EntityTypeBinder(
			EntityTypeMetadataImpl type,
			AbstractIdentifiableTypeMetadata superType,
			EntityHierarchyImpl.HierarchyRelation hierarchyRelation,
			ModelBinders modelBinders,
			BindingState state,
			BindingOptions options,
			BindingContext context) {
		super( type, superType, hierarchyRelation, state, options, context );
		this.modelBinders = modelBinders;

		this.binding = createBinding();
	}

	/// Finish the minimal type skeleton and publish it for other binders to resolve.
	///
	/// After this phase the entity has stable entity/import names and is registered
	/// with both {@link BindingState} and the metadata collector.  It should still
	/// not have tables, identifiers, attributes, or foreign keys bound here.
	public void bindTypeSkeleton() {
		final ClassDetails classDetails = getManagedType().getClassDetails();
		final Entity entityAnn = classDetails.getDirectAnnotationUsage( Entity.class );
		final String jpaEntityName = entityAnn.name();
		final String entityName;
		final String importName;

		if ( classDetails.getName() != null
				&& !classDetails.getName().equals( classDetails.getClassName() ) ) {
			// should indicate a dynamic model
			entityName = classDetails.getName();
		}
		else {
			entityName = classDetails.getClassName();
		}

		if ( StringHelper.isNotEmpty( jpaEntityName ) ) {
			validateJpaEntityName( jpaEntityName, classDetails );
			importName = jpaEntityName;
		}
		else {
			importName = StringHelper.unqualifyEntityName( entityName );
		}

		binding.setClassDetails( classDetails );
		binding.setEntityName( entityName );
		binding.setJpaEntityName( importName );

		getBindingState().registerTypeBinder( getManagedType(), this );
		getBindingState().addImport( importName, entityName );
		if ( !entityName.equals( importName ) ) {
			getBindingState().addImport( entityName, entityName );
		}
	}

	private static void validateJpaEntityName(String jpaEntityName, ClassDetails classDetails) {
		if ( StringHelper.isQuoted( jpaEntityName ) ) {
			throw new AnnotationException(
					"Entity name '" + jpaEntityName + "' for " + classDetails.getName()
							+ " is quoted; quoted database identifiers must be declared using table and column annotations"
			);
		}
	}

	/// Bind table shells owned directly by this entity.
	///
	/// This phase attaches the primary table for roots, joined subclasses, and
	/// table-per-class subclasses, and creates secondary table joins.  It deliberately
	/// does not bind identifier columns or table foreign keys.
	public void bindTables() {
		final var classDetails = getManagedType().getClassDetails();
		if ( classDetails.hasDirectAnnotationUsage( OnDelete.class ) && !(binding instanceof JoinedSubclass) ) {
			throw new AnnotationException( "Entity '" + classDetails.getName() + "' may not be annotated '@OnDelete' because it is not a joined subclass" );
		}
		if ( classDetails.isAbstract() && getManagedType().hasSubTypes()
				&& getManagedType().getHierarchy().getInheritanceType() == InheritanceType.TABLE_PER_CLASS
				&& classDetails.hasDirectAnnotationUsage( jakarta.persistence.Table.class ) ) {
			throw new AnnotationException( "Entity '" + classDetails.getName()
					+ "' is an abstract class with subclasses in a 'TABLE_PER_CLASS' hierarchy and may not be annotated '@Table'" );
		}
		validatePrimaryKeyJoinColumns();
		validateSingleTableSubclassTable();

		if ( binding instanceof TableOwner ) {
			final var primaryTable = modelBinders.getTableBinder().bindPrimaryTable( this );
			if ( primaryTable != null ) {
				final var table = primaryTable.binding();
				( (TableOwner) binding ).setTable( table );
			}
		}

		final var secondaryTables = modelBinders.getTableBinder().bindSecondaryTables( this );
		secondaryTables.forEach( this::processSecondaryTable );
	}

	private void validatePrimaryKeyJoinColumns() {
		if ( getManagedType().getHierarchy().getInheritanceType() == InheritanceType.JOINED
				&& getHierarchyRelation() == EntityHierarchyImpl.HierarchyRelation.SUB ) {
			return;
		}

		final ClassDetails classDetails = getManagedType().getClassDetails();
		if ( classDetails.hasAnnotationUsage(
				PrimaryKeyJoinColumns.class,
				getBindingContext().getModelsContext()
		) || classDetails.hasAnnotationUsage(
				PrimaryKeyJoinColumn.class,
				getBindingContext().getModelsContext()
		) ) {
			throw new AnnotationException( "Entity class '" + classDetails.getName()
					+ "' may not specify a '@PrimaryKeyJoinColumn'" );
		}
	}

	private void validateSingleTableSubclassTable() {
		if ( getHierarchyRelation() != EntityHierarchyImpl.HierarchyRelation.ROOT
				&& getManagedType().getHierarchy().getInheritanceType() == InheritanceType.SINGLE_TABLE
				&& getManagedType().getClassDetails().hasDirectAnnotationUsage( jakarta.persistence.Table.class ) ) {
			throw new AnnotationException(
					"Entity '" + getManagedType().getEntityName()
							+ "' is a subclass in a 'SINGLE_TABLE' hierarchy and may not be annotated '@Table'"
			);
		}
	}

	/// Wire the Hibernate mapping type to its resolved entity or mapped-superclass super type.
	///
	/// This phase runs after all type skeletons are registered, so superclass binders
	/// can be resolved without forcing table or member binding into construction.
	public void bindSuperType() {
		final IdentifiableTypeBinder superTypeBinder = getSuperTypeBinder();
		final EntityTypeBinder superEntityBinder = getSuperEntityBinder();
		if ( binding instanceof RootClass rootClass ) {
			assert superEntityBinder == null
					: "Root entity `%s` with relation `%s` in hierarchy root `%s` / absolute root `%s` resolved entity super `%s`"
							.formatted(
									binding.getEntityName(),
									getHierarchyRelation(),
									getManagedType().getHierarchy().getRoot().getClassDetails().getName(),
									getManagedType().getHierarchy().getAbsoluteRoot().getClassDetails().getName(),
									superEntityBinder.getTypeBinding().getEntityName()
							);

			if ( superTypeBinder != null ) {
				final MappedSuperclass superMappedSuperclass = (MappedSuperclass) superTypeBinder.getTypeBinding();
				rootClass.setSuperMappedSuperclass( superMappedSuperclass );
				superMappedSuperclass.addSubType( rootClass );
			}
		}
		else {
			final Subclass subclass = (Subclass) binding;
			final PersistentClass superEntity = superEntityBinder.getTypeBinding();
			checkOverrides();

			if ( (superTypeBinder == superEntityBinder && superTypeBinder != null) ) {
				// the super is an entity
				subclass.setSuperclass( superEntity );
				superEntity.addSubType( subclass );
			}
			else if ( superTypeBinder != null ) {
				final MappedSuperclass superMappedSuperclass = (MappedSuperclass) superTypeBinder.getTypeBinding();
				subclass.setSuperMappedSuperclass( superMappedSuperclass );
				superMappedSuperclass.addSubType( subclass );
			}

			if ( !superEntity.getDirectSubclasses().contains( subclass ) ) {
				superEntity.addSubclass( subclass );
			}
		}
	}

	/// Bind entity-level metadata that does not require member value binding.
	///
	/// Examples include cacheability, filters, and JPA callback definitions.
	public void bindEntityMetadata() {
		final ClassDetails classDetails = getManagedType().getClassDetails();
		final PersistentClass typeBinding = getTypeBinding();
		typeBinding.setAbstract( classDetails.isAbstract() );
		typeBinding.setLazy( true );
		typeBinding.setProxyInterfaceName( classDetails.getName() );
		processRowManagement( getManagedType(), getTypeBinding() );
		processConcreteProxy( classDetails, typeBinding );
		processNaturalIdClass( classDetails, typeBinding, getBindingContext() );
		processQueryCacheLayout( classDetails );
		processCustomSql( classDetails );
		processSqlRestriction( getManagedType() );
		processCheckConstraints( classDetails, typeBinding );
		processFilters( getManagedType(), getBindingState(), getBindingContext() );
		processJpaEventListeners( getManagedType(), getBindingState(), getBindingContext() );
	}

	@SuppressWarnings("removal")
	private void processCheckConstraints(ClassDetails classDetails, PersistentClass typeBinding) {
		if ( classDetails.hasAnnotationUsage( Checks.class, getBindingContext().getModelsContext() ) ) {
			for ( Check check : classDetails.getAnnotationUsage(
					Checks.class,
					getBindingContext().getModelsContext()
			).value() ) {
				addCheckConstraint( check, typeBinding );
			}
		}
		else {
			final Check check = getOverridableAnnotation(
					classDetails,
					Check.class,
					getBindingState().getDatabase().getDialect(),
					getBindingContext().getModelsContext()
			);
			if ( check != null ) {
				addCheckConstraint( check, typeBinding );
			}
		}
	}

	private static void addCheckConstraint(Check check, PersistentClass typeBinding) {
		if ( StringHelper.isNotEmpty( check.constraints() ) ) {
			final String name = check.name();
			typeBinding.addCheckConstraint( StringHelper.isEmpty( name )
					? new CheckConstraint( check.constraints() )
					: new CheckConstraint( name, check.constraints() ) );
		}
	}

	/// Bind the root identifier and retain its local binding state.
	///
	/// Only root entity binders participate in this phase.  Subclasses consume the
	/// completed root identifier shape in later key/FK phases.
	public void bindIdentifier() {
		if ( getHierarchyRelation() == EntityHierarchyImpl.HierarchyRelation.ROOT ) {
			entityIdentifierBinding = IdentifierBinder.bindIdentifier(
					getManagedType(),
					(RootClass) getTypeBinding(),
					modelBinders,
					getBindingState(),
					getOptions(),
					getBindingContext()
			);
			getBindingState().addIdentifierBinding( getManagedType(), entityIdentifierBinding );
		}
	}

	public IdentifierBinding getIdentifierBinding() {
		return entityIdentifierBinding;
	}

	/// Resolve association-valued identifier attributes after all identifiers exist.
	public boolean bindAssociationIdentifiers(boolean strict) {
		return new AssociationIdentifierBinder( this, strict ).bindAssociationIdentifiers();
	}

	/// Resolve collection indexes that need all member properties to exist.
	///
	/// Property-derived map keys, for example {@code @MapKey(name = "code")}, are
	/// registered while binding the collection member but resolved here so the
	/// target entity's named property can be found regardless of type iteration
	/// order.
	public void bindCollectionIndexes() {
		getBindingState().forEachPropertyMapKeyBinding( (propertyMapKeyBinding) -> {
			if ( propertyMapKeyBinding.collection().getOwner() == getTypeBinding() ) {
				CollectionIndexBinder.bindPropertyMapKey( propertyMapKeyBinding, getBindingState() );
			}
		} );
	}

	/// Resolve non-primary-key association targets after all target members exist.
	public void bindAssociationTargets() {
		new AssociationTargetBinder( this ).bindAssociationTargets();
	}

	/// Resolve derived identifier associations after identifier and member values exist.
	public void bindDerivedIdentifiers() {
		new DerivedIdentifierBinder( this ).bindDerivedIdentifiers();
	}

	/// Bind table keys that depend on a completed root identifier shape.
	///
	/// Joined-subclass tables, secondary tables, and association tables use dependent
	/// key values that wrap the root identifier.  Keeping this in its own phase lets
	/// table and member binding create table shells before the dependent keys are
	/// resolved.
	public void bindTableKeys() {
		new TableKeyBinder( this ).bindTableKeys();
	}

	/// Resolve inverse associations owned by this entity.
	///
	/// This phase runs after all table keys have been created, so inverse
	/// associations can copy the owning-side key and element columns without
	/// depending on binder iteration order.
	public void bindInverseAssociations() {
		new InverseToOneAssociationBinder( this ).bindInverseAssociations();
		new InversePluralAssociationBinder( this, modelBinders ).bindInverseAssociations();
	}

	/// Create physical foreign-key constraints after values and keys are complete.
	public void bindForeignKeys() {
		new ForeignKeyBinder( this ).bindForeignKeys();
	}

	/// Bind discriminator, version, tenant id, and persistent attributes.
	///
	/// This is still a coarse phase today.  Later refactoring steps are expected to
	/// split foreign keys and attributes into more focused phases.
	public void bindMembers() {
		prepareBinding( modelBinders );
		addGenericProperties();
	}

	private void addGenericProperties() {
		final var processedPropertyNames = new HashSet<String>();
		var superEntity = binding.getSuperPersistentClass();
		while ( superEntity != null ) {
			for ( Property declaredProperty : superEntity.getAllProperties() ) {
				if ( !processedPropertyNames.add( declaredProperty.getName() ) ) {
					continue;
				}
				final boolean genericBasic = isSharedGenericBasic( declaredProperty );
				if ( ( declaredProperty.isGeneric() && isConcreteEntity() ) || genericBasic ) {
					addGenericPropertySpecialization( declaredProperty );
				}
			}
			superEntity = superEntity.getSuperPersistentClass();
		}
	}

	private boolean isSharedGenericBasic(Property property) {
		final var member = property.getMemberDetails();
		if ( !( property.getValue() instanceof BasicValue basic )
				|| basic.getColumnSpan() != 1 || basic.isVersion() || basic.hasFormula()
				|| member == null || !typeUsesTypeVariable( member.getType() ) ) {
			return false;
		}
		for ( var entity = binding; entity != null; entity = entity.getSuperPersistentClass() ) {
			if ( basic.getColumnContainer() == entity.getTable() ) {
				return true;
			}
		}
		return false;
	}

	private boolean isConcreteEntity() {
		return binding.isAbstract() == null || !binding.isAbstract();
	}

	private void addGenericPropertySpecialization(Property declaredProperty) {
		if ( hasDeclaredProperty( declaredProperty.getName() ) ) {
			return;
		}

		final boolean sharedGeneric = isSharedGenericBasic( declaredProperty );
		final AttributeMetadataImplementor attribute = findDeclaringSuperEntityAttribute(
				declaredProperty.getName(),
				sharedGeneric
		);
		if ( attribute == null ) {
			return;
		}

		final TypeDetails resolvedType = attribute.getMember().resolveRelativeType( getManagedType().getClassDetails() );
		final MappingRole mappingRole =
				MappingRole.entity( binding.getEntityName() ).appendAttribute( declaredProperty.getName() );
		final var value = copyValueForApplication( declaredProperty.getValue(), mappingRole );
		applyResolvedGenericType( value, resolvedType );
		final Property actualProperty = declaredProperty.copyForApplication( mappingRole, value );
		actualProperty.setGeneric( false );
		actualProperty.setGenericSpecialization( true );
		actualProperty.setReturnedClassName( resolvedType.getName() );
		if ( value instanceof BasicValue basicValue && declaredProperty.getValue() instanceof BasicValue originalBasicValue ) {
			copyBasicValueDetails( basicValue, originalBasicValue );
			if ( sharedGeneric ) {
				final var declaration = originalBasicValue.getRelationalDeclaration() == null
						? originalBasicValue : originalBasicValue.getRelationalDeclaration();
				if ( originalBasicValue.getRelationalDeclaration() == null ) {
					declaration.setAbstractGenericApplication(
							Boolean.TRUE.equals( declaredProperty.getPersistentClass().isAbstract() )
					);
				}
				basicValue.setRelationalDeclaration( declaration, binding.getRootClass().getEntityName() );
				basicValue.setAbstractGenericApplication( !isConcreteEntity() );
			}
			basicValue.setTypeUsingReflection(
					binding.getClassName(),
					declaredProperty.getName(),
					getBindingState().getMetadataBuildingContext().getServiceComponents().getClassLoaderService()
			);
			final var source = BasicValueSource.attribute( attribute.getMember(), resolvedType, getBindingContext() );
			basicValue.setImplicitSourceJavaType( source.sourceJavaType() );
			final var details = BasicValueResolutionDetails.create( basicValue, source );
			if ( sharedGeneric && source.conversion() == null
					&& ( details.getExplicitCustomType() == null || basicValue.getRegisteredCustomTypeDomainName() != null )
					&& details.getExplicitTypeName() == null
					&& getBindingState().getMetadataBuildingContext().getMetadataCollector().getConverterRegistry()
							.getAttributeConverterAutoApplyHandler() instanceof AttributeConverterManager converters ) {
				final var converter = converters.findAutoApplyConverterForAttribute(
						attribute.getMember(),
						GenericsHelper.actualInheritedMemberType(
								getManagedType().getClassDetails().toJavaClass(),
								attribute.getMember().toJavaMember()
						),
						getBindingState().getMetadataBuildingContext()
				);
				if ( converter != null ) {
					basicValue.clearRegisteredCustomType();
					details.setAttributeConverterDescriptor( converter );
				}
			}
			if ( basicValue.getRelationalDeclaration() != null ) {
				details.setRelationalDetails(
						getBindingState().getBasicValueResolutionDetails( basicValue.getRelationalDeclaration() )
				);
			}
			if ( sharedGeneric && details.getAttributeConverterDescriptor() == null && details.getExplicitTypeName() == null
					&& ( basicValue.getExplicitCustomType() == null || basicValue.getRegisteredCustomTypeDomainName() != null ) ) {
				BasicValueSourceBinder.bindCustomType(
						source,
						actualProperty,
						basicValue,
						getOptions(),
						getBindingState(),
						getBindingContext()
				);
			}
			getBindingState().addBasicValueResolutionDetails( details );
			getBindingState().addAttributeValueResolution(
					AttributeBindingPhase.valueResolution(
							details,
							getBindingState().getMetadataBuildingContext().getServiceComponents(),
							getBindingState().getMappingResolutionState(),
							getBindingState().getMetadataBuildingContext()
					)
			);
		}
		binding.addProperty( actualProperty );
	}

	private org.hibernate.mapping.Value copyValueForApplication(
			org.hibernate.mapping.Value source,
			MappingRole mappingRole) {
		if ( source instanceof Component component ) {
			final List<Property> applicationProperties = component.getProperties()
					.stream()
					.map( (property) -> {
						final MappingRole propertyRole = mappingRole.appendAttribute( property.getName() );
						return property.copyForApplication(
								propertyRole,
								copyValueForApplication( property.getValue(), propertyRole )
						);
					} )
					.toList();
			return component.copyForApplication(
					getBindingState().getMetadataBuildingContext(),
					mappingRole,
					applicationProperties
			);
		}
		return source.copy();
	}

	private boolean hasDeclaredProperty(String propertyName) {
		for ( Property property : binding.getDeclaredProperties() ) {
			if ( propertyName.equals( property.getName() ) ) {
				return true;
			}
		}
		return false;
	}

	private AttributeMetadataImplementor findDeclaringSuperEntityAttribute(
			String propertyName,
			boolean includeMappedSuperclasses
	) {
		AbstractIdentifiableTypeMetadata superType = getManagedType().getSuperType();
		while ( superType != null ) {
			final AttributeMetadataImplementor attribute = superType.findAttribute( propertyName );
			if ( attribute != null && ( includeMappedSuperclasses || superType instanceof EntityTypeMetadataImpl ) ) {
				return attribute;
			}
			superType = superType.getSuperType();
		}
		return null;
	}

	private static void applyResolvedGenericType(org.hibernate.mapping.Value value, TypeDetails resolvedType) {
		final String typeName = resolvedType.getName();
		if ( value instanceof ToOne toOne ) {
			toOne.setReferencedEntityName( typeName );
			toOne.setTypeName( typeName );
		}
		else if ( value instanceof Component component ) {
			if ( !component.isGeneric() ) {
				component.setComponentClassDetails( resolvedType.determineRawClass() );
			}
			if ( component.getTypeName() != null ) {
				component.setTypeName( typeName );
			}
		}
		else if ( value instanceof SimpleValue simpleValue ) {
			simpleValue.setTypeName( typeName );
		}
	}

	private void copyBasicValueDetails(BasicValue target, BasicValue source) {
		target.setExplicitTypeParams( source.getExplicitTypeParams() );
		target.setTypeParameters( source.getTypeParameters() );
		target.setJpaAttributeConverterDescriptor( source.getJpaAttributeConverterDescriptor() );
		target.setEnumerationStyle( source.getEnumeratedType() );
		target.setTimeZoneStorageType( source.getTimeZoneStorageType() );
		target.setTemporalPrecision( source.getTemporalPrecision() );
		if ( source.isLob() ) {
			target.makeLob();
		}
		if ( source.isNationalized() ) {
			target.makeNationalized();
		}
	}

	private static BasicValue.Resolution<?> requireResolution(BasicValue basicValue) {
		final BasicValue.Resolution<?> resolution = basicValue.getResolution();
		if ( resolution == null ) {
			throw new IllegalStateException( "BasicValue resolution has not been applied: " + basicValue );
		}
		return resolution;
	}

	private void checkOverrides() {
		final var modelsContext = getBindingContext().getModelsContext();
		final ClassDetails classDetails = getManagedType().getClassDetails();
		classDetails.forEachAnnotationUsage(
				AttributeOverride.class,
				modelsContext,
				(usage) -> checkOverride( usage.name(), classDetails, AttributeOverride.class )
		);
		classDetails.forEachAnnotationUsage(
				AssociationOverride.class,
				modelsContext,
				(usage) -> checkOverride( usage.name(), classDetails, AssociationOverride.class )
		);
	}

	private void checkOverride(
			String name,
			ClassDetails classDetails,
			Class<?> overrideClass) {
		final AbstractIdentifiableTypeMetadata declaringSuperEntity = findDeclaringSuperEntity( StringHelper.root( name ) );
		if ( declaringSuperEntity != null ) {
			throw new AnnotationException( "Property '" + name
					+ "' is inherited from entity '" + declaringSuperEntity.getClassDetails().getName()
					+ "' and may not be overridden using '@" + overrideClass.getSimpleName()
					+ "' in entity subclass '" + classDetails.getName() + "'" );
		}
	}

	private AbstractIdentifiableTypeMetadata findDeclaringSuperEntity(String attributeName) {
		AbstractIdentifiableTypeMetadata superType = getManagedType().getSuperType();
		while ( superType != null ) {
			if ( superType.findAttribute( attributeName ) != null ) {
				return superType.getManagedTypeKind() == AbstractManagedTypeMetadata.Kind.ENTITY ? superType : null;
			}
			superType = superType.getSuperType();
		}
		return null;
	}

	private void processJpaEventListeners(EntityTypeMetadataImpl type, BindingState state, BindingContext context) {
		final List<JpaEventListener> listeners = type.getCompleteJpaEventListeners();
		if ( CollectionHelper.isEmpty( listeners ) ) {
			return;
		}

		listeners.forEach( (listener) -> {
			if ( listener.getStyle() == JpaEventListenerStyle.CALLBACK ) {
				processEntityCallbacks( listener );
			}
			else {
				assert listener.getStyle() == JpaEventListenerStyle.LISTENER;
				processListenerCallbacks( listener );
			}
		} );
	}

	private void processEntityCallbacks(JpaEventListener listener) {
		final Class<?> entityClass = listener.getCallbackClass().toJavaClass();
		processJpaEventCallbacks( entityClass, listener, JpaEventListenerStyle.CALLBACK, null );
	}

	private void processJpaEventCallbacks(
			Class<?> listenerClass,
			JpaEventListener listener,
			JpaEventListenerStyle style,
			Class<?> methodArgumentType) {
		assert style == JpaEventListenerStyle.CALLBACK || methodArgumentType != null;

		// todo : would be nicer to allow injecting them one at a time.
		//  		upstream is defined currently to accept a List
		final List<CallbackDefinition> callbackDefinitions = new ArrayList<>();

		final MethodDetails prePersistMethod = listener.getPrePersistMethod();
		if ( prePersistMethod != null && appliesToTarget( style, prePersistMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, prePersistMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.PRE_PERSIST
			) );
		}

		final MethodDetails postPersistMethod = listener.getPostPersistMethod();
		if ( postPersistMethod != null && appliesToTarget( style, postPersistMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, postPersistMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.POST_PERSIST
			) );
		}

		final MethodDetails preInsertMethod = listener.getPreInsertMethod();
		if ( preInsertMethod != null && appliesToTarget( style, preInsertMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, preInsertMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.PRE_INSERT
			) );
		}

		final MethodDetails postInsertMethod = listener.getPostInsertMethod();
		if ( postInsertMethod != null && appliesToTarget( style, postInsertMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, postInsertMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.POST_INSERT
			) );
		}

		final MethodDetails preUpdateMethod = listener.getPreUpdateMethod();
		if ( preUpdateMethod != null && appliesToTarget( style, preUpdateMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, preUpdateMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.PRE_UPDATE
			) );
		}

		final MethodDetails postUpdateMethod = listener.getPostUpdateMethod();
		if ( postUpdateMethod != null && appliesToTarget( style, postUpdateMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, postUpdateMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.POST_UPDATE
			) );
		}

		final MethodDetails preUpsertMethod = listener.getPreUpsertMethod();
		if ( preUpsertMethod != null && appliesToTarget( style, preUpsertMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, preUpsertMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.PRE_UPSERT
			) );
		}

		final MethodDetails postUpsertMethod = listener.getPostUpsertMethod();
		if ( postUpsertMethod != null && appliesToTarget( style, postUpsertMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, postUpsertMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.POST_UPSERT
			) );
		}

		final MethodDetails preRemoveMethod = listener.getPreRemoveMethod();
		if ( preRemoveMethod != null && appliesToTarget( style, preRemoveMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, preRemoveMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.PRE_REMOVE
			) );
		}

		final MethodDetails postRemoveMethod = listener.getPostRemoveMethod();
		if ( postRemoveMethod != null && appliesToTarget( style, postRemoveMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, postRemoveMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.POST_REMOVE
			) );
		}

		final MethodDetails preDeleteMethod = listener.getPreDeleteMethod();
		if ( preDeleteMethod != null && appliesToTarget( style, preDeleteMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, preDeleteMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.PRE_DELETE
			) );
		}

		final MethodDetails postDeleteMethod = listener.getPostDeleteMethod();
		if ( postDeleteMethod != null && appliesToTarget( style, postDeleteMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, postDeleteMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.POST_DELETE
			) );
		}

		final MethodDetails preMergeMethod = listener.getPreMergeMethod();
		if ( preMergeMethod != null && appliesToTarget( style, preMergeMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, preMergeMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.PRE_MERGE
			) );
		}

		final MethodDetails postLoadMethod = listener.getPostLoadMethod();
		if ( postLoadMethod != null && appliesToTarget( style, postLoadMethod, methodArgumentType ) ) {
			final Method callbackMethod = findCallbackMethod( listenerClass, postLoadMethod, methodArgumentType );
			callbackDefinitions.add( createCallbackDefinition(
					listenerClass,
					callbackMethod,
					style,
					CallbackType.POST_LOAD
			) );
		}

		binding.addCallbackDefinitions( callbackDefinitions );
	}

	private static boolean appliesToTarget(
			JpaEventListenerStyle style,
			MethodDetails callbackMethod,
			Class<?> methodArgumentType) {
		if ( style == JpaEventListenerStyle.CALLBACK ) {
			return true;
		}
		return callbackMethod.getArgumentTypes().get( 0 ).toJavaClass().isAssignableFrom( methodArgumentType );
	}

	private static CallbackDefinition createCallbackDefinition(
			Class<?> listenerClass,
			Method callbackMethod,
			JpaEventListenerStyle style,
			CallbackType callbackType) {
		ensureAccessibility( callbackMethod );
		final CallbackDefinition callback;
		if ( style == JpaEventListenerStyle.CALLBACK ) {
			callback = new EntityCallbackDefinition( callbackMethod, callbackType );
		}
		else {
			callback = new ListenerCallbackDefinition( listenerClass, callbackMethod, callbackType );
		}
		return callback;
	}

	private void processListenerCallbacks(JpaEventListener listener) {
		final Class<?> listenerClass = listener.getCallbackClass().toJavaClass();
		processJpaEventCallbacks( listenerClass, listener, JpaEventListenerStyle.LISTENER, getManagedType().getClassDetails().toJavaClass() );
	}

	private Method findCallbackMethod(
			Class<?> callbackTarget,
			MethodDetails callbackMethod,
			Class<?> entityType) {
		try {
			if ( callbackMethod.getArgumentTypes().isEmpty() ) {
				return callbackTarget.getDeclaredMethod( callbackMethod.getName() );
			}
			else {
				final ClassDetails argClassDetails = callbackMethod.getArgumentTypes().get( 0 );
				return callbackTarget.getDeclaredMethod( callbackMethod.getName(), argClassDetails.toJavaClass() );
			}
		}
		catch (NoSuchMethodException e) {
			final ModelsException modelsException = new ModelsException(
					String.format(
							Locale.ROOT,
							"Unable to locate callback method - %s.%s",
							callbackTarget.getName(),
							callbackMethod.getName()
					)
			);
			modelsException.addSuppressed( e );
			throw modelsException;
		}
	}

	@Override
	public PersistentClass getTypeBinding() {
		return binding;
	}

	@Override
	public Table getTable() {
		return binding.getTable();
	}

	@Override
	public EntityTypeMetadataImpl getManagedType() {
		return (EntityTypeMetadataImpl) super.getManagedType();
	}

	@Override
	public EntityTypeMetadataImpl findSuperEntity() {
		return getManagedType();
	}

	private PersistentClass createBinding() {
		if ( getHierarchyRelation() == EntityHierarchyImpl.HierarchyRelation.SUB ) {
			return createSubclass();
		}
		else {
			return new RootClass( getBindingState().getMetadataBuildingContext() );
		}
	}

	private PersistentClass createSubclass() {
		final AbstractIdentifiableTypeMetadata superType = getSuperType();

		final IdentifiableTypeBinder superTypeBinder = (IdentifiableTypeBinder) getBindingState().getTypeBinder( superType.getClassDetails() );
		final IdentifiableTypeClass superTypeBinding = superTypeBinder.getTypeBinding();

		// we have a few cases to handle here, complicated by how Hibernate has historically modeled
		// mapped-superclass in its PersistentClass model (aka, not well) which manifests in some
		// craziness over how these PersistentClass instantiations happen

		final InheritanceType inheritanceType = superType.getHierarchy().getInheritanceType();
		if ( inheritanceType == InheritanceType.JOINED ) {
			return createJoinedSubclass( superTypeBinding );
		}

		if ( inheritanceType == InheritanceType.TABLE_PER_CLASS ) {
			return createUnionSubclass( superTypeBinding );
		}

		assert inheritanceType == null || inheritanceType == InheritanceType.SINGLE_TABLE;
		return createSingleTableSubclass( superTypeBinding );
	}

	private UnionSubclass createUnionSubclass(IdentifiableTypeClass superTypeBinding) {
		if ( superTypeBinding instanceof PersistentClass superEntity ) {
			return new UnionSubclass( superEntity, getBindingState().getMetadataBuildingContext() );
		}
		else {
			assert superTypeBinding instanceof MappedSuperclass;

			final var superEntity = resolveSuperEntity( superTypeBinding );
			final var binding = new UnionSubclass(
					superEntity,
					getBindingState().getMetadataBuildingContext()
			);
			binding.setSuperMappedSuperclass( (MappedSuperclass) superTypeBinding );
			return binding;
		}
	}

	private JoinedSubclass createJoinedSubclass(IdentifiableTypeClass superTypeBinding) {
		final JoinedSubclass joinedSubclass;

		final var superEntityTypeBinding = getSuperEntityBinder().getTypeBinding();
		if ( superTypeBinding instanceof PersistentClass superEntity ) {
			joinedSubclass = new JoinedSubclass(
					superEntity,
					getBindingState().getMetadataBuildingContext()
			);
		}
		else {
			assert superTypeBinding instanceof MappedSuperclass;

			joinedSubclass = new JoinedSubclass(
					superEntityTypeBinding,
					getBindingState().getMetadataBuildingContext()
			);
			joinedSubclass.setSuperMappedSuperclass( (MappedSuperclass) superTypeBinding );
		}

		return joinedSubclass;
	}

	private JoinColumn resolveMatchingJoinColumnAnn(
			List<JoinColumn> inverseJoinColumnAnns,
			Column pkColumn,
			List<JoinColumn> joinColumnAnns) {
		int matchPosition = -1;
		for ( int j = 0; j < inverseJoinColumnAnns.size(); j++ ) {
			final var inverseJoinColumnAnn = inverseJoinColumnAnns.get( j );
			final String name = inverseJoinColumnAnn.name();
			if ( pkColumn.getName().equals( name ) ) {
				matchPosition = j;
				break;
			}
		}

		if ( matchPosition == -1 ) {
			throw new MappingException( "Unable to match primary key column [" + pkColumn.getName() + "] to any inverseJoinColumn - " + getManagedType().getEntityName() );
		}

		return joinColumnAnns.get( matchPosition );
	}

	private SingleTableSubclass createSingleTableSubclass(IdentifiableTypeClass superTypeBinding) {
		if ( superTypeBinding instanceof PersistentClass superEntity ) {
			return new SingleTableSubclass( superEntity, getBindingState().getMetadataBuildingContext() );
		}
		else {
			assert superTypeBinding instanceof MappedSuperclass;

			final PersistentClass superEntity = resolveSuperEntity( superTypeBinding );
			final SingleTableSubclass binding = new SingleTableSubclass(
					superEntity,
					getBindingState().getMetadataBuildingContext()
			);
			binding.setSuperMappedSuperclass( (MappedSuperclass) superTypeBinding );
			return binding;
		}
	}

	private PersistentClass resolveSuperEntity(IdentifiableTypeClass superTypeBinding) {
		if ( superTypeBinding instanceof PersistentClass ) {
			return (PersistentClass) superTypeBinding;
		}

		if ( superTypeBinding.getSuperType() != null ) {
			return resolveSuperEntity( superTypeBinding.getSuperType() );
		}

		throw new ModelsException( "Unable to resolve super PersistentClass for " + superTypeBinding );
	}

	@Override
	protected void prepareBinding(ModelBinders modelBinders) {
		if ( getHierarchyRelation() == EntityHierarchyImpl.HierarchyRelation.ROOT ) {
			prepareRootEntityBinding( (RootClass) getTypeBinding(), modelBinders );
		}

		bindCacheable( getManagedType(), getTypeBinding(), modelBinders, getOptions(), getBindingState(), getBindingContext() );
		super.prepareBinding( modelBinders );
	}

	@Override
	public void bindDiscriminatorValues() {
		bindDiscriminatorValue( getManagedType(), getTypeBinding() );
	}

	@Override
	public void bindCustomMapping() {
		CustomMappingBinder.callTypeBinders(
				getManagedType(),
				binding,
				getBindingState(),
				getBindingContext()
		);
	}

	private static void bindCacheable(
			EntityTypeMetadataImpl managedType,
			PersistentClass typeBinding,
			ModelBinders modelBinders,
			BindingOptions options,
			BindingState bindingState,
			BindingContext bindingContext) {
		final Cacheable cacheableAnn = managedType.getClassDetails().getDirectAnnotationUsage( Cacheable.class );
		final Cache cacheAnn = managedType.getClassDetails().getDirectAnnotationUsage( Cache.class );
		if ( cacheAnn != null && managedType.getHierarchy().getRoot() != managedType ) {
			final String className = typeBinding.getClassName() == null
					? managedType.getClassDetails().getName()
					: typeBinding.getClassName();
			throw new AnnotationException( "Entity class '" + className
					+ "' is annotated '@Cache' but it is a subclass in an entity inheritance hierarchy"
					+ " (only root classes may define second-level caching semantics)" );
		}
		final SharedCacheMode sharedCacheMode = bindingContext.getSharedCacheMode();
		final CacheRegion cacheRegion = managedType.getHierarchy().getCacheRegion();
		if ( cacheableAnn != null
				&& !cacheableAnn.value()
				&& sharedCacheMode != SharedCacheMode.ALL
				&& cacheAnn == null ) {
			typeBinding.setCached( false );
			return;
		}
		if ( managedType.getHierarchy().getRoot() != managedType && cacheableAnn == null ) {
			typeBinding.setCached( typeBinding.getSuperclass().isCached() );
			return;
		}
		typeBinding.setCached( cacheRegion.isExplicit() || isCacheable( sharedCacheMode, cacheableAnn ) );
	}

	private static boolean isCacheable(SharedCacheMode sharedCacheMode, Cacheable explicitCacheableAnn) {
		return switch ( sharedCacheMode ) {
			// all entities should be cached
			case ALL -> true;
			// Hibernate defaults to ENABLE_SELECTIVE, the only sensible setting
			// only entities with @Cacheable(true) should be cached
			case ENABLE_SELECTIVE, UNSPECIFIED -> explicitCacheableAnn != null && explicitCacheableAnn.value();
			// only entities with @Cacheable(false) should not be cached
			case DISABLE_SELECTIVE -> explicitCacheableAnn == null || explicitCacheableAnn.value();
			// treat both NONE and UNSPECIFIED the same
			default -> false;
		};
	}

	protected BasicValue getDiscriminatorMapping() {
		if ( binding instanceof RootClass rootClass ) {
			return (BasicValue) rootClass.getDiscriminator();
		}
		return getSuperEntityBinder().getDiscriminatorMapping();
	}

	private void bindDiscriminatorValue(
			EntityTypeMetadataImpl managedType,
			PersistentClass typeBinding) {
		final BasicValue discriminatorMapping = getDiscriminatorMapping();
		if ( discriminatorMapping == null ) {
			return;
		}

		final DiscriminatorValue ann = managedType.getClassDetails().getDirectAnnotationUsage( DiscriminatorValue.class );
		if ( ann == null ) {
			final Type resolvedJavaType = requireResolution( discriminatorMapping ).getRelationalJavaType().getJavaType();
			if ( resolvedJavaType == String.class ) {
				// Match the historical implicit discriminator value:
				// @Entity(name) when present, otherwise the unqualified class name.
				typeBinding.setDiscriminatorValue( managedType.getJpaEntityName() );
			}
			else if ( resolvedJavaType == Integer.class || resolvedJavaType == int.class ) {
				typeBinding.setDiscriminatorValue( String.valueOf( managedType.getJpaEntityName().hashCode() ) );
			}
			else {
				throw new MappingException(
						"Entity '" + managedType.getJpaEntityName() + "' must explicitly specify its '@DiscriminatorValue'"
				);
			}
		}
		else {
			typeBinding.setDiscriminatorValue( ann.value() );
		}
	}

	private void prepareRootEntityBinding(RootClass typeBinding, ModelBinders modelBinders) {
		// todo : possibly Hierarchy details - version, tenant-id, ...

		bindDiscriminator( getManagedType(), typeBinding, modelBinders, getOptions(), getBindingState(), getBindingContext() );
		bindVersion( getManagedType(), typeBinding, modelBinders, getOptions(), getBindingState(), getBindingContext() );
		bindTenantId( getManagedType(), typeBinding, modelBinders, getOptions(), getBindingState(), getBindingContext() );

		processSoftDelete( typeBinding.getIdentityTable(), typeBinding, getManagedType().getClassDetails() );
		StateManagementBindingPhase.registerRootEntity( getManagedType().getClassDetails(), typeBinding, getBindingState() );
		processOptimisticLocking( typeBinding, getManagedType() );
		processCacheRegions( getManagedType(), typeBinding, getManagedType().getClassDetails() );
	}

	private static void bindDiscriminator(
			EntityTypeMetadataImpl managedType,
			RootClass typeBinding,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		final InheritanceType inheritanceType = managedType.getHierarchy().getInheritanceType();
		final DiscriminatorColumn columnAnn = managedType.getClassDetails().getDirectAnnotationUsage( DiscriminatorColumn.class );
		final DiscriminatorFormula formulaAnn = getOverridableAnnotation(
				managedType.getClassDetails(),
				DiscriminatorFormula.class,
				bindingState.getDatabase().getDialect(),
				bindingContext.getModelsContext()
		);

		if ( inheritanceType == InheritanceType.TABLE_PER_CLASS ) {
			// UnionSubclass cannot define a discriminator
			return;
		}

		if ( inheritanceType == InheritanceType.JOINED ) {
			// JoinedSubclass can define a discriminator in certain circumstances
			if ( bindingOptions.ignoreExplicitDiscriminatorsForJoinedInheritance() ) {
				if ( columnAnn != null || formulaAnn != null ) {
					BOOT_MAPPING_BINDING_LOGGER.debugf( "Skipping explicit discriminator for JOINED hierarchy due to configuration - " + typeBinding.getEntityName() );
				}
				return;
			}

			if ( !bindingOptions.createImplicitDiscriminatorsForJoinedInheritance() ) {
				if ( columnAnn == null && formulaAnn == null ) {
					return;
				}
			}
		}

		if ( inheritanceType == InheritanceType.SINGLE_TABLE ) {
			if ( !managedType.hasSubTypes() && columnAnn == null && formulaAnn == null ) {
				return;
			}
		}

		if ( inheritanceType == InheritanceType.JOINED && columnAnn == null && formulaAnn == null ) {
			BOOT_MAPPING_BINDING_LOGGER.inferringImplicitDiscriminatorForJoined( typeBinding.getClassName() );
		}

		final BasicValue value = BasicValue.unregistered( bindingState.getMetadataBuildingContext(), typeBinding.getIdentityTable() );
		typeBinding.setDiscriminator( value );

		final DiscriminatorType discriminatorType = ColumnBinder.bindDiscriminatorColumn(
				bindingContext,
				formulaAnn,
				value,
				columnAnn,
				bindingOptions,
				bindingState,
				ImplicitNamingHelper.once(
						() -> bindingContext.getImplicitNamingStrategy().determineDiscriminatorColumnName(
								new DiscriminatorColumnNamingInput( new EntityNamingInput(
										typeBinding.getClassName(), typeBinding.getEntityName(), typeBinding.getJpaEntityName() ) ),
								ImplicitNamingContextImpl.forPhysicalNaming( bindingState.getMetadataBuildingContext() ) ),
						"entity discriminator column" )
		);

		final Class<?> discriminatorJavaType;
		switch ( discriminatorType ) {
			case STRING -> discriminatorJavaType = String.class;
			case CHAR -> discriminatorJavaType = char.class;
			case INTEGER -> discriminatorJavaType = int.class;
			default -> throw new IllegalStateException( "Unexpected DiscriminatorType - " + discriminatorType );
		}

		bindingState.addAttributeValueResolution(
				AttributeBindingPhase.valueResolution(
							value,
							BasicValueSource.discriminator( discriminatorJavaType ),
							bindingState.getMetadataBuildingContext(),
							bindingState.getMetadataBuildingContext().getServiceComponents(),
							bindingState.getMappingResolutionState()
					)
			);
		if ( bindingOptions.shouldImplicitlyForceDiscriminatorInSelect() ) {
			typeBinding.setForceDiscriminator( true );
		}
		if ( bindingOptions.createImplicitDiscriminatorsForJoinedInheritance() ) {
			typeBinding.setForceDiscriminator( true );
		}

		final DiscriminatorOptions optionsAnn = managedType.getClassDetails()
				.getDirectAnnotationUsage( DiscriminatorOptions.class );
		if ( optionsAnn != null ) {
			typeBinding.setForceDiscriminator( optionsAnn.force() );
			typeBinding.setDiscriminatorInsertable( optionsAnn.insert() );
		}
	}

	@Override
	public void finalizeBinding() {
		EntityConstraintFinalizer.finalizeConstraints( binding, getBindingState().getMetadataBuildingContext() );
		if ( binding instanceof RootClass rootClass && rootClass.getDiscriminator() != null ) {
			DiscriminatorColumnFinalizer.finalizeDiscriminatorColumn(
					rootClass,
					getBindingState().getDatabase().getDialect(),
					getBindingState().getMetadataBuildingContext().getMetadataCollector()
			);
		}
	}

	private static void bindVersion(
			EntityTypeMetadataImpl managedType,
			RootClass typeBinding,
			ModelBinders modelBinders,
			BindingOptions options,
			BindingState bindingState,
			BindingContext bindingContext) {
		final AttributeMetadataImplementor versionAttribute = managedType.getHierarchy().getVersionAttribute();
		if ( versionAttribute != null ) {
			VersionBinder.bindVersion( versionAttribute, managedType, typeBinding, options, bindingState, bindingContext );
		}
	}

	private static void bindTenantId(
			EntityTypeMetadataImpl managedType,
			RootClass typeBinding,
			ModelBinders modelBinders,
			BindingOptions options,
			BindingState bindingState,
			BindingContext bindingContext) {
		final AttributeMetadataImplementor tenantIdAttribute = managedType.getHierarchy().getTenantIdAttribute();
		if ( tenantIdAttribute != null ) {
			TenantIdBinder.bindTenantId( tenantIdAttribute, managedType, typeBinding, options, bindingState, bindingContext );
		}

	}

	private void processSoftDelete(
			Table primaryTable,
			RootClass rootClass,
			ClassDetails classDetails) {
		final SoftDelete softDeleteConfig = getTypeBinding() instanceof RootClass
				? SoftDeleteBindingHelper.resolveEntitySoftDelete( classDetails, getBindingState() )
				: null;
		if ( softDeleteConfig == null ) {
			return;
		}

		final BasicValue softDeleteIndicatorValue = createSoftDeleteIndicatorValue( softDeleteConfig, primaryTable );
		final Column softDeleteIndicatorColumn = createSoftDeleteIndicatorColumn( softDeleteConfig, softDeleteIndicatorValue, primaryTable );
		primaryTable.addColumn( softDeleteIndicatorColumn );
		rootClass.enableSoftDelete( softDeleteIndicatorColumn, softDeleteConfig.strategy() );
	}

	private BasicValue createSoftDeleteIndicatorValue(
			SoftDelete softDeleteAnn,
			Table table) {
		assert softDeleteAnn != null;

		final BasicValue softDeleteIndicatorValue = BasicValue.unregistered( getBindingState().getMetadataBuildingContext(), table );
		softDeleteIndicatorValue.setMappingRole(
				MappingRole.entity( getTypeBinding().getEntityName() ).append( MappingRole.PartKind.SOFT_DELETE )
		);
		softDeleteIndicatorValue.makeSoftDelete( softDeleteAnn.strategy() );
		final java.lang.reflect.Type indicatorJavaType;
		if ( softDeleteAnn.strategy() == SoftDeleteType.TIMESTAMP ) {
			if ( softDeleteAnn.converter() != SoftDelete.UnspecifiedConversion.class ) {
				throw new UnsupportedMappingException(
						"Specifying SoftDelete#converter in conjunction with SoftDeleteType.TIMESTAMP is not supported"
				);
			}
			indicatorJavaType = Instant.class;
		}
		else {
			final ConverterDescriptor<Boolean, ?> converterDescriptor = ConverterDescriptors.of( softDeleteAnn.converter() );
			indicatorJavaType = converterDescriptor.getRelationalValueResolvedType();
			softDeleteIndicatorValue.setJpaAttributeConverterDescriptor( converterDescriptor );
		}
		getBindingState().addAttributeValueResolution(
				AttributeBindingPhase.valueResolution(
							softDeleteIndicatorValue,
							BasicValueSource.softDelete(),
							indicatorJavaType,
							getBindingState().getMetadataBuildingContext(),
							getBindingState().getMetadataBuildingContext().getServiceComponents(),
							getBindingState().getMappingResolutionState()
					)
			);
		return softDeleteIndicatorValue;
	}

	private Column createSoftDeleteIndicatorColumn(
			SoftDelete softDeleteConfig,
			BasicValue softDeleteIndicatorValue, Table table) {
		final Column softDeleteColumn = SoftDeleteColumnNaming.column( softDeleteConfig, getTypeBinding(), java.util.Optional.empty(),
				table, getBindingState() );


		softDeleteColumn.setOptions( softDeleteConfig.options() );
		softDeleteColumn.setComment( StringHelper.isBlank( softDeleteConfig.comment() )
				? "Soft-delete indicator"
				: softDeleteConfig.comment() );
		softDeleteColumn.setUnique( false );
		if ( softDeleteConfig.strategy() == SoftDeleteType.TIMESTAMP ) {
			softDeleteColumn.setNullable( true );
		}
		else {
			softDeleteColumn.setLength( 1 );
			softDeleteColumn.setNullable( false );
		}

		softDeleteColumn.setValue( softDeleteIndicatorValue );
		softDeleteIndicatorValue.addColumn( softDeleteColumn );

		return softDeleteColumn;
	}

	private void processOptimisticLocking(
			RootClass rootEntity,
			EntityTypeMetadataImpl source) {
		rootEntity.setOptimisticLockStyle( source.getHierarchy().getOptimisticLockStyle() );
	}

	private void processRowManagement(
			EntityTypeMetadataImpl managedType,
			PersistentClass typeBinding) {
		if ( typeBinding instanceof RootClass rootClass ) {
			rootClass.setMutable( managedType.isMutable() );
		}
		typeBinding.setDynamicInsert( managedType.isDynamicInsert() );
		typeBinding.setDynamicUpdate( managedType.isDynamicUpdate() );
		if ( managedType.getBatchSize() >= 0 ) {
			typeBinding.setBatchSize( managedType.getBatchSize() );
		}
		final var synchronize = managedType.getClassDetails().getDirectAnnotationUsage( Synchronize.class );
		for ( var synchronizedTableName : managedType.getSynchronizedTableNames() ) {
			if ( synchronize != null && synchronize.logical() ) {
				final var environment = getBindingState().getDatabase().getJdbcEnvironment();
				final var logicalName = environment.getIdentifierHelper().toIdentifier( synchronizedTableName );
				final var physicalName = PhysicalNamingStrategyHelper.toPhysicalTableName(
						getBindingContext().getPhysicalNamingStrategy(),
						logicalName,
						environment
				);
				typeBinding.addSynchronizedTable( physicalName.render( environment.getDialect() ) );
			}
			else {
				typeBinding.addSynchronizedTable( synchronizedTableName );
			}
		}
	}

	private void processCustomSql(ClassDetails classDetails) {
		if ( binding.getTable() == null ) {
			return;
		}

		final String primaryTableName = binding.getTable().getName();
		SQLInsert sqlInsert = resolveCustomSqlAnnotation(
				classDetails,
				SQLInsert.class,
				primaryTableName,
				getBindingState().getDatabase().getDialect(),
				getBindingContext()
		);
		if ( sqlInsert == null ) {
			sqlInsert = resolveCustomSqlAnnotation(
					classDetails,
					SQLInsert.class,
					"",
					getBindingState().getDatabase().getDialect(),
					getBindingContext()
			);
		}
		if ( sqlInsert != null ) {
			binding.setCustomSqlInsert( org.hibernate.mapping.CustomSqlMapping.customSqlMapping(
					sqlInsert.sql(),
					sqlInsert.callable(),
					sqlInsert.verify(),
					true
			) );
		}

		SQLUpdate sqlUpdate = resolveCustomSqlAnnotation(
				classDetails,
				SQLUpdate.class,
				primaryTableName,
				getBindingState().getDatabase().getDialect(),
				getBindingContext()
		);
		if ( sqlUpdate == null ) {
			sqlUpdate = resolveCustomSqlAnnotation(
					classDetails,
					SQLUpdate.class,
					"",
					getBindingState().getDatabase().getDialect(),
					getBindingContext()
			);
		}
		if ( sqlUpdate != null ) {
			binding.setCustomSqlUpdate( org.hibernate.mapping.CustomSqlMapping.customSqlMapping(
					sqlUpdate.sql(),
					sqlUpdate.callable(),
					sqlUpdate.verify(),
					true
			) );
		}

		SQLDelete sqlDelete = resolveCustomSqlAnnotation(
				classDetails,
				SQLDelete.class,
				primaryTableName,
				getBindingState().getDatabase().getDialect(),
				getBindingContext()
		);
		if ( sqlDelete == null ) {
			sqlDelete = resolveCustomSqlAnnotation(
					classDetails,
					SQLDelete.class,
					"",
					getBindingState().getDatabase().getDialect(),
					getBindingContext()
			);
		}
		if ( sqlDelete != null ) {
			binding.setCustomSqlDelete( org.hibernate.mapping.CustomSqlMapping.customSqlMapping(
					sqlDelete.sql(),
					sqlDelete.callable(),
					sqlDelete.verify(),
					true
			) );
		}

		final var sqlSelect = getOverridableAnnotation(
				classDetails,
				SQLSelect.class,
				getBindingState().getDatabase().getDialect(),
				getBindingContext().getModelsContext()
		);
		if ( sqlSelect != null ) {
			final String loaderName = binding.getEntityName() + "$SQLSelect";
			binding.setLoaderName( loaderName );
			QueryBinder.bindNativeQuery(
					loaderName,
					sqlSelect,
					classDetails,
					getBindingState().getMetadataBuildingContext()
			);
		}

		final var hqlSelect = classDetails.getDirectAnnotationUsage( HQLSelect.class );
		if ( hqlSelect != null ) {
			final String loaderName = binding.getEntityName() + "$HQLSelect";
			binding.setLoaderName( loaderName );
			QueryBinder.bindQuery( loaderName, hqlSelect, getBindingState().getMetadataBuildingContext() );
		}
	}

	private void processQueryCacheLayout(ClassDetails classDetails) {
		final var queryCacheLayout = classDetails.getDirectAnnotationUsage( QueryCacheLayout.class );
		if ( queryCacheLayout != null ) {
			binding.setQueryCacheLayout( queryCacheLayout.layout() );
		}
	}

	private void processConcreteProxy(
			ClassDetails classDetails,
			PersistentClass typeBinding) {
		final var concreteProxy = classDetails.getDirectAnnotationUsage( ConcreteProxy.class );
		if ( concreteProxy == null ) {
			return;
		}

		if ( typeBinding.getSuperclass() != null ) {
			throw new AnnotationException(
					"Entity class '" + typeBinding.getClassName()
							+ "' is annotated '@ConcreteProxy' but it is not the root of the entity inheritance hierarchy"
			);
		}

		typeBinding.getRootClass().setConcreteProxy( true );
	}

	private void processNaturalIdClass(
			ClassDetails classDetails,
			PersistentClass typeBinding,
			BindingContext bindingContext) {
		if ( !( typeBinding instanceof RootClass rootClass ) ) {
			return;
		}

		final var naturalIdClass = classDetails.getDirectAnnotationUsage( NaturalIdClass.class );
		if ( naturalIdClass == null ) {
			return;
		}

		if ( naturalIdClass.value() == void.class ) {
			throw new IllegalStateException( "NaturalIdClass#value must not be void.class" );
		}

		rootClass.setNaturalIdClass(
				bindingContext.getClassDetailsRegistry()
						.resolveClassDetails( naturalIdClass.value().getName() )
		);
	}

	private void processCacheRegions(
			EntityTypeMetadataImpl source,
			RootClass rootClass,
			ClassDetails classDetails) {
		final EntityHierarchyImpl hierarchy = source.getHierarchy();
		final CacheRegion cacheRegion = hierarchy.getCacheRegion();
		final NaturalIdCacheRegion naturalIdCacheRegion = hierarchy.getNaturalIdCacheRegion();

		if ( cacheRegion != null ) {
			rootClass.setCacheRegionName( cacheRegion.getRegionName() );
			if ( cacheRegion.getAccessType() != null ) {
				rootClass.setCacheConcurrencyStrategy( cacheRegion.getAccessType().getExternalName() );
			}
			rootClass.setLazyPropertiesCacheable( cacheRegion.isCacheLazyProperties() );
		}

		if ( naturalIdCacheRegion != null ) {
			rootClass.setNaturalIdCacheRegionName( naturalIdCacheRegion.getRegionName() );
		}
	}

	private void processSqlRestriction(AbstractIdentifiableTypeMetadata type) {
		final SQLRestriction restriction = findSqlRestriction( type );
		if ( restriction == null ) {
			return;
		}

		if ( !( binding instanceof RootClass rootClass ) ) {
			throw new AnnotationException( "Entity class '" + type.getClassDetails().getName()
					+ "' specifies an '@SQLRestriction' but it is a subclass in an entity inheritance hierarchy"
					+ " (only a root class may specify a restriction)" );
		}

		rootClass.setWhere( restriction.value() );
	}

	private SQLRestriction findSqlRestriction(AbstractIdentifiableTypeMetadata type) {
		final Dialect dialect = getBindingState().getDatabase().getDialect();
		final var modelsContext = getBindingContext().getModelsContext();
		final SQLRestriction restriction = getOverridableAnnotation(
				type.getClassDetails(),
				SQLRestriction.class,
				dialect,
				modelsContext
		);
		if ( restriction != null ) {
			return restriction;
		}

		AbstractIdentifiableTypeMetadata superType = type.getSuperType();
		while ( superType != null
				&& superType.getClassDetails().hasDirectAnnotationUsage( jakarta.persistence.MappedSuperclass.class ) ) {
			final SQLRestriction superRestriction = getOverridableAnnotation(
					superType.getClassDetails(),
					SQLRestriction.class,
					dialect,
					modelsContext
			);
			if ( superRestriction != null ) {
				return superRestriction;
			}
			superType = superType.getSuperType();
		}
		return null;
	}

	private void processFilters(AbstractIdentifiableTypeMetadata type, BindingState state, BindingContext context) {
		processFilters( type.getClassDetails(), state, context );
		AbstractIdentifiableTypeMetadata superType = type.getSuperType();
		while ( superType != null
				&& superType.getClassDetails().hasDirectAnnotationUsage( jakarta.persistence.MappedSuperclass.class ) ) {
			processFilters( superType.getClassDetails(), state, context );
			superType = superType.getSuperType();
		}
	}

	private void processFilters(ClassDetails classDetails, BindingState state, BindingContext context) {
		final Filters filtersContainer = getOverridableAnnotation(
				classDetails,
				Filters.class,
				state.getDatabase().getDialect(),
				context.getModelsContext()
		);
		final Filter[] filters = filtersContainer == null
				? classDetails.getRepeatedAnnotationUsages( Filter.class, context.getModelsContext() )
				: filtersContainer.value();
		if ( filters.length == 0 ) {
			return;
		}

		for ( Filter filter : filters ) {
			final String filterName = filter.name();
			binding.addFilter(
					filterName,
					resolveFilterCondition( filterName, filter.condition(), state ),
					filter.deduceAliasInjectionPoints(),
					extractFilterAliasTableMap( filter ),
					extractFilterAliasEntityMap( filter )
			);
		}
	}

	private String resolveFilterCondition(String filterName, String condition, BindingState state) {
		if ( StringHelper.isNotBlank( condition ) ) {
			return condition;
		}

		final var filterDefinition = state.getFilterDefinition( filterName );
		if ( filterDefinition == null ) {
			throw new AnnotationException( "Entity '" + binding.getEntityName()
					+ "' has a '@Filter' for an undefined filter named '" + filterName + "'" );
		}

		final String defaultCondition = filterDefinition.getDefaultFilterCondition();
		if ( StringHelper.isBlank( defaultCondition ) ) {
			throw new AnnotationException( "Entity '" + binding.getEntityName()
					+ "' has a '@Filter' with no 'condition' and no default condition was given by the '@FilterDef' named '"
					+ filterName + "'" );
		}
		return defaultCondition;
	}

	private Map<String, String> extractFilterAliasTableMap(Filter filter) {
		final SqlFragmentAlias[] aliases = filter.aliases();
		if ( aliases.length == 0 ) {
			return null;
		}
		final Map<String,String> result = CollectionHelper.mapOfSize( aliases.length );
		for ( SqlFragmentAlias alias : aliases ) {
			if ( StringHelper.isNotEmpty( alias.table() ) ) {
				result.put( alias.alias(), alias.table() );
			}
		}
		return result.isEmpty() ? null : result;
	}

	private Map<String, String> extractFilterAliasEntityMap(Filter filter) {
		final SqlFragmentAlias[] aliases = filter.aliases();
		if ( aliases.length == 0 ) {
			return null;
		}
		final Map<String,String> result = CollectionHelper.mapOfSize( aliases.length );
		for ( SqlFragmentAlias alias : aliases ) {
			if ( alias.entity() != void.class ) {
				result.put( alias.alias(), alias.entity().getName() );
			}
		}
		return result.isEmpty() ? null : result;
	}

	private void processSecondaryTable(SecondaryTable secondaryTable) {
		final Join join = findSecondaryTableJoin( secondaryTable );
		join.setPersistentClass( binding );
		join.setOptional( secondaryTable.optional() );
		join.setInverse( !secondaryTable.owned() );
		processSecondaryTableCustomSql( secondaryTable, join );
	}

	private Join findSecondaryTableJoin(SecondaryTable secondaryTable) {
		for ( Join join : binding.getJoins() ) {
			if ( join.getTable() == secondaryTable.binding() ) {
				return join;
			}
		}
		throw new MappingException( "Could not locate secondary Table : " + secondaryTable.logicalName().getText() );
	}

	private void processSecondaryTableCustomSql(SecondaryTable secondaryTable, Join join) {
		final ClassDetails classDetails = getManagedType().getClassDetails();
		final String tableName = secondaryTable.binding().getQuotedName();
		final String logicalTableName = secondaryTable.logicalName().getText();
		final SQLInsert sqlInsert = resolveCustomSqlAnnotation(
				classDetails,
				SQLInsert.class,
				tableName,
				logicalTableName,
				getBindingState().getDatabase().getDialect(),
				getBindingContext()
		);
		if ( sqlInsert != null ) {
			join.setCustomSqlInsert( org.hibernate.mapping.CustomSqlMapping.customSqlMapping(
					sqlInsert.sql(),
					sqlInsert.callable(),
					sqlInsert.verify(),
					false
			) );
		}

		final SQLUpdate sqlUpdate = resolveCustomSqlAnnotation(
				classDetails,
				SQLUpdate.class,
				tableName,
				logicalTableName,
				getBindingState().getDatabase().getDialect(),
				getBindingContext()
		);
		if ( sqlUpdate != null ) {
			join.setCustomSqlUpdate( org.hibernate.mapping.CustomSqlMapping.customSqlMapping(
					sqlUpdate.sql(),
					sqlUpdate.callable(),
					sqlUpdate.verify(),
					false
			) );
		}

		final SQLDelete sqlDelete = resolveCustomSqlAnnotation(
				classDetails,
				SQLDelete.class,
				tableName,
				logicalTableName,
				getBindingState().getDatabase().getDialect(),
				getBindingContext()
		);
		if ( sqlDelete != null ) {
			join.setCustomSqlDelete( org.hibernate.mapping.CustomSqlMapping.customSqlMapping(
					sqlDelete.sql(),
					sqlDelete.callable(),
					sqlDelete.verify(),
					false
			) );
		}
	}

	private static <A extends java.lang.annotation.Annotation> A resolveCustomSqlAnnotation(
			ClassDetails classDetails,
			Class<A> annotationType,
			String tableName,
			Dialect dialect,
			BindingContext bindingContext) {
		return resolveCustomSqlAnnotation( classDetails, annotationType, tableName, tableName, dialect, bindingContext );
	}

	private static <A extends java.lang.annotation.Annotation> A resolveCustomSqlAnnotation(
			ClassDetails classDetails,
			Class<A> annotationType,
			String tableName,
			String alternateTableName,
			Dialect dialect,
			BindingContext bindingContext) {
		for ( A annotation : getOverridableAnnotationUsages(
				classDetails,
				annotationType,
				dialect,
				bindingContext.getModelsContext()
		) ) {
			if ( annotation instanceof SQLInsert sqlInsert
					&& matchesCustomSqlTable( sqlInsert.table(), tableName, alternateTableName ) ) {
				return annotation;
			}
			if ( annotation instanceof SQLUpdate sqlUpdate
					&& matchesCustomSqlTable( sqlUpdate.table(), tableName, alternateTableName ) ) {
				return annotation;
			}
			if ( annotation instanceof SQLDelete sqlDelete
					&& matchesCustomSqlTable( sqlDelete.table(), tableName, alternateTableName ) ) {
				return annotation;
			}
		}
		return null;
	}

	private static boolean matchesCustomSqlTable(String annotationTable, String tableName, String alternateTableName) {
		return tableName.equals( annotationTable ) || alternateTableName.equals( annotationTable );
	}
}
