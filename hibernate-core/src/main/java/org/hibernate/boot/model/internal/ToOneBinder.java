package org.hibernate.boot.model.internal;

import java.util.EnumSet;

import org.hibernate.AnnotationException;
import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.LazyGroup;
import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.SQLJoinTableRestriction;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.boot.models.JpaAnnotations;
import org.hibernate.boot.models.annotations.internal.LegacyOneToOneXmlAnnotation;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.PropertyData;
import org.hibernate.boot.spi.SecondPass;
import org.hibernate.engine.FetchStyle;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.ToOne;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;

import jakarta.persistence.Column;
import jakarta.persistence.CascadeType;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;

import static jakarta.persistence.FetchType.DEFAULT;
import static jakarta.persistence.FetchType.EAGER;
import static jakarta.persistence.FetchType.LAZY;
import static org.hibernate.boot.model.internal.BinderHelper.aggregateCascadeTypes;
import static org.hibernate.boot.model.internal.BinderHelper.getFetchStyle;
import static org.hibernate.boot.model.internal.BinderHelper.getPath;
import static org.hibernate.boot.model.internal.BinderHelper.isDefault;
import static org.hibernate.boot.model.internal.BinderHelper.handleForeignKeyConstraint;
import static org.hibernate.boot.model.internal.BinderHelper.resolveAssociationOverrideForeignKey;
import static org.hibernate.boot.model.internal.BinderHelper.resolveContainerForeignKey;
import static org.hibernate.boot.BootLogging.BOOT_LOGGER;
import static org.hibernate.boot.model.internal.EntityBinder.isEntity;
import static org.hibernate.boot.model.internal.EntityBinder.primaryKeyJoinColumnForeignKey;
import static org.hibernate.boot.model.internal.PropertyBinder.isNonnull;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static org.hibernate.internal.util.StringHelper.nullIfEmpty;
import static org.hibernate.internal.util.StringHelper.qualify;
import static org.hibernate.type.ForeignKeyDirection.FROM_PARENT;
import static org.hibernate.type.ForeignKeyDirection.TO_PARENT;

/**
 * Responsible for interpreting {@link ManyToOne} and {@link OneToOne} associations
 * and producing mapping model objects of type {@link org.hibernate.mapping.ManyToOne}
 * and {@link org.hibernate.mapping.OneToOne}.
 *
 * @implNote This class is stateless, unlike most of the other "binders".
 *
 * @author Emmanuel Bernard
 */
public class ToOneBinder {

	static void bindManyToOne(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			boolean isIdentifierMapper,
			boolean inSecondPass,
			MetadataBuildingContext context,
			AnnotatedJoinColumns joinColumns,
			PropertyBinder propertyBinder) {
		final var memberDetails = inferredData.getAttributeMember();
		final var manyToOne = memberDetails.getDirectAnnotationUsage( ManyToOne.class );

		//check validity
		if ( memberDetails.hasDirectAnnotationUsage( Column.class ) ) {
			throw new AnnotationException(
					"Property '" + getPath( propertyHolder, inferredData )
							+ "' is a '@ManyToOne' association and may not use '@Column' to specify column mappings (use '@JoinColumn' instead)"
			);
		}

		if ( joinColumns.hasMappedBy()
				&& isIdentifier( propertyHolder, propertyBinder, isIdentifierMapper ) ) {
			throw new AnnotationException(
					"Property '" + getPath( propertyHolder, inferredData )
							+ "' is the inverse side of a '@ManyToOne' association and cannot be used as identifier"
			);
		}

		bindManyToOne(
				aggregateCascadeTypes( manyToOne.cascade(), memberDetails, false, context ),
				joinColumns,
				propertyHolder,
				nullability,
				inferredData,
				manyToOne.fetch(),
				manyToOne.optional(),
				false,
				isIdentifierMapper,
				inSecondPass,
				propertyBinder,
				context
		);
	}

	private static boolean isIdentifier(
			PropertyHolder propertyHolder,
			PropertyBinder propertyBinder,
			boolean isIdentifierMapper) {
		return propertyBinder.isId()
			|| propertyHolder.isOrWithinEmbeddedId()
			|| propertyHolder.isInIdClass()
			|| isIdentifierMapper;
	}

