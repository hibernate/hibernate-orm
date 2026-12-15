package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.boot.model.naming.spi.MapKeyJoinColumnNamingInput;
import org.hibernate.boot.model.naming.internal.ImplicitNamingHelper;
import org.hibernate.boot.mapping.internal.context.BindingOptionsImpl;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.AnnotationException;
import org.hibernate.MappingException;
import org.hibernate.annotations.MapKeyCompositeType;
import org.hibernate.annotations.MapKeyFormula;
import org.hibernate.mapping.Formula;
import org.hibernate.boot.model.naming.spi.ListIndexColumnNamingInput;
import org.hibernate.boot.model.naming.spi.MapKeyColumnNamingInput;
import org.hibernate.boot.model.naming.internal.ImplicitNamingContextImpl;
import org.hibernate.boot.mapping.internal.materialize.EmbeddableMappingMaterializer;
import org.hibernate.boot.mapping.internal.model.CollectionValueIntent;
import org.hibernate.boot.mapping.internal.model.EmbeddedValueIntent;
import org.hibernate.boot.mapping.internal.model.ToOneValueIntent;
import org.hibernate.boot.mapping.internal.model.ValueIntent;
import org.hibernate.boot.mapping.internal.sources.BasicValueSource;
import org.hibernate.boot.mapping.internal.sources.ColumnSource;
import org.hibernate.boot.mapping.internal.sources.CollectionSource;
import org.hibernate.boot.mapping.internal.sources.ComponentSource;
import org.hibernate.boot.mapping.internal.context.BindingContext;
import org.hibernate.boot.mapping.internal.context.BindingOptions;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.categorize.AbstractIdentifiableTypeMetadata;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.CheckConstraint;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DependantBasicValue;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.MappingHelper;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.ColumnContainer;
import org.hibernate.mapping.Value;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.TypeDetails;
import org.hibernate.models.ModelsException;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.usertype.CompositeUserType;

import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.annotation.Nullable;

/// Binds synthetic collection index values such as list indexes and map keys.
///
/// Collection index binding is split between immediate work and deferred work.
/// Synthetic list indexes and basic map keys can be created while binding the
/// collection member.  Property-derived map keys, especially `@MapKey(name)` on
/// entity-valued elements, need the element type's members to exist first and are
/// completed in the collection-index phase from [PropertyMapKeyBinding].
///
/// @since 9.0
/// @author Steve Ebersole
class CollectionIndexBinder {
	static void bindListIndex(
			CollectionSource source,
			IndexedCollection collection,
			ColumnContainer table,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		final BasicValue index = BasicValue.unregistered( bindingState.getMetadataBuildingContext(), table );
		index.setTable( table );
		final var resolutionInput = BasicValueSourceBinder.bindBasicValue(
				BasicValueSource.listIndex( source.member() ),
				null,
				index,
				bindingOptions,
				bindingState,
				bindingContext
		);
			bindingState.addAttributeValueResolution( AttributeBindingPhase.valueResolution(
					resolutionInput,
					bindingState.getMetadataBuildingContext().getServiceComponents(),
					bindingState.getMappingResolutionState(),
					bindingState.getMetadataBuildingContext()
			) );

		final org.hibernate.mapping.Column indexColumn = ColumnBinder.bindColumnWithNameBinding( table,
				ColumnSource.from( source.orderColumn() ),
				() -> implicitListIndexColumnName( collection, bindingState ),
				false,
				true, 255, 0, 0, bindingOptions, bindingState
		);
		indexColumn.addCheckConstraint( new CheckConstraint(
				null,
				indexColumn.getQuotedName( bindingState.getDatabase().getDialect() )
						+ ">=" + effectiveListIndexBase( source )
		) );
		table.addColumn( indexColumn );
		if ( collection.isInverse() ) {
			if ( source.orderColumn() != null && !source.orderColumn().nullable() ) {
				throw new AnnotationException(
						"Association '" + source.member().resolveAttributeName()
								+ "' is 'mappedBy' another entity and may not specify '@OrderColumn(nullable=false)'"
				);
			}
			indexColumn.setNullable( true );
			final org.hibernate.mapping.Column tableColumn = table.getColumn( indexColumn );
			if ( tableColumn != null ) {
				tableColumn.setNullable( true );
			}
		}
		index.addColumn(
				indexColumn,
				source.orderColumn() == null || source.orderColumn().insertable(),
				source.orderColumn() == null || source.orderColumn().updatable()
		);
		collection.setIndex( index );
	}

