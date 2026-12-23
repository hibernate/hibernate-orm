package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.boot.model.internal.TimeZoneStorageHelper;
import org.hibernate.mapping.MappingHelper;

import org.hibernate.boot.model.naming.spi.EmbeddableDiscriminatorColumnNamingInput;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

import org.hibernate.AnnotationException;
import org.hibernate.annotations.CompositeType;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.MappingException;
import org.hibernate.annotations.Collate;
import org.hibernate.annotations.EmbeddedTable;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.mapping.internal.context.MappingResolutionState;
import org.hibernate.boot.mapping.internal.materialize.BasicValueMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.BasicValueMappingMaterializer.MaterializedBasicValue;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionBuilder;
import org.hibernate.boot.mapping.internal.materialize.BasicValueResolutionDetails;
import org.hibernate.boot.mapping.internal.materialize.CollationMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.EmbeddableMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.PropertyMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.ToOneMaterializationHelper;
import org.hibernate.boot.mapping.internal.model.AggregateMappingIntent;
import org.hibernate.boot.mapping.internal.model.AnyValueIntent;
import org.hibernate.boot.mapping.internal.model.AppliedAttributeMapping;
import org.hibernate.boot.mapping.internal.model.AppliedEmbeddableMapping;
import org.hibernate.boot.mapping.internal.model.CollectionValueIntent;
import org.hibernate.boot.mapping.internal.model.CollationContribution;
import org.hibernate.boot.mapping.internal.model.ComponentMemberBinding;
import org.hibernate.boot.mapping.internal.model.EmbeddedValueIntent;
import org.hibernate.boot.mapping.internal.model.EmbeddableContribution;
import org.hibernate.boot.mapping.internal.model.ManagedTypeBinding;
import org.hibernate.boot.mapping.internal.model.ToOneValueIntent;
import org.hibernate.boot.mapping.internal.sources.BasicValueSource;
import org.hibernate.boot.mapping.internal.sources.ComponentSource;
import org.hibernate.boot.mapping.internal.sources.AnySource;
import org.hibernate.boot.mapping.internal.sources.ForeignKeySource;
import org.hibernate.boot.mapping.internal.sources.ToOneSource;
import org.hibernate.boot.mapping.internal.context.BindingContext;
import org.hibernate.boot.mapping.internal.context.BindingOptions;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.view.CollationContributionView;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.models.AnnotationPlacementException;
import org.hibernate.boot.models.AttributeNature;
import org.hibernate.boot.mapping.internal.categorize.AttributeMetadataImplementor;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.boot.mapping.internal.categorize.AbstractIdentifiableTypeMetadata;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.OneToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.ColumnContainer;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.TypeDetails;
import org.hibernate.boot.mapping.spi.MappingRole;

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;

import static org.hibernate.internal.util.StringHelper.isEmpty;

/// Shared support for binding component-valued mappings.
///
/// Components appear in several source roles: embedded attributes, embedded ids,
/// nested embeddables, and embeddable collection elements.  This binder walks the
/// component type's persistent members and applies path-aware column overrides,
/// association overrides, and converter overrides supplied by [ComponentSource].
///
/// Nested to-one associations are delegated back to [ToOneAttributeBinder] so
/// they participate in the same target-resolution, derived-identifier, and
/// foreign-key phases as top-level associations.
///
/// @since 9.0
/// @author Steve Ebersole
public class ComponentBinder {
	private final ModelBinders modelBinders;
	private final BindingState state;
	private final BindingOptions options;
	private final BindingContext context;
	private final EmbeddableMappingMaterializer embeddableMappingMaterializer;
	private final BasicValueMappingMaterializer basicValueMappingMaterializer;
	private final PropertyMappingMaterializer propertyMappingMaterializer;

	public ComponentBinder(
			ModelBinders modelBinders,
			BindingState state,
			BindingOptions options,
			BindingContext context) {
		this.modelBinders = modelBinders;
		this.state = state;
		this.options = options;
		this.context = context;
		this.embeddableMappingMaterializer = new EmbeddableMappingMaterializer( state );
		this.basicValueMappingMaterializer = new BasicValueMappingMaterializer();
		this.propertyMappingMaterializer = new PropertyMappingMaterializer();
	}

	public List<Column> bindBasicProperties(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ComponentSource source,
			Component component,
			ColumnContainer table,
			BiConsumer<MemberDetails, Column> columnConsumer,
			boolean uniqueByDefault,
			boolean nullableByDefault,
			boolean updatable) {
		return bindBasicProperties(
				ownerType,
				ownerBinding,
				source,
				component,
				table,
				columnConsumer,
				uniqueByDefault,
				nullableByDefault,
				updatable,
				true
		);
	}

	public List<Column> bindBasicProperties(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ComponentSource source,
			Component component,
			ColumnContainer table,
			BiConsumer<MemberDetails, Column> columnConsumer,
			boolean uniqueByDefault,
			boolean nullableByDefault,
			boolean updatable,
			boolean registerCollectionBindings) {
		final EmbeddableContribution contribution =
				embeddableMappingMaterializer.createContribution( source, context );
		return bindBasicProperties(
				ownerType,
				ownerBinding,
				source,
				component,
				table,
				columnConsumer,
				uniqueByDefault,
				nullableByDefault,
				updatable,
				registerCollectionBindings,
				contribution
		);
	}

