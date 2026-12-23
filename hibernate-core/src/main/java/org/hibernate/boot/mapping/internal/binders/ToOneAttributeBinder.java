package org.hibernate.boot.mapping.internal.binders;

import org.hibernate.boot.models.annotations.internal.LegacyOneToOneXmlAnnotation;
import org.hibernate.type.ForeignKeyDirection;
import org.hibernate.mapping.JoinedSubclass;
import org.hibernate.mapping.Selectable;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.SQLJoinTableRestriction;
import org.hibernate.annotations.SqlFragmentAlias;
import org.hibernate.mapping.ToOne;
import static org.hibernate.boot.models.internal.DialectOverrideAnnotationHelper.getOverridableAnnotation;
import org.hibernate.boot.model.naming.internal.ColumnNameHelper;

import org.hibernate.boot.mapping.spi.ValueNature;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import org.hibernate.MappingException;
import org.hibernate.boot.mapping.internal.relational.ColumnNameCorrespondence;
import org.hibernate.AnnotationException;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.annotations.PropertyRef;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.boot.model.source.spi.AttributePath;
import org.hibernate.boot.mapping.internal.materialize.ToOneMaterializationHelper;
import org.hibernate.boot.mapping.internal.sources.ColumnSource;
import org.hibernate.boot.mapping.internal.sources.ForeignKeySource;
import org.hibernate.boot.mapping.internal.sources.ToOneSource;
import org.hibernate.boot.mapping.internal.sources.ToOneSource.JoinColumnOrFormulaSource;
import org.hibernate.boot.mapping.internal.view.AttributeBindingView;
import org.hibernate.boot.mapping.internal.context.BindingContext;
import org.hibernate.boot.mapping.internal.context.BindingOptions;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.mapping.internal.relational.TableReference;
import org.hibernate.boot.mapping.internal.categorize.AttributeMetadataImplementor;
import org.hibernate.boot.mapping.internal.categorize.SingularAttributeMetadataImpl;
import org.hibernate.boot.mapping.internal.categorize.EntityTypeMetadataImpl;
import org.hibernate.boot.mapping.internal.categorize.AbstractIdentifiableTypeMetadata;
import org.hibernate.boot.mapping.internal.categorize.ValueMetadataImpl;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.FetchProfile;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.OneToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.SortableValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.ColumnContainer;
import org.hibernate.mapping.Value;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.TypeDetails;

import jakarta.annotation.Nonnull;
import jakarta.persistence.FetchType;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.MapsId;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;
import jakarta.persistence.SecondaryTable;

import static org.hibernate.boot.BootLogging.BOOT_LOGGER;
import static org.hibernate.boot.mapping.internal.materialize.ToOneMaterializationHelper.applyOnDelete;

/// Binds to-one attributes and association values.
///
/// The immediate work is to create a `ManyToOne` or inverse `OneToOne` mapping
/// value, bind its local columns or join table, and attach it to the owning
/// property.  Order-sensitive pieces are made explicit as typed pending state:
///
/// - non-primary-key targets become [AssociationTargetBinding]
/// - `@MapsId` associations become [DerivedIdentifierBinding]
/// - inverse one-to-one associations become [InverseToOneAssociationBinding]
/// - physical constraints become [ForeignKeyBinding] or [TableForeignKeyBinding]
///
/// This keeps source-level association facts close to the member binder while
/// letting later phases resolve target, identifier, table-key, and constraint
/// details deterministically.
///
/// @since 9.0
/// @author Steve Ebersole
class ToOneAttributeBinder {
	private final AbstractIdentifiableTypeMetadata ownerType;
	private final AttributeBindingView attributeBinding;
	private final PersistentClass ownerBinding;
	private final AttributeMetadataImplementor attributeMetadata;
	private final ColumnContainer primaryTable;
	private final ModelBinders modelBinders;
	private final BindingOptions bindingOptions;
	private final BindingState bindingState;
	private final BindingContext bindingContext;

	ToOneAttributeBinder(
			AbstractIdentifiableTypeMetadata ownerType,
			AttributeBindingView attributeBinding,
			PersistentClass ownerBinding,
			AttributeMetadataImplementor attributeMetadata,
			ColumnContainer primaryTable,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		this.ownerType = ownerType;
		this.attributeBinding = attributeBinding;
		this.ownerBinding = ownerBinding;
		this.attributeMetadata = attributeMetadata;
		this.primaryTable = primaryTable;
		this.modelBinders = modelBinders;
		this.bindingOptions = bindingOptions;
		this.bindingState = bindingState;
		this.bindingContext = bindingContext;
	}

	Value bind(Property property, boolean registerTableColumns) {
		final MemberDetails member = attributeBinding.member();
		final AssociationOverride associationOverride = attributeBinding.toOneValueIntent().associationOverride();
		final ToOneSource source = ToOneSource.create(
				member,
				ownerType.getClassDetails().getClassName(),
				attributeBinding.attributeName(),
				associationOverride,
				bindingContext.getModelsContext(),
				attributeBinding.resolvedType()
		);
		if ( source.isInverseOneToOne() ) {
			return bindInverseOneToOne( source, property );
		}
		return bindToOneValue(
				ownerType,
				ownerBinding,
				ownerType.getClassDetails().getClassName(),
				attributeBinding.attributeName(),
				AttributePath.parse( attributeBinding.attributeName() ),
				member,
				attributeBinding.resolvedType(),
				property,
				primaryTable,
				associationOverride,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext,
				registerTableColumns
		);
	}

	static ManyToOne bindToOne(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			String ownerClassName,
			String propertyName,
			MemberDetails member,
			Property property,
			ColumnContainer primaryTable,
			AssociationOverride associationOverride,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		return bindToOne(
				ownerType,
				ownerBinding,
				ownerClassName,
				propertyName,
				member,
				null,
				property,
				primaryTable,
				associationOverride,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext
		);
	}

	static ManyToOne bindToOne(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			String ownerClassName,
			String propertyName,
			MemberDetails member,
			TypeDetails resolvedType,
			Property property,
			ColumnContainer primaryTable,
			AssociationOverride associationOverride,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		return (ManyToOne) bindToOneValue(
				ownerType,
				ownerBinding,
				ownerClassName,
				propertyName,
				member,
				resolvedType,
				property,
				primaryTable,
				associationOverride,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext
		);
	}

	static Value bindToOneValue(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			String ownerClassName,
			String propertyName,
			MemberDetails member,
			TypeDetails resolvedType,
			Property property,
			ColumnContainer primaryTable,
			AssociationOverride associationOverride,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		return bindToOneValue(
				ownerType,
				ownerBinding,
				ownerClassName,
				propertyName,
				AttributePath.parse( propertyName ),
				member,
				resolvedType,
				property,
				primaryTable,
				associationOverride,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext
		);
	}

	static Value bindToOneValue(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			String ownerClassName,
			String propertyName,
			AttributePath implicitNamingPath,
			MemberDetails member,
			TypeDetails resolvedType,
			Property property,
			ColumnContainer primaryTable,
			AssociationOverride associationOverride,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		return bindToOneValue(
				ownerType,
				ownerBinding,
				ownerClassName,
				propertyName,
				implicitNamingPath,
				member,
				resolvedType,
				property,
				primaryTable,
				associationOverride,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext,
				true
		);
	}