	/// Retain enclosing embeddable segments while excluding the entity role prefix.
	private static String collectionAttributePath(org.hibernate.mapping.Collection collection) {
		return collection.getRole().substring( collection.getOwnerEntityName().length() + 1 );
	}

	private static int effectiveListIndexBase(CollectionSource source) {
		final var listIndexBase = source.listIndexBase();
		return listIndexBase == null ? 0 : listIndexBase.value();
	}

	private static String implicitListIndexColumnName(IndexedCollection collection, BindingState bindingState) {
		return ImplicitNamingHelper.columnName( bindingState.getMetadataBuildingContext()
				.getBuildingPlan()
				.getImplicitNamingStrategy()
				.determineListIndexColumnName( new ListIndexColumnNamingInput( collectionAttributePath( collection ) ), ImplicitNamingContextImpl.forPhysicalNaming( bindingState.getMetadataBuildingContext() ) ), "ListIndexColumn" );
	}

	static void bindMapKey(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		bindMapKey(
				ownerType,
				ownerBinding,
				source,
				collection,
				table,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext,
				null,
				false
		);
	}

	static void bindMapKey(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext,
			@Nullable CollectionValueIntent collectionValueIntent) {
		bindMapKey(
				ownerType,
				ownerBinding,
				source,
				collection,
				table,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext,
				collectionValueIntent,
				false
		);
	}

	static void bindMapKey(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext,
			boolean nullableMapKey) {
		bindMapKey(
				ownerType,
				ownerBinding,
				source,
				collection,
				table,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext,
				null,
				nullableMapKey
		);
	}

	static void bindMapKey(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext,
			@Nullable CollectionValueIntent collectionValueIntent,
			boolean nullableMapKey) {
		final ValueIntent indexIntent =
				collectionValueIntent == null ? null : collectionValueIntent.indexIntent();
		final TypeDetails indexType = source.mapKeyType();
		final MapKey mapKey = source.mapKey();
		if ( mapKey != null ) {
			bindPropertyMapKey( source, collection, source.mapKeyName(), bindingState );
			return;
		}
		if ( !source.mapKeyJoinColumns().isEmpty() || indexIntent instanceof ToOneValueIntent ) {
			bindEntityMapKey( source, indexType, collection, table, bindingState );
			return;
		}
		if ( indexIntent == null && isEntityMapKey( source, bindingState ) ) {
			bindEntityMapKey( source, collection, table, bindingState );
			return;
		}
		final EmbeddedValueIntent embeddedValueIntent =
				indexIntent instanceof EmbeddedValueIntent intent ? intent : null;
		final ComponentMapKey componentMapKey =
				resolveComponentMapKey( source, embeddedValueIntent, bindingState, bindingContext );
		if ( componentMapKey != null ) {
			bindComponentMapKey(
					ownerType,
					ownerBinding,
					source,
					collection,
					table,
					componentMapKey,
					embeddedValueIntent,
					nullableMapKey,
					modelBinders,
					bindingOptions,
					bindingState,
					bindingContext
			);
			return;
		}
		bindBasicMapKey(
				source,
				indexType,
				collection,
				table,
				bindingOptions,
				bindingState,
				bindingContext,
				nullableMapKey
		);
	}

	private record ComponentMapKey(
			ClassDetails componentType,
			Class<? extends CompositeUserType<?>> compositeUserTypeClass,
			CompositeUserType<?> compositeUserType) {
	}