	public List<Column> bindBasicProperties(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ComponentSource source,
			Component component,
			ColumnContainer table,
			BiConsumer<MemberDetails, Column> columnConsumer,
			boolean uniqueByDefault,
			boolean nullableByDefault,
			boolean updatable,
			boolean registerCollectionBindings,
			EmbeddableContribution contribution) {
		validateEmbeddedTablePlacement( source );
		embeddableMappingMaterializer.prepareComponentForBinding( component, source );
		final ComponentMemberTarget memberTarget = ComponentMemberTarget.forSource( source, table );
		final List<Column> columns = bindProperties(
				ownerType,
				ownerBinding,
				source,
				component,
				memberTarget,
				null,
				columnNamingPatterns( component ),
				columnConsumer,
				uniqueByDefault,
				nullableByDefault,
				updatable,
				registerCollectionBindings,
				List.of( source.componentType() ),
				contribution
		);
		final var aggregateIntent = source.aggregateMappingIntent();
		AggregateComponentBinder.processAggregate(
				ownerBinding,
				source,
				component,
				memberTarget,
				new ComponentMemberTarget( ComponentMemberTarget.Kind.TABLE, table, null ),
				aggregateIntent.isAggregate() ? aggregateIntent.aggregateColumnSource() : null,
				options,
				state
		);
		return columns;
	}