	static Value bindToOneValue(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			String ownerClassName,
			String propertyName,
			AttributePath implicitNamingPath,
			MemberDetails member,
			TypeDetails resolvedType,
			Property property,
			ColumnContainer primaryTable,
			AssociationOverride associationOverride,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext,
			boolean registerTableColumns) {
		final ToOneSource source = ToOneSource.create(
				member,
				ownerClassName,
				propertyName,
				implicitNamingPath,
				associationOverride,
				bindingContext.getModelsContext(),
				resolvedType
		);
		if ( registerTableColumns && source.associationOverride() != null
				&& source.associationOverride().joinColumns().length == 0 && source.joinTable() == null ) {
			throw new AnnotationException( "Association override for '" + ownerBinding.getClassName() + "."
					+ implicitNamingPath.getFullPath() + "' must specify 'joinColumns' (foreign key '"
					+ source.associationOverride().foreignKey().name() + "')" );
		}
		if ( source.isInverseOneToOne() ) {
			return bindInverseOneToOne(
					source,
					ownerType,
					ownerBinding,
					new SingularAttributeMetadataImpl(
							propertyName,
							member,
							new ValueMetadataImpl(
									resolvedType,
									ValueNature.TO_ONE
							)
					),
					property,
					primaryTable,
					ownerClassName,
					propertyName,
					member,
					bindingOptions,
					bindingState,
					bindingContext
			);
		}
		if ( source.oneToOne() != null && source.hasPrimaryKeyJoinColumnSpecification() ) {
			return bindOwningPrimaryKeyOneToOne(
					source,
					ownerType,
					ownerBinding,
					ownerClassName,
					propertyName,
					member,
					property,
					primaryTable,
					bindingOptions,
					bindingState,
					bindingContext
			);
		}
		return bindToOne(
				source,
				ownerType,
				ownerBinding,
				ownerClassName,
				propertyName,
				member,
				property,
				primaryTable,
				modelBinders,
				bindingOptions,
				bindingState,
				bindingContext,
				registerTableColumns
		);
	}

	private static OneToOne bindOwningPrimaryKeyOneToOne(
			ToOneSource source,
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			String ownerClassName,
			String propertyName,
			MemberDetails member,
			Property property,
			ColumnContainer primaryTable,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		final TargetEntityBinding target = resolveTargetEntityBinding( source, bindingState, bindingContext );
		final OneToOne value = new OneToOne(
				bindingState.getMetadataBuildingContext(),
				primaryTable,
				ownerBinding
		);
		value.setPropertyName( propertyName );
		value.setReferencedEntityName( target.entityName() );
		value.setTypeName( target.entityName() );
		value.setTypeUsingReflection( ownerClassName, propertyName, bindingState.getClassLoaderService() );
		final FetchType fetchType = effectiveFetchType( source, bindingOptions );
		applyLazy( source, value, ownerBinding, fetchType );
		ToOneMaterializationHelper.applyFetchMode( source, value, ownerBinding, fetchType );
		final boolean optional = source.optional() && allowsNull( member );
		value.setConstrained( !optional );
		value.setForeignKeyType( ForeignKeyDirection.TO_PARENT );
		applyOnDelete( member, value );
		applyAssociationRestrictions( member, value, bindingState );
		applyFetchProfileOverrides( source, ownerBinding, propertyName, bindingState );
		property.setOptional( optional );
		property.setCascade( source.cascades( bindingState ), source.orphanRemoval() );
		final MapsId mapsId = member.getDirectAnnotationUsage( MapsId.class );
		if ( mapsId != null ) {
			bindingState.addDerivedIdentifierBinding( new DerivedIdentifierBinding(
					ownerType,
					ownerBinding,
					property,
					value,
					target.typeBinder(),
					true,
					mapsId.value(),
					source.valueJoinColumns( null ),
					target.identifierColumns(),
					source.valueForeignKeySource( null )
			) );
		}
		if ( mapsId == null && !optional ) {
			bindingState.addForeignKeyBinding( new ForeignKeyBinding( ownerBinding, value, source.valueForeignKeySource( null ),
					ForeignKeyResolution.identifier( value, target.entityName(), SelectableOrderResolver.resolveByTargetOrder(
							ownerBinding.getIdentifier().getColumns(), target.identifierColumns(), ownerClassName + "." + propertyName ) ) ) );
		}
		return value;
	}

	private static ToOne bindToOne(
			ToOneSource source,
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			String ownerClassName,
			String propertyName,
			MemberDetails member,
			Property property,
			ColumnContainer primaryTable,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext,
			boolean registerTableColumns) {
		final TargetEntityBinding target = resolveTargetEntityBinding( source, bindingState, bindingContext );
		final JoinTable joinTable = source.joinTable();
		final ColumnContainer associationTable = !registerTableColumns ? primaryTable : joinTable == null
				? resolveAssociationTable( source, primaryTable, bindingState )
				: bindAssociationTable(
						ownerType,
						ownerBinding,
						primaryTable,
						propertyName,
						target,
						joinTable,
						source.notFound() != null,
						modelBinders,
						bindingOptions,
						bindingState,
						bindingContext
				);

		if ( joinTable != null ) {
			final var restriction = member.getDirectAnnotationUsage( SQLJoinTableRestriction.class );
			if ( restriction != null ) {
				for ( Join join : ownerBinding.getJoins() ) {
					if ( join.getTable() == associationTable ) { join.setSqlRestriction( restriction.value() ); }
				}
			}
		}
		final ManyToOne value = new ManyToOne(
				bindingState.getMetadataBuildingContext(),
				associationTable
		);
		value.setReferencedEntityName( target.entityName() );
		value.setTypeName( target.entityName() );
		if ( !registerTableColumns ) {
			value.disableForeignKey();
		}
		final var completedValue = new AtomicReference<ToOne>( value );
		final Runnable completion = () -> {
			final ToOne completed = completeToOne( source, ownerType, ownerBinding, ownerClassName,
					propertyName, member, property, associationTable, value, bindingOptions, bindingState, bindingContext, registerTableColumns );
			completedValue.set( completed );
			if ( completed != value ) { property.setValue( completed ); }
		};
		if ( member.getDirectAnnotationUsage( MapsId.class ) == null && requiresDeferredNaming( source, target, bindingState ) ) {
			bindingState.addDeferredJoinColumnBinding( completion );
		}
		else {
			completion.run();
		}
		return completedValue.get();
	}

	private static boolean requiresDeferredNaming(ToOneSource source, TargetEntityBinding target, BindingState state) {
		final var joins = source.valueJoinColumns( source.joinTable() );
		return JoinColumnNaming.requiresDeferred( target.typeBinder(), joins.stream().map( JoinColumn::name ).toList(),
				joins.stream().map( JoinColumn::referencedColumnName ).toList(), state );
	}