	private static ComponentMapKey resolveComponentMapKey(
			CollectionSource source,
			@Nullable EmbeddedValueIntent embeddedValueIntent,
			BindingState bindingState,
			BindingContext bindingContext) {
		if ( source.mapKeyType() == null ) {
			return null;
		}

		final MapKeyCompositeType mapKeyCompositeType =
				source.member().getDirectAnnotationUsage( MapKeyCompositeType.class );
		if ( mapKeyCompositeType != null ) {
			final CompositeUserType<?> compositeUserType = instantiateCompositeUserType(
					mapKeyCompositeType.value(),
					bindingContext
			);
			return new ComponentMapKey(
					bindingContext.getClassDetailsRegistry()
							.resolveClassDetails( compositeUserType.embeddable().getName() ),
					mapKeyCompositeType.value(),
					compositeUserType
			);
		}

		final Class<?> mapKeyJavaType = source.mapKeyType().determineRawClass().toJavaClass();
		final Class<? extends CompositeUserType<?>> registeredCompositeUserType =
				bindingState.findRegisteredCompositeUserType( mapKeyJavaType );
		if ( registeredCompositeUserType != null ) {
			final CompositeUserType<?> compositeUserType = instantiateCompositeUserType(
					registeredCompositeUserType,
					bindingContext
			);
			return new ComponentMapKey(
					bindingContext.getClassDetailsRegistry()
							.resolveClassDetails( compositeUserType.embeddable().getName() ),
					registeredCompositeUserType,
					compositeUserType
			);
		}

		if ( embeddedValueIntent != null ) {
			return new ComponentMapKey(
					embeddedValueIntent.memberType().determineRawClass(),
					null,
					null
			);
		}

		final ClassDetails mapKeyType = source.mapKeyType().determineRawClass();
		if ( mapKeyType.hasDirectAnnotationUsage( jakarta.persistence.Embeddable.class ) ) {
			return new ComponentMapKey( mapKeyType, null, null );
		}

		return null;
	}

	private static CompositeUserType<?> instantiateCompositeUserType(
			Class<? extends CompositeUserType<?>> compositeUserTypeClass,
			BindingContext bindingContext) {
		return MappingHelper.createCompositeUserType(
				compositeUserTypeClass,
				bindingContext.getManagedBeanRegistry(),
				bindingContext.getBuildingPlan().isAllowExtensionsInCdi()
		);
	}

	private static void bindComponentMapKey(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			CollectionSource collectionSource,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			ComponentMapKey componentMapKey,
			@Nullable EmbeddedValueIntent embeddedValueIntent,
			boolean nullableColumns,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		final ComponentSource source = ComponentSource.mapKey(
				collectionSource.member(),
				embeddedValueIntent == null
						? org.hibernate.models.spi.TypeDetails.classType( componentMapKey.componentType() )
						: embeddedValueIntent.memberType(),
				ownerType.getAccessType(),
				bindingContext
		);
		final Component component =
				new EmbeddableMappingMaterializer( bindingState ).createMapKeyComponent(
						source,
						collection,
						table
				);
		if ( !(ownerType instanceof EntityTypeMetadataImpl) ) {
			component.setMappingRole( null );
		}
		if ( componentMapKey.compositeUserTypeClass() != null ) {
			component.setCompositeUserType( componentMapKey.compositeUserType() );
		}

		final ComponentBinder componentBinder =
				new ComponentBinder( modelBinders, bindingState, bindingOptions, bindingContext );
		if ( componentMapKey.compositeUserTypeClass() == null
				&& embeddedValueIntent != null
				&& embeddedValueIntent.valueMetadata() != null ) {
			final var contribution = new EmbeddableMappingMaterializer( bindingState ).createContribution(
					source,
					embeddedValueIntent.valueMetadata(),
					bindingContext
			);
			componentBinder.bindBasicProperties(
					ownerType,
					ownerBinding,
					source,
					component,
					table,
					(ignored, column) -> table.addColumn( column ),
					false,
					nullableColumns,
					true,
					true,
					contribution
			);
		}
		else {
			componentBinder.bindBasicProperties(
					ownerType,
					ownerBinding,
					source,
					component,
					table,
					(ignored, column) -> table.addColumn( column ),
					false,
					nullableColumns,
					true
			);
		}
		if ( nullableColumns ) {
			for ( var column : component.getColumns() ) {
				column.setNullable( true );
			}
		}
		collection.setIndex( component );
	}

	private static boolean isEntityMapKey(CollectionSource source, BindingState bindingState) {
		return resolveEntityMapKeyBinder( source, null, bindingState ) != null;
	}

	private static void bindPropertyMapKey(
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			String mapKeyName,
			BindingState bindingState) {
		if ( mapKeyName.isEmpty() ) {
			bindImplicitPropertyMapKey( source, collection, bindingState );
			return;
		}
		final ManagedTypeBinder elementTypeBinder = bindingState.getTypeBinder(
				source.elementType().determineRawClass()
		);
		if ( elementTypeBinder instanceof EntityTypeBinder entityTypeBinder ) {
			bindingState.addPropertyMapKeyBinding( new PropertyMapKeyBinding(
					collection,
					entityTypeBinder,
					mapKeyName
			) );
			return;
		}

		final Property targetProperty = resolveComponentMapKeyProperty( source, collection, mapKeyName );
		bindPropertyMapKeyValue( collection, targetProperty.getValue(), mapKeyName, bindingState );
	}

