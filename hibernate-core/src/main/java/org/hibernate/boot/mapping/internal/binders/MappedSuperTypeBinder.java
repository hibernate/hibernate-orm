package org.hibernate.boot.mapping.internal.binders;

import java.util.Map;

import org.hibernate.MappingException;
import org.hibernate.PropertyNotFoundException;
import org.hibernate.boot.model.convert.internal.AttributeConverterManager;
import org.hibernate.boot.mapping.internal.context.BindingContext;
import org.hibernate.boot.mapping.internal.context.BindingOptions;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.categorize.AttributeMetadataImplementor;
import org.hibernate.boot.mapping.internal.materialize.BasicValueMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionBuilder;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionDetails;
import org.hibernate.boot.mapping.internal.materialize.PropertyMappingMaterializer;
import org.hibernate.boot.mapping.internal.model.BasicValueIntent;
import org.hibernate.boot.mapping.internal.model.MappedSuperclassContribution;
import org.hibernate.boot.mapping.internal.sources.BasicValueSource;
import org.hibernate.boot.mapping.internal.categorize.EntityHierarchyImpl;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.boot.mapping.internal.categorize.AbstractIdentifiableTypeMetadata;
import org.hibernate.boot.mapping.internal.categorize.KeyMapping;
import org.hibernate.boot.mapping.internal.categorize.AbstractManagedTypeMetadata;
import org.hibernate.boot.mapping.internal.categorize.MappedSuperclassTypeMetadataImpl;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.ColumnContainer;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.property.access.spi.PropertyAccessStrategyResolver;
import org.hibernate.property.access.spi.PropertyAccessorService;

import static org.hibernate.boot.mapping.internal.binders.GenericComponentHelper.genericComponentCopy;