	private static boolean isMandatory(boolean optional, MemberDetails property, NotFoundAction notFoundAction) {
		// @MapsId means the columns belong to the pk;
		// A @MapsId association (obviously) must be non-null when the entity is first persisted.
		// If a @MapsId association is not mapped with @NotFound(IGNORE), then the association
		// is mandatory (even if the association has optional=true).
		// If a @MapsId association has optional=true and is mapped with @NotFound(IGNORE) then
		// the association is optional.
		// @OneToOne(optional = true) with @PKJC makes the association optional.
		return !optional
			|| isNonnull( property )
			|| property.hasDirectAnnotationUsage( Id.class )
			|| property.hasDirectAnnotationUsage( MapsId.class ) && notFoundAction != NotFoundAction.IGNORE;
	}

	private static void bindManyToOne(
			EnumSet<CascadeType> cascadeStrategy,
			AnnotatedJoinColumns joinColumns,
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			FetchType fetchType,
			boolean explicitlyOptional,
			boolean unique, // identifies a "logical" @OneToOne
			boolean isIdentifierMapper,
			boolean inSecondPass,
			PropertyBinder propertyBinder,
			MetadataBuildingContext context) {
		final var memberDetails = inferredData.getAttributeMember();

		final var notFoundAction = notFoundAction( propertyHolder, memberDetails, fetchType );
		final var onDeleteAction = onDeleteAction( memberDetails );

		final boolean optional = !isMandatory( explicitlyOptional, memberDetails, notFoundAction );

		final var joinTable = propertyHolder.getJoinTable( memberDetails );
		final var manyToOne =
				joinTable == null
						? new org.hibernate.mapping.ManyToOne( context, joinColumns.getTable() )
						: handleJoinTable( joinColumns, joinTable, notFoundAction, propertyHolder, inferredData, context );

		if ( unique ) {
			// This is a @OneToOne mapped to a physical o.h.mapping.ManyToOne
			manyToOne.markAsLogicalOneToOne();
		}
		final var targetEntityClassDetails = getTargetEntity( inferredData, context );
		manyToOne.setReferencedEntityName( getReferenceEntityName( inferredData, targetEntityClassDetails ) );
		bindRestrictions( manyToOne, memberDetails, context );
		defineFetchingStrategy( manyToOne, memberDetails, inferredData, propertyHolder );
		//value.setFetchMode( fetchMode );
		manyToOne.setNotFoundAction( notFoundAction );
		manyToOne.setOnDeleteAction( onDeleteAction );
		//value.setLazy( fetchMode != FetchMode.JOIN );
		if ( !optional && nullability != Nullability.FORCED_NULL ) {
			for ( var column : joinColumns.getJoinColumns() ) {
				column.setNullable( false );
			}
		}

		handleMapsId( joinColumns, memberDetails );

		manyToOne.setTypeName( inferredData.getClassOrElementName() );
		final String propertyName = inferredData.getPropertyName();
		manyToOne.setTypeUsingReflection( propertyHolder.getClassName(), propertyName );

		final String fullPath = qualify( propertyHolder.getPath(), propertyName );

		bindForeignKeyNameAndDefinition( manyToOne, memberDetails, propertyHolder.getOverriddenForeignKey( fullPath ), context );

		final var secondPass = new ToOneFkSecondPass(
				manyToOne,
				joinColumns,
				unique,
				isTargetAnnotatedEntity( targetEntityClassDetails, memberDetails ),
				propertyHolder.getPersistentClass(),
				fullPath,
				context
		);
		if ( inSecondPass ) {
			secondPass.doSecondPass( context.getMetadataCollector().getEntityBindingMap() );
		}
		else {
			context.getMetadataCollector().addSecondPass( secondPass );
		}

		processManyToOneProperty(
				cascadeStrategy,
				joinColumns,
				optional,
				inferredData,
				isIdentifierMapper,
				propertyBinder,
				manyToOne,
				memberDetails,
				propertyName
		);
	}