	static void bindPropertyMapKey(
			PropertyMapKeyBinding propertyMapKeyBinding,
			BindingState bindingState) {
		final Property targetProperty = resolveEntityMapKeyProperty( propertyMapKeyBinding );
		final org.hibernate.mapping.Map collection = propertyMapKeyBinding.collection();
		bindPropertyMapKeyValue( collection, targetProperty.getValue(), propertyMapKeyBinding.propertyName(), bindingState );
	}

	static void bindPropertyMapKeyValue(
			org.hibernate.mapping.Map collection,
		Value targetPropertyValue,
		String propertyName,
		BindingState bindingState) {
		collection.setIndex( createPropertyMapKeyValue( collection, targetPropertyValue, bindingState ) );
		collection.setMapKeyPropertyName( propertyName );
		collection.setHasMapKeyProperty( true );
	}

	private static void bindImplicitPropertyMapKey(
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			BindingState bindingState) {
		final ManagedTypeBinder elementTypeBinder = bindingState.getTypeBinder(
				source.elementType().determineRawClass()
		);
		if ( !( elementTypeBinder instanceof EntityTypeBinder entityTypeBinder ) ) {
			throw new MappingException(
					"Implicit @MapKey requires an entity-valued map element whose identifier can be used as the map key - "
							+ collection.getRole()
			);
		}
		collection.setIndex( createPropertyMapKeyValue(
				collection,
				entityTypeBinder.getTypeBinding().getIdentifier(),
				bindingState
		) );
		collection.setMapKeyPropertyName( null );
		collection.setHasMapKeyProperty( true );
	}

	private static Property resolveEntityMapKeyProperty(PropertyMapKeyBinding propertyMapKeyBinding) {
		if ( propertyMapKeyBinding.propertyName().contains( "." ) ) {
			return resolvePropertyPath(
					propertyMapKeyBinding.elementTypeBinder().getTypeBinding(),
					propertyMapKeyBinding.propertyName()
			);
		}
		final Property identifierProperty = propertyMapKeyBinding.elementTypeBinder().getTypeBinding()
				.getIdentifierProperty();
		if ( identifierProperty != null && identifierProperty.getName().equals( propertyMapKeyBinding.propertyName() ) ) {
			return identifierProperty;
		}
		return propertyMapKeyBinding.elementTypeBinder().getTypeBinding()
				.getProperty( propertyMapKeyBinding.propertyName() );
	}

	private static Property resolveComponentMapKeyProperty(
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			String mapKeyName) {
		if ( collection.getElement() instanceof Component component ) {
			return mapKeyName.contains( "." )
					? resolvePropertyPath( component, mapKeyName )
					: component.getProperty( mapKeyName );
		}
		throw new MappingException(
				"Could not resolve property-based map key element - "
						+ source.elementType().determineRawClass().getClassName()
		);
	}

	static Property resolvePropertyPath(PersistentClass typeBinding, String propertyPath) {
		final int separator = propertyPath.indexOf( '.' );
		if ( separator < 0 ) {
			final Property identifierProperty = typeBinding.getIdentifierProperty();
			if ( identifierProperty != null && identifierProperty.getName().equals( propertyPath ) ) {
				return identifierProperty;
			}
			return typeBinding.getProperty( propertyPath );
		}

		final String firstSegment = propertyPath.substring( 0, separator );
		final Property firstProperty = resolvePropertyPath( typeBinding, firstSegment );
		return resolvePropertyPath( firstProperty.getValue(), propertyPath.substring( separator + 1 ) );
	}

	private static Property resolvePropertyPath(Component component, String propertyPath) {
		return resolvePropertyPath( (Value) component, propertyPath );
	}

	private static Property resolvePropertyPath(Value value, String propertyPath) {
		if ( !( value instanceof Component component ) ) {
			throw new MappingException(
					"Could not resolve nested @MapKey property path `" + propertyPath + "` from non-component value"
			);
		}

		final int separator = propertyPath.indexOf( '.' );
		final String firstSegment = separator < 0 ? propertyPath : propertyPath.substring( 0, separator );
		final Property property = component.getProperty( firstSegment );
		return separator < 0
				? property
				: resolvePropertyPath( property.getValue(), propertyPath.substring( separator + 1 ) );
	}

