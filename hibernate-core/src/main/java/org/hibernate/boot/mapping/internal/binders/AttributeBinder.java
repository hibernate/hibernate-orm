package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.boot.model.naming.spi.BasicColumnNamingInput;

import org.hibernate.boot.model.naming.internal.ImplicitNamingContextImpl;

import org.hibernate.boot.model.naming.internal.ImplicitNamingHelper;

import java.util.function.Supplier;

import org.hibernate.AnnotationException;
import org.hibernate.MappingException;
import org.hibernate.boot.model.naming.internal.ColumnNameHelper;
import org.hibernate.mapping.NamedTable;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.Collate;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.OptimisticLock;
import org.hibernate.boot.mapping.internal.materialize.AttributeOptionsMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.BasicValueMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.CollationMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.NaturalIdMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.PropertyMappingMaterializer;
import org.hibernate.boot.mapping.internal.model.AnyValueIntent;
import org.hibernate.boot.mapping.internal.model.AppliedAttributeMapping;
import org.hibernate.boot.mapping.internal.model.AggregateMappingIntent;
import org.hibernate.boot.mapping.internal.model.BasicValueIntent;
import org.hibernate.boot.mapping.internal.model.CollectionValueIntent;
import org.hibernate.boot.mapping.internal.model.CollationContribution;
import org.hibernate.boot.mapping.internal.model.EmbeddedValueIntent;
import org.hibernate.boot.mapping.internal.model.ManagedTypeBinding;
import org.hibernate.boot.mapping.internal.model.NaturalIdContribution;
import org.hibernate.boot.mapping.internal.model.ToOneValueIntent;
import org.hibernate.boot.mapping.internal.model.ValueIntent;
import org.hibernate.boot.mapping.internal.view.AttributeBindingView;
import org.hibernate.boot.mapping.internal.view.CollationContributionView;
import org.hibernate.boot.mapping.internal.view.NaturalIdContributionView;
import org.hibernate.boot.mapping.internal.context.BindingContext;
import org.hibernate.boot.mapping.internal.context.BindingOptions;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.relational.TableReference;
import org.hibernate.boot.mapping.internal.categorize.AttributeMetadataImplementor;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.boot.mapping.internal.categorize.AbstractIdentifiableTypeMetadata;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.SingleTableSubclass;
import org.hibernate.mapping.ColumnContainer;
import org.hibernate.mapping.Value;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.TypeDetails;
import org.hibernate.persister.state.internal.HistoryStateManagement;
import org.hibernate.boot.mapping.spi.MappingRole;

import jakarta.annotation.Nullable;
import jakarta.persistence.ExcludedFromVersioning;

import static org.hibernate.boot.mapping.internal.binders.GenericComponentHelper.handleGenericComponentProperty;
import static org.hibernate.boot.model.internal.TimeZoneStorageHelper.useColumnForTimeZoneStorage;
import static org.hibernate.boot.models.AttributeNature.ELEMENT_COLLECTION;
import static org.hibernate.boot.models.AttributeNature.MANY_TO_ANY;
import static org.hibernate.boot.models.AttributeNature.MANY_TO_MANY;
import static org.hibernate.boot.models.AttributeNature.ONE_TO_MANY;

/// Binds one persistent attribute into a Hibernate [Property].
///
/// This class is the dispatch point from categorized attribute metadata to the
/// value-specific binders.  It owns the common `Property` setup and delegates the
/// value shape to basic, to-one, component, element-collection, or plural
/// association binders.
///
/// The attribute's physical table is recorded from the bound value rather than
/// assumed from the owner's primary table.  That matters for secondary-table
/// attributes and for collection attributes whose value table is the collection
/// table.
///
/// @since 9.0
/// @author Steve Ebersole
public class AttributeBinder {
	private final AbstractIdentifiableTypeMetadata ownerType;
	private final AttributeBindingView attributeBinding;
	private final AttributeMetadataImplementor attributeMetadata;
	private final BindingState bindingState;
	private final BindingOptions bindingOptions;
	private final BindingContext bindingContext;