	private static void handleMapsId(AnnotatedJoinColumns joinColumns, MemberDetails memberDetails) {
		if ( memberDetails.hasDirectAnnotationUsage( MapsId.class ) ) {
			// read-only
			for ( var column : joinColumns.getJoinColumns() ) {
				column.setInsertable( false );
				column.setUpdatable( false );
			}
			joinColumns.setMapsId( memberDetails.getDirectAnnotationUsage( MapsId.class ).value() );
		}
	}

	private static OnDeleteAction onDeleteAction(MemberDetails property) {
		final var onDelete = property.getDirectAnnotationUsage( OnDelete.class );
		return onDelete == null ? null : onDelete.action();
	}

	private static NotFoundAction notFoundAction(PropertyHolder propertyHolder, MemberDetails property, FetchType fetchType) {
		final var notFound = property.getDirectAnnotationUsage( NotFound.class );
		final var notFoundAction = notFound == null ? null : notFound.action();
		if ( notFoundAction != null && fetchType == LAZY ) {
			BOOT_LOGGER.ignoreNotFoundWithFetchTypeLazy( propertyHolder.getEntityName(), property.getName() );
		}
		return notFoundAction;
	}

	private static org.hibernate.mapping.ManyToOne handleJoinTable(
			AnnotatedJoinColumns joinColumns,
			JoinTable joinTable,
			NotFoundAction notFoundAction,
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			MetadataBuildingContext context) {
		if ( isBlank( joinTable.name() ) ) {
			// We don't yet know the name of the join table this will map to,
			// so, for now, just treat it as if it maps to the main table
			var value = new org.hibernate.mapping.ManyToOne( context, joinColumns.getTable() );
			context.getMetadataCollector()
					.addSecondPass( new ImplicitToOneJoinTableSecondPass(
							propertyHolder,
							inferredData,
							context,
							joinColumns,
							joinTable,
							notFoundAction,
							value
					) );
			return value;
		}
		else {
			final var join = propertyHolder.addJoin( joinTable, false );
			configureJoinTable( join, joinColumns, inferredData.getAttributeMember(), notFoundAction );
			// All FK columns should be in the same table
			return new org.hibernate.mapping.ManyToOne( context, joinColumns.getTable() );
		}
	}

	static void configureJoinTable(
			Join join, AnnotatedJoinColumns joinColumns, MemberDetails member, NotFoundAction notFoundAction) {
		for ( var joinColumn : joinColumns.getJoinColumns() ) {
			joinColumn.setExplicitTableName( join.getTable().getName() );
		}
		if ( notFoundAction != null ) {
			join.disableForeignKeyCreation();
		}
		final var restriction = member.getDirectAnnotationUsage( SQLJoinTableRestriction.class );
		if ( restriction != null ) {
			join.setSqlRestriction( restriction.value() );
		}
	}

	static boolean isTargetAnnotatedEntity(ClassDetails targetEntity, MemberDetails property) {
		final var target =
				isDefault( targetEntity )
						? property.getType().determineRawClass()
						: targetEntity;
		return isEntity( target );
	}

	private static void processManyToOneProperty(
			EnumSet<CascadeType> cascadeStrategy,
			AnnotatedJoinColumns columns,
			boolean optional,
			PropertyData inferredData,
			boolean isIdentifierMapper,
			PropertyBinder propertyBinder,
			org.hibernate.mapping.ManyToOne value,
			MemberDetails property,
			String propertyName) {

		columns.checkPropertyConsistency();

		//PropertyBinder binder = new PropertyBinder();
		propertyBinder.setName( propertyName );
		propertyBinder.setValue( value );
		//binder.setCascade(cascadeStrategy);
		if ( isIdentifierMapper ) {
			propertyBinder.setInsertable( false );
			propertyBinder.setUpdatable( false );
		}
		propertyBinder.setColumns( columns );
		propertyBinder.setAccessType( inferredData.getDefaultAccess() );
		propertyBinder.setCascade( cascadeStrategy );
		propertyBinder.setMemberDetails( property );
		propertyBinder.setToMany( true );

		final var joinColumn = property.getDirectAnnotationUsage( JoinColumn.class );
		final var joinColumns = property.getDirectAnnotationUsage( JoinColumns.class );
		propertyBinder.makePropertyAndBind()
				.setOptional( optional && isNullable( joinColumns, joinColumn ) );
	}