	private List<Column> bindProperties(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ComponentSource source,
			Component component,
			ComponentMemberTarget memberTarget,
			List<Column> identifierColumns,
			List<String> columnNamingPatterns,
			BiConsumer<MemberDetails, Column> columnConsumer,
			boolean uniqueByDefault,
			boolean nullableByDefault,
			boolean updatable,
			boolean registerCollectionBindings,
			List<ClassDetails> componentTypeStack,
			EmbeddableContribution contribution) {
		final List<Column> columns = new ArrayList<>();
		final List<Column> associationIdentifierColumns =
				source.kind() == ComponentSource.Kind.EMBEDDED_IDENTIFIER && identifierColumns == null
						? columns
						: identifierColumns != null ? identifierColumns : columns;
		final List<ComponentMemberBinding> members = new ArrayList<>( contribution.members() );
		final var timeZoneNaming = TimeZoneColumnNaming.forComponent( source, ownerBinding, state );
		if ( timeZoneNaming != null ) {
			// Explicit dependency order, independent of synthetic member discovery order.
			members.sort( java.util.Comparator.comparing( member -> TimeZoneColumnNaming.isCompanion( member.attributeName() ) ) );
		}
		final List<AppliedAttributeMapping> appliedAttributes = createAppliedAttributes( component, members );
		final AppliedEmbeddableMapping appliedEmbeddable = component.getMappingRole() == null
				? null
				: new AppliedEmbeddableMapping(
						contribution,
						component.getMappingRole(),
						appliedAttributes
				);
		for ( int i = 0; i < members.size(); i++ ) {
			final ComponentMemberBinding componentMember = members.get( i );
			final MemberDetails member = componentMember.member();
			AttributeAnnotationValidation.validate( member, ownerBinding.getEntityName() + "." + componentMember.fullPath(), componentMember.nature(),
					componentMember.valueIntent() instanceof EmbeddedValueIntent );
			final String attributeName = componentMember.attributeName();
			final String memberPath = componentMember.path();
			if ( member.hasDirectAnnotationUsage( org.hibernate.annotations.Parent.class ) ) {
				component.setParentProperty( attributeName );
				continue;
			}

			if ( isPluralMember( source, componentMember ) ) {
				validatePluralMemberAllowed( source, componentMember );
				final Property property = createProperty( component, componentMember, appliedAttributes );
				final Collection collection = bindPluralMember(
						ownerType,
						ownerBinding,
						componentMember,
						property,
						registerCollectionBindings
				);
				property.setValue( collection );
				property.setOptional( true );
				applyGenericPropertyMarkers( source, component, componentMember, property, state );
				component.addProperty( property, componentMember.declaringType() );
				applyCollation( ownerType, componentMember, property );
				applyTenantId( member, ownerBinding, property );
				deferAttributeBinders( member, ownerBinding, property );
				continue;
			}

			if ( componentMember.toOneValueIntent() != null ) {
				final Property property = createProperty( component, componentMember, appliedAttributes );
				final ToOneValueIntent toOneValueIntent = componentMember.toOneValueIntent();
				final Value value = source.kind() == ComponentSource.Kind.EMBEDDED_IDENTIFIER
						? bindAssociationIdentifierMember(
								ownerType,
								ownerBinding,
								source.componentType(),
								componentMember,
								property,
								memberTarget.table(),
								toOneValueIntent.associationOverride(),
								associationIdentifierColumns
						)
						: ToOneAttributeBinder.bindToOneValue(
								ownerType,
								ownerBinding,
								source.componentType().getClassName(),
								attributeName,
								componentMember.namingPath(),
								member,
								toOneValueIntent.memberType(),
								property,
								memberTarget.table(),
								toOneValueIntent.associationOverride(),
								modelBinders,
								options,
								state,
								context,
								!memberTarget.isAggregateMemberTarget()
						);
				property.setValue( value );
				if ( !hasJoinTable( member, toOneValueIntent ) ) {
					alignComponentTable( component, property );
				}
				applyGenericPropertyMarkers( source, component, componentMember, property, state );
				component.addProperty( property, componentMember.declaringType() );
				applyCollation( ownerType, componentMember, property );
				applyTenantId( member, ownerBinding, property );
				deferAttributeBinders( member, ownerBinding, property );
				if ( value instanceof ManyToOne manyToOne ) {
					if ( !memberTarget.isAggregateMemberTarget() ) {
						manyToOne.getColumns().forEach( (column) -> columnConsumer.accept( member, column ) );
					}
					manyToOne.getColumns().forEach( memberTarget::registerMemberColumn );
					columns.addAll( manyToOne.getColumns() );
				}
				continue;
			}

			if ( componentMember.anyValueIntent() != null ) {
				final AnyValueIntent anyValueIntent = componentMember.anyValueIntent();
				final AnySource anySource = anyValueIntent.source();
				final Property property = createProperty( component, componentMember, appliedAttributes );
				final Value value = new AnyValueBinder(
						options,
						state,
						context
				).bind(
						anySource,
						attributeName,
						memberTarget.table(),
						!memberTarget.isAggregateMemberTarget()
				);
				property.setValue( value );
				property.setOptional( anySource.effectiveOptional() );
				property.setCascade( anySource.cascades() );
				property.setLazy( anySource.lazy() );
				alignComponentTable( component, property );
				applyGenericPropertyMarkers( source, component, componentMember, property, state );
				component.addProperty( property, componentMember.declaringType() );
				applyCollation( ownerType, componentMember, property );
				applyTenantId( member, ownerBinding, property );
				deferAttributeBinders( member, ownerBinding, property );
				if ( !memberTarget.isAggregateMemberTarget() ) {
					value.getColumns().forEach( (column) -> columnConsumer.accept( member, column ) );
				}
				value.getColumns().forEach( memberTarget::registerMemberColumn );
				columns.addAll( value.getColumns() );
				continue;
			}

			final var timeZoneCompositeType = member.hasDirectAnnotationUsage( CompositeType.class )
					? null
					: TimeZoneStorageHelper.withinAggregate(
							TimeZoneStorageHelper.resolveTimeZoneStorageCompositeUserType(
									member,
									componentMember.type().determineRawClass(),
									state.getMetadataBuildingContext()
							),
							memberTarget.isAggregateMemberTarget()
					);
			if ( componentMember.embeddedValueIntent() != null || timeZoneCompositeType != null
					|| AggregateMappingIntent.isAggregateArray( member, componentMember.type() )
					|| isImplicitEmbeddedIdentifierMember( source, componentMember.type() ) ) {
				validateNestedEmbeddedTablePlacement( member );
				final EmbeddedValueIntent embeddedValueIntent = componentMember.embeddedValueIntent() != null
						? componentMember.embeddedValueIntent()
						: EmbeddedValueIntent.fromAttribute( componentMember.type(), memberPath, componentMember.fullPath() );
				validateNestedEmbeddableRecursion( componentTypeStack, componentMember, embeddedValueIntent.memberType() );
				final ComponentSource nestedSource = source.nested(
						member,
						embeddedValueIntent.memberType(),
						embeddedValueIntent.path(),
						embeddedValueIntent.fullPath(),
						context,
						timeZoneCompositeType
				);
				final Component nestedComponent = embeddableMappingMaterializer.createNestedComponent(
						nestedSource,
						component,
						memberTarget.table(),
						source.componentType().getClassName(),
						attributeName
				);
				nestedComponent.setMappingRole( nestedRole( component, attributeName ) );
				embeddableMappingMaterializer.prepareComponentForBinding( nestedComponent, nestedSource );
				if ( timeZoneCompositeType != null ) {
					nestedComponent.setCompositeUserType( MappingHelper.createCompositeUserType(
							timeZoneCompositeType,
							context.getManagedBeanRegistry(),
							context.getBuildingPlan().isAllowExtensionsInCdi()
					) );
				}

				final Property property =
						createProperty( component, componentMember, nestedComponent, appliedAttributes );
				BasicValueSourceBinder.bindValueGeneration( member, property, context );
				if ( source.kind() != ComponentSource.Kind.EMBEDDED_IDENTIFIER ) {
					property.setOptional( true );
				}
				final ComponentMemberTarget nestedMemberTarget =
						memberTarget.forNestedSource( nestedSource );
				final EmbeddableContribution nestedContribution =
						embeddedValueIntent.valueMetadata() == null || member.hasDirectAnnotationUsage( CompositeType.class )
								? embeddableMappingMaterializer.createContribution( nestedSource, context )
								: embeddableMappingMaterializer.createContribution(
										nestedSource,
										embeddedValueIntent.valueMetadata(),
										context
								);
				EmbeddableAttributeBinder.bindDiscriminator(
						nestedComponent,
						nestedMemberTarget.table(),
						nestedContribution,
						ownerBinding,
						componentMember.fullPath(),
						EmbeddableDiscriminatorColumnNamingInput.Kind.EMBEDDED_ATTRIBUTE,
						state,
						options,
						context
				);
				final List<Column> nestedColumns = bindProperties(
						ownerType,
						ownerBinding,
						nestedSource,
						nestedComponent,
						nestedMemberTarget,
						associationIdentifierColumns,
						extendColumnNamingPatterns( columnNamingPatterns, nestedComponent ),
						columnConsumer,
						uniqueByDefault,
						nullableByDefault,
						updatable,
						registerCollectionBindings,
						extendComponentTypeStack( componentTypeStack, nestedSource.componentType() ),
						nestedContribution
				);
				if ( nestedComponent.getCompositeUserType() != null ) {
					EmbeddableAttributeBinder.processCompositeUserType( nestedComponent, nestedComponent.getCompositeUserType(),
							context.getServiceRegistry().requireService( PropertyAccessorService.class ) );
				}
				AggregateComponentBinder.processAggregate(
						ownerBinding,
						nestedSource,
						nestedComponent,
						nestedMemberTarget,
						memberTarget,
						source.columnSource( componentMember.path(), member, state.getMetadataBuildingContext() ),
						options,
						state
				);
				columns.addAll( nestedColumns );
				alignComponentTable( component, property );
				applyGenericPropertyMarkers( source, component, componentMember, property, state );
				component.addProperty( property, componentMember.declaringType() );
				applyCollation( ownerType, componentMember, property );
				applyTenantId( member, ownerBinding, property );
				deferAttributeBinders( member, ownerBinding, property );
				continue;
			}

			final Property property = createProperty( component, componentMember, appliedAttributes );
			final var columnSource = componentMember.basicValueIntent().columnSource();
			final MaterializedBasicValue basicValue = basicValueMappingMaterializer.createComponentMemberBasicValue(
					source,
					componentMember,
					property,
					ownerBinding,
					memberTarget,
					columnNamingPatterns,
					uniqueByDefault,
					nullableByDefault,
					updatable,
					timeZoneNaming == null ? null : timeZoneNaming.implicitName( attributeName,
							columnSource == null ? null : columnSource.table(),
							memberTarget.table() ),
					options,
					state,
					context
			);
			if ( timeZoneNaming != null && basicValue.column() != null ) {
				timeZoneNaming.columnBound( attributeName, basicValue.column(), property.getValue().getColumnContainer() );
			}
			if ( component.isPolymorphic() && componentMember.declaringType() != source.componentType() ) {
				property.setOptional( true );
				if ( basicValue.column() != null ) {
					basicValue.column().setNullable( true );
				}
			}
			alignComponentTable( component, property );
			applyGenericPropertyMarkers( source, component, componentMember, property, state );
			component.addProperty( property, componentMember.declaringType() );
			applyCollation( ownerType, componentMember, property );
			applyTenantId( member, ownerBinding, property );
			deferAttributeBinders( member, ownerBinding, property );
			if ( basicValue.column() != null ) {
				final Column column = basicValue.column();
				if ( !memberTarget.isAggregateMemberTarget() ) {
					columnConsumer.accept( member, column );
				}
				columns.add( column );
			}
		}
		state.addComponentCustomMapping( CustomMappingBinder.typeBinding( contribution, component, context ) );
		for ( AppliedAttributeMapping appliedAttribute : appliedAttributes ) {
			state.getBootBindingModel().addAppliedAttributeMapping( appliedAttribute );
		}
		if ( appliedEmbeddable != null ) {
			state.getBootBindingModel().addAppliedEmbeddableMapping( appliedEmbeddable );
		}
		return columns;
	}