	private static ToOne completeToOne(
			ToOneSource source, AbstractIdentifiableTypeMetadata ownerType, PersistentClass ownerBinding,
			String ownerClassName, String propertyName, MemberDetails member, Property property,
			ColumnContainer associationTable, ManyToOne value, BindingOptions bindingOptions,
			BindingState bindingState, BindingContext bindingContext, boolean registerTableColumns) {
		final TargetEntityBinding target = resolveTargetEntityBinding( source, bindingState, bindingContext );
		final JoinTable joinTable = source.joinTable();
		final List<JoinColumnOrFormulaSource> valueJoinColumns = source.valueJoinColumnsOrFormulas(
				joinTable,
				bindingState.getDatabase().getDialect()
		);
		final PropertyRef propertyRef = source.propertyRef();
		final boolean referenceToPrimaryKey = propertyRef == null
				&& referencesPrimaryKeySources( valueJoinColumns, target, bindingState.getDatabase(), bindingState.getRelationalModelCorrespondences().columnNames(), ownerClassName + "." + propertyName );
		final List<Column> referencedPropertyColumns = List.of();
		final MapsId mapsId = member.getDirectAnnotationUsage( MapsId.class );
		value.setPropertyName( source.implicitNamingPath().getFullPath() );
		value.setReferencedEntityName( target.entityName() );
		value.setReferenceToPrimaryKey( referenceToPrimaryKey );
		value.setTypeName( target.entityName() );
		value.setTypeUsingReflection( ownerClassName, propertyName, bindingState.getClassLoaderService() );
		final FetchType fetchType = effectiveFetchType( source, bindingOptions );
		applyLazy( source, value, ownerBinding, fetchType );
		ToOneMaterializationHelper.applyFetchMode( source, value, ownerBinding, fetchType );
		applyOnDelete( member, value );
		applyAssociationRestrictions( member, value, bindingState );
		applyNotFound( source, value );
		applyFetchProfileOverrides( source, ownerBinding, propertyName, bindingState );

		final boolean logicalOneToOne = isLogicalOneToOne( source, joinTable );
		if ( logicalOneToOne ) {
			value.markAsLogicalOneToOne();
		}

		final boolean optional = ( mapsId == null || value.isIgnoreNotFound() ) && source.optional() && allowsNull( member );
		if ( optional && value.isIgnoreNotFound() ) {
			value.setNullable( true );
		}
		property.setOptional( optional );
		property.setCascade( source.cascades( bindingState ), source.orphanRemoval() );
		final List<Column> sharedIdentifierColumns = resolveSharedIdentifierColumns(
				ownerType,
				ownerBinding,
				associationTable,
				bindingState
		);
		boolean unconstrainedSharedIdentifierOneToOne = false;

		if ( mapsId == null ) {
			final boolean valueColumnsOptional = joinTable == null && optional;
			if ( propertyRef == null ) {
			bindJoinColumns(
					valueJoinColumns,
					value,
					target,
					associationTable,
					referenceToPrimaryKey,
					sharedIdentifierColumns,
					bindingState.getDatabase(),
					referencedPropertyColumns,
					logicalOneToOne && !hasFormula( valueJoinColumns ),
					valueColumnsOptional,
					ownerBinding,
					source,
					ownerClassName + "." + propertyName,
					bindingOptions,
					bindingState,
					registerTableColumns
			);
			}
			if ( referenceToPrimaryKey ) {
				value.setSorted( true );
			}
			unconstrainedSharedIdentifierOneToOne = isUnconstrainedSharedIdentifierOneToOne(
					value,
					logicalOneToOne,
					optional,
					sharedIdentifierColumns,
					bindingState.getDatabase()
			);
			property.setOptional(
					joinTable == null
							? optional && ( value.isNullable() || unconstrainedSharedIdentifierOneToOne )
							: optional
			);
			if ( unconstrainedSharedIdentifierOneToOne ) {
				value.setNullable( true );
			}
		}
		else {
			if ( !referenceToPrimaryKey ) {
				bindJoinColumns(
						valueJoinColumns,
						value,
						target,
						associationTable,
						false,
						sharedIdentifierColumns,
						bindingState.getDatabase(),
						referencedPropertyColumns,
						logicalOneToOne && !hasFormula( valueJoinColumns ),
						false,
						ownerBinding,
						source,
						ownerClassName + "." + propertyName,
						bindingOptions,
						bindingState,
						registerTableColumns
				);
			}
			bindingState.addDerivedIdentifierBinding( new DerivedIdentifierBinding(
					ownerType,
					ownerBinding,
					property,
					value,
					target.typeBinder(),
					referenceToPrimaryKey,
					mapsId.value(),
					source.valueJoinColumns( joinTable ),
					target.identifierColumns(),
					source.valueForeignKeySource( joinTable )
			) );
		}
		if ( propertyRef != null ) {
			value.setReferencedPropertyName( propertyRef.value() );
			bindingState.addAssociationTargetBinding( new AssociationTargetBinding(
					ownerBinding, value, target.typeBinder(), List.of(), ownerClassName + "." + propertyName,
					new PropertyReferenceColumnBinding( source, target, valueJoinColumns, sharedIdentifierColumns,
							logicalOneToOne && !hasFormula( valueJoinColumns ), joinTable == null && optional,
							ownerBinding, bindingOptions, registerTableColumns ) ) );
		}
		if ( !referenceToPrimaryKey && propertyRef == null ) {
			bindingState.addAssociationTargetBinding( new AssociationTargetBinding(
					ownerBinding,
					value,
					target.typeBinder(),
					referencedColumnNamesSources( valueJoinColumns ),
					ownerClassName + "." + propertyName
			) );
		}
		if ( registerTableColumns && associationTable instanceof Table && mapsId == null && !unconstrainedSharedIdentifierOneToOne ) {
			bindingState.addForeignKeyBinding( new ForeignKeyBinding(
					ownerBinding,
					value,
					source.valueForeignKeySource( joinTable ),
					resolvePrimaryKeyForeignKey(
							value,
							target.identifierColumns(),
							referenceToPrimaryKey,
							ownerClassName + "." + propertyName
					),
					propertyRef != null
							? List.of()
							: referencedColumnNamesSources( valueJoinColumns )
			) );
		}
		if ( source.oneToOne() != null && value.hasFormula() && referenceToPrimaryKey && joinTable == null
				&& ( physicalColumns( value ).isEmpty() && source.notFound() == null
						|| !(source.oneToOne() instanceof LegacyOneToOneXmlAnnotation)
								&& physicalColumns( value ).stream().anyMatch( column -> isSharedIdentifierColumn( column, sharedIdentifierColumns, bindingState.getDatabase() ) ) ) ) {
			final var oneToOne = new OneToOne( bindingState.getMetadataBuildingContext(), associationTable, ownerBinding );
			oneToOne.setPropertyName( value.getPropertyName() );
			oneToOne.setReferencedEntityName( value.getReferencedEntityName() );
			oneToOne.setReferenceToPrimaryKey( true );
			oneToOne.setTypeName( value.getTypeName() );
			oneToOne.setLazy( value.isLazy() );
			oneToOne.setUnwrapProxy( value.isUnwrapProxy() );
			oneToOne.setUnwrapProxyImplicit( value.isUnwrapProxyImplicit() );
			oneToOne.setFetchStyle( value.getFetchStyle() );
			oneToOne.setConstrained( !optional );
			oneToOne.setForeignKeyType( ForeignKeyDirection.TO_PARENT );
			oneToOne.copyRestrictions( value );
			oneToOne.setOnDeleteAction( value.getOnDeleteAction() );
			for ( Selectable selectable : value.getSelectables() ) {
				if ( selectable instanceof Formula formula ) { oneToOne.addFormula( formula ); }
				else { oneToOne.addColumn( (Column) selectable, false, false ); }
			}
			return oneToOne;
		}
		return value;
	}

	private static boolean isUnconstrainedSharedIdentifierOneToOne(
			ManyToOne value,
			boolean logicalOneToOne,
			boolean optional,
			List<Column> sharedIdentifierColumns,
			Database database) {
		if ( !logicalOneToOne || !optional || sharedIdentifierColumns.isEmpty() ) {
			return false;
		}
		if ( value.hasFormula() ) {
			return false;
		}
		final List<Column> valueColumns = value.getColumns();
		if ( valueColumns.size() != sharedIdentifierColumns.size() ) {
			return false;
		}
		for ( Column column : valueColumns ) {
			if ( !isSharedIdentifierColumn( column, sharedIdentifierColumns, database ) ) {
				return false;
			}
		}
		return true;
	}

	private static boolean isLogicalOneToOne(ToOneSource source, JoinTable joinTable) {
		if ( source.isLogicalOneToOne() ) {
			return true;
		}

		final List<JoinColumn> joinColumns = source.valueJoinColumns( joinTable );
		return joinColumns.size() == 1 && joinColumns.get( 0 ).unique();
	}

	private static List<Column> physicalColumns(ToOne value) {
		return value.getSelectables().stream().filter( Column.class::isInstance ).map( Column.class::cast ).toList();
	}