	private static boolean isNullable(JoinColumns joinColumns, JoinColumn joinColumn) {
		if ( joinColumn != null ) {
			return joinColumn.nullable();
		}
		else if ( joinColumns != null ) {
			for ( var column : joinColumns.value() ) {
				if ( column.nullable() ) {
					return true;
				}
			}
			return false;
		}
		else {
			return true;
		}
	}

	static void defineFetchingStrategy(
			ToOne toOne,
			MemberDetails property,
			PropertyData inferredData,
			PropertyHolder propertyHolder) {
		handleLazy( toOne, property );
		handleFetch( toOne, property, propertyHolder );
		handleFetchProfileOverrides( toOne, property, propertyHolder, inferredData );
	}

	private static void handleLazy(ToOne toOne, MemberDetails property) {
		if ( property.hasDirectAnnotationUsage( NotFound.class ) ) {
			toOne.setLazy( false );
			toOne.setUnwrapProxy( true );
		}
		else {
			final boolean eager = isEager( property, toOne.getBuildingContext() );
			toOne.setLazy( !eager );
			toOne.setUnwrapProxy( eager );
			toOne.setUnwrapProxyImplicit( true );
		}
	}

	private static void handleFetchProfileOverrides(
			ToOne toOne,
			MemberDetails property,
			PropertyHolder propertyHolder,
			PropertyData inferredData) {
		final var context = toOne.getBuildingContext();
		final var collector = context.getMetadataCollector();
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		property.forEachAnnotationUsage( FetchProfileOverride.class, modelsContext,
				usage -> collector.addSecondPass( new FetchSecondPass( usage,
						propertyHolder, inferredData.getPropertyName(), context ) ));
	}

	private static void handleFetch(ToOne toOne, MemberDetails property, PropertyHolder propertyHolder) {
		final var fetchAnnotationUsage = property.getDirectAnnotationUsage( Fetch.class );
		if ( fetchAnnotationUsage != null ) {
			// Hibernate @Fetch annotation takes precedence
			setHibernateFetchStyle( toOne, fetchAnnotationUsage.value(), property, propertyHolder );
		}
		else {
			toOne.setFetchStyle( getFetchStyle( getJpaFetchType( property, toOne.getBuildingContext() ) ) );
		}
	}

	private static void setHibernateFetchStyle(
			ToOne toOne,
			FetchMode fetchMode,
			MemberDetails property,
			PropertyHolder propertyHolder) {
		switch ( fetchMode ) {
			case JOIN:
				toOne.setFetchStyle( FetchStyle.JOIN );
				toOne.setLazy( false );
				toOne.setUnwrapProxy( false );
				break;
			case SELECT:
				toOne.setFetchStyle( FetchStyle.SELECT );
				break;
			case SUBSELECT:
				toOne.setFetchStyle( FetchStyle.SUBSELECT );
				propertyHolder.getPersistentClass().setSubselectLoadableAttributes( true );
				break;
			case NESTED:
				throw new AnnotationException( "Property '" + qualify( propertyHolder.getPath(), property.resolveAttributeName() )
						+ "' is annotated '@Fetch(NESTED)' (nested fetching is only for collections, and may only be"
						+ " requested by a fetch profile or an entity graph)" );
			default:
				throw new AssertionFailure("unknown fetch type");
		}
	}

	private static boolean isEager(MemberDetails property, MetadataBuildingContext context) {
		return getJpaFetchType( property, context ) == EAGER;
	}

	private static FetchType getJpaFetchType(MemberDetails property, MetadataBuildingContext context) {
		final var jpaFetch = getGraphlessJpaFetch( property, context );
		if ( jpaFetch != null ) {
			return handlingDefault( jpaFetch.type(), context );
		}

		final var manyToOne = property.getDirectAnnotationUsage( ManyToOne.class );
		if ( manyToOne != null ) {
			return handlingDefault( manyToOne.fetch(), context );
		}

		final var oneToOne = property.getDirectAnnotationUsage( OneToOne.class );
		if ( oneToOne != null ) {
			return handlingDefault( oneToOne.fetch(), context );
		}

		throw new AssertionFailure("Define fetch strategy on a property not annotated with @OneToMany nor @OneToOne");
	}