	private static List<AppliedAttributeMapping> createAppliedAttributes(
			Component component,
			List<ComponentMemberBinding> members) {
		if ( component.getMappingRole() == null ) {
			return List.of();
		}
		final List<AppliedAttributeMapping> result = new ArrayList<>( members.size() );
		for ( ComponentMemberBinding member : members ) {
			if ( !member.member().hasDirectAnnotationUsage( org.hibernate.annotations.Parent.class ) ) {
				result.add(
						new AppliedAttributeMapping(
								member,
								component.getMappingRole().appendAttribute( member.attributeName() )
						)
				);
			}
		}
		return List.copyOf( result );
	}

	private Property createProperty(
			Component component,
			ComponentMemberBinding member,
			List<AppliedAttributeMapping> appliedAttributes) {
		final MappingRole role = nestedRole( component, member.attributeName() );
		return role == null
				? propertyMappingMaterializer.createProperty( member, null )
				: propertyMappingMaterializer.createProperty( findAppliedAttribute( role, appliedAttributes ) );
	}

	private Property createProperty(
			Component component,
			ComponentMemberBinding member,
			Value value,
			List<AppliedAttributeMapping> appliedAttributes) {
		final Property property = createProperty( component, member, appliedAttributes );
		property.setValue( value );
		return property;
	}

	private static AppliedAttributeMapping findAppliedAttribute(
			MappingRole role,
			List<AppliedAttributeMapping> appliedAttributes) {
		for ( AppliedAttributeMapping appliedAttribute : appliedAttributes ) {
			if ( appliedAttribute.role().equals( role ) ) {
				return appliedAttribute;
			}
		}
		throw new IllegalStateException( "No applied attribute mapping prepared for role: " + role );
	}