	private final Property binding;
	private final ColumnContainer attributeTable;

	public AttributeBinder(
			AbstractIdentifiableTypeMetadata ownerType,
			AttributeBindingView attributeBinding,
			PersistentClass ownerBinding,
			ColumnContainer primaryTable,
			ModelBinders modelBinders,
			BindingState bindingState,
			BindingOptions bindingOptions,
			BindingContext bindingContext) {
		this(
				ownerType,
				attributeBinding,
				ownerBinding,
				primaryTable,
				modelBinders,
				bindingState,
				bindingOptions,
				bindingContext,
				true
		);
	}

	public AttributeBinder(
			AbstractIdentifiableTypeMetadata ownerType,
			AttributeBindingView attributeBinding,
			PersistentClass ownerBinding,
			ColumnContainer primaryTable,
			ModelBinders modelBinders,
			BindingState bindingState,
			BindingOptions bindingOptions,
			BindingContext bindingContext,
			boolean registerCollectionBindings) {
		this.ownerType = ownerType;
		this.attributeBinding = attributeBinding;
		this.attributeMetadata = attributeBinding.attributeMetadata();
		this.bindingState = bindingState;
		this.bindingOptions = bindingOptions;
		this.bindingContext = bindingContext;

		final MappingRole mappingRole = determineMappingRole( ownerType, attributeBinding );
		final AppliedAttributeMapping appliedMapping = mappingRole == null
				? null
				: new AppliedAttributeMapping( attributeBinding.usageBinding(), mappingRole );
		this.binding = appliedMapping == null
				? new PropertyMappingMaterializer().createProperty( attributeBinding.usageBinding(), null )
				: new PropertyMappingMaterializer().createProperty( appliedMapping );

		final ValueIntent valueIntent = attributeBinding.valueIntent();
		AttributeAnnotationValidation.validate( attributeBinding.member(),
				ownerBinding.getEntityName() + "." + attributeBinding.attributePath(), attributeBinding.nature(),
				valueIntent instanceof EmbeddedValueIntent );
		if ( valueIntent instanceof BasicValueIntent ) {
			if ( usesComponentBindingForBasicValue() ) {
				final var componentValue = new EmbeddableAttributeBinder(
						ownerType,
						attributeBinding,
						ownerBinding,
						attributeMetadata,
						primaryTable,
						modelBinders,
						bindingState,
						bindingOptions,
						bindingContext,
						registerCollectionBindings
				).bind( binding );
				binding.setValue( componentValue );
				handleGenericComponentProperty(
						binding,
						attributeMetadata.getMember(),
						bindingState.getMetadataBuildingContext()
				);
				attributeTable = componentValue.getColumnContainer();
			}
			else {
				final var basicValue = createBasicValue( primaryTable );
				relaxSingleTableSubclassNullability( ownerBinding, basicValue );
				binding.setValue( basicValue );
				attributeTable = basicValue.getColumnContainer();
			}
		}
		else if ( valueIntent instanceof ToOneValueIntent ) {
			final var toOneValue = new ToOneAttributeBinder(
					ownerType,
					attributeBinding,
					ownerBinding,
					attributeMetadata,
					primaryTable,
					modelBinders,
					bindingOptions,
					bindingState,
					bindingContext
			).bind( binding, registerCollectionBindings );
			relaxSingleTableSubclassNullability( ownerBinding, toOneValue );
			binding.setValue( toOneValue );
			attributeTable = toOneValue.getColumnContainer();
		}
		else if ( valueIntent instanceof EmbeddedValueIntent ) {
			final var componentValue = new EmbeddableAttributeBinder(
					ownerType,
					attributeBinding,
					ownerBinding,
					attributeMetadata,
					primaryTable,
					modelBinders,
					bindingState,
					bindingOptions,
					bindingContext,
					registerCollectionBindings
			).bind( binding );
				binding.setValue( componentValue );
			handleGenericComponentProperty(
					binding,
					attributeMetadata.getMember(),
					bindingState.getMetadataBuildingContext()
			);
			attributeTable = componentValue.getColumnContainer();
		}
		else if ( valueIntent instanceof AnyValueIntent ) {
			final var anyValue = new AnyAttributeBinder(
					ownerType,
					attributeBinding,
					ownerBinding,
					modelBinders,
					bindingOptions,
					bindingState,
					bindingContext
			).bind( binding, primaryTable );
			binding.setValue( anyValue );
			attributeTable = anyValue.getColumnContainer();
		}
		else if ( valueIntent instanceof CollectionValueIntent collectionValueIntent ) {
			final var collectionValue = bindCollectionValue(
					collectionValueIntent,
					ownerBinding,
					modelBinders,
					registerCollectionBindings
			);
			if ( !( ownerType instanceof EntityTypeMetadataImpl ) ) {
				collectionValue.setMappingRole( null );
			}
			binding.setValue( collectionValue );
			binding.setLazy( collectionValue.isLazy() );
			binding.setOptional( true );
			attributeTable = collectionValue.getCollectionColumnContainer();
		}
		else {
			throw new UnsupportedOperationException( "Not yet implemented" );
		}

		new AttributeOptionsMappingMaterializer().materializeOptions( attributeBinding, binding );
		if ( binding.getValue() instanceof org.hibernate.mapping.Collection collection ) {
			binding.setOptimisticLocked( collection.isOptimisticLocked() );
		}
		applyNaturalId( binding );
		applyCollation( binding );
		StateManagementBindingPhase.registerProperty( attributeBinding.member(), binding, bindingState );
		// The version property and temporal strategy are both known once state-management
		// property bindings run; registered after the exclusions so `@Temporal.Excluded` is applied.
		bindingState.addStateManagementPropertyBinding(
				() -> validateTemporalVersionExclusion( attributeBinding.member(), binding, ownerBinding )
		);
		applyLazyGroup( binding );
		if ( appliedMapping != null ) {
			bindingState.getBootBindingModel().addAppliedAttributeMapping( appliedMapping );
		}
	}