	private static jakarta.persistence.Fetch getGraphlessJpaFetch(MemberDetails property, MetadataBuildingContext context) {
		final var result = new jakarta.persistence.Fetch[1];
		property.forEachRepeatedAnnotationUsages(
				JpaAnnotations.FETCH,
				context.getBootstrapContext().getModelsContext(),
				usage -> {
					if ( result[0] == null
							&& nullIfEmpty( usage.graph() ) == null
							&& usage.subgraph().length == 0 ) {
						result[0] = usage;
					}
				}
		);
		return result[0];
	}

	private static FetchType handlingDefault(FetchType specifiedType, MetadataBuildingContext context) {
		return specifiedType == DEFAULT
				? context.getEffectiveDefaults().isDefaultEntityLaziness() ? LAZY : EAGER
				: specifiedType;
	}

	static void bindOneToOne(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			boolean isIdentifierMapper,
			boolean inSecondPass,
			MetadataBuildingContext context,
			AnnotatedJoinColumns joinColumns,
			PropertyBinder propertyBinder) {
		final var memberDetails = inferredData.getAttributeMember();
		final var oneToOne = memberDetails.getDirectAnnotationUsage( OneToOne.class );

		//check validity
		if ( memberDetails.hasDirectAnnotationUsage( Column.class ) ) {
			throw new AnnotationException(
					"Property '" + getPath( propertyHolder, inferredData )
							+ "' is a '@OneToOne' association and may not use '@Column' to specify column mappings"
							+ " (use '@PrimaryKeyJoinColumn' instead)"
			);
		}

		if ( joinColumns.hasMappedBy() && isIdentifier( propertyHolder, propertyBinder, isIdentifierMapper ) ) {
			throw new AnnotationException(
					"Property '" + getPath( propertyHolder, inferredData )
							+ "' is the inverse side of a '@OneToOne' association and cannot be used as identifier"
			);
		}

		final boolean inferReadOnly = !joinColumns.hasMappedBy()
				&& joinColumns.getJoinColumns().stream().anyMatch( AnnotatedJoinColumn::isFormula )
				&& !isIdentifier( propertyHolder, propertyBinder, isIdentifierMapper )
				&& !memberDetails.hasDirectAnnotationUsage( MapsId.class )
				&& propertyHolder.getJoinTable( memberDetails ) == null
				&& !(oneToOne instanceof LegacyOneToOneXmlAnnotation);
		if ( inferReadOnly ) {
			if ( !inSecondPass ) {
				// Identifier components, inherited keys, and implicit source names must be resolved first.
				context.getMetadataCollector().addSecondPass( persistentClasses -> {
					try {
						bindOneToOne( propertyHolder, nullability, inferredData, isIdentifierMapper, true,
								context, joinColumns, propertyBinder );
					}
					catch (MappingException exception) {
						final String path = getPath( propertyHolder, inferredData );
						if ( exception.getMessage() != null && exception.getMessage().contains( path ) ) {
							throw exception;
						}
						throw new AnnotationException( "Could not map association '" + path + "': "
								+ exception.getMessage(), exception );
					}
				}, true );
				return;
			}
			final var targetType = getTargetEntity( inferredData, context );
			FormulaOneToOneHelper.inferReadOnlyColumns(
					joinColumns,
					propertyHolder.getPersistentClass(),
					context.getMetadataCollector().getEntityBinding(
							getReferenceEntityName( inferredData, targetType ) ),
					getPath( propertyHolder, inferredData ),
					context
			);
		}

		//FIXME support a proper PKJCs
		final boolean trueOneToOne = memberDetails.hasDirectAnnotationUsage( PrimaryKeyJoinColumn.class )
				|| memberDetails.hasDirectAnnotationUsage( PrimaryKeyJoinColumns.class );
		bindOneToOne(
				aggregateCascadeTypes( oneToOne.cascade(), memberDetails, oneToOne.orphanRemoval(), context ),
				joinColumns,
				oneToOne.optional(),
				oneToOne.fetch(),
				propertyHolder,
				nullability,
				inferredData,
				nullIfEmpty( oneToOne.mappedBy() ),
				trueOneToOne,
				oneToOne.orphanRemoval(),
				isIdentifierMapper,
				inSecondPass,
				propertyBinder,
				context
		);
	}