	private static MappingRole nestedRole(Component component, String attributeName) {
		return component.getMappingRole() == null
				? null
				: component.getMappingRole().appendAttribute( attributeName );
	}

	private void deferAttributeBinders(MemberDetails member, PersistentClass ownerBinding, Property property) {
		state.addAttributeCustomMapping( CustomMappingBinder.attributeBinding( member, ownerBinding, property, state, context ) );
	}

	private void applyTenantId(MemberDetails member, PersistentClass ownerBinding, Property property) {
		final TenantId tenantId = member.getDirectAnnotationUsage( TenantId.class );
		if ( tenantId != null ) {
			if ( property.getReturnedClassName() == null ) {
				property.setReturnedClassName( member.getType().getName() );
			}
			new org.hibernate.binder.internal.TenantIdBinder().bind(
					ownerBinding,
					property,
					state.getMetadataBuildingContext(),
					state
			);
		}
	}

	private static void applyGenericPropertyMarkers(
			ComponentSource source,
			Component component,
			ComponentMemberBinding componentMember,
			Property property,
			BindingState state) {
		final MemberDetails member = componentMember.member();
		final TypeDetails declaredType = member.getType();
		if ( !typeUsesTypeVariable( declaredType ) ) {
			return;
		}

		if ( componentMember.declaringType().getName().equals( source.componentType().getName() ) ) {
			property.setGeneric( true );
			property.setReturnedClassName( declaredType.getName() );
		}
		else {
			final TypeDetails resolvedType = componentMember.resolvedType();
			property.setGeneric( false );
			property.setGenericSpecialization( true );
			property.setReturnedClassName( resolvedType.getName() );
			addGenericMappedSuperclassDeclaration( component, componentMember, property, state );
		}
	}

	private static void addGenericMappedSuperclassDeclaration(
			Component component,
			ComponentMemberBinding componentMember,
			Property specializedProperty,
			BindingState state) {
		final MappedSuperclass mappedSuperclass = component.getMappedSuperclass();
		if ( mappedSuperclass == null || hasDeclaredProperty( mappedSuperclass, specializedProperty.getName() ) ) {
			return;
		}

		final Value genericValue = specializedProperty.getValue() instanceof BasicValue basicValue
				? genericBasicValue( basicValue, state.getMetadataBuildingContext() )
				: specializedProperty.getValue().copy();
		final Property genericProperty = specializedProperty.copyForDeclaration( genericValue );
		genericProperty.setGeneric( true );
		genericProperty.setGenericSpecialization( false );
		genericProperty.setReturnedClassName( componentMember.member().getType().getName() );
		mappedSuperclass.addDeclaredProperty( genericProperty );
	}

	private static boolean hasDeclaredProperty(MappedSuperclass mappedSuperclass, String propertyName) {
		for ( Property property : mappedSuperclass.getDeclaredProperties() ) {
			if ( propertyName.equals( property.getName() ) ) {
				return true;
			}
		}
		return false;
	}

	private static BasicValue genericBasicValue(BasicValue source, MetadataBuildingContext context) {
		final BasicValue basicValue = BasicValue.unregistered( context, source.getColumnContainer() );
		basicValue.setTable( source.getColumnContainer() );
		basicValue.setTypeName( Object.class.getName() );
		for ( int i = 0; i < source.getSelectables().size(); i++ ) {
			final var selectable = source.getSelectables().get( i );
			if ( selectable instanceof Column column ) {
				basicValue.addColumn( column.clone(), source.isColumnInsertable( i ), source.isColumnUpdateable( i ) );
			}
			else if ( selectable instanceof org.hibernate.mapping.Formula formula ) {
				basicValue.addFormula( new org.hibernate.mapping.Formula( formula.getFormula() ) );
			}
		}
		final BasicValueSource valueSource = BasicValueSource.genericDeclaration();
		basicValue.setImplicitSourceJavaType( valueSource.sourceJavaType() );
		final var details = BasicValueResolutionDetails.create( basicValue, valueSource );
		BasicValueResolutionBuilder.applyResolution(
				details,
				context.getServiceComponents(),
				MappingResolutionState.from( context )
		);
		return basicValue;
	}

	private static boolean typeUsesTypeVariable(TypeDetails type) {
		return switch ( type.getTypeKind() ) {
			case TYPE_VARIABLE -> true;
			case ARRAY -> typeUsesTypeVariable( type.asArrayType().getConstituentType() );
			case PARAMETERIZED_TYPE -> {
				for ( TypeDetails argument : type.asParameterizedType().getArguments() ) {
					if ( typeUsesTypeVariable( argument ) ) {
						yield true;
					}
				}
				yield false;
			}
			case WILDCARD_TYPE -> typeUsesTypeVariable( type.asWildcardType().getBound() );
			case CLASS, PRIMITIVE, VOID -> false;
			default -> false;
		};
	}