	public Property getBinding() {
		return binding;
	}

	private static void validateTemporalVersionExclusion(
			MemberDetails member,
			Property property,
			PersistentClass entity) {
		if ( !property.isTemporalExcluded() ) {
			final String exclusion = versionExclusion( member );
			if ( exclusion != null && entity != null && entity.isVersioned()
					&& entity.getRootClass().getStateManagementType() == HistoryStateManagement.class ) {
				throw new AnnotationException( "Property '" + entity.getEntityName() + "." + property.getName()
						+ "' is annotated '" + exclusion + "' and must also be annotated '@Temporal.Excluded'"
						+ " for a versioned entity using HISTORY_TABLE" );
			}
		}
	}

	/// The annotation which excludes the property from optimistic locking,
	/// or `null` if it is not excluded.
	private static String versionExclusion(MemberDetails member) {
		final var optimisticLock = member.getDirectAnnotationUsage( OptimisticLock.class );
		if ( optimisticLock != null ) {
			return optimisticLock.excluded() ? "@OptimisticLock(excluded=true)" : null;
		}
		else {
			return member.hasDirectAnnotationUsage( ExcludedFromVersioning.class ) ? "@ExcludedFromVersioning" : null;
		}
	}

	private static MappingRole determineMappingRole(
			AbstractIdentifiableTypeMetadata ownerType,
			AttributeBindingView attributeBinding) {
		if ( ownerType instanceof EntityTypeMetadataImpl entityType ) {
			return MappingRole.entity( entityType.getEntityName() )
					.appendAttribute( attributeBinding.attributeName() );
		}

		// A parameterized embeddable resolved at a mapped-superclass site is a
		// concrete usage, even though its compatibility projection is retained
		// by the mapped-superclass graph.
		if ( attributeBinding.embeddedValueIntent() != null
				&& attributeBinding.resolvedType().getTypeKind() == TypeDetails.Kind.PARAMETERIZED_TYPE ) {
			return MappingRole.mappedSuperclass( ownerType.getClassDetails().getName() )
					.appendAttribute( attributeBinding.attributeName() );
		}

		return null;
	}