	static Value createPropertyMapKeyValue(
			org.hibernate.mapping.Map collection,
			Value targetPropertyValue,
			BindingState bindingState) {
		return createPropertyMapKeyValue(
				collection,
				targetPropertyValue,
				bindingState,
				MappingRole.collection( collection.getRole() ).append( MappingRole.PartKind.INDEX )
		);
	}

	private static Value createPropertyMapKeyValue(
			org.hibernate.mapping.Map collection,
			Value targetPropertyValue,
			BindingState bindingState,
			MappingRole mappingRole) {
		if ( targetPropertyValue instanceof BasicValue basicValue ) {
			final DependantBasicValue index = new DependantBasicValue(
					bindingState.getMetadataBuildingContext(),
					basicValue.getColumnContainer(),
					basicValue,
						false,
						false
				);
			for ( Column column : basicValue.getColumns() ) {
				index.addColumn( column.clone(), false, false );
			}
			bindingState.addPostAttributeValueResolution(
					() -> index.applyReferencedResolution( bindingState.getMappingResolutionState() )
			);
			index.setMappingRole( mappingRole );
			return index;
		}
		if ( targetPropertyValue instanceof ManyToOne manyToOne ) {
			final ManyToOne index = new ManyToOne(
					bindingState.getMetadataBuildingContext(),
					manyToOne.getColumnContainer()
			);
			index.setReferencedEntityName( manyToOne.getReferencedEntityName() );
			index.setReferenceToPrimaryKey( manyToOne.isReferenceToPrimaryKey() );
			index.setReferencedPropertyName( manyToOne.getReferencedPropertyName() );
			index.setTypeName( manyToOne.getTypeName() );
			index.setTypeUsingReflection(
					collection.getOwner().getClassName(),
					collection.getRole().substring( collection.getRole().lastIndexOf( '.' ) + 1 ),
					bindingState.getClassLoaderService()
			);
			if ( manyToOne.isLogicalOneToOne() ) {
				index.markAsLogicalOneToOne();
			}
			for ( Column column : manyToOne.getColumns() ) {
				index.addColumn( column.clone(), false, false );
			}
			// The copied columns already have the source association's property order.
			index.setSorted( manyToOne.isSorted() );
			index.setMappingRole( mappingRole );
			return index;
		}
		if ( targetPropertyValue instanceof Component component ) {
			final Component index = new Component( bindingState.getMetadataBuildingContext(), collection );
			index.setComponentClassDetails( component.getComponentClassDetails() );
			index.setFlattened( component.isFlattened() );
			index.setRoleName( component.getRoleName() );
			index.setMappingRole( mappingRole );
			for ( Property property : component.getProperties() ) {
				final MappingRole propertyRole = mappingRole.appendAttribute( property.getName() );
				final Property copy = property.copyForApplication(
						propertyRole,
						createPropertyMapKeyValue(
								collection,
								property.getValue(),
								bindingState,
								propertyRole
						)
				);
				copy.setInsertable( false );
				copy.setUpdatable( false );
				copy.setPersistentClass( collection.getOwner() );
				index.addProperty( copy );
			}
			index.completeShape();
			return index;
		}
		throw new UnsupportedOperationException(
				"@MapKey(name) is only implemented for basic, to-one, and component target properties - "
						+ collection.getRole()
		);
	}

	private static BasicValue.Resolution<?> requireResolution(BasicValue basicValue) {
		final BasicValue.Resolution<?> resolution = basicValue.getResolution();
		if ( resolution == null ) {
			throw new IllegalStateException( "BasicValue resolution has not been applied: " + basicValue );
		}
		return resolution;
	}

	private static Column copyColumn(ColumnContainer table, Column source, boolean unique) {
		final Column result = new Column( source.getPhysicalName() );
		result.setLength( source.getLength() );
		result.setPrecision( source.getPrecision() );
		result.setScale( source.getScale() );
		result.setSqlType( source.getSqlType() );
		result.setNullable( source.isNullable() );
		result.setUnique( unique );
		table.addColumn( result );
		final Column canonicalColumn = table.getColumn( result );
		final Column column = canonicalColumn == null ? result : canonicalColumn;
		column.setNullable( source.isNullable() );
		column.setUnique( unique );
		return column;
	}