	private void applyCollation(
			AbstractIdentifiableTypeMetadata ownerType,
			ComponentMemberBinding componentMember,
			Property property) {
		final Collate collate = componentMember.member().getDirectAnnotationUsage( Collate.class );
		if ( collate == null ) {
			return;
		}
		final var contribution = new CollationContribution(
				ownerType,
				componentMember.usageContainer() instanceof ManagedTypeBinding
						? componentMember.attributePath()
						: componentMember.sourceRole(),
				componentMember.member(),
				collate.value()
		);
		state.getBootBindingModel().addCollationContribution( contribution );
		new CollationMappingMaterializer().materializeCollation(
				new CollationContributionView( contribution ),
				property,
				state
		);
	}

	private ToOne bindAssociationIdentifierMember(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ClassDetails componentType,
			ComponentMemberBinding componentMember,
			Property property,
			ColumnContainer table,
			AssociationOverride associationOverride,
			List<Column> identifierColumns) {
		final String attributeName = componentMember.attributeName();
		final ToOneSource source = ToOneSource.create(
				componentMember.member(),
				componentType.getClassName(),
				attributeName,
				componentMember.namingPath(),
				associationOverride,
				context.getModelsContext(),
				componentMember.type()
		);
		final EntityTypeBinder targetTypeBinder = (EntityTypeBinder) state.getTypeBinder(
				source.targetClassDetails( context )
		);
		if ( targetTypeBinder == null ) {
			throw new org.hibernate.MappingException(
					"Could not resolve local type binding for association identifier target entity - "
							+ source.targetClassDetails( context ).getClassName()
			);
		}
		if ( source.isInverseOneToOne() ) {
			return bindInverseOneToOneAssociationIdentifierMember(
					ownerType,
					ownerBinding,
					componentType,
					attributeName,
					source,
					property,
					table,
					targetTypeBinder,
					identifierColumns
			);
		}

		final JoinTable joinTable = source.joinTable();
		final ColumnContainer valueTable = joinTable == null
				? table
				: bindAssociationIdentifierTable(
						resolveOwnerEntityType( ownerType ),
						ownerBinding,
						table,
						attributeName,
						targetTypeBinder,
						joinTable
				);

		final ManyToOne value = new ManyToOne( state.getMetadataBuildingContext(), valueTable );
		ToOneMaterializationHelper.applyOnDelete( source.member(), value );
		value.setReferencedEntityName( targetTypeBinder.getTypeBinding().getEntityName() );
		value.setReferenceToPrimaryKey( true );
		value.setTypeName( targetTypeBinder.getTypeBinding().getEntityName() );
		value.setTypeUsingReflection( componentType.getClassName(), attributeName, state.getClassLoaderService() );
		final FetchType fetchType = effectiveFetchType( source );
		value.setLazy( fetchType == FetchType.LAZY );
		ToOneMaterializationHelper.applyFetchMode( source, value, ownerBinding, fetchType );
		if ( source.isLogicalOneToOne() ) {
			value.markAsLogicalOneToOne();
		}
		property.setOptional( false );
		property.setCascade( source.cascades( state ), source.orphanRemoval() );

		state.addAssociationIdentifierBinding( new AssociationIdentifierBinding(
				resolveOwnerEntityType( ownerType ),
				ownerBinding,
				property,
				value,
				null,
				targetTypeBinder,
				source.valueJoinColumns( joinTable ),
				source.valueForeignKeySource( joinTable ),
				identifierColumns
		) );
		return value;
	}

	private OneToOne bindInverseOneToOneAssociationIdentifierMember(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ClassDetails componentType,
			String attributeName,
			ToOneSource source,
			Property property,
			ColumnContainer table,
			EntityTypeBinder targetTypeBinder,
			List<Column> identifierColumns) {
		final OneToOne value = new OneToOne(
				state.getMetadataBuildingContext(),
				table,
				ownerBinding
		);
		value.setPropertyName( attributeName );
		value.setReferencedEntityName( targetTypeBinder.getTypeBinding().getEntityName() );
		value.setReferenceToPrimaryKey( true );
		value.setTypeName( targetTypeBinder.getTypeBinding().getEntityName() );
		value.setTypeUsingReflection( componentType.getClassName(), attributeName, state.getClassLoaderService() );
		final FetchType fetchType = effectiveFetchType( source );
		value.setLazy( fetchType == FetchType.LAZY );
		ToOneMaterializationHelper.applyFetchMode( source, value, ownerBinding, fetchType );
		value.setConstrained( true );
		value.setForeignKeyType( org.hibernate.type.ForeignKeyDirection.TO_PARENT );
		value.setMappedByProperty( source.oneToOne().mappedBy() );
		property.setOptional( false );
		property.setCascade( source.cascades( state ), source.orphanRemoval() );

		state.addAssociationIdentifierBinding( new AssociationIdentifierBinding(
				resolveOwnerEntityType( ownerType ),
				ownerBinding,
				property,
				value,
				null,
				targetTypeBinder,
				List.of(),
				source.valueForeignKeySource( null ),
				identifierColumns
		) );
		return value;
	}