	private static void bindOneToOne(
			EnumSet<CascadeType> cascadeStrategy,
			AnnotatedJoinColumns joinColumns,
			boolean explicitlyOptional,
			FetchType fetchMode,
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			String mappedBy,
			boolean trueOneToOne,
			boolean orphanRemoval,
			boolean isIdentifierMapper,
			boolean inSecondPass,
			PropertyBinder propertyBinder,
			MetadataBuildingContext context) {
		//column.getTable() => persistentClass.getTable()
		final boolean formulaOneToOne = mappedBy == null
				&& !inferredData.getAttributeMember().hasDirectAnnotationUsage( NotFound.class )
				&& isFormulaOneToOne( joinColumns );
		if ( mappedBy != null || formulaOneToOne || isMappedToPrimaryKey( joinColumns, propertyHolder, trueOneToOne ) ) {
			bindTrueOneToOne(
					cascadeStrategy,
					joinColumns,
					explicitlyOptional,
					fetchMode,
					propertyHolder,
					inferredData,
					mappedBy,
					orphanRemoval,
					formulaOneToOne,
					inSecondPass,
					context
			);
		}
		else {
			//has a FK on the table
			propertyBinder.setOrphanRemoval( orphanRemoval );
			bindManyToOne(
					cascadeStrategy,
					joinColumns,
					propertyHolder,
					nullability,
					inferredData,
					fetchMode,
					explicitlyOptional,
					true,
					isIdentifierMapper,
					inSecondPass,
					propertyBinder,
					context
			);
		}
	}

	private static void bindTrueOneToOne(
			EnumSet<CascadeType> cascadeStrategy,
			AnnotatedJoinColumns joinColumns,
			boolean explicitlyOptional,
			FetchType fetchMode,
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			String mappedBy,
			boolean orphanRemoval,
			boolean formulaBased,
			boolean inSecondPass,
			MetadataBuildingContext context) {
		//is a true one-to-one
		//FIXME referencedColumnName ignored => ordering may fail.
		final var memberDetails = inferredData.getAttributeMember();
		final var targetEntityClassDetails = getTargetEntity( inferredData, context );
		final var notFoundAction = notFoundAction( propertyHolder, memberDetails, fetchMode );
		final var optional = !isMandatory( explicitlyOptional, memberDetails, notFoundAction );

		final var oneToOne =
				new org.hibernate.mapping.OneToOne( context, propertyHolder.getTable(),
						propertyHolder.getPersistentClass() );
		final String propertyName = inferredData.getPropertyName();
		oneToOne.setPropertyName( propertyName );
		oneToOne.setReferencedEntityName( getReferenceEntityName( inferredData, targetEntityClassDetails ) );
		bindRestrictions( oneToOne, memberDetails, context );
		defineFetchingStrategy( oneToOne, memberDetails, inferredData, propertyHolder );
		//value.setFetchMode( fetchMode );
		oneToOne.setOnDeleteAction( onDeleteAction( memberDetails ) );
		//value.setLazy( fetchMode != FetchMode.JOIN );

		final boolean constrained = !optional;
		oneToOne.setConstrained( constrained );
		oneToOne.setForeignKeyType( formulaBased
				? ( constrained ? FROM_PARENT : TO_PARENT )
				: ( mappedBy == null ? FROM_PARENT : TO_PARENT ) );
		final String fullPath = qualify( propertyHolder.getPath(), propertyName );
		final var overriddenJoinColumns = propertyHolder.getOverriddenJoinColumn( fullPath );
		final var overriddenForeignKey = resolveAssociationOverrideForeignKey(
				propertyHolder.getOverriddenForeignKey( fullPath ), overriddenJoinColumns );
		final boolean hasOverride = overriddenJoinColumns != null || overriddenForeignKey != null;
		final var joinColumnForeignKey = nestedForeignKey( memberDetails );
		bindForeignKeyNameAndDefinition( oneToOne, memberDetails,
				hasOverride
						? overriddenForeignKey
						: memberDetails.getDirectAnnotationUsage( ForeignKey.class ),
				hasOverride ? null
						: joinColumnForeignKey != null ? joinColumnForeignKey
						: mappedBy == null ? primaryKeyJoinColumnForeignKey( memberDetails ) : null,
				context );

		final var binder = new PropertyBinder();
		binder.setName( inferredData.getPropertyName() );
		binder.setMemberDetails( memberDetails );
		binder.setValue( oneToOne );
		binder.setCascade( cascadeStrategy );
		binder.setOrphanRemoval( orphanRemoval );
		binder.setAccessType( inferredData.getDefaultAccess() );
		binder.setBuildingContext( context );
		binder.setHolder( propertyHolder );

		final var lazyGroupAnnotation = memberDetails.getDirectAnnotationUsage( LazyGroup.class );
		if ( lazyGroupAnnotation != null ) {
			binder.setLazyGroup( lazyGroupAnnotation.value() );
		}

		final var property = binder.makeProperty();
		property.setOptional( optional );
		propertyHolder.addProperty( property, inferredData.getAttributeMember(), inferredData.getDeclaringClass() );

		final var secondPass = new OneToOneSecondPass(
				binder,
				property,
				oneToOne,
				mappedBy,
				propertyHolder.getEntityName(),
				propertyHolder,
				inferredData,
				isTargetAnnotatedEntity( targetEntityClassDetails, memberDetails ),
				notFoundAction,
				joinColumns,
				context
		);
		if ( inSecondPass ) {
			secondPass.doSecondPass( context.getMetadataCollector().getEntityBindingMap() );
		}
		else {
			context.getMetadataCollector().addSecondPass( secondPass, mappedBy == null );
		}
	}