	public ColumnContainer getColumnContainer() {
		return attributeTable;
	}

	private boolean usesComponentBindingForBasicValue() {
		return usesCompositeUserTypeComponentBinding()
				|| usesPluralAggregateEmbeddableBinding();
	}

	private boolean usesCompositeUserTypeComponentBinding() {
		if ( attributeBinding.member().hasDirectAnnotationUsage( CompositeType.class ) ) {
			return true;
		}

		if ( useColumnForTimeZoneStorage( attributeBinding.member(), bindingState.getMetadataBuildingContext() ) ) {
			return true;
		}

		final var rawClass = attributeBinding.resolvedType().determineRawClass();
		if ( rawClass == null || !rawClass.isRealClass() ) {
			return false;
		}

		final Class<?> javaClass = rawClass.toJavaClass();
		return javaClass != null && bindingState.findRegisteredCompositeUserType( javaClass ) != null;
	}

	private boolean usesPluralAggregateEmbeddableBinding() {
		final MemberDetails member = attributeBinding.member();
		return AggregateMappingIntent.isAggregateArray( member, attributeBinding.resolvedType() );
	}

	private org.hibernate.mapping.Collection bindCollectionValue(
			CollectionValueIntent collectionValueIntent,
			PersistentClass ownerBinding,
			ModelBinders modelBinders,
			boolean registerCollectionBindings) {
		if ( collectionValueIntent.nature() == ELEMENT_COLLECTION ) {
			return new ElementCollectionAttributeBinder(
					ownerType,
					ownerBinding,
					attributeMetadata,
					modelBinders,
					bindingOptions,
					bindingState,
					bindingContext,
					attributeBinding.attributeName(),
					collectionValueIntent,
					registerCollectionBindings
			).bind( binding );
		}

		final PluralAssociationAttributeBinder pluralAssociationAttributeBinder = new PluralAssociationAttributeBinder(
				ownerType,
				ownerBinding,
				attributeMetadata,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext,
				attributeBinding.attributeName(),
				null,
				collectionValueIntent,
				registerCollectionBindings
		);
		return switch ( collectionValueIntent.nature() ) {
			case MANY_TO_MANY -> pluralAssociationAttributeBinder.bindManyToMany( binding );
			case ONE_TO_MANY -> pluralAssociationAttributeBinder.bindOneToMany( binding );
			case MANY_TO_ANY -> pluralAssociationAttributeBinder.bindManyToAny( binding );
			default -> throw new UnsupportedOperationException(
					"Unsupported collection-valued attribute - " + attributeBinding.sourceRole()
			);
		};
	}

	private void applyNaturalId(Property property) {
		final NaturalId naturalId = attributeBinding.member().getDirectAnnotationUsage( NaturalId.class );
		if ( naturalId == null ) {
			return;
		}
		final var contribution = new NaturalIdContribution(
				ownerType,
				attributeBinding.attributeName(),
				attributeBinding.member(),
				naturalId.mutable()
		);
		bindingState.getBootBindingModel().addNaturalIdContribution( contribution );
		new NaturalIdMappingMaterializer().materializeNaturalId(
				new NaturalIdContributionView( contribution ),
				property,
				bindingState
		);
	}