	private Table bindAssociationIdentifierTable(
			EntityTypeMetadataImpl ownerType,
			PersistentClass ownerBinding,
			ColumnContainer primaryTable,
			String attributeName,
			EntityTypeBinder targetTypeBinder,
			JoinTable joinTable) {
		final Table associationTable = modelBinders.getTableBinder()
				.bindAssociationTable(
						ownerType,
						primaryTable.requireTable(),
						attributeName,
						targetTypeBinder.getManagedType(),
						targetTypeBinder.getTypeBinding().getTable(),
						joinTable
				)
				.binding();

		final Join join = new Join();
		join.setTable( associationTable );
		join.setPersistentClass( ownerBinding );
		join.setOptional( false );
		join.setInverse( false );
		ownerBinding.addJoin( join );

		final List<JoinColumn> joinColumns = listJoinColumns( joinTable.joinColumns() );
		state.addAssociationTableBinding( new AssociationTableBinding(
				join,
				attributeName,
				joinColumns,
				ForeignKeySource.firstSpecified(
						ForeignKeySource.fromFirstSpecifiedJoinColumn( joinColumns ),
						ForeignKeySource.from( joinTable )
				)
		) );
		return associationTable;
	}

	private static List<JoinColumn> listJoinColumns(JoinColumn[] joinColumns) {
		if ( joinColumns.length == 0 ) {
			return List.of();
		}
		final ArrayList<JoinColumn> result = new ArrayList<>( joinColumns.length );
		result.addAll( Arrays.asList( joinColumns ) );
		return result;
	}

	private Collection bindPluralMember(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ComponentMemberBinding componentMember,
			Property property,
			boolean registerCollectionBindings) {
		final MemberDetails member = componentMember.member();
		final CollectionValueIntent collectionValueIntent = componentMember.collectionValueIntent();
		final AttributeMetadataImplementor attributeMetadata = new ComponentAttributeMetadata(
				member.resolveAttributeName(),
				componentMember.nature(),
				member,
				componentMember.resolvedType()
		);
		return switch ( componentMember.nature() ) {
			case ELEMENT_COLLECTION -> new ElementCollectionAttributeBinder(
					ownerType,
					ownerBinding,
					attributeMetadata,
					modelBinders,
					options,
					state,
					context,
					componentMember.fullPath(),
					collectionValueIntent,
					registerCollectionBindings
			).bind( property );
			case ONE_TO_MANY -> new PluralAssociationAttributeBinder(
					ownerType,
					ownerBinding,
					attributeMetadata,
					modelBinders,
					options,
					state,
					context,
					componentMember.fullPath(),
					componentMember.associationOverride(),
					collectionValueIntent,
					registerCollectionBindings
			).bindOneToMany( property );
			case MANY_TO_MANY -> new PluralAssociationAttributeBinder(
					ownerType,
					ownerBinding,
					attributeMetadata,
					modelBinders,
					options,
					state,
					context,
					componentMember.fullPath(),
					componentMember.associationOverride(),
					collectionValueIntent,
					registerCollectionBindings
			).bindManyToMany( property );
			case MANY_TO_ANY -> new PluralAssociationAttributeBinder(
					ownerType,
					ownerBinding,
					attributeMetadata,
					modelBinders,
					options,
					state,
					context,
					componentMember.fullPath(),
					componentMember.associationOverride(),
					collectionValueIntent,
					registerCollectionBindings
			).bindManyToAny( property );
			default -> throw new UnsupportedOperationException(
					"Unsupported plural embeddable member - " + member.getName()
			);
		};
	}

	private boolean isPluralMember(ComponentSource source, ComponentMemberBinding componentMember) {
		final MemberDetails member = componentMember.member();
		if ( componentMember.nature() == AttributeNature.BASIC
				&& ( member.isArray()
					|| source.aggregateMappingIntent().isAggregate()
					|| AggregateMappingIntent.hasExplicitPluralBasicJdbcType( member ) ) ) {
			return false;
		}
		return componentMember.collectionValueIntent() != null
			|| componentMember.nature() == AttributeNature.BASIC && member.isPlural();
	}

	private static void validateNestedEmbeddableRecursion(
			List<ClassDetails> componentTypeStack,
			ComponentMemberBinding componentMember,
			TypeDetails memberType) {
		final ClassDetails nestedComponentType = memberType.determineRawClass();
		for ( ClassDetails componentType : componentTypeStack ) {
			if ( isSameHierarchy( componentType, nestedComponentType ) ) {
				throw new MappingException(
						"Recursive embeddable mapping detected for property '"
								+ componentMember.path()
								+ "' of class '" + componentType.getName() + "'"
				);
			}
		}
	}

	private static List<ClassDetails> extendComponentTypeStack(
			List<ClassDetails> componentTypeStack,
			ClassDetails componentType) {
		final List<ClassDetails> result = new ArrayList<>( componentTypeStack.size() + 1 );
		result.addAll( componentTypeStack );
		result.add( componentType );
		return result;
	}

	private static boolean isSameHierarchy(ClassDetails first, ClassDetails second) {
		return isSameOrSuperclass( first, second ) || isSameOrSuperclass( second, first );
	}

	private static boolean isSameOrSuperclass(ClassDetails superclass, ClassDetails subclass) {
		for ( ClassDetails classDetails = subclass; classDetails != null; classDetails = classDetails.getSuperClass() ) {
			if ( superclass.getName().equals( classDetails.getName() ) ) {
				return true;
			}
		}
		return false;
	}