	static void bindBasicMapKey(
			CollectionSource source,
			@Nullable TypeDetails indexType,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext,
			boolean nullableBasicMapKey) {
		final BasicValue index = BasicValue.unregistered( bindingState.getMetadataBuildingContext(), table );
		index.setTable( table );
		final var resolutionInput = BasicValueSourceBinder.bindBasicValue(
				BasicValueSource.mapKey(
						source.member(),
						indexType == null ? source.mapKeyType() : indexType,
						bindingContext
				),
				null,
				index,
				bindingOptions,
				bindingState,
				bindingContext
		);
			bindingState.addAttributeValueResolution( AttributeBindingPhase.valueResolution(
					resolutionInput,
					bindingState.getMetadataBuildingContext().getServiceComponents(),
					bindingState.getMappingResolutionState(),
					bindingState.getMetadataBuildingContext()
			) );

		final MapKeyFormula formula = source.member().getDirectAnnotationUsage( MapKeyFormula.class );
		if ( formula != null ) {
			index.addFormula( new Formula( formula.value() ) );
			collection.setIndex( index );
			return;
		}

		final org.hibernate.mapping.Column indexColumn = ColumnBinder.bindColumnWithNameBinding( table,
				ColumnSource.from( source.mapKeyColumn() ),
				() -> implicitMapKeyColumnName( collection, bindingState ),
				false,
				false, 255, 0, 0, bindingOptions, bindingState
		);
		if ( nullableBasicMapKey ) {
			indexColumn.setNullable( true );
		}
		table.addColumn( indexColumn );
		index.addColumn(
				indexColumn,
				source.mapKeyColumn() == null || source.mapKeyColumn().insertable(),
				source.mapKeyColumn() == null || source.mapKeyColumn().updatable()
		);
		collection.setIndex( index );
	}

	private static String implicitMapKeyColumnName(org.hibernate.mapping.Map collection, BindingState bindingState) {
		return ImplicitNamingHelper.columnName( bindingState.getMetadataBuildingContext()
				.getBuildingPlan()
				.getImplicitNamingStrategy()
				.determineMapKeyColumnName( new MapKeyColumnNamingInput( collectionAttributePath( collection ) ), ImplicitNamingContextImpl.forPhysicalNaming( bindingState.getMetadataBuildingContext() ) ), "MapKeyColumn" );
	}

	private static void bindEntityMapKey(
			CollectionSource source,
			@Nullable TypeDetails indexType,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			BindingState bindingState) {
		bindEntityMapKey( source, indexType, collection, table, bindingState, false );
	}

	private static void bindEntityMapKey(
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			BindingState bindingState) {
		bindEntityMapKey( source, null, collection, table, bindingState, false );
	}

	static void bindNullableEntityMapKey(
			CollectionSource source,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			BindingState bindingState) {
		bindEntityMapKey( source, null, collection, table, bindingState, true );
	}