	private void applyCollation(Property property) {
		final Collate collate = attributeBinding.member().getDirectAnnotationUsage( Collate.class );
		if ( collate == null ) {
			return;
		}
		final var usage = attributeBinding.usageBinding();
		final var contribution = new CollationContribution(
				ownerType,
				usage.usageContainer() instanceof ManagedTypeBinding
						? usage.attributePath()
						: usage.sourceRole(),
				usage.member(),
				collate.value()
		);
		bindingState.getBootBindingModel().addCollationContribution( contribution );
		new CollationMappingMaterializer().materializeCollation(
				new CollationContributionView( contribution ),
				property,
				bindingState
		);
	}

	private void applyLazyGroup(Property property) {
		if ( attributeBinding.lazyGroup() == null ) {
			return;
		}
		property.setLazyGroup( attributeBinding.lazyGroup() );
	}

	private BasicValue createBasicValue(ColumnContainer primaryTable) {
		return new BasicValueMappingMaterializer().createAttributeBasicValue(
				attributeBinding,
				binding,
				primaryTable,
				bindingOptions,
				bindingState,
				bindingContext
		);
	}

	private void relaxSingleTableSubclassNullability(PersistentClass ownerBinding, Value value) {
		if ( !( ownerBinding instanceof SingleTableSubclass ) || value.getColumnContainer() != ownerBinding.getRootTable() ) {
			return;
		}

		for ( var selectable : value.getSelectables() ) {
			if ( selectable instanceof org.hibernate.mapping.Column column ) {
				column.setNullable( true );
			}
		}
	}

	public static void bindImplicitJavaType(
			MemberDetails member,
			@SuppressWarnings("unused") Property property,
			BasicValue basicValue,
			@SuppressWarnings("unused") BindingOptions bindingOptions,
			@SuppressWarnings("unused") BindingState bindingState,
			@SuppressWarnings("unused") BindingContext bindingContext) {
		basicValue.setImplicitSourceJavaType( org.hibernate.boot.serial.internal.SourceJavaType.from( member.getType(), null ) );
	}

	public static ProcessedSelectable processSelectable(
			AttributeBindingView attributeBinding,
			Property property,
			BasicValue basicValue,
			ColumnContainer primaryTable,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		final BasicValueIntent selectableIntent = attributeBinding.basicValueIntent();
		return processSelectable( selectableIntent, property, basicValue, primaryTable, bindingOptions, bindingState, bindingContext );
	}

	public static ProcessedSelectable processSelectable(
			BasicValueIntent selectableIntent,
			Property property,
			BasicValue basicValue,
			ColumnContainer primaryTable,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		final Supplier<String> defaultColumnName = ImplicitNamingHelper.once(
				() -> bindingContext.getImplicitNamingStrategy().determineBasicColumnName(
						new BasicColumnNamingInput( property.getName() ),
						ImplicitNamingContextImpl.forPhysicalNaming( bindingState.getMetadataBuildingContext() ) ),
				"basic column" );
		return processSelectable( selectableIntent, property, basicValue, primaryTable,
				bindingOptions, bindingState, bindingContext, defaultColumnName );
	}