	private static boolean hasFormula(List<JoinColumnOrFormulaSource> joinColumns) {
		for ( JoinColumnOrFormulaSource joinColumn : joinColumns ) {
			if ( joinColumn.formula() != null ) {
				return true;
			}
		}
		return false;
	}

	private static boolean allowsNull(MemberDetails member) {
		return !member.hasDirectAnnotationUsage( Nonnull.class );
	}

	private static ForeignKeyResolution resolvePrimaryKeyForeignKey(
			ManyToOne value,
			List<Column> targetIdentifierColumns,
			boolean referenceToPrimaryKey,
			String sourceRole) {
		if ( !referenceToPrimaryKey || !value.isConstrained() ) {
			return null;
		}
		return ForeignKeyResolution.identifier(
				value,
				value.getReferencedEntityName(),
				SelectableOrderResolver.resolveByTargetOrder(
						value.getColumns(),
						targetIdentifierColumns,
						sourceRole
				)
		);
	}

	private OneToOne bindInverseOneToOne(ToOneSource source, Property property) {
		return bindInverseOneToOne(
				source,
				ownerType,
				ownerBinding,
				attributeMetadata,
				property,
				primaryTable,
				ownerType.getClassDetails().getClassName(),
				attributeBinding.attributeName(),
				attributeBinding.member(),
				bindingOptions,
				bindingState,
				bindingContext
		);
	}

	private static OneToOne bindInverseOneToOne(
			ToOneSource source,
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			AttributeMetadataImplementor attributeMetadata,
			Property property,
			ColumnContainer primaryTable,
			String ownerClassName,
			String propertyName,
			MemberDetails member,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		final TargetEntityBinding target = resolveTargetEntityBinding( source, bindingState, bindingContext );
		if ( source.hasExplicitJoinColumnOverride() ) {
			final String concreteOwnerName = ownerBinding == null
					? ownerType.getClassDetails().getClassName()
					: ownerBinding.getClassName();
			throw new AnnotationException(
					"Association '" + propertyName + "' in entity '" + concreteOwnerName
							+ "' is 'mappedBy' a different entity and may not explicitly specify the '@JoinColumn'"
			);
		}
		final OneToOne value = new OneToOne(
				bindingState.getMetadataBuildingContext(),
				primaryTable,
				ownerBinding
		);
		value.setPropertyName( propertyName );
		value.setReferencedEntityName( target.entityName() );
		value.setTypeName( target.entityName() );
		value.setTypeUsingReflection( ownerClassName, propertyName, bindingState.getClassLoaderService() );
		final FetchType fetchType = effectiveFetchType( source, bindingOptions );
		applyLazy( source, value, ownerBinding, fetchType );
		ToOneMaterializationHelper.applyFetchMode( source, value, ownerBinding, fetchType );
		final boolean optional = source.optional() && allowsNull( member );
		value.setConstrained( !optional );
		value.setForeignKeyType( org.hibernate.type.ForeignKeyDirection.TO_PARENT );
		value.setMappedByProperty( source.oneToOne().mappedBy() );
		applyOnDelete( member, value );
		applyAssociationRestrictions( member, value, bindingState );
		property.setOptional( optional );
		property.setCascade( source.cascades( bindingState ), source.orphanRemoval() );

		bindingState.addInverseToOneAssociationBinding( new InverseToOneAssociationBinding(
				ownerType,
				ownerBinding,
				attributeMetadata,
				property,
				value,
				target.entityNaming().getClassDetails(),
				source.oneToOne().mappedBy()
		) );
		final MapsId mapsId = member.getDirectAnnotationUsage( MapsId.class );
		if ( mapsId != null ) {
			bindingState.addDerivedIdentifierBinding( new DerivedIdentifierBinding(
					ownerType,
					ownerBinding,
					property,
					value,
					target.typeBinder(),
					true,
					mapsId.value(),
					List.of(),
					target.identifierColumns(),
					source.valueForeignKeySource( null )
			) );
		}
		return value;
	}

	private static void applyNotFound(ToOneSource source, ManyToOne value) {
		final NotFound notFound = source.notFound();
		if ( notFound != null ) {
			value.setNotFoundAction( notFound.action() );
		}
		else if ( source.isLogicalOneToOne()
				&& source.optional()
				&& ( source.member().getDirectAnnotationUsage( PrimaryKeyJoinColumn.class ) != null
					|| source.member().getDirectAnnotationUsage( PrimaryKeyJoinColumns.class ) != null ) ) {
			value.setNotFoundAction( NotFoundAction.IGNORE );
		}
	}

	private static void applyLazy(
			ToOneSource source,
			org.hibernate.mapping.ToOne value,
			PersistentClass ownerBinding,
			FetchType fetchType) {
		if ( source.notFound() != null ) {
			if ( fetchType == FetchType.LAZY ) {
				BOOT_LOGGER.ignoreNotFoundWithFetchTypeLazy( ownerBinding.getEntityName(), source.propertyName() );
			}
			value.setLazy( false );
			value.setUnwrapProxy( true );
		}
		else {
			final boolean eager = fetchType != FetchType.LAZY;
			value.setLazy( !eager );
			value.setUnwrapProxy( eager );
			value.setUnwrapProxyImplicit( true );
		}
	}

	private static void applyFetchProfileOverrides(
			ToOneSource source,
			PersistentClass ownerBinding,
			String propertyName,
			BindingState bindingState) {
		for ( FetchProfileOverride override : source.fetchProfileOverrides() ) {
			final FetchProfile profile = bindingState.getFetchProfile( override.profile() );
			if ( profile == null ) {
				throw new AnnotationException( "Property '" + ownerBinding.getEntityName() + "." + propertyName
						+ "' refers to an unknown fetch profile named '" + override.profile() + "'" );
			}
			if ( override.fetch() == FetchType.LAZY
					&& override.mode() == org.hibernate.annotations.FetchMode.NESTED ) {
				throw new AnnotationException( "Property '" + ownerBinding.getEntityName() + "." + propertyName
						+ "' has a '@FetchProfileOverride' with 'fetch=LAZY' and 'mode=NESTED'"
						+ " (nested fetching is eager by nature)" );
			}
			profile.addFetch( new FetchProfile.Fetch(
					ownerBinding.getEntityName(),
					propertyName,
					override.mode(),
					override.fetch()
			) );
		}
	}

	static void bindPropertyReferenceColumns(AssociationTargetBinding binding, List<Column> targetColumns, BindingState state) {
		final var pending = binding.propertyReferenceColumns();
		if ( pending != null ) {
			bindJoinColumns( pending.joinColumns(), binding.value(), pending.target(), binding.value().getColumnContainer(), false,
					pending.sharedIdentifierColumns(), state.getDatabase(), targetColumns, pending.uniqueByDefault(), pending.optional(),
					pending.ownerBinding(), pending.source(), binding.role(), pending.options(), state, pending.registerTableColumns() );
		}
	}