/// Binder for a mapped-superclass type.
///
/// Construction intentionally creates only the local {@link MappedSuperclass}
/// shell.  The coordinator then publishes that shell during the type-skeleton phase
/// before table, identifier, and member phases run for entities in the same
/// hierarchy.
/// The current phases for mapped-superclass binders are:
///
/// 1. Construction - create the local {@link MappedSuperclass} shell, linked to
/// the already-registered super mapped-superclass or entity shell when one exists.
/// 2. {@link #bindTypeSkeleton()} - register this binder with {@link BindingState},
/// publish the mapping shell to the metadata collector, and add the import.
///
/// Mapped-superclass binders do not currently participate in the entity table,
/// super-type wiring, entity metadata, identifier, or member phases.  The
/// implemented {@link TypeBindingPhase} contracts identify the phases this binder
/// participates in while the coordinator owns their ordering.
///
/// @since 9.0
/// @author Steve Ebersole
public class MappedSuperTypeBinder extends IdentifiableTypeBinder
		implements TypeBindingPhase.TypeSkeleton,
				TypeBindingPhase.Members {
	private final MappedSuperclass binding;
	private final ModelBinders modelBinders;

	public MappedSuperTypeBinder(
			MappedSuperclassTypeMetadataImpl type,
			AbstractIdentifiableTypeMetadata superType,
			EntityHierarchyImpl.HierarchyRelation hierarchyRelation,
			ModelBinders modelBinders,
			BindingState state,
			BindingOptions options,
			BindingContext bindingContext) {
		super( type, superType, hierarchyRelation, state, options, bindingContext );
		this.modelBinders = modelBinders;

		final IdentifiableTypeBinder superTypeBinder = getSuperTypeBinder();
		final EntityTypeBinder superEntityBinder = getSuperEntityBinder();
		final MappedSuperclass superMappedSuper;
		final PersistentClass superEntity;
		if ( superTypeBinder == superEntityBinder && superTypeBinder != null ) {
			superMappedSuper = null;
			superEntity = superEntityBinder.getTypeBinding();
		}
		else if ( superTypeBinder != null ) {
			superMappedSuper = (MappedSuperclass) superTypeBinder.getTypeBinding();
			superEntity = null;
		}
		else if ( superEntityBinder != null ) {
			superMappedSuper = null;
			superEntity = superEntityBinder.getTypeBinding();
		}
		else {
			superMappedSuper = null;
			superEntity = null;
		}

		this.binding = new MappedSuperclass( superMappedSuper, superEntity, new org.hibernate.mapping.MappedSuperclassColumnContainer( getManagedType().getClassDetails().getName() + "#mapped-superclass" ) );
		this.binding.setClassDetails( type.getClassDetails() );
		if ( superMappedSuper != null ) {
			superMappedSuper.addSubType( binding );
		}
		else if ( superEntity != null ) {
			superEntity.addSubType( binding );
		}
	}

	/// Publish the mapped-superclass skeleton for downstream binders.
	///
	/// After this phase the mapped-superclass is registered with both
	/// {@link BindingState} and the metadata collector and can be resolved as a super
	/// type by entity binders.  No table or member binding should be introduced here.
	public void bindTypeSkeleton() {
		getBindingState().registerTypeBinder( getManagedType(), this );

		getBindingState().addImport(
				StringHelper.unqualify( getManagedType().getClassDetails().getClassName() ),
				getManagedType().getClassDetails().getClassName()
		);
	}

	@Override
	public MappedSuperclass getTypeBinding() {
		return binding;
	}

	public void bindMembers() {
		final ColumnContainer mappedSuperclassTable = binding.getImplicitTable();
		bindDeclaredAttributes(
				modelBinders,
				getManagedType(),
				getManagedType(),
				resolveAttributeOwnerBinding(),
				mappedSuperclassTable,
				(property, usage, secondaryTableJoin) -> binding.addDeclaredProperty( property ),
				true,
				false,
				(attributeMetadata) -> !isUnresolvedGenericAttribute( attributeMetadata )
						&& !isTimeZoneStorageAttribute( attributeMetadata )
		);
		applyDeclaredVersion( mappedSuperclassTable );
		applyDeclaredPropertiesToNearestEntityConsumers( getManagedType() );
	}

	private void applyDeclaredVersion(ColumnContainer mappedSuperclassTable) {
		final var versionAttribute = getManagedType().getHierarchy().getVersionAttribute();
		if ( versionAttribute != null ) {
			if ( isUnresolvedGenericAttribute( versionAttribute ) ) {
				// The concrete entity usage owns resolution of the type variable.
				// Its specialized value is projected back into the mapped-superclass
				// declaration view by applyDeclaredIdentifierAndVersion().
				return;
			}
			for ( Property property : binding.getDeclaredProperties() ) {
				if ( property.getName().equals( versionAttribute.getName() ) && declaresProperty( property ) ) {
					binding.setDeclaredVersion( property );
					return;
				}
			}
			if ( declaresAttribute( versionAttribute ) ) {
				final var property = new PropertyMappingMaterializer().createProperty(
						versionAttribute.getName(),
						versionAttribute.getMember()
				);
				new BasicValueMappingMaterializer().materializeVersionBasicValue(
						versionAttribute.getMember(),
						versionAttribute.resolveAttributeType( getManagedType().getClassDetails() ),
						BasicValueIntent.fromAttribute( versionAttribute.getMember(), getBindingState(), getBindingContext() ),
						property,
						mappedSuperclassTable,
						getOptions(),
						getBindingState(),
						getBindingContext()
				);
				binding.addDeclaredProperty( property );
				binding.setDeclaredVersion( property );
			}
		}
	}

	private void applyDeclaredPropertiesToNearestEntityConsumers(AbstractIdentifiableTypeMetadata type) {
		type.forEachSubType( (subType) -> {
			final var typeBinder = (IdentifiableTypeBinder) getBindingState().getTypeBinder( subType.getClassDetails() );
			if ( subType.getManagedTypeKind() == AbstractManagedTypeMetadata.Kind.ENTITY ) {
				final var entityBinding = (PersistentClass) typeBinder.getTypeBinding();
				final MappedSuperclassContribution contribution = new MappedSuperclassContribution(
						(MappedSuperclassTypeMetadataImpl) getManagedType(),
						subType,
						(EntityTypeMetadataImpl) subType
				);
				getBindingState().getBootBindingModel().addMappedSuperclassContribution( contribution );
				// Transitional contribution-lite bridge: until PersistentClass derives inherited mapped-superclass
				// state by traversing applied contributions, bind each declared property only into the nearest
				// consuming entity.  Entity subclasses then inherit it through the normal entity closure.
				bindDeclaredAttributes(
						modelBinders,
						getManagedType(),
						(EntityTypeMetadataImpl) subType,
						entityBinding,
						entityBinding.getTable(),
						(property, usage, secondaryTableJoin) -> {
							if ( applyMappedSuperclassProperty( property, entityBinding, secondaryTableJoin ) ) {
								final var bootBindingModel = getBindingState().getBootBindingModel();
								final var appliedMapping =
										bootBindingModel.getAppliedAttributeMapping( property.getMappingRole() );
								if ( appliedMapping == null ) {
									throw new IllegalStateException(
											"Missing applied mapped-superclass attribute mapping for role "
													+ property.getMappingRole()
									);
								}
								bootBindingModel.addAppliedMappedSuperclassAttributeMapping(
										contribution,
										appliedMapping
								);
							}
						},
						true,
						true,
						(attributeMetadata) -> true
				);
				applyDeclaredIdentifierAndVersion( entityBinding );
			}
			else {
				applyDeclaredPropertiesToNearestEntityConsumers( subType );
			}
		} );
	}

	private void applyDeclaredIdentifierAndVersion(PersistentClass entityBinding) {
		final KeyMapping idMapping = getManagedType().getHierarchy().getIdMapping();
		if ( declaresKeyAttribute( idMapping ) ) {
			final var identifierProperty = entityBinding.getDeclaredIdentifierProperty() == null
					? entityBinding.getIdentifierProperty()
					: entityBinding.getDeclaredIdentifierProperty();
			if ( identifierProperty != null && declaresAttribute( identifierProperty.getName(), idMapping ) ) {
				final AttributeMetadataImplementor attribute = getManagedType().findAttribute( identifierProperty.getName() );
				if ( isUnresolvedGenericAttribute( attribute ) ) {
					final var identifierBinding = getBindingState().getBootBindingModel()
							.findEntityIdentifierBinding( entityBinding.getClassName() );
					if ( identifierBinding != null ) {
						identifierBinding.setIdentifierMember( attribute.getMember() );
					}
				}
				binding.setDeclaredIdentifierProperty( prepareDeclaredIdentifierProperty( identifierProperty ) );
			}
			final var identifierMapper = entityBinding.getDeclaredIdentifierMapper();
			if ( identifierMapper != null ) {
				final Component declaredIdentifierMapper = createDeclaredIdentifierMapper( identifierMapper, idMapping );
				if ( !declaredIdentifierMapper.getProperties().isEmpty() ) {
					binding.setDeclaredIdentifierMapper( declaredIdentifierMapper );
				}
			}
		}

		final var versionProperty = entityBinding.getVersion();
		if ( versionProperty != null && declaresProperty( versionProperty ) ) {
			final AttributeMetadataImplementor versionAttribute = getManagedType().findAttribute( versionProperty.getName() );
			binding.setDeclaredVersion(
					isUnresolvedGenericAttribute( versionAttribute )
							? prepareGenericDeclaredProperty( versionProperty, versionAttribute )
							: versionProperty
			);
		}
	}

	private Property prepareGenericDeclaredProperty(
			Property appliedProperty,
			AttributeMetadataImplementor attribute) {
		final Property declaredProperty = appliedProperty.copyForDeclaration(
				genericBasicValue( (BasicValue) appliedProperty.getValue() )
		);
		declaredProperty.setGeneric( true );
		declaredProperty.setReturnedClassName( attribute.getMember().getType().getName() );
		return declaredProperty;
	}

	private Component createDeclaredIdentifierMapper(Component identifierMapper, KeyMapping idMapping) {
		final java.util.List<Property> declaredProperties = new java.util.ArrayList<>();
		for ( Property property : identifierMapper.getProperties() ) {
			if ( declaresAttribute( property.getName(), idMapping ) ) {
				declaredProperties.add( property.copyForDeclarationView() );
			}
		}
		return identifierMapper.copyForDeclaration( declaredProperties );
	}

	private boolean declaresKeyAttribute(KeyMapping keyMapping) {
		final boolean[] declaresAttribute = new boolean[1];
		keyMapping.forEachAttribute( (index, attribute) -> {
			if ( declaresAttribute( attribute ) ) {
				declaresAttribute[0] = true;
			}
		} );
		return declaresAttribute[0];
	}

	private boolean declaresAttribute(String attributeName, KeyMapping keyMapping) {
		final boolean[] declaresAttribute = new boolean[1];
		keyMapping.forEachAttribute( (index, attribute) -> {
			if ( attributeName.equals( attribute.getName() ) && declaresAttribute( attribute ) ) {
				declaresAttribute[0] = true;
			}
		} );
		return declaresAttribute[0];
	}

	private boolean declaresAttribute(org.hibernate.boot.mapping.internal.categorize.AttributeMetadataImplementor attribute) {
		return attribute != null
			&& attribute.getMember()
					.getDeclaringType()
					.getClassName()
					.equals( getManagedType().getClassDetails().getClassName() );
	}

	private boolean declaresProperty(Property property) {
		final var memberDetails = property.getMemberDetails();
		return memberDetails != null
			&& memberDetails.getDeclaringType()
					.getClassName()
					.equals( getManagedType().getClassDetails().getClassName() );
	}

	private Property prepareDeclaredIdentifierProperty(Property identifierProperty) {
		final AttributeMetadataImplementor attribute = getManagedType().findAttribute( identifierProperty.getName() );
		if ( !isUnresolvedGenericAttribute( attribute ) ) {
			return identifierProperty;
		}

		final MemberDetails member = attribute.getMember();
		Value declaredValue = identifierProperty.getValue().copy();
		if ( declaredValue instanceof Component component ) {
			component.setComponentClassDetails( member.getType().determineRawClass() );
			final Class<?> componentClass = component.getComponentClass();
			if ( componentClass == Object.class ) {
				component.clearProperties();
			}
			else {
				final var propertyAccessStrategyResolver =
						getBindingContext().getServiceRegistry().requireService( PropertyAccessStrategyResolver.class );
				component.removePropertiesIf( property -> {
					try {
						property.getGetter( componentClass, propertyAccessStrategyResolver,
							getBindingContext().getServiceRegistry().requireService( PropertyAccessorService.class ) );
						return false;
					}
					catch (PropertyNotFoundException e) {
						return true;
					}
				} );
			}
		}
		else if ( identifierProperty.getValue() instanceof BasicValue basicValue ) {
			declaredValue = genericBasicValue( basicValue );
		}
		final Property declaredProperty = identifierProperty.copyForDeclaration( declaredValue );
		declaredProperty.setGeneric( true );
		declaredProperty.setReturnedClassName( member.getType().getName() );
		return declaredProperty;
	}

	private boolean applyMappedSuperclassProperty(
			Property property,
			PersistentClass entityBinding,
			Join secondaryTableJoin) {
		final Property identifierProperty = entityBinding.getDeclaredIdentifierProperty();
		if ( identifierProperty != null && property.getName().equals( identifierProperty.getName() ) ) {
			throw new MappingException( "Property '" + property.getName()
					+ "' is inherited from mapped superclass '" + getManagedType().getClassDetails().getName()
					+ "' and may not be remapped as identifier property in entity '"
					+ entityBinding.getEntityName() + "'" );
		}
		if ( hasDeclaredProperty( entityBinding, property.getName() ) ) {
			return false;
		}

		final var attribute = getManagedType().findAttribute( property.getName() );
		if ( isTimeZoneStorageAttribute( attribute ) && !hasDeclaredProperty( binding, property.getName() ) ) {
			// Naming requires a concrete table. The declaration reuses finalized names
			// from an applied use, without replaying either naming strategy.
			binding.addDeclaredProperty( property.copyForDeclarationView() );
		}
		addGenericDeclaredPropertyIfNeeded( property );
		shareGenericRelationalDeclaration( property, entityBinding, secondaryTableJoin );
		if ( secondaryTableJoin == null ) {
			entityBinding.addMappedSuperclassProperty( property );
		}
		else {
			secondaryTableJoin.addMappedSuperclassProperty( property );
		}
		return true;
	}

	private void shareGenericRelationalDeclaration(
			Property property,
			PersistentClass entityBinding,
			Join secondaryTableJoin
	) {
		final var attribute = getManagedType().findAttribute( property.getName() );
		if ( getSuperEntityBinder() == null || secondaryTableJoin != null
				|| !isUnresolvedGenericAttribute( attribute )
				|| !( property.getValue() instanceof BasicValue application )
				|| application.getColumnSpan() != 1 || application.isVersion() || application.hasFormula() ) {
			return;
		}
		// An entity ancestor fixes the hierarchy for this mapped-superclass
		// declaration. Its siblings share this declaration, without introducing
		// a persistent attribute on the entity ancestor itself.
		for ( var declarationProperty : binding.getDeclaredProperties() ) {
			if ( property.getName().equals( declarationProperty.getName() ) ) {
				var declaration = (BasicValue) declarationProperty.getValue();
				if ( getBindingState().getBasicValueResolutionDetails( declaration ) == null ) {
					declaration = application.copy();
					declaration.setAbstractGenericApplication( true );
					final boolean registered = declaration.getRegisteredCustomTypeDomainName() != null;
					declaration.clearRegisteredCustomType();
					declaration.setTypeUsingReflection(
							getManagedType().getClassDetails().getName(),
							property.getName(),
							getBindingState().getMetadataBuildingContext().getServiceComponents().getClassLoaderService()
					);
					final var source = BasicValueSource.attribute(
							attribute.getMember(),
							attribute.getMember().getType(),
							getBindingContext()
					);
					declaration.setImplicitSourceJavaType( source.sourceJavaType() );
					final var details = getBindingState().getBasicValueResolutionDetails( application )
							.copyForDeclaration( declaration, source );
					if ( source.conversion() == null && details.getExplicitCustomType() == null
							&& details.getExplicitTypeName() == null
							&& getBindingState().getMetadataBuildingContext().getMetadataCollector().getConverterRegistry()
									.getAttributeConverterAutoApplyHandler() instanceof AttributeConverterManager converters ) {
						final var converter = converters.findAutoApplyConverterForAttribute(
								attribute.getMember(),
								source.rawJavaType(),
								getBindingState().getMetadataBuildingContext()
						);
						declaration.setJpaAttributeConverterDescriptor( converter );
						details.setAttributeConverterDescriptor( converter );
					}
					if ( registered ) {
						details.setTypeParameters( Map.of() );
					}
					if ( details.getAttributeConverterDescriptor() == null && details.getExplicitTypeName() == null
							&& declaration.getExplicitCustomType() == null ) {
						BasicValueSourceBinder.bindCustomType(
								source,
								declarationProperty,
								declaration,
								getOptions(),
								getBindingState(),
								getBindingContext()
						);
					}
					declarationProperty.setValue( declaration );
					getBindingState().addBasicValueResolutionDetails( details );
					getBindingState().addAttributeValueResolution( AttributeBindingPhase.valueResolution(
							details,
							getBindingState().getMetadataBuildingContext().getServiceComponents(),
							getBindingState().getMappingResolutionState(),
							getBindingState().getMetadataBuildingContext()
					) );
				}
				application.setTypeUsingReflection(
						entityBinding.getClassName(),
						property.getName(),
						getBindingState().getMetadataBuildingContext().getServiceComponents().getClassLoaderService()
				);
				application.setRelationalDeclaration( declaration, entityBinding.getRootClass().getEntityName() );
				application.setAbstractGenericApplication( Boolean.TRUE.equals( entityBinding.isAbstract() ) );
				getBindingState().getBasicValueResolutionDetails( application ).setRelationalDetails(
						getBindingState().getBasicValueResolutionDetails( declaration )
				);
				return;
			}
		}
	}

	private void addGenericDeclaredPropertyIfNeeded(Property property) {
		final AttributeMetadataImplementor attribute = getManagedType().findAttribute( property.getName() );
		if ( !isUnresolvedGenericAttribute( attribute )
				|| !supportsGenericDeclaredProperty( attribute )
				|| hasDeclaredProperty( binding, property.getName() ) ) {
			return;
		}

		Value genericValue = property.getValue().copy();
		if ( genericValue instanceof ToOne toOne ) {
			toOne.setReferencedEntityName( attribute.getMember().getType().getName() );
			toOne.setTypeName( attribute.getMember().getType().getName() );
		}
		else if ( genericValue instanceof Component component ) {
			final var metadataCollector = getBindingState().getMetadataBuildingContext().getMetadataCollector();
			final var genericComponentClass = attribute.getMember().getType().determineRawClass().toJavaClass();
			var genericComponent = metadataCollector.getGenericComponent( genericComponentClass );
			if ( genericComponent == null ) {
				genericComponent = genericComponentCopy(
						component,
						attribute.getMember(),
						getBindingState().getMetadataBuildingContext(),
						false
				);
				metadataCollector.registerGenericComponent( genericComponent );
			}
			genericValue = genericComponent;
		}
		else if ( property.getValue() instanceof BasicValue basicValue ) {
			genericValue = genericBasicValue( basicValue );
		}
		final Property genericProperty = property.copyForDeclaration( genericValue );
		genericProperty.setGeneric( true );
		genericProperty.setGenericSpecialization( false );
		genericProperty.setReturnedClassName( attribute.getMember().getType().getName() );
		binding.addDeclaredProperty( genericProperty );
	}

	private boolean supportsGenericDeclaredProperty(AttributeMetadataImplementor attribute) {
		return attribute.getNature() == org.hibernate.boot.models.AttributeNature.TO_ONE
			|| attribute.getNature() == org.hibernate.boot.models.AttributeNature.EMBEDDED
			|| attribute.getNature() == org.hibernate.boot.models.AttributeNature.BASIC
			|| attribute.getNature() == org.hibernate.boot.models.AttributeNature.ELEMENT_COLLECTION
			|| attribute.getNature() == org.hibernate.boot.models.AttributeNature.MANY_TO_MANY
			|| attribute.getNature() == org.hibernate.boot.models.AttributeNature.ONE_TO_MANY
			|| attribute.getNature() == org.hibernate.boot.models.AttributeNature.MANY_TO_ANY;
	}

	private BasicValue genericBasicValue(BasicValue source) {
		final BasicValue basicValue = BasicValue.unregistered( getBindingState().getMetadataBuildingContext(), source.getColumnContainer() );
		basicValue.setTable( source.getColumnContainer() );
		basicValue.setTypeName( Object.class.getName() );
		for ( int i = 0; i < source.getSelectables().size(); i++ ) {
			final var selectable = source.getSelectables().get( i );
			if ( selectable instanceof org.hibernate.mapping.Column column ) {
				basicValue.addColumn( column.clone(), source.isColumnInsertable( i ), source.isColumnUpdateable( i ) );
			}
			else if ( selectable instanceof org.hibernate.mapping.Formula formula ) {
				basicValue.addFormula( new org.hibernate.mapping.Formula( formula.getFormula() ) );
			}
		}
		final BasicValueSource valueSource = BasicValueSource.genericDeclaration();
		basicValue.setImplicitSourceJavaType( valueSource.sourceJavaType() );
		final var details = BasicValueResolutionDetails.create(
				basicValue,
				valueSource
		);
		BasicValueResolutionBuilder.applyResolution(
				details,
				getBindingState().getMetadataBuildingContext().getServiceComponents(),
				getBindingState().getMappingResolutionState()
		);
		return basicValue;
	}

	private boolean isTimeZoneStorageAttribute(AttributeMetadataImplementor attribute) {
		return attribute != null && org.hibernate.boot.model.internal.TimeZoneStorageHelper.resolveTimeZoneStorageCompositeUserType(
				attribute.getMember(), attribute.getMember().getType().determineRawClass(),
				getBindingState().getMetadataBuildingContext() ) != null;
	}

	private boolean isUnresolvedGenericAttribute(AttributeMetadataImplementor attributeMetadata) {
		if ( attributeMetadata == null ) {
			return false;
		}
		if ( !isGenericBridgeAttribute( attributeMetadata ) ) {
			return false;
		}
		return memberTypeUsesTypeVariable( attributeMetadata );
	}

	private boolean isGenericBridgeAttribute(AttributeMetadataImplementor attributeMetadata) {
		return attributeMetadata.getNature() == org.hibernate.boot.models.AttributeNature.TO_ONE
			|| attributeMetadata.getNature() == org.hibernate.boot.models.AttributeNature.EMBEDDED
			|| attributeMetadata.getNature() == org.hibernate.boot.models.AttributeNature.BASIC
			|| attributeMetadata.getNature() == org.hibernate.boot.models.AttributeNature.ELEMENT_COLLECTION
			|| attributeMetadata.getNature() == org.hibernate.boot.models.AttributeNature.MANY_TO_MANY
			|| attributeMetadata.getNature() == org.hibernate.boot.models.AttributeNature.ONE_TO_MANY
			|| attributeMetadata.getNature() == org.hibernate.boot.models.AttributeNature.MANY_TO_ANY;
	}

	private boolean hasDeclaredProperty(PersistentClass entityBinding, String propertyName) {
		for ( var declaredProperty : entityBinding.getDeclaredProperties() ) {
			if ( propertyName.equals( declaredProperty.getName() ) ) {
				return true;
			}
		}
		return false;
	}

	private boolean hasDeclaredProperty(MappedSuperclass mappedSuperclass, String propertyName) {
		for ( var declaredProperty : mappedSuperclass.getDeclaredProperties() ) {
			if ( propertyName.equals( declaredProperty.getName() ) ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public Table getTable() {
		final var superEntityBinder = getSuperEntityBinder();
		if ( superEntityBinder != null ) {
			return superEntityBinder.getTypeBinding().getTable();
		}

		final var rootEntityBinder = (EntityTypeBinder) getBindingState().getTypeBinder(
				getManagedType().getHierarchy().getRoot().getClassDetails()
		);
		return rootEntityBinder == null ? null : rootEntityBinder.getTypeBinding().getTable();
	}

	@Override
	public EntityTypeMetadataImpl findSuperEntity() {
		if ( getSuperType() != null ) {
			final var superTypeBinder = getBindingState().getSuperTypeBinder( getManagedType().getClassDetails() );
			return superTypeBinder.findSuperEntity();
		}
		return null;
	}
}