	private static void bindEntityMapKey(
			CollectionSource source,
			@Nullable TypeDetails indexType,
			org.hibernate.mapping.Map collection,
			ColumnContainer table,
			BindingState bindingState,
			boolean nullableMapKey) {
		final EntityTypeBinder targetTypeBinder = resolveEntityMapKeyBinder( source, indexType, bindingState );
		if ( targetTypeBinder == null ) {
			throw new MappingException(
					"Could not resolve local type binding for entity-valued map key - "
							+ ( indexType == null ? source.mapKeyType() : indexType )
									.determineRawClass()
									.getClassName()
			);
		}

		final IdentifierBinding entityIdentifierBinding = bindingState.getIdentifierBinding(
				targetTypeBinder.getManagedType().getHierarchy().getRoot()
		);
		if ( entityIdentifierBinding == null ) {
			throw new MappingException(
					"Could not resolve identifier binding for entity-valued map key - "
							+ targetTypeBinder.getTypeBinding().getEntityName()
			);
		}

		final ManyToOne index = new ManyToOne( bindingState.getMetadataBuildingContext(), table );
		index.setReferencedEntityName( targetTypeBinder.getTypeBinding().getEntityName() );
		collection.setIndex( index );
		index.setTypeName( targetTypeBinder.getTypeBinding().getEntityName() );
		final Runnable completion = () -> {
			final boolean referenceToPrimaryKey = referencesPrimaryKey(
					source.mapKeyJoinColumns(),
					entityIdentifierBinding.columns(), bindingState
			);
			index.setReferenceToPrimaryKey( referenceToPrimaryKey );
			index.setTypeName( targetTypeBinder.getTypeBinding().getEntityName() );
			index.setTypeUsingReflection(
					collection.getOwner().getClassName(),
					source.member().resolveAttributeName(),
					bindingState.getClassLoaderService()
			);

			final List<MapKeyJoinColumn> orderedJoinColumns = referenceToPrimaryKey
					? orderMapKeyJoinColumns(
							source.mapKeyJoinColumns(),
							entityIdentifierBinding.columns(),
							collection.getRole(), bindingState
					)
					: source.mapKeyJoinColumns();
			final int columnCount = referenceToPrimaryKey ? entityIdentifierBinding.columns().size() : source.mapKeyJoinColumns().size();
			for ( int i = 0; i < columnCount; i++ ) {
				final MapKeyJoinColumn mapKeyJoinColumn = orderedJoinColumns.isEmpty() ? null : orderedJoinColumns.get( i );
				final Column targetColumn = referenceToPrimaryKey ? entityIdentifierBinding.columns().get( i ) : null;
				final String targetColumnName = referenceToPrimaryKey
						? targetColumn.getName()
						: mapKeyJoinColumn.referencedColumnName();

				final int position = i;
				final var implicitName = ImplicitNamingHelper.once(
						() -> bindingState.getMetadataBuildingContext().getBuildingPlan().getImplicitNamingStrategy()
								.determineMapKeyJoinColumnName(
										new MapKeyJoinColumnNamingInput(
												JoinColumnNaming.entity( collection.getOwner() ), JoinColumnNaming.entity( targetTypeBinder.getTypeBinding() ),
												collectionAttributePath( collection ),
												JoinColumnNaming.reference( targetTypeBinder.getTypeBinding(), targetTypeBinder.getTypeBinding().getTable(), entityIdentifierBinding.columns(),
														orderedJoinColumns.stream().map( MapKeyJoinColumn::referencedColumnName ).toList(), position, bindingState ), referenceToPrimaryKey ),
										JoinColumnNaming.context( bindingState ) ), "map-key join column" );
				final Column column = ColumnBinder.bindColumnWithNameBinding(
						table, ColumnSource.from( mapKeyJoinColumn ), implicitName, false, false, 255, 0, 0,
						new BindingOptionsImpl( bindingState.getMetadataBuildingContext() ), bindingState );
				if ( nullableMapKey ) {
					column.setNullable( true );
				}
				if ( targetColumn != null ) {
					applyReferencedColumnMetadata( column, targetColumn );
				}
				table.addColumn( column );
				index.addColumn(
						column,
						mapKeyJoinColumn == null || mapKeyJoinColumn.insertable(),
						mapKeyJoinColumn == null || mapKeyJoinColumn.updatable()
				);
			}
			if ( !referenceToPrimaryKey ) {
				bindingState.addAssociationTargetBinding( new AssociationTargetBinding(
						collection.getOwner(),
						index,
						targetTypeBinder,
						referencedColumnNames( source.mapKeyJoinColumns() ),
						collection.getRole()
				) );
			}
			bindingState.addForeignKeyBinding( new ForeignKeyBinding(
					collection.getOwner(),
					index,
					source.mapKeyForeignKeySource(),
					referenceToPrimaryKey ? List.of() : referencedColumnNames( source.mapKeyJoinColumns() )
			) );
		};
		if ( JoinColumnNaming.requiresDeferred( targetTypeBinder, source.mapKeyJoinColumns().stream().map( MapKeyJoinColumn::name ).toList(),
				source.mapKeyJoinColumns().stream().map( MapKeyJoinColumn::referencedColumnName ).toList(), bindingState ) ) {
			bindingState.addDeferredJoinColumnBinding( completion );
		}
		else {
			completion.run();
		}
	}