	public static ProcessedSelectable processSelectable(
			BasicValueIntent selectableIntent,
			Property property,
			BasicValue basicValue,
			ColumnContainer primaryTable,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext,
			Supplier<String> defaultColumnName) {
		if ( selectableIntent.isFormula() ) {
			basicValue.setTable( primaryTable );
			basicValue.addFormula( formula( selectableIntent ) );
			return ProcessedSelectable.formula();
		}

		final var column = ColumnBinder.bindColumn(
				selectableIntent.columnSource(),
				defaultColumnName,
				false,
				true,
				bindingOptions,
				bindingState
		);
		if ( selectableIntent.arrayLength() != null ) {
			column.setArrayLength( selectableIntent.arrayLength() );
		}
		applyColumnTransformer( selectableIntent, property, column );
		applyChecks( selectableIntent, column );

		final String tableName = selectableIntent.tableName();
		if ( tableName == null || tableName.isEmpty()
				|| primaryTable instanceof NamedTable table
						&& ColumnNameHelper.physicalName( tableName, bindingState.getDatabase() ).equals( table.getPhysicalName().objectName() ) ) {
			basicValue.setTable( primaryTable );
		}
		else {
			final var logicalName = bindingState.getDatabase().toLogicalName( tableName );
			final TableReference tableByName = bindingState.getTableByName( logicalName );
			basicValue.setTable( tableByName.binding() );
		}

		final boolean insertable = selectableIntent.insertable();
		final boolean updatable = selectableIntent.updatable();
		property.setInsertable( insertable );
		property.setUpdatable( updatable );
		basicValue.addColumn( column, insertable, updatable );
		basicValue.getColumnContainer().addColumn( column );
		ColumnBinder.registerColumnNameBinding(
				basicValue.getColumnContainer(),
				ColumnBinder.logicalColumnName( selectableIntent.columnSource(), defaultColumnName ),
				column,
				bindingOptions,
				bindingState
		);

		return ProcessedSelectable.column( column );
	}

	public static void applyChecks(BasicValueIntent basicValueIntent, org.hibernate.mapping.Column column) {
		for ( Check check : basicValueIntent.checks() ) {
			if ( org.hibernate.internal.util.StringHelper.isNotEmpty( check.constraints() ) ) {
				column.addCheckConstraint( new org.hibernate.mapping.CheckConstraint(
						org.hibernate.internal.util.StringHelper.nullIfEmpty( check.name() ),
						check.constraints()
				) );
			}
		}
	}

	public static void applyColumnTransformer(
			BasicValueIntent selectableIntent,
			Property property,
			org.hibernate.mapping.Column column) {
		applyColumnTransformer( selectableIntent, property.getName(), column );
	}

	public static void applyColumnTransformer(
			BasicValueIntent selectableIntent,
			String propertyName,
			org.hibernate.mapping.Column column
	) {
		final String targetColumnName = selectableIntent.columnTransformerName();
		if ( targetColumnName != null
				&& !targetColumnName.isBlank()
				&& !targetColumnName.equals( column.getName() ) ) {
			return;
		}

		final String writeExpression = selectableIntent.customWriteExpression();
		if ( writeExpression != null
				&& !writeExpression.isBlank()
				&& org.hibernate.internal.util.StringHelper.count( writeExpression, '?' ) != 1 ) {
			throw new AnnotationException(
					"Write expression in '@ColumnTransformer' for property '" + propertyName
							+ "' and column '" + column.getName() + "' must contain exactly one placeholder character ('?')"
			);
		}

		final String readExpression = selectableIntent.customReadExpression();
		column.setResolvedCustomRead( readExpression == null || readExpression.isBlank() ? null : readExpression );
		column.setCustomWrite( writeExpression == null || writeExpression.isBlank() ? null : writeExpression );
	}

	private static Formula formula(BasicValueIntent selectableIntent) {
		final Formula formula = new Formula( selectableIntent.formulaExpression() );
		formula.setSelectableName( selectableIntent.formulaSelectableName() );
		return formula;
	}

	/// The selectable materialized for a basic value intent.
	///
	/// Formula-valued intents do not produce a column.  Callers that require a
	/// physical column, such as version binding, should call [#requireColumn]
	/// instead of interpreting a nullable column return value.
	public record ProcessedSelectable(@Nullable org.hibernate.mapping.Column column) {
		public static ProcessedSelectable column(org.hibernate.mapping.Column column) {
			return new ProcessedSelectable( column );
		}

		public static ProcessedSelectable formula() {
			return new ProcessedSelectable( null );
		}

		public org.hibernate.mapping.Column requireColumn(String role) {
			if ( column == null ) {
				throw new MappingException( "Expected a physical column while materializing '" + role + "', but found a formula" );
			}
			return column;
		}
	}

}