	private static void bindRestrictions(ToOne association, MemberDetails member, MetadataBuildingContext context) {
		final var restriction = DialectOverridesAnnotationHelper.getOverridableAnnotation(
				member, SQLRestriction.class, context );
		if ( restriction != null ) {
			association.setSqlRestriction( restriction.value() );
		}
		member.forEachAnnotationUsage( Filter.class, context.getBootstrapContext().getModelsContext(),
				filter -> {
					final SecondPass secondPass = persistentClasses -> bindFilter( association, member, filter, context );
					if ( context.getMetadataCollector().isInSecondPass() ) {
						secondPass.doSecondPass( context.getMetadataCollector().getEntityBindingMap() );
					}
					else {
						context.getMetadataCollector().addSecondPass( secondPass );
					}
				} );
	}

	private static void bindFilter(ToOne association, MemberDetails member, Filter filter, MetadataBuildingContext context) {
		final var definition = context.getMetadataCollector().getFilterDefinition( filter.name() );
		final String path = qualify( member.getDeclaringType().getName(), member.getName() );
		if ( definition == null ) {
			throw new AnnotationException( "Association '" + path
					+ "' refers to an undefined filter named '" + filter.name() + "'" );
		}
		final String condition = filter.condition().isBlank()
				? definition.getDefaultFilterCondition() : filter.condition();
		if ( isBlank( condition ) ) {
			throw new AnnotationException( "Association '" + path
					+ "' has no condition for filter '" + filter.name() + "'" );
		}
		association.addFilter( filter.name(), condition, filter.deduceAliasInjectionPoints(),
				BinderHelper.toAliasTableMap( filter.aliases() ), BinderHelper.toAliasEntityMap( filter.aliases() ) );
	}

	/**
	 * Determines whether a one-to-one join contains one or more SQL formulas
	 * (via {@code @JoinFormula}/{@code @JoinColumnOrFormula}, or the equivalent
	 * {@code <join-formula>} XML) and no writable physical join columns. Both formula-only
	 * joins and formulas combined with read-only columns are candidates for binding as an
	 * explicit-selectable {@link org.hibernate.mapping.OneToOne}. Associations with
	 * explicit {@code @NotFound} handling or non-primary-key references retain their
	 * logical many-to-one binding, as do mixed joins containing an insertable or updatable
	 * physical column.
	 */
	static boolean isFormulaOneToOne(AnnotatedJoinColumns joinColumns) {
		final var columns = joinColumns.getJoinColumns();
		return columns.stream().anyMatch( AnnotatedJoinColumn::isFormula )
				&& columns.stream().allMatch( column -> column.isFormula()
						|| !column.isInsertable() && !column.isUpdatable() );
	}