	private static void bindJoinColumns(
			List<JoinColumnOrFormulaSource> joinColumnAnns,
			ManyToOne value,
			TargetEntityBinding target,
			ColumnContainer table,
			boolean referenceToPrimaryKey,
			List<Column> sharedIdentifierColumns,
			Database database,
			List<Column> referencedPropertyColumns,
			boolean uniqueByDefault,
			boolean optional,
			PersistentClass ownerBinding,
			ToOneSource source,
			String sourceRole,
			BindingOptions bindingOptions,
			BindingState bindingState,
			boolean registerTableColumns) {
		final List<Column> targetColumns = referenceToPrimaryKey
				? referencedPrimaryKeyColumns( joinColumnAnns, target, database, bindingState.getRelationalModelCorrespondences().columnNames() )
				: referencedPropertyColumns.isEmpty() ? target.identifierColumns() : referencedPropertyColumns;

		if ( ( referenceToPrimaryKey || !referencedPropertyColumns.isEmpty() )
				&& !joinColumnAnns.isEmpty()
				&& joinColumnAnns.size() != targetColumns.size() ) {
			throw new MappingException(
					"Association '" + sourceRole + "' has " + joinColumnAnns.size()
							+ " join selectables but its target identifier has " + targetColumns.size() + " columns"
			);
		}

		final var positionalJoinColumns = referenceToPrimaryKey && joinColumnAnns.stream().noneMatch(
				join -> join.formula() != null || StringHelper.isNotEmpty( join.referencedColumnName() )
		)
				? IdentifierColumnOrder.orderPositionalJoins(
						joinColumnAnns,
						targetColumns,
						target.entityIdentifierBinding(),
						bindingState,
						sourceRole
				)
				: joinColumnAnns;
		final List<JoinColumnOrFormulaSource> orderedJoinColumns = referenceToPrimaryKey
				? orderJoinColumnSources(
						positionalJoinColumns,
						targetColumns,
						database,
						source.ownerClassName(),
						source.propertyName(),
					bindingState.getRelationalModelCorrespondences().columnNames()
				)
				: joinColumnAnns;
		final int columnCount = referenceToPrimaryKey || !referencedPropertyColumns.isEmpty() && joinColumnAnns.isEmpty()
				? targetColumns.size()
				: joinColumnAnns.size();
		for ( int i = 0; i < columnCount; i++ ) {
			final JoinColumnOrFormulaSource joinColumnAnn = orderedJoinColumns.isEmpty() ? null : orderedJoinColumns.get( i );
			final String targetColumnName = referenceToPrimaryKey || !referencedPropertyColumns.isEmpty()
					? logicalTargetColumnName( target.primaryTable(), targetColumns.get( i ), bindingState )
					: joinColumnAnn.referencedColumnName();
			final Supplier<String> implicitName = JoinColumnNaming.toOne(
					ownerBinding, target.typeBinder().getTypeBinding(), source.implicitNamingPath().getFullPath(),
					target.primaryTable(), targetColumns,
					orderedJoinColumns.stream().map( JoinColumnOrFormulaSource::referencedColumnName ).toList(), i, bindingState, source.joinTable() != null );
			if ( joinColumnAnn != null && joinColumnAnn.formula() != null ) {
				value.addFormula( new Formula( joinColumnAnn.formula().value() ) );
				continue;
			}
			final Column column = ColumnBinder.bindColumn(
					ColumnSource.from( joinColumnAnn == null ? null : joinColumnAnn.column() ),
					implicitName,
					uniqueByDefault,
					optional,
					bindingOptions,
					bindingState
			);
			if ( joinColumnAnn == null || joinColumnAnn.column() == null ) {
				final boolean nullable = column.isNullable();
				column.copy( targetColumns.get( i ) );
				if ( referenceToPrimaryKey && targetColumns.get( i ).getValueTransformerFactory() != null ) {
					column.setValueTransformerFactory( new Column.IdentifierTransformerFactory( targetColumns.get( i ) ) );
				}
				column.setNullable( nullable );
			}
			if ( uniqueByDefault ) {
				column.setUnique( true );
			}
			if ( !optional ) {
				column.setNullable( false );
			}
			if ( registerTableColumns ) {
				table.addColumn( column );
				ColumnBinder.registerColumnNameBinding(
						table,
						ColumnBinder.logicalColumnName(
								ColumnSource.from( joinColumnAnn == null ? null : joinColumnAnn.column() ),
								implicitName
						),
						column,
						bindingOptions,
						bindingState
				);
				if ( joinColumnAnn == null || joinColumnAnn.column() == null ) {
					registerImplicitTerminalColumnAlias( table, source, targetColumnName, column, bindingState );
				}
			}
			else {
				bindingState.getRelationalModelCorrespondences().columnNames().registerDeclarationName( column,
						ColumnBinder.logicalColumnName( ColumnSource.from( joinColumnAnn == null ? null : joinColumnAnn.column() ), implicitName ) );
			}
			final boolean sharedIdentifierColumn = source.oneToOne() != null
					&& !(source.oneToOne() instanceof LegacyOneToOneXmlAnnotation)
					&& isSharedIdentifierColumn( column, sharedIdentifierColumns, database );
			value.addColumn(
					column,
					!sharedIdentifierColumn
							&& ( joinColumnAnn == null || joinColumnAnn.column() == null || joinColumnAnn.column().insertable() ),
					!sharedIdentifierColumn
					&& ( joinColumnAnn == null || joinColumnAnn.column() == null || joinColumnAnn.column().updatable() )
			);
		}
		if ( source.oneToOne() != null && !(source.oneToOne() instanceof LegacyOneToOneXmlAnnotation) && value.hasFormula()
				&& physicalColumns( value ).stream().anyMatch( column -> isSharedIdentifierColumn( column, sharedIdentifierColumns, database ) ) ) {
			final var selectables = value.getSelectables();
			int firstColumn = -1;
			for ( int i = 0; i < selectables.size(); i++ ) {
				if ( selectables.get( i ) instanceof Column column ) {
					if ( firstColumn < 0 ) { firstColumn = i; }
					else {
						final String conflict = value.getColumnInsertability()[firstColumn] != value.getColumnInsertability()[i] ? "insertable"
								: value.getColumnUpdateability()[firstColumn] != value.getColumnUpdateability()[i] ? "updatable" : null;
						if ( conflict != null ) {
							throw new MappingException( "Association '" + sourceRole + "' has conflicting effective '" + conflict
									+ "' flags for columns '" + selectables.get( firstColumn ).getText() + "' and '" + column.getText()
									+ "'; shared owner primary-key columns were inferred read-only" );
						}
					}
				}
			}
		}
		if ( !value.hasFormula() && value.getColumns().size() == targetColumns.size() ) {
			final SelectableOrderResolution selectableOrderResolution = hasExplicitReferencedColumnNames( orderedJoinColumns )
					? SelectableOrderResolver.tryResolveByReferencedNames(
							value.getColumns(),
							targetColumns,
							referencedColumnNamesSources( orderedJoinColumns ),
							database,
							sourceRole,
						bindingState.getRelationalModelCorrespondences().columnNames()
					)
					: SelectableOrderResolver.resolveByTargetOrder( value.getColumns(), targetColumns, sourceRole );
			if ( selectableOrderResolution != null ) {
				value.setForeignKeyColumnMappings( selectableOrderResolution.foreignKeyColumnMappings() );
			}
		}
	}

	private static void registerImplicitTerminalColumnAlias(
			ColumnContainer table,
			ToOneSource source,
			String targetColumnName,
			Column column,
			BindingState bindingState) {
		bindingState.getRelationalModelCorrespondences()
				.columnNames()
				.register(
						table,
						bindingState.getDatabase().toLogicalName( source.propertyName() + "_" + targetColumnName, false ),
						column
				);
	}

	private static List<Column> referencedPropertyColumns(TargetEntityBinding target, String referencedPropertyName) {
		final Property property = target.typeBinder().getTypeBinding().getReferencedProperty( referencedPropertyName );
		if ( property.getValue() instanceof Component component ) {
			component.completeShape();
		}
		return new ArrayList<>( property.getColumns() );
	}