	private static EntityTypeBinder resolveEntityMapKeyBinder(
			CollectionSource source,
			@Nullable TypeDetails indexType,
			BindingState bindingState) {
		final TypeDetails mapKeyTypeDetails = indexType == null ? source.mapKeyType() : indexType;
		if ( mapKeyTypeDetails == null ) {
			return null;
		}

		final ClassDetails mapKeyType = mapKeyTypeDetails.determineRawClass();
		if ( bindingState.getTypeBinder( mapKeyType ) instanceof EntityTypeBinder entityTypeBinder ) {
			return entityTypeBinder;
		}

		final String mapKeyTypeName = mapKeyType.getName();
		final EntityTypeBinder[] result = new EntityTypeBinder[1];
		bindingState.forEachType( (typeName, typeBinder) -> {
			if ( result[0] == null
					&& typeBinder instanceof EntityTypeBinder entityTypeBinder
					&& typeName.equals( mapKeyTypeName ) ) {
				result[0] = entityTypeBinder;
			}
		} );
		return result[0];
	}

	private static void applyReferencedColumnMetadata(Column column, Column targetColumn) {
		column.setSqlType( targetColumn.getSqlType() );
		column.setSqlTypeCode( targetColumn.getSqlTypeCode() );
		column.setLength( targetColumn.getLength() );
		column.setPrecision( targetColumn.getPrecision() );
		column.setScale( targetColumn.getScale() );
		column.setArrayLength( targetColumn.getArrayLength() );
	}

	private static boolean referencesPrimaryKey(List<MapKeyJoinColumn> joinColumns, List<Column> targetColumns, BindingState state) {
		if ( joinColumns.isEmpty()
				|| joinColumns.stream().noneMatch( (joinColumn) -> !joinColumn.referencedColumnName().isEmpty() ) ) {
			return true;
		}
		if ( joinColumns.size() != targetColumns.size() ) {
			return false;
		}
		final ArrayList<Column> unmatchedTargetColumns = new ArrayList<>( targetColumns );
		for ( MapKeyJoinColumn joinColumn : joinColumns ) {
			final Column targetColumn = findTargetColumn( unmatchedTargetColumns, joinColumn.referencedColumnName(), state );
			if ( targetColumn == null ) {
				return false;
			}
			unmatchedTargetColumns.remove( targetColumn );
		}
		return unmatchedTargetColumns.isEmpty();
	}

	private static Column findTargetColumn(List<Column> targetColumns, String columnName, BindingState state) {
		for ( Column targetColumn : targetColumns ) {
			if ( state.getRelationalModelCorrespondences().columnNames().matches( targetColumn, state.getDatabase().toLogicalName( columnName ) ) ) {
				return targetColumn;
			}
		}
		return null;
	}

	private static List<String> referencedColumnNames(List<MapKeyJoinColumn> joinColumns) {
		final ArrayList<String> result = new ArrayList<>( joinColumns.size() );
		for ( MapKeyJoinColumn joinColumn : joinColumns ) {
			result.add( joinColumn.referencedColumnName() );
		}
		return result;
	}

	private static List<MapKeyJoinColumn> orderMapKeyJoinColumns(
			List<MapKeyJoinColumn> joinColumns,
			List<Column> targetColumns,
			String role, BindingState state) {
		if ( joinColumns.isEmpty() || joinColumns.stream().noneMatch( (joinColumn) -> !joinColumn.referencedColumnName().isEmpty() ) ) {
			return joinColumns;
		}

		final ArrayList<MapKeyJoinColumn> orderedJoinColumns = new ArrayList<>( targetColumns.size() );
		final ArrayList<MapKeyJoinColumn> unmatchedJoinColumns = new ArrayList<>( joinColumns );
		for ( Column targetColumn : targetColumns ) {
			final MapKeyJoinColumn joinColumn = findMapKeyJoinColumn( targetColumn, unmatchedJoinColumns, role, state );
			orderedJoinColumns.add( joinColumn );
			unmatchedJoinColumns.remove( joinColumn );
		}
		return orderedJoinColumns;
	}

	private static MapKeyJoinColumn findMapKeyJoinColumn(
			Column targetColumn,
			List<MapKeyJoinColumn> joinColumns,
			String role, BindingState state) {
		for ( MapKeyJoinColumn joinColumn : joinColumns ) {
			if ( state.getRelationalModelCorrespondences().columnNames().matches( targetColumn, state.getDatabase().toLogicalName( joinColumn.referencedColumnName() ) ) ) {
				return joinColumn;
			}
		}

		throw new ModelsException(
				"Unable to match map-key join column referencedColumnName to target identifier column `"
						+ targetColumn.getName() + "` - " + role
		);
	}
}