	private boolean isImplicitEmbeddedIdentifierMember(ComponentSource source, TypeDetails memberType) {
		if ( source.kind() != ComponentSource.Kind.EMBEDDED_IDENTIFIER ) {
			return false;
		}
		if ( memberType.getTypeKind() == TypeDetails.Kind.ARRAY ) {
			return false;
		}
		final ClassDetails memberClass = memberType.determineRawClass();
		return !memberClass.isPrimitive()
				&& !memberClass.isEnum()
				&& !memberClass.getClassName().startsWith( "java." );
	}

	private boolean isToOneMember(MemberDetails member) {
		return member.hasDirectAnnotationUsage( jakarta.persistence.ManyToOne.class )
				|| member.hasDirectAnnotationUsage( jakarta.persistence.OneToOne.class );
	}

	private static void validatePluralMemberAllowed(
			ComponentSource source,
			ComponentMemberBinding componentMember) {
		if ( source.kind() == ComponentSource.Kind.EMBEDDED_IDENTIFIER ) {
			throw new AnnotationException(
					"Embeddable identifier member '" + componentMember.fullPath()
							+ "' is collection-valued; embeddables used as entity identifiers may not contain plural attributes"
			);
		}
		if ( source.kind() == ComponentSource.Kind.COLLECTION_ELEMENT ) {
			throw new AnnotationException(
					"Property '" + componentMember.fullPath()
							+ "' belongs to an '@Embeddable' class that is contained in an '@ElementCollection' and may not be a "
							+ annotationName( componentMember.nature() )
			);
		}
	}

	private static String annotationName(AttributeNature nature) {
		return switch ( nature ) {
			case ELEMENT_COLLECTION -> "'@ElementCollection'";
			case MANY_TO_MANY -> "'@ManyToMany'";
			case ONE_TO_MANY -> "'@OneToMany'";
			case MANY_TO_ANY -> "'@ManyToAny'";
			default -> "plural attribute";
		};
	}

	private static boolean hasJoinTable(MemberDetails member, ToOneValueIntent toOneValueIntent) {
		return isSpecified( member.getDirectAnnotationUsage( JoinTable.class ) )
				|| toOneValueIntent.associationOverride() != null
						&& isSpecified( toOneValueIntent.associationOverride().joinTable() );
	}

	private static boolean isSpecified(JoinTable joinTable) {
		return joinTable != null
				&& ( !isEmpty( joinTable.name() )
						|| joinTable.joinColumns().length > 0
						|| joinTable.inverseJoinColumns().length > 0 );
	}

	private static void alignComponentTable(Component component, Property property) {
		final ColumnContainer propertyTable = property.getValue().getColumnContainer();
		if ( propertyTable == null || propertyTable.equals( component.getColumnContainer() ) ) {
			return;
		}
		if ( component.getPropertySpan() == 0 ) {
			component.setTable( propertyTable );
			return;
		}
		throw new AnnotationException(
				"Embeddable class '" + component.getComponentClassName()
						+ "' has properties mapped to two different tables"
						+ " (all properties of the embeddable class must map to the same table)"
		);
	}

	private static EntityTypeMetadataImpl resolveOwnerEntityType(AbstractIdentifiableTypeMetadata ownerType) {
		if ( ownerType instanceof EntityTypeMetadataImpl entityType ) {
			return entityType;
		}
		return ownerType.getHierarchy().getRoot();
	}

	private FetchType effectiveFetchType(ToOneSource source) {
		return source.effectiveFetchType( options.getDefaultToOneFetchType() );
	}

	private record ComponentAttributeMetadata(
			String name,
			AttributeNature nature,
			MemberDetails member,
			TypeDetails attributeType) implements AttributeMetadataImplementor {
		@Override
		public String getName() {
			return name;
		}

		@Override
		public AttributeNature getNature() {
			return nature;
		}

		@Override
		public MemberDetails getMember() {
			return member;
		}

		@Override
		public TypeDetails getAttributeType() {
			return attributeType;
		}
	}

	private static void validateEmbeddedTablePlacement(ComponentSource source) {
		if ( source.kind() == ComponentSource.Kind.COLLECTION_ELEMENT
				&& source.sourceMember() != null
				&& source.sourceMember().hasDirectAnnotationUsage( EmbeddedTable.class ) ) {
			throw new AnnotationPlacementException(
					"@EmbeddedTable only supported for use on entity or mapped-superclass"
			);
		}
	}

	private static void validateNestedEmbeddedTablePlacement(MemberDetails member) {
		if ( member.hasDirectAnnotationUsage( EmbeddedTable.class ) ) {
			throw new AnnotationPlacementException(
					"@EmbeddedTable only supported for use on entity or mapped-superclass"
			);
		}
	}

	private static List<String> columnNamingPatterns(Component component) {
		if ( isEmpty( component.getColumnNamingPattern() ) ) {
			return List.of();
		}
		return List.of( component.getColumnNamingPattern() );
	}

	private static List<String> extendColumnNamingPatterns(List<String> patterns, Component component) {
		final String pattern = component.getColumnNamingPattern();
		if ( isEmpty( pattern ) ) {
			return patterns;
		}
		final ArrayList<String> result = new ArrayList<>( patterns );
		result.add( pattern );
		return result;
	}

}