	private static boolean hasExplicitReferencedColumnNames(List<JoinColumnOrFormulaSource> joinColumns) {
		return joinColumns.stream().anyMatch( (joinColumn) -> StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) );
	}

	private static String logicalTargetColumnName(Table table, Column targetColumn, BindingState bindingState) {
		final LogicalName logicalName = bindingState.getRelationalModelCorrespondences()
				.columnNames()
				.findLogicalName( table, targetColumn );
		if ( logicalName != null ) {
			return logicalName.toString();
		}
		try {
			return bindingState.getMetadataBuildingContext()
					.getMetadataCollector()
					.getLogicalColumnName( table, ColumnNameHelper.identifier( targetColumn ) );
		}
		catch (MappingException ignored) {
			return targetColumn.getName();
		}
	}



	private static List<Column> resolveSharedIdentifierColumns(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ColumnContainer associationTable,
			BindingState bindingState) {
		final IdentifierBinding entityIdentifierBinding = bindingState.getIdentifierBinding( ownerType.getHierarchy().getRoot() );
		if ( ownerBinding instanceof JoinedSubclass && associationTable == ownerBinding.getTable() ) {
			final var columns = ownerType.getClassDetails().getRepeatedAnnotationUsages( PrimaryKeyJoinColumn.class,
					bindingState.getMetadataBuildingContext().getModelsContext() );
			if ( columns.length > 0 ) { return primaryKeyJoinColumns( columns, bindingState.getDatabase() ); }
		}
		if ( entityIdentifierBinding == null || entityIdentifierBinding.table() != associationTable ) {
			return List.of();
		}
		return entityIdentifierBinding.columns();
	}

	private static boolean isSharedIdentifierColumn(Column column, List<Column> identifierColumns, Database database) {
		for ( Column identifierColumn : identifierColumns ) {
			if ( column.getPhysicalName().equals( identifierColumn.getPhysicalName() ) ) {
				return true;
			}
		}
		return false;
	}

	static boolean referencesPrimaryKey(List<JoinColumn> joinColumns, List<Column> targetColumns, Database database, ColumnNameCorrespondence columnNames) {
		if ( joinColumns.isEmpty()
				|| joinColumns.stream().noneMatch( (joinColumn) -> StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) ) ) {
			return true;
		}
		if ( joinColumns.size() != targetColumns.size() ) {
			return false;
		}
		final ArrayList<Column> unmatchedTargetColumns = new ArrayList<>( targetColumns );
		for ( JoinColumn joinColumn : joinColumns ) {
			final Column targetColumn = findTargetColumn( unmatchedTargetColumns, joinColumn.referencedColumnName(), database, columnNames );
			if ( targetColumn == null ) {
				return false;
			}
			unmatchedTargetColumns.remove( targetColumn );
		}
		return unmatchedTargetColumns.isEmpty();
	}

	private static boolean referencesPrimaryKeySources(
			List<JoinColumnOrFormulaSource> joinColumns,
			TargetEntityBinding target,
			Database database,
			ColumnNameCorrespondence columnNames,
			String sourceRole) {
		final var named = ForeignKeyTargetResolver.findNamedTarget(
				target.typeBinder().getTypeBinding(),
				joinColumns.stream().map( join -> database.toLogicalName( join.referencedColumnName() ) ).toList(),
				columnNames,
				sourceRole
		);
		if ( named != null ) {
			return ForeignKeyTargetResolver.isIdentifierTarget( target.typeBinder().getTypeBinding(), named );
		}

		return referencesPrimaryKeySources( joinColumns, target.identifierColumns(), database, columnNames )
			|| referencesSecondaryTablePrimaryKeySources( joinColumns, target, database );
	}

	private static boolean referencesPrimaryKeySources(
			List<JoinColumnOrFormulaSource> joinColumns,
			List<Column> targetColumns,
			Database database,
			ColumnNameCorrespondence columnNames) {
		if ( joinColumns.isEmpty()
				|| joinColumns.stream().noneMatch( (joinColumn) -> StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) ) ) {
			return true;
		}
		if ( joinColumns.size() != targetColumns.size() ) {
			return false;
		}
		final ArrayList<Column> unmatchedTargetColumns = new ArrayList<>( targetColumns );
		for ( JoinColumnOrFormulaSource joinColumn : joinColumns ) {
			final Column targetColumn = findTargetColumn( unmatchedTargetColumns, joinColumn.referencedColumnName(), database, columnNames );
			if ( targetColumn == null ) {
				return false;
			}
			unmatchedTargetColumns.remove( targetColumn );
		}
		return unmatchedTargetColumns.isEmpty();
	}

	private static List<Column> referencedPrimaryKeyColumns(
			List<JoinColumnOrFormulaSource> joinColumns,
			TargetEntityBinding target,
			Database database,
			ColumnNameCorrespondence columnNames) {
		if ( referencesPrimaryKeySources( joinColumns, target.identifierColumns(), database, columnNames ) ) {
			return target.identifierColumns();
		}
		final PrimaryKeyJoinColumn[] primaryKeyJoinColumns = targetPrimaryKeyJoinColumns( target );
		if ( referencesPrimaryKeyJoinColumns( joinColumns, primaryKeyJoinColumns, database ) ) {
			return primaryKeyJoinColumns( primaryKeyJoinColumns, database );
		}
		final SecondaryTable[] secondaryTables = target.typeBinder()
				.getManagedType()
				.getClassDetails()
				.getRepeatedAnnotationUsages(
						SecondaryTable.class,
						target.typeBinder().getBindingContext().getModelsContext()
				);
		for ( SecondaryTable secondaryTable : secondaryTables ) {
			if ( referencesPrimaryKeyJoinColumns( joinColumns, secondaryTable.pkJoinColumns(), database ) ) {
				return primaryKeyJoinColumns( secondaryTable.pkJoinColumns(), database );
			}
		}
		return target.identifierColumns();
	}

	private static List<Column> primaryKeyJoinColumns(PrimaryKeyJoinColumn[] primaryKeyJoinColumns, Database database) {
		final ArrayList<Column> result = new ArrayList<>( primaryKeyJoinColumns.length );
		for ( PrimaryKeyJoinColumn primaryKeyJoinColumn : primaryKeyJoinColumns ) {
			result.add( new Column( ColumnNameHelper.physicalName( primaryKeyJoinColumn.name(), database ) ) );
		}
		return result;
	}

	private static boolean referencesSecondaryTablePrimaryKeySources(
			List<JoinColumnOrFormulaSource> joinColumns,
			TargetEntityBinding target,
			Database database) {
		if ( joinColumns.isEmpty()
				|| joinColumns.stream().noneMatch( (joinColumn) -> StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) ) ) {
			return false;
		}
		if ( referencesPrimaryKeyJoinColumns( joinColumns, targetPrimaryKeyJoinColumns( target ), database ) ) {
			return true;
		}
		final SecondaryTable[] secondaryTables = target.typeBinder()
				.getManagedType()
				.getClassDetails()
				.getRepeatedAnnotationUsages(
						SecondaryTable.class,
						target.typeBinder().getBindingContext().getModelsContext()
				);
		for ( SecondaryTable secondaryTable : secondaryTables ) {
			if ( referencesPrimaryKeyJoinColumns( joinColumns, secondaryTable.pkJoinColumns(), database ) ) {
				return true;
			}
		}
		return false;
	}

	private static PrimaryKeyJoinColumn[] targetPrimaryKeyJoinColumns(TargetEntityBinding target) {
		final ClassDetails classDetails = target.typeBinder().getManagedType().getClassDetails();
		final PrimaryKeyJoinColumns primaryKeyJoinColumns = classDetails.getDirectAnnotationUsage(
				PrimaryKeyJoinColumns.class
		);
		if ( primaryKeyJoinColumns != null ) {
			return primaryKeyJoinColumns.value();
		}
		return classDetails.getRepeatedAnnotationUsages(
				PrimaryKeyJoinColumn.class,
				target.typeBinder().getBindingContext().getModelsContext()
		);
	}

	private static boolean referencesPrimaryKeyJoinColumns(
			List<JoinColumnOrFormulaSource> joinColumns,
			PrimaryKeyJoinColumn[] primaryKeyJoinColumns,
			Database database) {
		if ( joinColumns.size() != primaryKeyJoinColumns.length ) {
			return false;
		}
		final ArrayList<PrimaryKeyJoinColumn> unmatchedPrimaryKeyJoinColumns = new ArrayList<>(
				List.of( primaryKeyJoinColumns )
		);
		for ( JoinColumnOrFormulaSource joinColumn : joinColumns ) {
			final PrimaryKeyJoinColumn primaryKeyJoinColumn = findPrimaryKeyJoinColumn(
					unmatchedPrimaryKeyJoinColumns,
					joinColumn.referencedColumnName(),
					database
			);
			if ( primaryKeyJoinColumn == null ) {
				return false;
			}
			unmatchedPrimaryKeyJoinColumns.remove( primaryKeyJoinColumn );
		}
		return unmatchedPrimaryKeyJoinColumns.isEmpty();
	}

	private static PrimaryKeyJoinColumn findPrimaryKeyJoinColumn(
			List<PrimaryKeyJoinColumn> primaryKeyJoinColumns,
			String columnName,
			Database database) {
		final LogicalName columnIdentifier = database.toLogicalName( columnName );
		for ( PrimaryKeyJoinColumn primaryKeyJoinColumn : primaryKeyJoinColumns ) {
			if ( database.toLogicalName( primaryKeyJoinColumn.name() ).equals( columnIdentifier ) ) {
				return primaryKeyJoinColumn;
			}
		}
		return null;
	}

	static List<String> referencedColumnNames(List<JoinColumn> joinColumns) {
		final ArrayList<String> result = new ArrayList<>( joinColumns.size() );
		for ( JoinColumn joinColumn : joinColumns ) {
			result.add( joinColumn.referencedColumnName() );
		}
		return result;
	}

	private static List<String> referencedColumnNamesSources(List<JoinColumnOrFormulaSource> joinColumns) {
		final ArrayList<String> result = new ArrayList<>( joinColumns.size() );
		for ( JoinColumnOrFormulaSource joinColumn : joinColumns ) {
			result.add( joinColumn.referencedColumnName() );
		}
		return result;
	}

	private static Column findTargetColumn(List<Column> targetColumns, String columnName, Database database, ColumnNameCorrespondence columnNames) {
		final LogicalName columnIdentifier = database.toLogicalName( columnName );
		for ( Column targetColumn : targetColumns ) {
			if ( columnNames.matches( targetColumn, columnIdentifier ) ) {
				return targetColumn;
			}
		}
		return null;
	}

	static List<JoinColumn> orderJoinColumns(
			List<JoinColumn> joinColumns,
			List<Column> targetColumns,
			Database database,
			String ownerClassName,
			String propertyName,
			ColumnNameCorrespondence columnNames) {
		if ( joinColumns.isEmpty() || joinColumns.stream().noneMatch( (joinColumn) -> StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) ) ) {
			return joinColumns;
		}

		final ArrayList<JoinColumn> orderedJoinColumns = new ArrayList<>( targetColumns.size() );
		final ArrayList<JoinColumn> unmatchedJoinColumns = new ArrayList<>( joinColumns );
		for ( Column targetColumn : targetColumns ) {
			final JoinColumn joinColumn = findJoinColumn(
					targetColumn,
					unmatchedJoinColumns,
					database,
					ownerClassName,
					propertyName,
				columnNames
			);
			orderedJoinColumns.add( joinColumn );
			unmatchedJoinColumns.remove( joinColumn );
		}
		return orderedJoinColumns;
	}

	static List<JoinColumnOrFormulaSource> orderJoinColumnSources(
			List<JoinColumnOrFormulaSource> joinColumns,
			List<Column> targetColumns,
			Database database,
			String ownerClassName,
			String propertyName,
			ColumnNameCorrespondence columnNames) {
		if ( joinColumns.isEmpty() || joinColumns.stream().noneMatch( (joinColumn) -> StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) ) ) {
			return joinColumns;
		}

		final ArrayList<JoinColumnOrFormulaSource> orderedJoinColumns = new ArrayList<>( targetColumns.size() );
		final ArrayList<JoinColumnOrFormulaSource> unmatchedJoinColumns = new ArrayList<>( joinColumns );
		for ( Column targetColumn : targetColumns ) {
			final JoinColumnOrFormulaSource joinColumn = findJoinColumnSource(
					targetColumn,
					unmatchedJoinColumns,
					database,
					ownerClassName,
					propertyName,
				columnNames
			);
			orderedJoinColumns.add( joinColumn );
			unmatchedJoinColumns.remove( joinColumn );
		}
		return orderedJoinColumns;
	}

	private static JoinColumn findJoinColumn(
			Column targetColumn,
			List<JoinColumn> joinColumns,
			Database database,
			String ownerClassName,
			String propertyName,
			ColumnNameCorrespondence columnNames) {
		for ( JoinColumn joinColumn : joinColumns ) {
			if ( columnNames.matches( targetColumn, database.toLogicalName( joinColumn.referencedColumnName() ) ) ) {
				return joinColumn;
			}
		}

		throw new MappingException(
				"Unable to match join column referencedColumnName to target identifier column `"
						+ targetColumn.getName() + "` - " + ownerClassName + "." + propertyName
		);
	}

	private static JoinColumnOrFormulaSource findJoinColumnSource(
			Column targetColumn,
			List<JoinColumnOrFormulaSource> joinColumns,
			Database database,
			String ownerClassName,
			String propertyName,
			ColumnNameCorrespondence columnNames) {
		for ( JoinColumnOrFormulaSource joinColumn : joinColumns ) {
			if ( columnNames.matches( targetColumn, database.toLogicalName( joinColumn.referencedColumnName() ) ) ) {
				return joinColumn;
			}
		}

		throw new MappingException(
				"Unable to match join column referencedColumnName to target identifier column `"
						+ targetColumn.getName() + "` - " + ownerClassName + "." + propertyName
		);
	}

	private static Table bindAssociationTable(
			AbstractIdentifiableTypeMetadata ownerType,
			PersistentClass ownerBinding,
			ColumnContainer primaryTable,
			String propertyName,
			TargetEntityBinding target,
			JoinTable joinTable,
			boolean disableForeignKeyCreation,
			ModelBinders modelBinders,
			BindingOptions bindingOptions,
			BindingState bindingState,
			BindingContext bindingContext) {
		if ( ownerBinding == null ) {
			throw new UnsupportedOperationException( "To-one @JoinTable requires an owning PersistentClass" );
		}
		final Table associationTable = modelBinders.getTableBinder()
				.bindAssociationTable(
						resolveOwnerEntityType( ownerType ),
						primaryTable.requireTable(),
						propertyName,
						target.entityNaming(),
						target.primaryTable(),
						joinTable
				)
				.binding();

		final Join join = new Join();
		join.setTable( associationTable );
		join.setPersistentClass( ownerBinding );
		join.setOptional( true );
		join.setInverse( false );
		if ( disableForeignKeyCreation ) {
			join.disableForeignKeyCreation();
		}
		ownerBinding.addJoin( join );

		final IdentifierBinding ownerIdentifierBinding = bindingState.getIdentifierBinding( ownerType.getHierarchy().getRoot() );
		if ( ownerIdentifierBinding == null ) {
			throw new MappingException(
					"Could not resolve identifier binding for to-one association table owner - "
							+ ownerType.getClassDetails().getClassName()
			);
		}
		final List<JoinColumn> joinColumns = listJoinColumns( joinTable.joinColumns() );
		if ( !joinColumns.isEmpty()
				&& joinColumns.size() != ownerIdentifierBinding.columns().size()
				&& !hasReferencedColumnName( joinColumns ) ) {
			throw new MappingException(
					"Association table join column count did not match owner identifier column count - "
							+ ownerType.getClassDetails().getClassName()
			);
		}
		bindingState.addAssociationTableBinding( new AssociationTableBinding(
				join,
				propertyName,
				joinColumns,
				disableForeignKeyCreation
						? ForeignKeySource.noConstraint()
						: ForeignKeySource.firstSpecified(
								ForeignKeySource.fromFirstSpecifiedJoinColumn( joinColumns ),
								ForeignKeySource.from( joinTable )
						)
		) );
		return associationTable;
	}

	private static ColumnContainer resolveAssociationTable(
			ToOneSource source,
			ColumnContainer primaryTable,
			BindingState bindingState) {
		final List<JoinColumn> joinColumns = source.valueJoinColumnsOrFormulas( null, bindingState.getDatabase().getDialect() )
				.stream().map( JoinColumnOrFormulaSource::column ).filter( Objects::nonNull ).toList();
		final String tableName = resolveJoinTableName( joinColumns, primaryTable );
		if ( StringHelper.isEmpty( tableName ) ) {
			return primaryTable;
		}

		final var logicalName = bindingState.getDatabase().toLogicalName( tableName );
		final TableReference tableByName = bindingState.getTableByName( logicalName );
		return tableByName.binding();
	}

	private static String resolveJoinTableName(List<JoinColumn> joinColumns, ColumnContainer primaryTable) {
		final String primaryName = primaryTable instanceof Table table ? table.getName() : null;
		String tableName = null;
		for ( JoinColumn joinColumn : joinColumns ) {
			final String joinColumnTableName = StringHelper.isEmpty( joinColumn.table() )
					? primaryName
					: joinColumn.table();
			if ( tableName != null && !tableName.equals( joinColumnTableName ) ) {
				throw new MappingException( "To-one join columns cannot span multiple tables" );
			}
			tableName = joinColumnTableName;
		}
		return java.util.Objects.equals( primaryName, tableName ) ? null : tableName;
	}

	static List<JoinColumn> resolveJoinColumns(
			MemberDetails member,
			AssociationOverride associationOverride) {
		return ToOneSource.create( member, "", "", associationOverride, null ).joinColumns();
	}

	static boolean hasReferencedColumnName(List<JoinColumn> joinColumns) {
		return joinColumns.stream().anyMatch( (joinColumn) -> StringHelper.isNotEmpty( joinColumn.referencedColumnName() ) );
	}

	private static List<JoinColumn> listJoinColumns(JoinColumn[] joinColumns) {
		if ( joinColumns.length == 0 ) {
			return List.of();
		}
		final ArrayList<JoinColumn> result = new ArrayList<>( joinColumns.length );
		for ( JoinColumn joinColumn : joinColumns ) {
			result.add( joinColumn );
		}
		return result;
	}

	private static TargetEntityBinding resolveTargetEntityBinding(
			ToOneSource source,
			BindingState bindingState,
			BindingContext bindingContext) {
		final ClassDetails targetClassDetails = source.targetClassDetails( bindingContext );
		final EntityTypeBinder targetTypeBinder = (EntityTypeBinder) bindingState.getTypeBinder(
				targetClassDetails
		);
		if ( targetTypeBinder == null ) {
			throw new MappingException(
					"Could not resolve local type binding for to-one target entity - "
							+ targetClassDetails.getClassName()
			);
		}

		final IdentifierBinding entityIdentifierBinding = bindingState.getIdentifierBinding(
				targetTypeBinder.getManagedType().getHierarchy().getRoot()
		);
		if ( entityIdentifierBinding == null ) {
			throw new MappingException(
					"Could not resolve identifier binding for to-one target entity - "
							+ targetTypeBinder.getTypeBinding().getEntityName()
			);
		}

		return new TargetEntityBinding(
				targetTypeBinder.getTypeBinding().getEntityName(),
				targetTypeBinder,
				targetTypeBinder.getManagedType(),
				entityIdentifierBinding.table(),
				entityIdentifierBinding,
				entityIdentifierBinding.columns()
		);
	}

	private static EntityTypeMetadataImpl resolveOwnerEntityType(AbstractIdentifiableTypeMetadata ownerType) {
		if ( ownerType instanceof EntityTypeMetadataImpl entityType ) {
			return entityType;
		}
		return ownerType.getHierarchy().getRoot();
	}

	private static FetchType effectiveFetchType(ToOneSource source, BindingOptions bindingOptions) {
		return source.effectiveFetchType( bindingOptions.getDefaultToOneFetchType() );
	}

	/// Join-column inputs retained until the referenced property has been bound.
	///
	/// @author Steve Ebersole
	record PropertyReferenceColumnBinding(
			ToOneSource source,
			TargetEntityBinding target,
			List<JoinColumnOrFormulaSource> joinColumns,
			List<Column> sharedIdentifierColumns,
			boolean uniqueByDefault,
			boolean optional,
			PersistentClass ownerBinding,
			BindingOptions options,
			boolean registerTableColumns) {
	}

	private record TargetEntityBinding(
			String entityName,
			EntityTypeBinder typeBinder,
			EntityTypeMetadataImpl entityNaming,
			Table primaryTable,
			IdentifierBinding entityIdentifierBinding,
			List<Column> identifierColumns) {
		@Override
		public List<Column> identifierColumns() {
			if ( entityIdentifierBinding.value() instanceof SortableValue sortableValue ) {
				sortableValue.sortProperties( typeBinder.getBindingState()::getEntityBinding );
				return entityIdentifierBinding.value().getColumns();
			}
			if ( primaryTable.getPrimaryKey() != null
					&& !primaryTable.getPrimaryKey().getColumns().isEmpty()
					&& primaryTable.getPrimaryKey().getColumns().size() >= identifierColumns.size() ) {
				return primaryTable.getPrimaryKey().getColumns();
			}
			return identifierColumns;
		}
	}

	private static void applyAssociationRestrictions(MemberDetails member, ToOne association, BindingState state) {
		final var modelsContext = state.getMetadataBuildingContext().getModelsContext();
		final var restriction = getOverridableAnnotation(
				member, SQLRestriction.class, state.getDatabase().getDialect(), modelsContext );
		if ( restriction != null ) {
			association.setSqlRestriction( restriction.value() );
		}
		member.forEachAnnotationUsage( Filter.class, modelsContext, filter -> {
			final var definition = state.getFilterDefinition( filter.name() );
			final String path = member.getDeclaringType().getName() + "." + member.getName();
			if ( definition == null ) {
				throw new AnnotationException( "Association '" + path
						+ "' refers to an undefined filter named '" + filter.name() + "'" );
			}
			final String condition = filter.condition().isBlank()
					? definition.getDefaultFilterCondition() : filter.condition();
			if ( condition == null || condition.isBlank() ) {
				throw new AnnotationException( "Association '" + path
						+ "' has no condition for filter '" + filter.name() + "'" );
			}
			final Map<String, String> aliasTables = new HashMap<>();
			final Map<String, String> aliasEntities = new HashMap<>();
			for ( SqlFragmentAlias alias : filter.aliases() ) {
				if ( !alias.table().isBlank() ) {
					aliasTables.put( alias.alias(), alias.table() );
				}
				if ( alias.entity() != void.class ) {
					aliasEntities.put( alias.alias(), alias.entity().getName() );
				}
			}
			association.addFilter( filter.name(), condition, filter.deduceAliasInjectionPoints(),
					aliasTables, aliasEntities );
		} );
	}
}