	private static boolean isMappedToPrimaryKey(
			AnnotatedJoinColumns joinColumns,
			PropertyHolder propertyHolder,
			boolean trueOneToOne) {
		if ( trueOneToOne ) {
			return true;
		}
		else {
			// Try to find a hidden true one-to-one (FK == PK columns)
			final var identifier = propertyHolder.getIdentifier();
			if ( identifier == null ) {
				// This is a @OneToOne in an @EmbeddedId
				// (the persistentClass.identifier is not yet set, it's being built)
				// By definition, the PK cannot refer to itself, so it cannot map to itself
				return false;
			}
			else {
				final var columns = joinColumns.getJoinColumns();
				if ( identifier.getColumnSpan() != columns.size() ) {
					return false;
				}
				else {
					final var identifierColumns = identifier.getColumns();
					return columns.stream().noneMatch( column -> {
						// a formula-based join selectable is never a physical identifier column
						final var mappingColumn = column.getMappingColumn();
						return mappingColumn == null
								|| identifierColumns.stream()
										.noneMatch( idColumn -> idColumn.getName().equals( mappingColumn.getName() ) );
					} );
				}
			}
		}
	}

	public static void bindForeignKeyNameAndDefinition(
			SimpleValue value,
			MemberDetails memberDetails,
			ForeignKey foreignKey,
			MetadataBuildingContext context) {
		bindForeignKeyNameAndDefinition( value, memberDetails, foreignKey, nestedForeignKey( memberDetails ), context );
	}

	private static void bindForeignKeyNameAndDefinition(
			SimpleValue value,
			MemberDetails memberDetails,
			ForeignKey foreignKey,
			ForeignKey nestedForeignKey,
			MetadataBuildingContext context) {
		if ( memberDetails.hasDirectAnnotationUsage( NotFound.class ) ) {
			// supersedes all others
			value.disableForeignKey();
		}
		else {
			handleForeignKeyConstraint( value, foreignKey, nestedForeignKey, context );
		}
	}

	private static ForeignKey nestedForeignKey(MemberDetails memberDetails) {
		final var joinColumn = memberDetails.getDirectAnnotationUsage( JoinColumn.class );
		final var joinColumns = memberDetails.getDirectAnnotationUsage( JoinColumns.class );
		if ( joinColumn != null ) {
			return joinColumn.foreignKey();
		}
		else if ( joinColumns != null ) {
			return resolveContainerForeignKey( joinColumns.foreignKey(), joinColumns.value() );
		}
		else {
			return null;
		}
	}

	public static String getReferenceEntityName(PropertyData propertyData, ClassDetails targetEntity) {
		return isDefault( targetEntity )
				? propertyData.getClassOrElementName()
				: targetEntity.getName();
	}

	public static String getReferenceEntityName(PropertyData propertyData, MetadataBuildingContext context) {
		return getReferenceEntityName( propertyData, getTargetEntity( propertyData, context ) );
	}

	public static ClassDetails getTargetEntity(PropertyData propertyData, MetadataBuildingContext context) {
		return getTargetEntityClass( propertyData.getAttributeMember(), context );
	}

	private static ClassDetails getTargetEntityClass(MemberDetails property, MetadataBuildingContext context) {
		final var classDetailsRegistry =
				context.getBootstrapContext().getModelsContext().getClassDetailsRegistry();
		final var manyToOne = property.getDirectAnnotationUsage( ManyToOne.class );
		if ( manyToOne != null ) {
			return classDetailsRegistry.resolveClassDetails( manyToOne.targetEntity().getName() );
		}
		final var oneToOne = property.getDirectAnnotationUsage( OneToOne.class );
		if ( oneToOne != null ) {
			return classDetailsRegistry.resolveClassDetails( oneToOne.targetEntity().getName() );
		}
		throw new AssertionFailure( "Unexpected discovery of a targetEntity: " + property.getName() );
	}
}
