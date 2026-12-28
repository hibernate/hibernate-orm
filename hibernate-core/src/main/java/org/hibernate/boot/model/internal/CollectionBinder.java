package org.hibernate.boot.model.internal;

import jakarta.annotation.Nullable;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.AttributeOverrides;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.ExcludedFromVersioning;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.MapKeyJoinColumns;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.AnnotationException;
import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Bag;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheLayout;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.Checks;
import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJavaClass;
import org.hibernate.annotations.CollectionIdJavaType;
import org.hibernate.annotations.CollectionIdJdbcType;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.annotations.CollectionType;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.DefaultListSemantics;
import org.hibernate.annotations.EmbeddedTable;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterJoinTable;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.HQLSelect;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.LazyGroup;
import org.hibernate.annotations.ListIndexBase;
import org.hibernate.annotations.ListIndexJavaType;
import org.hibernate.annotations.ListIndexJdbcType;
import org.hibernate.annotations.ListIndexJdbcTypeCode;
import org.hibernate.annotations.ManyToAny;
import org.hibernate.annotations.MapKeyFormula;
import org.hibernate.annotations.MapKeyJavaType;
import org.hibernate.annotations.MapKeyJdbcType;
import org.hibernate.annotations.MapKeyJdbcTypeCode;
import org.hibernate.annotations.MapKeyMutability;
import org.hibernate.annotations.MapKeyType;
import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.OptimisticLock;
import org.hibernate.annotations.QueryCacheLayout;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLDeleteAll;
import org.hibernate.annotations.SQLInsert;
import org.hibernate.annotations.SQLJoinTableRestriction;
import org.hibernate.annotations.SQLOrder;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.SQLSelect;
import org.hibernate.annotations.SQLUpdate;
import org.hibernate.annotations.SoftDelete;
import org.hibernate.annotations.SortComparator;
import org.hibernate.annotations.SortNatural;
import org.hibernate.annotations.SqlFragmentAlias;
import org.hibernate.annotations.Synchronize;
import org.hibernate.annotations.Temporal;
import org.hibernate.boot.model.IdentifierGeneratorDefinition;
import org.hibernate.boot.models.AnnotationPlacementException;
import org.hibernate.boot.models.JpaAnnotations;
import org.hibernate.boot.models.annotations.internal.FormulaAnnotation;
import org.hibernate.boot.models.annotations.internal.MapKeyColumnJpaAnnotation;
import org.hibernate.boot.spi.AccessType;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.InFlightMetadataCollector.CollectionTypeRegistrationDescriptor;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.PropertyData;
import org.hibernate.boot.spi.SecondPass;
import org.hibernate.engine.FetchStyle;
import org.hibernate.internal.util.PropertiesHelper;
import org.hibernate.internal.util.collections.ArrayHelper;
import org.hibernate.jdbc.Expectation;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.Backref;
import org.hibernate.mapping.CheckConstraint;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DependantValue;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PrimaryKey;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.UnsupportedMappingException;
import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.models.internal.ClassTypeDetailsImpl;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.models.spi.TypeDetails;
import org.hibernate.persister.state.internal.AuditStateManagement;
import org.hibernate.resource.beans.spi.ManagedBean;
import org.hibernate.usertype.CompositeUserType;
import org.hibernate.usertype.UserCollectionType;

import java.lang.annotation.Annotation;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;
import java.util.function.Supplier;

import static jakarta.persistence.ConstraintMode.NO_CONSTRAINT;
import static jakarta.persistence.ConstraintMode.PROVIDER_DEFAULT;
import static jakarta.persistence.FetchType.DEFAULT;
import static jakarta.persistence.FetchType.LAZY;
import static org.hibernate.boot.BootLogging.BOOT_LOGGER;
import static org.hibernate.boot.model.internal.AnnotatedClassType.EMBEDDABLE;
import static org.hibernate.boot.model.internal.AnnotatedClassType.NONE;
import static org.hibernate.boot.model.internal.AnnotatedColumn.buildColumnFromAnnotation;
import static org.hibernate.boot.model.internal.AnnotatedColumn.buildColumnFromAnnotations;
import static org.hibernate.boot.model.internal.AnnotatedColumn.buildColumnFromNoAnnotation;
import static org.hibernate.boot.model.internal.AnnotatedColumn.buildFormulaFromAnnotation;
import static org.hibernate.boot.model.internal.AnnotatedJoinColumns.buildJoinColumnsWithDefaultColumnSuffix;
import static org.hibernate.boot.model.internal.AnnotatedJoinColumns.buildJoinTableJoinColumns;
import static org.hibernate.boot.model.internal.BasicValueBinder.Kind.COLLECTION_ELEMENT;
import static org.hibernate.boot.model.internal.BinderHelper.aggregateCascadeTypes;
import static org.hibernate.boot.model.internal.BinderHelper.buildAnyValue;
import static org.hibernate.boot.model.internal.BinderHelper.checkMappedByType;
import static org.hibernate.boot.model.internal.BinderHelper.createSyntheticPropertyReference;
import static org.hibernate.boot.model.internal.BinderHelper.extractFromPackage;
import static org.hibernate.boot.model.internal.BinderHelper.getFetchStyle;
import static org.hibernate.boot.model.internal.BinderHelper.getPath;
import static org.hibernate.boot.model.internal.BinderHelper.isDefault;
import static org.hibernate.boot.model.internal.BinderHelper.isPrimitive;
import static org.hibernate.boot.model.internal.DialectOverridesAnnotationHelper.getOverridableAnnotation;
import static org.hibernate.boot.model.internal.EmbeddableBinder.fillEmbeddable;
import static org.hibernate.boot.model.internal.EntityBinder.isEntity;
import static org.hibernate.boot.model.internal.GeneratorBinder.visitIdGeneratorDefinitions;
import static org.hibernate.boot.model.internal.PropertyHolderBuilder.buildPropertyHolder;
import static org.hibernate.boot.model.internal.QueryBinder.bindNativeQuery;
import static org.hibernate.boot.model.internal.QueryBinder.bindQuery;
import static org.hibernate.boot.models.annotations.internal.JoinColumnJpaAnnotation.toJoinColumn;
import static org.hibernate.internal.util.ReflectHelper.getDefaultSupplier;
import static org.hibernate.internal.util.StringHelper.coalesce;
import static org.hibernate.internal.util.StringHelper.getNonEmptyOrConjunctionIfBothNonEmpty;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static org.hibernate.internal.util.StringHelper.isNotBlank;
import static org.hibernate.internal.util.StringHelper.nullIfEmpty;
import static org.hibernate.internal.util.StringHelper.qualify;
import static org.hibernate.internal.util.collections.CollectionHelper.isEmpty;
import static org.hibernate.internal.util.collections.CollectionHelper.isNotEmpty;
import static org.hibernate.mapping.MappingHelper.createUserTypeBean;

/**
 * Base class for stateful binders responsible for producing mapping model objects of type {@link Collection}.
 *
 * @author inger
 * @author Emmanuel Bernard
 */
public abstract class CollectionBinder {

	private static final List<Class<?>> INFERRED_CLASS_PRIORITY = List.of(
			List.class,
			java.util.SortedSet.class,
			java.util.Set.class,
			java.util.SortedMap.class,
			Map.class,
			java.util.Collection.class
	);

	final MetadataBuildingContext buildingContext;
	private final Supplier<ManagedBean<? extends UserCollectionType>> customTypeBeanResolver;
	private final boolean isSortedCollection;

	protected Collection collection;
	protected String propertyName;
	protected PropertyHolder propertyHolder;
	private String mappedBy;
	protected ClassDetails declaringClass;
	protected MemberDetails property;
	private TypeDetails collectionElementType;
	private TypeDetails targetEntity;
	private EnumSet<CascadeType> cascadeTypes;
	private boolean orphanRemoval;
	private String cacheConcurrencyStrategy;
	private String cacheRegionName;
	private CacheLayout queryCacheLayout;
	private boolean oneToMany;
	protected IndexColumn indexColumn;
	protected OnDeleteAction onDeleteAction;
	protected boolean hasMapKeyProperty;
	protected String mapKeyPropertyName;
	private boolean insertable = true;
	private boolean updatable = true;
	protected AnnotatedJoinColumns inverseJoinColumns;
	protected AnnotatedJoinColumns foreignJoinColumns;
	private AnnotatedJoinColumns joinColumns;
	private boolean isExplicitAssociationTable;
	private AnnotatedColumns elementColumns;
	protected boolean isEmbedded;
	protected NotFoundAction notFoundAction;
	private TableBinder tableBinder;
	protected AnnotatedColumns mapKeyColumns;
	protected AnnotatedJoinColumns mapKeyManyToManyColumns;
	protected Map<String, IdentifierGeneratorDefinition> localGenerators;
	protected Map<ClassDetails, InheritanceState> inheritanceStatePerClass;
	private boolean declaringClassSet;
	private AccessType accessType;
	private AccessType containingClassAccessType;
	private boolean hibernateExtensionMapping;

	private jakarta.persistence.OrderBy jpaOrderBy;
	private SQLOrder sqlOrder;
	private SortNatural naturalSort;
	private SortComparator comparatorSort;

	protected CollectionBinder(
			Supplier<ManagedBean<? extends UserCollectionType>> customTypeBeanResolver,
			boolean isSortedCollection,
			MetadataBuildingContext buildingContext) {
		this.customTypeBeanResolver = customTypeBeanResolver;
		this.isSortedCollection = isSortedCollection;
		this.buildingContext = buildingContext;
	}

	private String getRole() {
		return collection.getRole();
	}

	private InFlightMetadataCollector getMetadataCollector() {
		return buildingContext.getMetadataCollector();
	}

	/**
	 * The first pass at binding a collection.
	 */
	public static void bindCollection(
			PropertyHolder propertyHolder,
			Nullability nullability,
			PropertyData inferredData,
			EntityBinder entityBinder,
			boolean isIdentifierMapper,
			MetadataBuildingContext context,
			Map<ClassDetails, InheritanceState> inheritanceStatePerClass,
			AnnotatedJoinColumns joinColumns) {
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		final var memberDetails = inferredData.getAttributeMember();

		final var oneToManyAnn = memberDetails.getAnnotationUsage( OneToMany.class, modelsContext );
		final var manyToManyAnn = memberDetails.getAnnotationUsage( ManyToMany.class, modelsContext );
		final var elementCollectionAnn = memberDetails.getAnnotationUsage( ElementCollection.class, modelsContext );
		checkAnnotations( propertyHolder, inferredData, memberDetails, oneToManyAnn, manyToManyAnn, elementCollectionAnn );

		final var collectionBinder = getCollectionBinder( memberDetails, hasMapKeyAnnotation( memberDetails ), context );
		collectionBinder.setIndexColumn( getIndexColumn( propertyHolder, inferredData, entityBinder, context ) );
		collectionBinder.setMapKey( memberDetails.getAnnotationUsage( MapKey.class, modelsContext ) );
		collectionBinder.setPropertyName( inferredData.getPropertyName() );
		collectionBinder.setJpaOrderBy( memberDetails.getAnnotationUsage( OrderBy.class, modelsContext ) );
		collectionBinder.setSqlOrder( getOverridableAnnotation( memberDetails, SQLOrder.class, context ) );
		collectionBinder.setNaturalSort( memberDetails.getAnnotationUsage( SortNatural.class, modelsContext ) );
		collectionBinder.setComparatorSort( memberDetails.getAnnotationUsage( SortComparator.class, modelsContext ) );
		collectionBinder.setCache( memberDetails.getAnnotationUsage( Cache.class, modelsContext ) );
		collectionBinder.setQueryCacheLayout( memberDetails.getAnnotationUsage( QueryCacheLayout.class, modelsContext ) );
		collectionBinder.setPropertyHolder(propertyHolder);

		collectionBinder.setNotFoundAction( notFoundAction( propertyHolder, inferredData, memberDetails, manyToManyAnn, modelsContext ) );
		collectionBinder.setElementType( inferredData.getClassOrElementType() );
		collectionBinder.setAccessType( inferredData.getDefaultAccess() );
		collectionBinder.containingClassAccessType = inferredData.getClassAccess();
		collectionBinder.setEmbedded( memberDetails.hasAnnotationUsage( Embedded.class, modelsContext ) );
		collectionBinder.setProperty( memberDetails );
		collectionBinder.setOnDeleteActionAction( onDeleteAction( memberDetails ) );
		collectionBinder.setInheritanceStatePerClass( inheritanceStatePerClass );
		collectionBinder.setDeclaringClass( inferredData.getDeclaringClass() );

		collectionBinder.setElementColumns( elementColumns(
				propertyHolder,
				nullability,
				entityBinder,
				context,
				memberDetails,
				virtualPropertyData( inferredData, memberDetails )
//				comment
		) );

		collectionBinder.setMapKeyColumns( mapKeyColumns(
				propertyHolder,
				inferredData,
				entityBinder,
				context,
				memberDetails
		) );

		collectionBinder.setMapKeyManyToManyColumns( mapKeyJoinColumns(
				propertyHolder,
				inferredData,
				entityBinder,
				context,
				memberDetails
		) );

		bindJoinedTableAssociation(
				memberDetails,
				context,
				entityBinder,
				collectionBinder,
				propertyHolder,
				inferredData,
				handleTargetEntity(
						propertyHolder,
						inferredData,
						context,
						memberDetails,
						joinColumns,
						oneToManyAnn,
						manyToManyAnn,
						elementCollectionAnn,
						collectionBinder
				)
		);

		if ( isIdentifierMapper ) {
			collectionBinder.setInsertable( false );
			collectionBinder.setUpdatable( false );
		}

		if ( memberDetails.hasAnnotationUsage( CollectionId.class, modelsContext ) ) {
			//do not compute the generators unless necessary
			final HashMap<String, IdentifierGeneratorDefinition> availableGenerators = new HashMap<>();
			visitIdGeneratorDefinitions(
					memberDetails.getDeclaringType(),
					definition -> addDefinition( definition, availableGenerators ),
					context
			);
			visitIdGeneratorDefinitions(
					memberDetails,
					definition -> addDefinition( definition, availableGenerators ),
					context
			);
			collectionBinder.setLocalGenerators( availableGenerators );

		}
		collectionBinder.bind();
	}

	private static void addDefinition(
			IdentifierGeneratorDefinition definition,
			Map<String, IdentifierGeneratorDefinition> availableGenerators) {
		final String definitionName = definition.getName();
		if ( !definitionName.isEmpty() ) {
			availableGenerators.put( definitionName, definition );
		}
	}

	private static NotFoundAction notFoundAction(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			MemberDetails property,
			ManyToMany manyToManyAnn,
			ModelsContext sourceModelContext) {
		final var notFound = property.getAnnotationUsage( NotFound.class, sourceModelContext );
		if ( notFound != null ) {
			if ( manyToManyAnn == null ) {
				throw new AnnotationException( "Collection '" + getPath(propertyHolder, inferredData)
						+ "' annotated '@NotFound' is not a '@ManyToMany' association" );
			}
			return notFound.action();
		}
		else {
			return null;
		}
	}

	private static AnnotatedJoinColumns mapKeyJoinColumns(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			EntityBinder entityBinder,
			MetadataBuildingContext context,
			MemberDetails property) {
		return buildJoinColumnsWithDefaultColumnSuffix(
				mapKeyJoinColumnAnnotations( property, context ),
				null,
				entityBinder.getSecondaryTables(),
				propertyHolder,
				inferredData,
				"_KEY",
				context
		);
	}

	private static OnDeleteAction onDeleteAction(MemberDetails property) {
		final var onDelete = property.getDirectAnnotationUsage( OnDelete.class );
		return onDelete == null ? null : onDelete.action();
	}

	private static PropertyData virtualPropertyData(PropertyData inferredData, MemberDetails property) {
		//do not use "element" if you are a JPA 2 @ElementCollection, only for legacy Hibernate mappings
		return property.hasDirectAnnotationUsage( ElementCollection.class )
				? inferredData
				: new WrappedInferredData(inferredData, "element" );
	}

	private static void checkAnnotations(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			MemberDetails property,
			OneToMany oneToMany,
			ManyToMany manyToMany,
			ElementCollection elementCollection) {
		if ( ( oneToMany != null || manyToMany != null || elementCollection != null )
				&& isToManyAssociationWithinEmbeddableCollection( propertyHolder ) ) {
			throw new AnnotationException( "Property '" + getPath( propertyHolder, inferredData ) +
					"' belongs to an '@Embeddable' class that is contained in an '@ElementCollection' and may not be a "
					+ annotationName( oneToMany, manyToMany, elementCollection ));
		}

		if ( oneToMany != null && property.hasDirectAnnotationUsage( SoftDelete.class ) ) {
			throw new UnsupportedMappingException(
					"@SoftDelete cannot be applied to @OneToMany - " +
							property.getDeclaringType().getName() + "." + property.getName()
			);
		}

		if ( property.hasDirectAnnotationUsage( OrderColumn.class )
				&& manyToMany != null
				&& isNotBlank( manyToMany.mappedBy() ) ) {
			throw new AnnotationException("Collection '" + getPath( propertyHolder, inferredData ) +
					"' is the unowned side of a bidirectional '@ManyToMany' and may not have an '@OrderColumn'");
		}

		if ( manyToMany != null || elementCollection != null ) {
			if ( property.hasDirectAnnotationUsage( JoinColumn.class )
					|| property.hasDirectAnnotationUsage( JoinColumns.class ) ) {
				throw new AnnotationException( "Property '" + getPath( propertyHolder, inferredData )
						+ "' is a " + annotationName( oneToMany, manyToMany, elementCollection )
						+ " and is directly annotated '@JoinColumn'"
						+ " (specify '@JoinColumn' inside '@JoinTable' or '@CollectionTable')" );
			}
		}
	}

	private static String annotationName(
			OneToMany oneToMany,
			ManyToMany manyToMany,
			ElementCollection elementCollection) {
		return oneToMany != null ? "'@OneToMany'" : manyToMany != null ? "'@ManyToMany'" : "'@ElementCollection'";
	}

	private static IndexColumn getIndexColumn(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			EntityBinder entityBinder,
			MetadataBuildingContext context) {
		final var memberDetails = inferredData.getAttributeMember();
		return IndexColumn.fromAnnotations(
				memberDetails.getDirectAnnotationUsage( OrderColumn.class ),
				memberDetails.getDirectAnnotationUsage( ListIndexBase.class ),
				propertyHolder,
				inferredData,
				entityBinder.getSecondaryTables(),
				context
		);
	}

	private static String handleTargetEntity(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			MetadataBuildingContext context,
			MemberDetails property,
			AnnotatedJoinColumns joinColumns,
			OneToMany oneToManyAnn,
			ManyToMany manyToManyAnn,
			ElementCollection elementCollectionAnn,
			CollectionBinder collectionBinder) {

		//TODO enhance exception with @ManyToAny and @CollectionOfElements
		if ( oneToManyAnn != null && manyToManyAnn != null ) {
			throw new AnnotationException( "Property '" + getPath( propertyHolder, inferredData )
					+ "' is annotated both '@OneToMany' and '@ManyToMany'" );
		}
		final String mappedBy;
		if ( oneToManyAnn != null ) {
			if ( joinColumns.isSecondary() ) {
				throw new AnnotationException( "Collection '" + getPath( propertyHolder, inferredData )
						+ "' has foreign key in secondary table" );
			}
			collectionBinder.setFkJoinColumns( joinColumns );
			mappedBy = nullIfEmpty( oneToManyAnn.mappedBy() );
			collectionBinder.setTargetEntity( oneToManyAnn.targetEntity() );
			collectionBinder.setCascadeStrategy(
					aggregateCascadeTypes( oneToManyAnn.cascade(), property,
							oneToManyAnn.orphanRemoval(), context ) );
			collectionBinder.setOrphanRemoval( oneToManyAnn.orphanRemoval() );
			collectionBinder.setOneToMany( true );
		}
		else if ( elementCollectionAnn != null ) {
			if ( joinColumns.isSecondary() ) {
				throw new AnnotationException( "Collection '" + getPath( propertyHolder, inferredData )
						+ "' has foreign key in secondary table" );
			}
			collectionBinder.setFkJoinColumns( joinColumns );
			mappedBy = null;
			collectionBinder.setTargetEntity( elementCollectionAnn.targetClass() );
			collectionBinder.setOneToMany( false );
		}
		else if ( manyToManyAnn != null ) {
			mappedBy = nullIfEmpty( manyToManyAnn.mappedBy() );
			collectionBinder.setTargetEntity( manyToManyAnn.targetEntity() );
			collectionBinder.setCascadeStrategy(
					aggregateCascadeTypes( manyToManyAnn.cascade(), property, false, context ) );
			collectionBinder.setOneToMany( false );
		}
		else if ( property.hasDirectAnnotationUsage( ManyToAny.class ) ) {
			mappedBy = null;
			collectionBinder.setTargetEntity( ClassDetails.VOID_CLASS_DETAILS );
			collectionBinder.setCascadeStrategy(
					aggregateCascadeTypes( property.getDirectAnnotationUsage( ManyToAny.class ).cascade(), property, false, context ) );
			collectionBinder.setOneToMany( false );
		}
		else {
			mappedBy = null;
		}
		collectionBinder.setMappedBy( mappedBy );
		return mappedBy;
	}

	private static boolean hasMapKeyAnnotation(MemberDetails property) {
		return property.hasDirectAnnotationUsage(MapKeyJavaType.class)
			|| property.hasDirectAnnotationUsage(MapKeyJdbcType.class)
			|| property.hasDirectAnnotationUsage(MapKeyJdbcTypeCode.class)
			|| property.hasDirectAnnotationUsage(MapKeyMutability.class)
			|| property.hasDirectAnnotationUsage(MapKey.class)
			|| property.hasDirectAnnotationUsage(MapKeyType.class);
	}

	private static boolean isToManyAssociationWithinEmbeddableCollection(PropertyHolder propertyHolder) {
		return propertyHolder instanceof ComponentPropertyHolder componentPropertyHolder
			&& componentPropertyHolder.isWithinElementCollection();
	}

	private static AnnotatedColumns elementColumns(
			PropertyHolder propertyHolder,
			Nullability nullability,
			EntityBinder entityBinder,
			MetadataBuildingContext context,
			MemberDetails property,
			PropertyData virtualProperty) {
//			Comment comment) {
		if ( property.hasDirectAnnotationUsage( jakarta.persistence.Column.class ) ) {
			return buildColumnFromAnnotation(
					property.getDirectAnnotationUsage( jakarta.persistence.Column.class ),
					null,
//					comment,
					nullability,
					propertyHolder,
					virtualProperty,
					entityBinder.getSecondaryTables(),
					context
			);
		}
		else if ( property.hasDirectAnnotationUsage( Formula.class ) ) {
			return buildFormulaFromAnnotation(
					getOverridableAnnotation(property, Formula.class, context),
//					comment,
					nullability,
					propertyHolder,
					virtualProperty,
					entityBinder.getSecondaryTables(),
					context
			);
		}
		else {
			return buildColumnFromNoAnnotation(
					null,
//					comment,
					nullability,
					propertyHolder,
					virtualProperty,
					entityBinder.getSecondaryTables(),
					context
			);
		}
	}

	private static JoinColumn[] mapKeyJoinColumnAnnotations(
			MemberDetails property,
			MetadataBuildingContext context) {
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		final var mapKeyJoinColumns =
				property.getRepeatedAnnotationUsages( JpaAnnotations.MAP_KEY_JOIN_COLUMN, modelsContext );
		if ( isEmpty( mapKeyJoinColumns ) ) {
			return null;
		}
		else {
			final var joinColumns = new JoinColumn[mapKeyJoinColumns.length];
			for ( int i = 0; i < mapKeyJoinColumns.length; i++ ) {
				joinColumns[i] = toJoinColumn( mapKeyJoinColumns[i], modelsContext );
			}
			return joinColumns;
		}
	}

	private static AnnotatedColumns mapKeyColumns(
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			EntityBinder entityBinder,
			MetadataBuildingContext context,
			MemberDetails property) {
//			Comment comment) {
		final var mapKeyFormula = property.getDirectAnnotationUsage( MapKeyFormula.class );
		if ( mapKeyFormula != null ) {
			final var formulaAnnotation =
					new FormulaAnnotation( context.getBootstrapContext().getModelsContext() );
			formulaAnnotation.value( mapKeyFormula.value() );
			return buildFormulaFromAnnotation(
					formulaAnnotation,
					Nullability.FORCED_NOT_NULL,
					propertyHolder,
					inferredData,
					entityBinder.getSecondaryTables(),
					context
			);
		}
		return buildColumnFromAnnotations(
				property.hasDirectAnnotationUsage( MapKeyColumn.class )
						? MapKeyColumnJpaAnnotation.toColumnAnnotation(
								property.getDirectAnnotationUsage( MapKeyColumn.class ),
								context.getBootstrapContext().getModelsContext()
						)
						: null,
//				comment,
				Nullability.FORCED_NOT_NULL,
				propertyHolder,
				inferredData,
				"_KEY",
				entityBinder.getSecondaryTables(),
				context
		);
	}

	private static void bindJoinedTableAssociation(
			MemberDetails property,
			MetadataBuildingContext buildingContext,
			EntityBinder entityBinder,
			CollectionBinder collectionBinder,
			PropertyHolder propertyHolder,
			PropertyData inferredData,
			String mappedBy) {
		final var associationTableBinder = new TableBinder();
		final var assocTable = propertyHolder.getJoinTable( property );
		final var collectionTable = property.getDirectAnnotationUsage( CollectionTable.class );

		final JoinColumn[] annJoins;
		final JoinColumn[] annInverseJoins;
		if ( assocTable != null || collectionTable != null ) {
			final String catalog;
			final String schema;
			final String tableName;
			final UniqueConstraint[] uniqueConstraints;
			final JoinColumn[] joins;
			final JoinColumn[] inverseJoins;
			final Index[] jpaIndexes;
			final String type;
			final String options;

			//JPA 2 has priority
			if ( collectionTable != null ) {
				catalog = collectionTable.catalog();
				schema = collectionTable.schema();
				tableName = collectionTable.name();
				uniqueConstraints = collectionTable.uniqueConstraints();
				joins = collectionTable.joinColumns();
				inverseJoins = null;
				jpaIndexes = collectionTable.indexes();
				type = collectionTable.type();
				options = collectionTable.options();
			}
			else {
				catalog = assocTable.catalog();
				schema = assocTable.schema();
				tableName = assocTable.name();
				uniqueConstraints = assocTable.uniqueConstraints();
				joins = assocTable.joinColumns();
				inverseJoins = assocTable.inverseJoinColumns();
				jpaIndexes = assocTable.indexes();
				type = assocTable.type();
				options = assocTable.options();
			}

			collectionBinder.setExplicitAssociationTable( true );
			if ( isNotEmpty( jpaIndexes ) ) {
				associationTableBinder.setJpaIndex( jpaIndexes );
			}
			if ( !schema.isBlank() ) {
				associationTableBinder.setSchema( schema );
			}
			if ( !catalog.isBlank() ) {
				associationTableBinder.setCatalog( catalog );
			}
			if ( !tableName.isBlank() ) {
				associationTableBinder.setName( tableName );
			}
			associationTableBinder.setUniqueConstraints( uniqueConstraints );
			associationTableBinder.setJpaIndex( jpaIndexes );
			associationTableBinder.setType( type );
			associationTableBinder.setOptions( options );
			//set check constraint in the second pass
			annJoins = ArrayHelper.isEmpty( joins ) ? null : joins;
			annInverseJoins = inverseJoins == null || ArrayHelper.isEmpty( inverseJoins ) ? null : inverseJoins;
		}
		else {
			annJoins = null;
			annInverseJoins = null;
		}
		associationTableBinder.setBuildingContext( buildingContext );
		collectionBinder.setTableBinder( associationTableBinder );
		collectionBinder.setJoinColumns( buildJoinTableJoinColumns(
				annJoins,
				entityBinder.getSecondaryTables(),
				propertyHolder,
				inferredData,
				mappedBy,
				buildingContext
		) );
		collectionBinder.setInverseJoinColumns( buildJoinTableJoinColumns(
				annInverseJoins,
				entityBinder.getSecondaryTables(),
				propertyHolder,
				inferredData,
				mappedBy,
				buildingContext
		) );
	}

	protected MetadataBuildingContext getBuildingContext() {
		return buildingContext;
	}

	Supplier<ManagedBean<? extends UserCollectionType>> getCustomTypeBeanResolver() {
		return customTypeBeanResolver;
	}

	boolean isMap() {
		return false;
	}

	protected void setIsHibernateExtensionMapping(boolean hibernateExtensionMapping) {
		this.hibernateExtensionMapping = hibernateExtensionMapping;
	}

	protected boolean isHibernateExtensionMapping() {
		return hibernateExtensionMapping;
	}

	private void setUpdatable(boolean updatable) {
		this.updatable = updatable;
	}

	private void setInheritanceStatePerClass(Map<ClassDetails, InheritanceState> inheritanceStatePerClass) {
		this.inheritanceStatePerClass = inheritanceStatePerClass;
	}

	private void setInsertable(boolean insertable) {
		this.insertable = insertable;
	}

	private void setCascadeStrategy(EnumSet<CascadeType> cascadeTypes) {
		this.cascadeTypes = cascadeTypes;
	}

	private void setOrphanRemoval(boolean orphanRemoval) {
		this.orphanRemoval = orphanRemoval;
	}

	private void setAccessType(AccessType accessType) {
		this.accessType = accessType;
	}

	private void setInverseJoinColumns(AnnotatedJoinColumns inverseJoinColumns) {
		this.inverseJoinColumns = inverseJoinColumns;
	}

	private void setJoinColumns(AnnotatedJoinColumns joinColumns) {
		this.joinColumns = joinColumns;
	}

	private void setPropertyHolder(PropertyHolder propertyHolder) {
		this.propertyHolder = propertyHolder;
	}

	private void setJpaOrderBy(jakarta.persistence.OrderBy jpaOrderBy) {
		this.jpaOrderBy = jpaOrderBy;
	}

	private void setSqlOrder(SQLOrder sqlOrder) {
		this.sqlOrder = sqlOrder;
	}

	private void setNaturalSort(SortNatural naturalSort) {
		this.naturalSort = naturalSort;
	}

	private void setComparatorSort(SortComparator comparatorSort) {
		this.comparatorSort = comparatorSort;
	}

	private static CollectionBinder getCollectionBinder(
			MemberDetails property,
			boolean isHibernateExtensionMapping,
			MetadataBuildingContext buildingContext) {
		final var typeAnnotation =
				property.getAnnotationUsage( CollectionType.class,
						buildingContext.getBootstrapContext().getModelsContext() );
		final var binder = typeAnnotation != null
				? createBinderFromCustomTypeAnnotation( property, typeAnnotation, buildingContext )
				: createBinderAutomatically( property, buildingContext );
		binder.setIsHibernateExtensionMapping( isHibernateExtensionMapping );
		return binder;
	}

	private static CollectionBinder createBinderAutomatically(MemberDetails property, MetadataBuildingContext context) {
		final var classification = determineCollectionClassification( property, context );
		final var typeRegistration =
				context.getMetadataCollector().findCollectionTypeRegistration( classification );
		return typeRegistration != null
				? createBinderFromTypeRegistration( property, classification, typeRegistration, context )
				: createBinderFromProperty( property, context );
	}

	private static CollectionBinder createBinderFromTypeRegistration(
			MemberDetails property,
			CollectionClassification classification,
			CollectionTypeRegistrationDescriptor typeRegistration,
			MetadataBuildingContext context) {
		return createBinder(
				property,
				() -> createUserTypeBean(
						property.getDeclaringType().getName() + "#" + property.getName(),
						typeRegistration.implementation(),
						typeRegistration.parameters(),
						context.getBootstrapContext(),
						context.getMetadataCollector().getMetadataBuildingOptions().isAllowExtensionsInCdi()
				),
				classification,
				context
		);
	}

	private static CollectionBinder createBinderFromProperty(MemberDetails property, MetadataBuildingContext context) {
		final var classification = determineCollectionClassification( property, context );
		return createBinder( property, null, classification, context );
	}

	private static CollectionBinder createBinderFromCustomTypeAnnotation(
			MemberDetails property,
			CollectionType typeAnnotation,
			MetadataBuildingContext buildingContext) {
		determineSemanticJavaType( property );
		final var customTypeBean = resolveCustomType( property, typeAnnotation, buildingContext );
		return createBinder(
				property,
				() -> customTypeBean,
				customTypeBean.getBeanInstance().getClassification(),
				buildingContext
		);
	}

	private static ManagedBean<? extends UserCollectionType> resolveCustomType(
			MemberDetails property,
			CollectionType typeAnnotation,
			MetadataBuildingContext context) {
		return createUserTypeBean(
				property.getDeclaringType().getName() + "." + property.getName(),
				typeAnnotation.type(),
				PropertiesHelper.map( extractParameters( typeAnnotation ) ),
				context.getBootstrapContext(),
				context.getMetadataCollector().getMetadataBuildingOptions().isAllowExtensionsInCdi()
		);
	}

	private static Properties extractParameters(CollectionType typeAnnotation) {
		final var parameters = typeAnnotation.parameters();
		final var configParams = new Properties( parameters.length );
		for ( var parameter : parameters ) {
			configParams.put( parameter.name(), parameter.value() );
		}
		return configParams;
	}

	private static CollectionBinder createBinder(
			MemberDetails property,
			Supplier<ManagedBean<? extends UserCollectionType>> customTypeBeanAccess,
			CollectionClassification classification,
			MetadataBuildingContext buildingContext) {
		return switch ( classification ) {
			case ARRAY -> property.getElementType().getTypeKind() == TypeDetails.Kind.PRIMITIVE
					? new PrimitiveArrayBinder( customTypeBeanAccess, buildingContext )
					: new ArrayBinder( customTypeBeanAccess, buildingContext );
			case BAG -> new BagBinder( customTypeBeanAccess, buildingContext );
			case ID_BAG -> new IdBagBinder( customTypeBeanAccess, buildingContext );
			case LIST -> new ListBinder( customTypeBeanAccess, buildingContext );
			case MAP, ORDERED_MAP -> new MapBinder( customTypeBeanAccess, false, buildingContext );
			case SORTED_MAP -> new MapBinder( customTypeBeanAccess, true, buildingContext );
			case SET, ORDERED_SET -> new SetBinder( customTypeBeanAccess, false, buildingContext );
			case SORTED_SET -> new SetBinder( customTypeBeanAccess, true, buildingContext );
		};
	}

	private static CollectionClassification determineCollectionClassification(
			MemberDetails property,
			MetadataBuildingContext buildingContext) {
		if ( property.isArray() ) {
			return CollectionClassification.ARRAY;
		}

		final var modelsContext = buildingContext.getBootstrapContext().getModelsContext();
		if ( !property.hasAnnotationUsage( Bag.class, modelsContext ) ) {
			return determineCollectionClassification( determineSemanticJavaType( property ), property, buildingContext );
		}

		if ( property.hasAnnotationUsage( OrderColumn.class, modelsContext ) ) {
			throw new AnnotationException( "Attribute '"
					+ qualify( property.getDeclaringType().getName(), property.getName() )
					+ "' is annotated '@Bag' and may not also be annotated '@OrderColumn'" );
		}

		if ( property.hasAnnotationUsage( ListIndexBase.class, modelsContext ) ) {
			throw new AnnotationException( "Attribute '"
					+ qualify( property.getDeclaringType().getName(), property.getName() )
					+ "' is annotated '@Bag' and may not also be annotated '@ListIndexBase'" );
		}

		final var collectionJavaType = property.getType().determineRawClass().toJavaClass();
		if ( java.util.List.class.equals( collectionJavaType )
				|| java.util.Collection.class.equals( collectionJavaType ) ) {
			return CollectionClassification.BAG;
		}
		else {
			throw new AnnotationException(
					String.format(
							Locale.ROOT,
							"Attribute '%s.%s' of type '%s' is annotated '@Bag' (bags are of type '%s' or '%s')",
							property.getDeclaringType().getName(),
							property.getName(),
							collectionJavaType.getName(),
							java.util.List.class.getName(),
							java.util.Collection.class.getName()
					)
			);
		}
	}

	private static CollectionClassification determineCollectionClassification(
			Class<?> semanticJavaType,
			MemberDetails property,
			MetadataBuildingContext buildingContext) {
		if ( semanticJavaType.isArray() ) {
			return CollectionClassification.ARRAY;
		}

		if ( property.hasDirectAnnotationUsage( CollectionId.class )
				|| property.hasDirectAnnotationUsage( CollectionIdJavaClass.class )
				|| property.hasDirectAnnotationUsage( CollectionIdJdbcType.class )
				|| property.hasDirectAnnotationUsage( CollectionIdJdbcTypeCode.class )
				|| property.hasDirectAnnotationUsage( CollectionIdJavaType.class ) ) {
			// explicitly an ID_BAG
			return CollectionClassification.ID_BAG;
		}

		if ( java.util.List.class.isAssignableFrom( semanticJavaType ) ) {
			if ( property.hasDirectAnnotationUsage( OrderColumn.class )
					|| property.hasDirectAnnotationUsage( ListIndexBase.class )
					|| property.hasDirectAnnotationUsage( ListIndexJdbcType.class )
					|| property.hasDirectAnnotationUsage( ListIndexJdbcTypeCode.class )
					|| property.hasDirectAnnotationUsage( ListIndexJavaType.class ) ) {
				// it is implicitly a LIST because of presence of explicit List index config
				return CollectionClassification.LIST;
			}

			if ( property.hasDirectAnnotationUsage( jakarta.persistence.OrderBy.class )
					|| property.hasDirectAnnotationUsage( org.hibernate.annotations.SQLOrder.class ) ) {
				return CollectionClassification.BAG;
			}

			final var modelsContext = buildingContext.getBootstrapContext().getModelsContext();
			final var manyToMany = property.getAnnotationUsage( ManyToMany.class, modelsContext );
			if ( manyToMany != null && !manyToMany.mappedBy().isBlank() ) {
				// We don't support @OrderColumn on the non-owning side of a many-to-many association.
				return CollectionClassification.BAG;
			}

			final var oneToMany = property.getAnnotationUsage( OneToMany.class, modelsContext );
			if ( oneToMany != null && !oneToMany.mappedBy().isBlank() ) {
				// Unowned to-many mappings are always considered BAG by default
				return CollectionClassification.BAG;
			}

			// otherwise, return the implicit classification for List attributes
			return determineDefaultListSemantics( property, buildingContext );
		}

		if ( java.util.SortedSet.class.isAssignableFrom( semanticJavaType ) ) {
			return CollectionClassification.SORTED_SET;
		}

		if ( java.util.Set.class.isAssignableFrom( semanticJavaType ) ) {
			return CollectionClassification.SET;
		}

		if ( java.util.SortedMap.class.isAssignableFrom( semanticJavaType ) ) {
			return CollectionClassification.SORTED_MAP;
		}

		if ( java.util.Map.class.isAssignableFrom( semanticJavaType ) ) {
			return CollectionClassification.MAP;
		}

		if ( java.util.Collection.class.isAssignableFrom( semanticJavaType ) ) {
			return property.hasDirectAnnotationUsage( CollectionId.class )
					? CollectionClassification.ID_BAG
					: CollectionClassification.BAG;
		}

		return null;
	}

	private static CollectionClassification determineDefaultListSemantics(
			MemberDetails property,
			MetadataBuildingContext buildingContext) {
		final var declaringType = property.getDeclaringType();
		if ( !declaringType.isRealClass() ) {
			return buildingContext.getBuildingOptions().getMappingDefaults().getImplicitListClassification();
		}
		final var packageInfo = declaringType.getPackage();
		if ( packageInfo != null ) {
			final var annotation = packageInfo.getDirectAnnotationUsage( DefaultListSemantics.class );
			if ( annotation != null ) {
				return CollectionClassification.valueOf( annotation.value().name() );
			}
		}

		final var moduleDetails = declaringType.getModule();
		if ( moduleDetails != null ) {
			final var annotation = moduleDetails.getDirectAnnotationUsage( DefaultListSemantics.class );
			if ( annotation != null ) {
				return CollectionClassification.valueOf( annotation.value().name() );
			}
		}
		return buildingContext.getBuildingOptions().getMappingDefaults().getImplicitListClassification();
	}

	private static Class<?> determineSemanticJavaType(MemberDetails property) {
		if ( property.isPlural() ) {
			return inferCollectionClassFromSubclass(
					property.getType().determineRawClass().toJavaClass() );
		}
		else {
			throw new AnnotationException(
					String.format(
							Locale.ROOT,
							"Property '%s.%s' is not a collection and may not be a '@OneToMany', '@ManyToMany', or '@ElementCollection'",
							property.getDeclaringType().getName(),
							property.resolveAttributeName()
					)
			);
		}
	}

	private static Class<?> inferCollectionClassFromSubclass(Class<?> clazz) {
		for ( var priorityClass : INFERRED_CLASS_PRIORITY ) {
			if ( priorityClass.isAssignableFrom( clazz ) ) {
				return priorityClass;
			}
		}
		return null;
	}

	private void setMappedBy(String mappedBy) {
		this.mappedBy = nullIfEmpty( mappedBy );
	}

	private void setTableBinder(TableBinder tableBinder) {
		this.tableBinder = tableBinder;
	}

	private void setElementType(TypeDetails collectionElementType) {
		this.collectionElementType = collectionElementType;
	}

	private void setTargetEntity(Class<?> targetEntity) {
		setTargetEntity( modelsContext().getClassDetailsRegistry()
				.resolveClassDetails( targetEntity.getName() ) );
	}

	private void setTargetEntity(ClassDetails targetEntity) {
		setTargetEntity( new ClassTypeDetailsImpl( targetEntity, TypeDetails.Kind.CLASS ) );
	}

	private void setTargetEntity(TypeDetails targetEntity) {
		this.targetEntity = targetEntity;
	}

	protected abstract Collection createCollection(PersistentClass persistentClass);

	private Collection getCollection() {
		return collection;
	}

	private void setPropertyName(String propertyName) {
		this.propertyName = propertyName;
	}

	private void setDeclaringClass(ClassDetails declaringClass) {
		this.declaringClass = declaringClass;
		this.declaringClassSet = true;
	}

	private void bind() {
		if ( property != null ) {
			final EmbeddedTable misplaced = property.getDirectAnnotationUsage( EmbeddedTable.class );
			if ( misplaced != null ) {
				// not allowed
				throw new AnnotationPlacementException( "@EmbeddedTable only supported for use on entity or mapped-superclass" );
			}
		}
		collection = createCollection( propertyHolder.getPersistentClass() );
		final String role = qualify( propertyHolder.getPath(), propertyName );
		BOOT_LOGGER.bindingCollectionRole( role );
		collection.setRole( role );
		collection.setMappedByProperty( mappedBy );

		checkMapKeyColumn();
		//set laziness
		defineFetchingStrategy();
		collection.setMutable( isMutable() );
		//work on association
		final boolean isUnowned = isUnownedCollection();
		bindOptimisticLock( isUnowned );
		applySortingAndOrdering();
		bindCache();
		bindLoader();
		detectMappedByProblem( isUnowned );
		collection.setInverse( isUnowned );

		//TODO reduce tableBinder != null and oneToMany
		scheduleSecondPass( isUnowned );
		getMetadataCollector().addCollectionBinding( collection );
		bindProperty();
	}

	private boolean isUnownedCollection() {
		return mappedBy != null;
	}

	private boolean isMutable() {
		return !property.hasDirectAnnotationUsage( Immutable.class );
	}

	private void checkMapKeyColumn() {
		if ( property.hasDirectAnnotationUsage( MapKeyColumn.class ) && hasMapKeyProperty ) {
			throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName )
					+ "' is annotated both '@MapKey' and '@MapKeyColumn'" );
		}
		if ( property.hasDirectAnnotationUsage( MapKeyFormula.class ) ) {
			if ( property.hasDirectAnnotationUsage( MapKeyColumn.class ) ) {
				throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName )
						+ "' is annotated both '@MapKeyFormula' and '@MapKeyColumn'" );
			}
			if ( property.hasDirectAnnotationUsage( MapKeyJoinColumn.class )
					|| property.hasDirectAnnotationUsage( MapKeyJoinColumns.class ) ) {
				throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName )
						+ "' is annotated both '@MapKeyFormula' and '@MapKeyJoinColumn'" );
			}
			if ( hasMapKeyProperty ) {
				throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName )
						+ "' is annotated both '@MapKey' and '@MapKeyFormula'" );
			}
		}
	}

	private void scheduleSecondPass(boolean isMappedBy) {
		final var metadataCollector = getMetadataCollector();
		//many to many may need some second pass information
		if ( !oneToMany && isMappedBy ) {
			metadataCollector.addMappedBy( getElementType().getName(), mappedBy, propertyName );
		}

		if ( inheritanceStatePerClass == null) {
			throw new AssertionFailure( "inheritanceStatePerClass not set" );
		}
		metadataCollector.addSecondPass( getSecondPass(), !isMappedBy );
	}

	private void bindOptimisticLock(boolean isMappedBy) {
		final var lockAnn = property.getDirectAnnotationUsage( OptimisticLock.class );
		final var jpaExcludeAnn = property.getDirectAnnotationUsage( ExcludedFromVersioning.class );
		final boolean includeInOptimisticLockChecks;
		if ( lockAnn != null ) {
			includeInOptimisticLockChecks = !lockAnn.excluded();
		}
		else if ( jpaExcludeAnn != null ) {
			includeInOptimisticLockChecks = false;
		}
		else {
			includeInOptimisticLockChecks = !isMappedBy;
		}
		collection.setOptimisticLocked( includeInOptimisticLockChecks );
	}

	private void bindCache() {
		//set cache
		if ( isNotBlank( cacheConcurrencyStrategy ) ) {
			collection.setCacheConcurrencyStrategy( cacheConcurrencyStrategy );
			collection.setCacheRegionName( cacheRegionName );
		}
		collection.setQueryCacheLayout( queryCacheLayout );
	}

	private void detectMappedByProblem(boolean isMappedBy) {
		if ( isMappedBy ) {
			if ( property.hasDirectAnnotationUsage( JoinColumn.class )
					|| property.hasDirectAnnotationUsage( JoinColumns.class ) ) {
				throw new AnnotationException( "Association '"
						+ qualify( propertyHolder.getPath(), propertyName )
						+ "' is 'mappedBy' another entity and may not specify the '@JoinColumn'" );
			}
			if ( propertyHolder.getJoinTable( property ) != null ) {
				throw new AnnotationException( "Association '"
						+ qualify( propertyHolder.getPath(), propertyName )
						+ "' is 'mappedBy' another entity and may not specify the '@JoinTable'" );
			}
			detectMappedByCustomSql( SQLInsert.class );
			detectMappedByCustomSql( SQLDelete.class );
			detectMappedByCustomSql( SQLDeleteAll.class );
			// an unowned one-to-many association with an order column
			// or map key column writes that column using an update
			if ( !oneToMany || !collection.isIndexed() || hasMapKeyProperty ) {
				detectMappedByCustomSql( SQLUpdate.class );
			}
			if ( oneToMany ) {
				if ( property.hasDirectAnnotationUsage( MapKeyColumn.class ) ) {
					BOOT_LOGGER.mappedByShouldNotSpecifyMapKeyColumn(
							qualify( propertyHolder.getPath(), propertyName )
					);
				}
				if ( property.hasDirectAnnotationUsage( OrderColumn.class ) ) {
					BOOT_LOGGER.mappedByShouldNotSpecifyOrderColumn(
							qualify( propertyHolder.getPath(), propertyName )
					);
				}
			}
			else {
				if ( property.hasDirectAnnotationUsage( MapKeyColumn.class ) ) {
					throw new AnnotationException( "Association '"
							+ qualify( propertyHolder.getPath(), propertyName )
							+ "' is 'mappedBy' another entity and may not specify a '@MapKeyColumn'"
							+ " (use '@MapKey' instead)" );
				}
				if ( property.hasDirectAnnotationUsage( OrderColumn.class ) ) {
					throw new AnnotationException( "Association '"
							+ qualify( propertyHolder.getPath(), propertyName )
							+ "' is 'mappedBy' another entity and may not specify an '@OrderColumn'"
							+ " (use '@OrderBy' instead)" );
				}
			}
		}
		else if ( oneToMany
				&& property.hasDirectAnnotationUsage( OnDelete.class )
				&& !hasExplicitJoinColumn() ) {
			throw new AnnotationException( "Unidirectional '@OneToMany' association '"
					+ qualify( propertyHolder.getPath(), propertyName )
					+ "' is annotated '@OnDelete' and must explicitly specify a '@JoinColumn'" );
		}
	}

	private void detectMappedByCustomSql(Class<? extends Annotation> annotationType) {
		if ( property.hasDirectAnnotationUsage( annotationType ) ) {
			throw new AnnotationException( "Association '"
					+ qualify( propertyHolder.getPath(), propertyName )
					+ "' is 'mappedBy' another entity and may not specify '@"
					+ annotationType.getSimpleName() + "'" );
		}
	}

	private boolean hasExplicitJoinColumn() {
		return property.hasDirectAnnotationUsage( JoinColumn.class )
			|| property.hasDirectAnnotationUsage( JoinColumns.class )
			|| property.hasDirectAnnotationUsage( JoinTable.class )
			&& property.getDirectAnnotationUsage( JoinTable.class )
						.joinColumns().length > 0;
	}

	private void bindProperty() {
		//property building
		final var binder = new PropertyBinder();
		binder.setName( propertyName );
		binder.setValue( collection );
		binder.setCascade( cascadeTypes );
		binder.setOrphanRemoval( orphanRemoval );
		if ( orphanRemoval ) {
			collection.setOrphanDelete( true );
		}
		binder.setLazy( collection.isLazy() );
		final var lazyGroupAnnotation = property.getDirectAnnotationUsage( LazyGroup.class );
		if ( lazyGroupAnnotation != null ) {
			binder.setLazyGroup( lazyGroupAnnotation.value() );
		}
		binder.setAccessType( accessType );
		binder.setMemberDetails( property );
		binder.setInsertable( insertable );
		binder.setUpdatable( updatable );
		binder.setBuildingContext( buildingContext );
		binder.setHolder( propertyHolder );
		Property prop = binder.makeProperty();
		//we don't care about the join stuffs because the column is on the association table.
		if ( !declaringClassSet ) {
			throw new AssertionFailure( "DeclaringClass is not set in CollectionBinder while binding" );
		}
		propertyHolder.addProperty( prop, property, declaringClass );
		binder.callAttributeBindersInSecondPass( prop );
	}

	private void bindLoader() {
		//SQL overriding

		final var sqlInsert = property.getDirectAnnotationUsage( SQLInsert.class );
		if ( sqlInsert != null ) {
			collection.setCustomSQLInsert( sqlInsert.sql().trim(), sqlInsert.callable() );
			final var verifier = sqlInsert.verify();
			if ( verifier != Expectation.class ) {
				collection.setInsertExpectation( getDefaultSupplier( verifier ) );
			}
		}

		final var sqlUpdate = property.getDirectAnnotationUsage( SQLUpdate.class );
		if ( sqlUpdate != null ) {
			collection.setCustomSQLUpdate( sqlUpdate.sql().trim(), sqlUpdate.callable() );
			final var verifier = sqlUpdate.verify();
			if ( verifier != Expectation.class ) {
				collection.setUpdateExpectation( getDefaultSupplier( verifier ) );
			}
		}

		final var sqlDelete = property.getDirectAnnotationUsage( SQLDelete.class );
		if ( sqlDelete != null ) {
			collection.setCustomSQLDelete( sqlDelete.sql().trim(), sqlDelete.callable() );
			final var verifier = sqlDelete.verify();
			if ( verifier != Expectation.class ) {
				collection.setDeleteExpectation( getDefaultSupplier( verifier ) );
			}
		}

		final var sqlDeleteAll = property.getDirectAnnotationUsage( SQLDeleteAll.class );
		if ( sqlDeleteAll != null ) {
			collection.setCustomSQLDeleteAll( sqlDeleteAll.sql().trim(), sqlDeleteAll.callable() );
			final var verifier = sqlDeleteAll.verify();
			if ( verifier != Expectation.class ) {
				collection.setDeleteAllExpectation( getDefaultSupplier( verifier ) );
			}
		}

		final var sqlSelect = property.getDirectAnnotationUsage( SQLSelect.class );
		if ( sqlSelect != null ) {
			final String loaderName = getRole() + "$SQLSelect";
			collection.setLoaderName( loaderName );
			// TODO: pass in the collection element type here
			bindNativeQuery( loaderName, sqlSelect, null, buildingContext );
		}

		final var hqlSelect = property.getDirectAnnotationUsage( HQLSelect.class );
		if ( hqlSelect != null ) {
			final String loaderName = getRole() + "$HQLSelect";
			collection.setLoaderName( loaderName );
			bindQuery( loaderName, hqlSelect, buildingContext );
		}
	}

	private void applySortingAndOrdering() {

		if ( naturalSort != null && comparatorSort != null ) {
			throw buildIllegalSortCombination();
		}
		final boolean sorted = naturalSort != null || comparatorSort != null;
		final Class<? extends Comparator<?>> comparatorClass;
		if ( naturalSort != null ) {
			comparatorClass = null;
		}
		else if ( comparatorSort != null ) {
			comparatorClass = comparatorSort.value();
		}
		else {
			comparatorClass = null;
		}

		if ( jpaOrderBy != null && sqlOrder != null ) {
			throw buildIllegalOrderCombination();
		}
		final boolean ordered = jpaOrderBy != null || sqlOrder != null ;
		if ( ordered ) {
			// we can only apply the sql-based order by up front.  The jpa order by has to wait for second pass
			if ( sqlOrder != null ) {
				collection.setOrderBy( sqlOrder.value() );
			}
		}

		final boolean isSorted = isSortedCollection || sorted;
		if ( isSorted && ordered ) {
			throw buildIllegalOrderAndSortCombination();
		}
		collection.setSorted( isSorted );
		instantiateComparator( collection, comparatorClass );
	}

	private void instantiateComparator(Collection collection, Class<? extends Comparator<?>> comparatorClass) {
		if ( comparatorClass != null ) {
			try {
				collection.setComparator( comparatorClass.newInstance() );
			}
			catch (Exception e) {
				throw new AnnotationException(
						String.format(
								"Could not instantiate comparator class '%s' for collection '%s'",
								comparatorClass.getName(),
								safeCollectionRole()
						),
						e
				);
			}
		}
	}

	private AnnotationException buildIllegalOrderCombination() {
		return new AnnotationException(
				String.format(
						Locale.ROOT,
						"Collection '%s' is annotated both '@%s' and '@%s'",
						safeCollectionRole(),
						jakarta.persistence.OrderBy.class.getName(),
						org.hibernate.annotations.SQLOrder.class.getName()
				)
		);
	}

	private AnnotationException buildIllegalOrderAndSortCombination() {
		throw new AnnotationException(
				String.format(
						Locale.ROOT,
						"Collection '%s' is both sorted and ordered (only one of '@%s', '@%s', '@%s', and '@%s' may be used)",
						safeCollectionRole(),
						jakarta.persistence.OrderBy.class.getName(),
						org.hibernate.annotations.SQLOrder.class.getName(),
						SortComparator.class.getName(),
						SortNatural.class.getName()
				)
		);
	}

	private AnnotationException buildIllegalSortCombination() {
		return new AnnotationException(
				String.format(
						"Collection '%s' is annotated both '@%s' and '@%s'",
						safeCollectionRole(),
						SortNatural.class.getName(),
						SortComparator.class.getName()
				)
		);
	}

	private void defineFetchingStrategy() {
		handleLazy();
		handleFetch();
		handleFetchProfileOverrides();
	}

	private ModelsContext modelsContext() {
		return buildingContext.getBootstrapContext().getModelsContext();
	}

	private void handleFetchProfileOverrides() {
		property.forEachAnnotationUsage( FetchProfileOverride.class, modelsContext(),
				usage -> getMetadataCollector()
						.addSecondPass( new FetchSecondPass(
								usage,
								propertyHolder,
								propertyName,
								buildingContext
						) ) );
	}

	private void handleFetch() {
		final var fetchAnnotation = property.getDirectAnnotationUsage( Fetch.class );
		if ( fetchAnnotation != null ) {
			// Hibernate @Fetch annotation takes precedence
			setHibernateFetchStyle( fetchAnnotation.value() );
		}
		else {
			collection.setFetchStyle( getFetchStyle( getJpaFetchType() ) );
		}
	}

	private void setHibernateFetchStyle(org.hibernate.annotations.FetchMode fetchMode) {
		switch ( fetchMode ) {
			case JOIN :
				collection.setFetchStyle( FetchStyle.JOIN );
				collection.setLazy( false );
				break;
			case SELECT:
				collection.setFetchStyle( FetchStyle.SELECT );
				break;
			case SUBSELECT:
				collection.setFetchStyle( FetchStyle.SELECT );
				collection.setSubselectLoadable( true );
				collection.getOwner().setSubselectLoadableCollections( true );
				collection.getOwner().setSubselectLoadableAttributes( true );
				break;
			case NESTED:
				throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName )
						+ "' is annotated '@Fetch(NESTED)' (nested fetching may only be requested by a fetch profile"
						+ " or an entity graph)" );
			default:
				throw new AssertionFailure( "unknown fetch type" );
		}
	}

	private void handleLazy() {
		collection.setLazy( getJpaFetchType() == LAZY );
		collection.setExtraLazy( false );
	}

	private FetchType getJpaFetchType() {
		final var jpaFetch = getGraphlessJpaFetch();
		if ( jpaFetch != null ) {
			return handlingDefault( jpaFetch.type() );
		}

		final var oneToMany = property.getDirectAnnotationUsage( OneToMany.class );
		if ( oneToMany != null ) {
			return handlingDefault( oneToMany.fetch() );
		}

		final var manyToMany = property.getDirectAnnotationUsage( ManyToMany.class );
		if ( manyToMany != null ) {
			return handlingDefault( manyToMany.fetch() );
		}

		final var elementCollection = property.getDirectAnnotationUsage( ElementCollection.class );
		if ( elementCollection != null ) {
			return handlingDefault( elementCollection.fetch() );
		}

		final var manyToAny = property.getDirectAnnotationUsage( ManyToAny.class );
		if ( manyToAny != null ) {
			return handlingDefault( manyToAny.fetch() );
		}

		throw new AssertionFailure(
				"Define fetch strategy for collection not annotated @ManyToMany, @OneToMany, nor @ElementCollection"
		);
	}

	private FetchType handlingDefault(FetchType specifiedType) {
		return specifiedType == DEFAULT ? LAZY : specifiedType;
	}

	private jakarta.persistence.Fetch getGraphlessJpaFetch() {
		final var result = new jakarta.persistence.Fetch[1];
		property.forEachRepeatedAnnotationUsages(
				JpaAnnotations.FETCH,
				modelsContext(),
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

	TypeDetails getElementType() {
		if ( isDefault( targetEntity ) ) {
			if ( collectionElementType != null ) {
				return collectionElementType;
			}
			else {
				throw new AnnotationException( "Collection '" + safeCollectionRole()
						+ "' is declared with a raw type and has an explicit 'targetEntity'" );
			}
		}
		else {
			return targetEntity;
		}
	}

	SecondPass getSecondPass() {
		return new CollectionSecondPass( collection ) {
			@Override
			public void secondPass(Map<String, PersistentClass> persistentClasses) {
				bindStarToManySecondPass( persistentClasses );
			}
		};
	}

	/**
	 * @return true if it's a foreign key, false if it's an association table
	 */
	protected boolean bindStarToManySecondPass(Map<String, PersistentClass> persistentClasses) {
		if ( noAssociationTable( persistentClasses ) ) {
			//this is a foreign key
			bindOneToManySecondPass( persistentClasses );
			return true;
		}
		else {
			//this is an association table
			bindManyToManySecondPass( persistentClasses );
			return false;
		}
	}

	private boolean isReversePropertyInJoin(
			PersistentClass persistentClass,
			Map<String, PersistentClass> persistentClasses) {
		if ( persistentClass != null && isUnownedCollection() ) {
			final var mappedByProperty = getMappedByProperty( persistentClass, mappedBy );
			checkMappedByType( mappedBy, mappedByProperty.getValue(), propertyName, propertyHolder, persistentClasses );
			return persistentClass.getJoinNumber( mappedByProperty ) != 0;
		}
		else {
			return false;
		}
	}

	private Property getMappedByProperty(PersistentClass persistentClass, String mappedBy) {
		try {
			return persistentClass.getRecursiveProperty( mappedBy );
		}
		catch (MappingException e) {
			throw new AnnotationException(
					"Collection '" + safeCollectionRole()
					+ "' is 'mappedBy' a property named '" + mappedBy
					+ "' which does not exist in the target entity '" + persistentClass.getEntityName() + "'", e
			);
		}
	}

	private boolean noAssociationTable(Map<String, PersistentClass> persistentClasses) {
		final var persistentClass = persistentClasses.get( getElementType().getName() );
		return persistentClass != null
			&& !isReversePropertyInJoin( persistentClass, persistentClasses )
			&& oneToMany
			&& !isExplicitAssociationTable
			&& ( implicitJoinColumn() || explicitForeignJoinColumn() );
	}

	private boolean implicitJoinColumn() {
		return joinColumns.getJoinColumns().get(0).isImplicit()
			&& isUnownedCollection(); //implicit @JoinColumn
	}

	private boolean explicitForeignJoinColumn() {
		return !foreignJoinColumns.getJoinColumns().get(0).isImplicit(); //this is an explicit @JoinColumn
	}

	/**
	 * Bind a {@link OneToMany} association.
	 */
	protected void bindOneToManySecondPass(Map<String, PersistentClass> persistentClasses) {
		if ( property == null ) {
			throw new AssertionFailure( "Null property" );
		}

		logOneToManySecondPass();

		final var oneToMany =
				new org.hibernate.mapping.OneToMany( buildingContext, getCollection().getOwner() );
		collection.setElement( oneToMany );
		oneToMany.setReferencedEntityName( getElementType().getName() );
		oneToMany.setNotFoundAction( notFoundAction );

		final String referencedEntityName = oneToMany.getReferencedEntityName();
		final var associatedClass = persistentClasses.get( referencedEntityName );
		handleJpaOrderBy( collection, associatedClass );
		if ( associatedClass == null ) {
			throw new MappingException(
					String.format( "Association [%s] for entity [%s] references unmapped class [%s]",
							propertyName, propertyHolder.getClassName(), referencedEntityName )
			);
		}
		oneToMany.setAssociatedClass( associatedClass );

		final var joins = getMetadataCollector().getJoins( referencedEntityName );
		foreignJoinColumns.setPropertyHolder( buildPropertyHolder(
				associatedClass,
				joins,
				foreignJoinColumns.getBuildingContext(),
				inheritanceStatePerClass
		) );
		foreignJoinColumns.setJoins( joins );
		final var collectionTable =
				foreignJoinColumns.hasMappedBy()
						? associatedClass.getRecursiveProperty( foreignJoinColumns.getMappedBy() )
								.getValue().getTable()
						: foreignJoinColumns.getTable();
		collection.setCollectionTable( collectionTable );

		final var auditOverride = auditOverride();
		if ( isAudited( auditOverride ) ) {
			// A read-only join column, like mappedBy, reads membership from the child.
			if ( collection.isInverse() || hasReadOnlyJoinColumns() ) {
				AuditHelper.checkForeignKeyAudited( collection, associatedClass, buildingContext );
				if ( collection instanceof IndexedCollection indexed ) {
					collectionTable.addAuditedInverseCollection( indexed );
				}
			}
			else {
				AuditHelper.bindCollectionAuditTable(
						collection,
						oneToMany.getReferencedEntityName(),
						auditOverride == null ? null : auditOverride.collectionTable(),
						extract( Audited.CollectionTable.class, property, buildingContext ),
						buildingContext
				);
			}
		}

		bindSynchronize();
		bindFilters( false );
		handleWhere( false, associatedClass.getWhere() );

		bindCollectionSecondPass( associatedClass, foreignJoinColumns );

		if ( !collection.isInverse() && !collection.getKey().isNullable() ) {
			createOneToManyBackref( oneToMany );
		}
	}

	private boolean hasReadOnlyJoinColumns() {
		return foreignJoinColumns.getJoinColumns().stream()
				.noneMatch( column -> column.isInsertable() || column.isUpdatable() );
	}

	private void createOneToManyBackref(org.hibernate.mapping.OneToMany oneToMany) {
		final var collector = getMetadataCollector();
		// for non-inverse one-to-many, with a not-null fk, add a backref!
		final String entityName = oneToMany.getReferencedEntityName();
		final var referencedEntity = collector.getEntityBinding( entityName );
		final var backref = new Backref();
		backref.setName( backrefName() );
		backref.setOptional( true );
		backref.setUpdatable( false);
		backref.setSelectable( false );
		backref.setCollectionRole( getRole() );
		backref.setEntityName( collection.getOwner().getEntityName() );
		backref.setValue( collection.getKey() );
		referencedEntity.addProperty( backref );
	}

	private String backrefName() {
		return '_' + foreignJoinColumns.getPropertyName()
			+ '_' + foreignJoinColumns.getColumns().get( 0 ).getLogicalColumnName()
			+ "Backref";
	}

	private void handleJpaOrderBy(Collection collection, PersistentClass associatedClass) {
		final String hqlOrderBy = extractHqlOrderBy( jpaOrderBy );
		if ( hqlOrderBy != null ) {
			final String orderByFragment = buildOrderByClauseFromHql( hqlOrderBy, associatedClass );
			if ( isNotBlank( orderByFragment ) ) {
				collection.setOrderBy( orderByFragment );
			}
		}
	}

	private void bindSynchronize() {
		final var synchronizeAnnotation = property.getDirectAnnotationUsage( Synchronize.class );
		if ( synchronizeAnnotation != null ) {
			for ( String table : synchronizeAnnotation.value() ) {
				final String physicalName =
						synchronizeAnnotation.logical()
								? toPhysicalName( table )
								: table;
				collection.addSynchronizedTable( physicalName );
			}
		}
	}

	private String toPhysicalName(String logicalName) {
		final var jdbcEnvironment = getMetadataCollector().getDatabase().getJdbcEnvironment();
		return buildingContext.getBuildingOptions().getPhysicalNamingStrategy()
				.toPhysicalTableName( jdbcEnvironment.getIdentifierHelper().toIdentifier( logicalName ), jdbcEnvironment )
				.render( jdbcEnvironment.getDialect() );
	}

	private static void fillAliasMaps(
			SqlFragmentAlias[] aliases,
			Map<String, String> aliasTableMap,
			Map<String, String> aliasEntityMap) {
		for ( var aliasAnnotation : aliases ) {
			final String alias = aliasAnnotation.alias();
			final String table = aliasAnnotation.table();
			if ( isNotBlank( table ) ) {
				aliasTableMap.put( alias, table );
			}

			final var entityClassDetails = aliasAnnotation.entity();
			if ( entityClassDetails != void.class ) {
				aliasEntityMap.put( alias, entityClassDetails.getName() );
			}
		}
	}

	private void bindFilters(boolean hasAssociationTable) {
		final var context = modelsContext();
		property.forEachAnnotationUsage( Filter.class, context,
				usage -> addFilter( hasAssociationTable, usage ) );
		property.forEachAnnotationUsage( FilterJoinTable.class, context,
				usage -> addFilterJoinTable( hasAssociationTable, usage ) );
	}

	private void addFilter(boolean hasAssociationTable, Filter filter) {
		final Map<String,String> aliasTableMap = new HashMap<>();
		final Map<String,String> aliasEntityMap = new HashMap<>();
		fillAliasMaps( filter.aliases(), aliasTableMap, aliasEntityMap );
		final String filterCondition = getFilterCondition( filter );
		if ( hasAssociationTable ) {
			collection.addManyToManyFilter(
					filter.name(),
					filterCondition,
					filter.deduceAliasInjectionPoints(),
					aliasTableMap,
					aliasEntityMap
			);
		}
		else {
			collection.addFilter(
					filter.name(),
					filterCondition,
					filter.deduceAliasInjectionPoints(),
					aliasTableMap,
					aliasEntityMap
			);
		}
	}

	private void handleWhere(boolean hasAssociationTable, String elementRestriction) {
		final String whereClause =
				getNonEmptyOrConjunctionIfBothNonEmpty( elementRestriction, getWhereOnCollectionClause() );
		if ( hasAssociationTable ) {
			// A many-to-many association has an association (join) table
			// Collection#setManytoManyWhere is used to set the "where" clause that applies
			// to the many-to-many associated entity table (not the join table).
			collection.setManyToManyWhere( whereClause );
		}
		else {
			// A one-to-many association does not have an association (join) table.
			// Collection#setWhere is used to set the "where" clause that applies to the collection table
			// (which is the associated entity table for a one-to-many association).
			collection.setWhere( whereClause );
		}

		final String whereJoinTableClause = getWhereJoinTableClause();
		if ( isNotBlank( whereJoinTableClause ) ) {
			if ( hasAssociationTable ) {
				// This is a many-to-many association.
				// Collection#setWhere is used to set the "where" clause that applies to the collection table
				// (which is the join table for a many-to-many association).
				collection.setWhere( whereJoinTableClause );
			}
			else {
				throw new AnnotationException(
						"Collection '" + qualify( propertyHolder.getPath(), propertyName )
								+ "' is an association with no join table and may not have a 'WhereJoinTable'"
				);
			}
		}
	}

	private String getWhereJoinTableClause() {
		final var joinTableRestriction = property.getDirectAnnotationUsage( SQLJoinTableRestriction.class );
		return joinTableRestriction != null ? joinTableRestriction.value() : null;
	}

	private String getWhereOnCollectionClause() {
		final var restrictionOnCollection =
				getOverridableAnnotation( property, SQLRestriction.class, getBuildingContext() );
		return restrictionOnCollection != null ? restrictionOnCollection.value() : null;
	}

	private String getWhereOnClassClause() {
		final var restrictionOnClass = getOverridableAnnotation(
				property.getAssociatedType().determineRawClass(),
				SQLRestriction.class,
				buildingContext
		);
		return restrictionOnClass != null ? restrictionOnClass.value() : null;
	}

	private void addFilterJoinTable(boolean hasAssociationTable, FilterJoinTable filter) {
		if ( hasAssociationTable ) {
			final Map<String,String> aliasTableMap = new HashMap<>();
			final Map<String,String> aliasEntityMap = new HashMap<>();
			fillAliasMaps( filter.aliases(), aliasTableMap, aliasEntityMap );
			collection.addFilter(
					filter.name(),
					getFilterConditionForJoinTable( filter ),
					filter.deduceAliasInjectionPoints(),
					aliasTableMap,
					aliasEntityMap
			);
		}
		else {
			throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName )
					+ "' is an association with no join table and may not have a '@FilterJoinTable'" );
		}
	}

	private String getFilterConditionForJoinTable(FilterJoinTable filterJoinTableAnnotation) {
		final String condition = filterJoinTableAnnotation.condition();
		return condition.isBlank()
				? getDefaultFilterCondition( filterJoinTableAnnotation.name(), filterJoinTableAnnotation )
				: condition;
	}

	private String getFilterCondition(Filter filter) {
		final String condition = filter.condition();
		return condition.isBlank()
				? getDefaultFilterCondition( filter.name(), filter )
				: condition;
	}

	private String getDefaultFilterCondition(String name, Annotation annotation) {
		final var definition = getMetadataCollector().getFilterDefinition( name );
		if ( definition == null ) {
			throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName )
					+ "' has a '@" + annotation.annotationType().getSimpleName()
					+ "' for an undefined filter named '" + name + "'" );
		}
		final String defaultCondition = definition.getDefaultFilterCondition();
		if ( isBlank( defaultCondition ) ) {
			throw new AnnotationException( "Collection '" + qualify( propertyHolder.getPath(), propertyName ) +
					"' has a '@"  + annotation.annotationType().getSimpleName()
					+ "' with no 'condition' and no default condition was given by the '@FilterDef' named '"
					+ name + "'" );
		}
		return defaultCondition;
	}

	private void setCache(Cache cache) {
		if ( cache != null ) {
			cacheRegionName = nullIfEmpty( cache.region() );
			cacheConcurrencyStrategy = EntityBinder.getCacheConcurrencyStrategy( cache.usage() );
		}
		else {
			cacheConcurrencyStrategy = null;
			cacheRegionName = null;
		}
	}

	private void setQueryCacheLayout(QueryCacheLayout queryCacheLayout) {
		this.queryCacheLayout = queryCacheLayout == null ? null : queryCacheLayout.layout();
	}

	private void setOneToMany(boolean oneToMany) {
		this.oneToMany = oneToMany;
	}

	private void setIndexColumn(IndexColumn indexColumn) {
		this.indexColumn = indexColumn;
	}

	private void setMapKey(MapKey key) {
		hasMapKeyProperty = key != null;
		if ( hasMapKeyProperty ) {
			// JPA says: if missing, use primary key of associated entity
			mapKeyPropertyName = coalesce( key.value(), key.name() );
		}
	}

	private static String buildOrderByClauseFromHql(String orderByFragment, PersistentClass associatedClass) {
		if ( orderByFragment == null ) {
			return null;
		}
		else if ( orderByFragment.isBlank() ) {
			//order by id
			return buildOrderById( associatedClass, " asc" );
		}
		else if ( "desc".equalsIgnoreCase( orderByFragment ) ) {
			return buildOrderById( associatedClass, " desc" );
		}
		else {
			return orderByFragment;
		}
	}

	private static String buildOrderById(PersistentClass associatedClass, String direction) {
		final var order = new StringBuilder();
		for ( var selectable: associatedClass.getIdentifier().getSelectables() ) {
			order.append( selectable.getText() );
			order.append( direction );
			order.append( ", " );
		}
		order.setLength( order.length() - 2 );
		return order.toString();
	}

	private static String adjustUserSuppliedValueCollectionOrderingFragment(String orderByFragment) {
		if ( orderByFragment != null ) {
			orderByFragment = orderByFragment.trim();
			if ( orderByFragment.isBlank() || orderByFragment.equalsIgnoreCase( "asc" ) ) {
				// This indicates something like either:
				//		`@OrderBy()`
				//		`@OrderBy("asc")
				//
				// JPA says this should indicate an ascending natural ordering of the elements - id for
				//		entity associations or the value(s) for "element collections"
				return "$element$ asc";
			}
			else if ( orderByFragment.equalsIgnoreCase( "desc" ) ) {
				// This indicates:
				//		`@OrderBy("desc")`
				//
				// JPA says this should indicate a descending natural ordering of the elements - id for
				//		entity associations or the value(s) for "element collections"
				return "$element$ desc";
			}
		}

		return orderByFragment;
	}

	private DependantValue buildCollectionKey(AnnotatedJoinColumns joinColumns, OnDeleteAction onDeleteAction) {

		final boolean noConstraintByDefault = buildingContext.getBuildingOptions().isNoConstraintByDefault();

		// give a chance to override the referenced property name
		// has to do that here because the referencedProperty creation happens in a FKSecondPass for ManyToOne yuk!
		overrideReferencedPropertyName( collection, joinColumns );

		final String referencedPropertyName = collection.getReferencedPropertyName();
		// binding key reference using column
		final var owner = collection.getOwner();
		final var keyValue =
				referencedPropertyName == null
						? owner.getIdentifier()
						: (KeyValue) owner.getReferencedProperty( referencedPropertyName ).getValue();

		final var key = new DependantValue( buildingContext, collection.getCollectionTable(), keyValue );
		key.setTypeName( null );
		joinColumns.checkPropertyConsistency();
		setCollectionKeyNullableUpdatable( joinColumns, key );
		key.setOnDeleteAction( onDeleteAction );
		collection.setKey( key );

		if ( property != null ) {
			final var joinTable = joinTableForForeignKey( JoinTable::foreignKey, JoinTable::joinColumns );
			if ( property.hasDirectAnnotationUsage( CollectionTable.class ) ) {
				final var collectionTable = property.getDirectAnnotationUsage( CollectionTable.class );
				final var foreignKey = collectionTable.foreignKey();
				handleForeignKey( collectionTable.joinColumns(), foreignKey.name(), foreignKey.foreignKeyDefinition(),
						foreignKey.options(), foreignKey.value(), noConstraintByDefault, key );
			}
			else if ( joinTable != null ) {
				final var foreignKey = joinTable.foreignKey();
				handleForeignKey( joinTable.joinColumns(), foreignKey.name(), foreignKey.foreignKeyDefinition(),
						foreignKey.options(), foreignKey.value(), noConstraintByDefault, key );
			}
			else {
				final String propertyPath = qualify( propertyHolder.getPath(), property.getName() );
				final var foreignKey = propertyHolder.getOverriddenForeignKey( propertyPath );
				if ( foreignKey != null ) {
					handleForeignKeyConstraint( noConstraintByDefault, key, foreignKey );
				}
				else {
					final var oneToMany = property.getDirectAnnotationUsage( OneToMany.class );
					final var onDelete = property.getDirectAnnotationUsage( OnDelete.class );
					if ( oneToMany != null
							&& !oneToMany.mappedBy().isBlank()
							&& ( onDelete == null || onDelete.action() != OnDeleteAction.CASCADE ) ) {
						// foreign key should be up to @ManyToOne side
						// @OnDelete generate "on delete cascade" foreign key
						key.disableForeignKey();
					}
					else {
						final var joinColumn = property.getDirectAnnotationUsage( JoinColumn.class );
						if ( joinColumn != null ) {
							handleForeignKeyConstraint( noConstraintByDefault, key, joinColumn.foreignKey() );
						}
					}
				}
			}
		}

		return key;
	}

	private static void setCollectionKeyNullableUpdatable(AnnotatedJoinColumns joinColumns, DependantValue key) {
		final var columns = joinColumns.getColumns();
		if ( columns.isEmpty() ) {
			key.setNullable( true );
			key.setUpdateable( true );
		}
		else {
			for ( var column : columns ) {
				if ( !column.isFormula() ) {
					key.setNullable( column.isNullable() );
					key.setUpdateable( column.isUpdatable() );
					return;
				}
			}
			key.setNullable( true );
			key.setUpdateable( false );
		}
	}

	/**
	 * The join table that specifies a foreign key of this collection: the join table of an
	 * {@link jakarta.persistence.AssociationOverride} if it specifies that foreign key, or
	 * else the {@link JoinTable} of the attribute itself, if any.
	 */
	private JoinTable joinTableForForeignKey(
			Function<JoinTable, ForeignKey> foreignKey,
			Function<JoinTable, JoinColumn[]> joinColumns) {
		final var joinTable = propertyHolder.getJoinTable( property );
		return joinTable != null && isExplicit( joinTable, foreignKey, joinColumns )
				? joinTable
				: property.getDirectAnnotationUsage( JoinTable.class );
	}

	private static boolean isExplicit(
			JoinTable joinTable,
			Function<JoinTable, ForeignKey> foreignKey,
			Function<JoinTable, JoinColumn[]> joinColumns) {
		final var columns = joinColumns.apply( joinTable );
		return isExplicit( foreignKey.apply( joinTable ) )
			|| !ArrayHelper.isEmpty( columns ) && isExplicit( columns[0].foreignKey() );
	}

	private static boolean isExplicit(ForeignKey foreignKey) {
		return foreignKey.value() != PROVIDER_DEFAULT
			|| isNotBlank( foreignKey.name() )
			|| isNotBlank( foreignKey.foreignKeyDefinition() )
			|| isNotBlank( foreignKey.options() );
	}

	private static void handleForeignKey(
			JoinColumn[] joinColumnAnnotations,
			String foreignKeyName,
			String foreignKeyDefinition,
			String foreignKeyOptions,
			ConstraintMode foreignKeyValue,
			boolean noConstraintByDefault,
			DependantValue key) {
		if ( !ArrayHelper.isEmpty( joinColumnAnnotations ) ) {
			final var joinColumn = joinColumnAnnotations[0];
			final var nestedForeignKey = joinColumn.foreignKey();
			if ( foreignKeyName.isBlank() ) {
				foreignKeyName = nestedForeignKey.name();
				foreignKeyDefinition = nestedForeignKey.foreignKeyDefinition();
				foreignKeyOptions = nestedForeignKey.options();
			}
			if ( foreignKeyValue != NO_CONSTRAINT ) {
				foreignKeyValue = nestedForeignKey.value();
			}
		}
		if ( foreignKeyValue == NO_CONSTRAINT
			|| foreignKeyValue == PROVIDER_DEFAULT && noConstraintByDefault ) {
			key.disableForeignKey();
		}
		else {
			key.setForeignKeyName( nullIfEmpty( foreignKeyName ) );
			key.setForeignKeyDefinition( nullIfEmpty( foreignKeyDefinition ) );
			key.setForeignKeyOptions( foreignKeyOptions );
		}
	}

	private static void handleForeignKeyConstraint(
			boolean noConstraintByDefault,
			DependantValue key,
			ForeignKey foreignKey) {
		final var constraintMode = foreignKey.value();
		if ( constraintMode == NO_CONSTRAINT
				|| constraintMode == PROVIDER_DEFAULT && noConstraintByDefault) {
			key.disableForeignKey();
		}
		else {
			key.setForeignKeyName( nullIfEmpty( foreignKey.name() ) );
			key.setForeignKeyDefinition( nullIfEmpty( foreignKey.foreignKeyDefinition() ) );
			key.setForeignKeyOptions( foreignKey.options() );
		}
	}

	private void overrideReferencedPropertyName(Collection collection, AnnotatedJoinColumns joinColumns) {
		if ( isUnownedCollection() && !joinColumns.getColumns().isEmpty() ) {
			final String entityName =
					joinColumns.getManyToManyOwnerSideEntityName() != null
							? "inverse__" + joinColumns.getManyToManyOwnerSideEntityName()
							: joinColumns.getPropertyHolder().getEntityName();
			final var collector = getMetadataCollector();
			final String referencedProperty = collector.getPropertyReferencedAssociation( entityName, mappedBy );
			if ( referencedProperty != null ) {
				collection.setReferencedPropertyName( referencedProperty );
				collector.addPropertyReference( collection.getOwnerEntityName(), referencedProperty );
			}
		}
	}

	/**
	 * Bind a {@link ManyToMany} association or {@link ElementCollection}.
	 */
	private void bindManyToManySecondPass(Map<String, PersistentClass> persistentClasses) throws MappingException {
		if ( property == null ) {
			throw new AssertionFailure( "Null property" );
		}

		final var elementTypeDetails = getElementType();
		final var targetEntity = persistentClasses.get( elementTypeDetails.getName() ); //null if this is an @ElementCollection
		final String hqlOrderBy = extractHqlOrderBy( jpaOrderBy );

		final boolean isCollectionOfEntities = targetEntity != null;
		final boolean isManyToAny = property.hasDirectAnnotationUsage( ManyToAny.class );

		logManyToManySecondPass( oneToMany, isCollectionOfEntities, isManyToAny );

		//check for user error
		detectManyToManyProblems( elementTypeDetails, isCollectionOfEntities, isManyToAny );

		if ( isUnownedCollection() ) {
			handleUnownedManyToMany( elementTypeDetails, targetEntity, isCollectionOfEntities );
		}
		else {
			handleOwnedManyToMany( targetEntity, isCollectionOfEntities );
		}

		bindSynchronize();
		bindFilters( isCollectionOfEntities );
		handleWhere( isCollectionOfEntities,
				isCollectionOfEntities ? targetEntity.getWhere() : getWhereOnClassClause() );

		bindCollectionSecondPass( targetEntity, joinColumns );

		if ( isCollectionOfEntities ) {
			final var element = handleCollectionOfEntities( elementTypeDetails, targetEntity, hqlOrderBy );
			bindManyToManyInverseForeignKey( targetEntity, inverseJoinColumns, element, oneToMany );
		}
		else if ( isManyToAny ) {
			handleManyToAny();
		}
		else {
			handleElementCollection( elementTypeDetails, hqlOrderBy );
		}

		checkFilterConditions( collection );
		checkConsistentColumnMutability( collection );
	}

	private void handleElementCollection(TypeDetails elementType, String hqlOrderBy) {
		// 'propertyHolder' is the PropertyHolder for the owner of the collection
		// 'holder' is the CollectionPropertyHolder.
		// 'property' is the collection XProperty

		final boolean isPrimitive = isPrimitive( elementType.getName() );
		final var elementClass = isPrimitive ? null : elementType.determineRawClass();
		final var classType = annotatedElementType( isEmbedded, isPrimitive, property, elementClass );
		if ( !isPrimitive ) {
			propertyHolder.startingProperty( property );
		}

		final var holder =
				buildPropertyHolder( collection, getRole(), elementClass, property, propertyHolder, buildingContext );

		final var compositeUserType = resolveCompositeUserType( property, elementClass, buildingContext );
		final boolean isComposite = classType == EMBEDDABLE || compositeUserType != null;
		holder.prepare( property, isComposite );

		if ( isComposite ) {
			handleCompositeCollectionElement( hqlOrderBy, elementType, holder, compositeUserType );
		}
		else {
			handleCollectionElement( elementType, hqlOrderBy, elementClass, holder );
		}
	}

	private void handleCollectionElement(
			TypeDetails elementType,
			String hqlOrderBy,
			ClassDetails elementClass,
			CollectionPropertyHolder holder) {
		final var elementBinder = new BasicValueBinder( COLLECTION_ELEMENT, buildingContext );
		elementBinder.setReturnedClassName( elementType.getName() );
		final var actualColumns = createElementColumnsIfNecessary(
				collection,
				elementColumns,
				Collection.DEFAULT_ELEMENT_COLUMN_NAME,
				null,
				buildingContext
		);
		elementBinder.setColumns( actualColumns );
		elementBinder.setType(
				property,
				elementType,
				collection.getOwnerEntityName(),
				holder.resolveElementAttributeConverterDescriptor( property, elementClass )
		);
		elementBinder.setPersistentClassName( propertyHolder.getEntityName() );
		elementBinder.setAccessType( accessType );
		collection.setElement( elementBinder.make() );
		final String orderBy = adjustUserSuppliedValueCollectionOrderingFragment( hqlOrderBy );
		if ( orderBy != null ) {
			collection.setOrderBy( orderBy );
		}
	}

	private void handleCompositeCollectionElement(
			String hqlOrderBy,
			TypeDetails elementType,
			CollectionPropertyHolder holder,
			Class<? extends CompositeUserType<?>> compositeUserType) {
		//TODO be smart with isNullable
		final var accessType = embeddableAccessType();
		// We create a new entity binder here because it's needed for processing the embeddable
		// Since this is an element collection, there is no real entity binder though,
		// so we just create an "empty shell" for the purpose of avoiding null checks in the fillEmbeddable() method etc.
		final var entityBinder = new EntityBinder( buildingContext );
		// Copy over the access type that we resolve for the element collection,
		// so that nested components use the same access type. This fixes HHH-15966
		entityBinder.setPropertyAccessType( accessType );
		final var embeddable = fillEmbeddable(
				holder,
				getSpecialMembers( elementType ),
				accessType,
				true,
				entityBinder,
				false,
				false,
				true,
				resolveCustomInstantiator( property, elementType, buildingContext ),
				compositeUserType,
				null,
				buildingContext,
				inheritanceStatePerClass
		);
		collection.setElement( embeddable );
		if ( isNotBlank( hqlOrderBy ) ) {
			final String orderBy = adjustUserSuppliedValueCollectionOrderingFragment( hqlOrderBy );
			if ( orderBy != null ) {
				collection.setOrderBy( orderBy );
			}
		}
	}

	protected AccessType embeddableAccessType() {
		return containingClassAccessType;
	}

	private AnnotatedClassType annotatedElementType(
			boolean isEmbedded,
			boolean isPrimitive,
			MemberDetails property,
			ClassDetails elementClass) {
		if ( isPrimitive ) {
			return NONE;
		}
		else {
			//force in case of attribute override
			final boolean attributeOverride = mappingDefinedAttributeOverrideOnElement(property);
			// todo : force in the case of Convert annotation(s) with embedded paths (beyond key/value prefixes)?
			return isEmbedded || attributeOverride
					? EMBEDDABLE
					: getMetadataCollector().getClassType( elementClass );
		}
	}

	protected boolean mappingDefinedAttributeOverrideOnElement(MemberDetails property) {
		return property.hasDirectAnnotationUsage( AttributeOverride.class )
			|| property.hasDirectAnnotationUsage( AttributeOverrides.class );
	}

	static AnnotatedColumns createElementColumnsIfNecessary(
			Collection collection,
			AnnotatedColumns elementColumns,
			String defaultName,
			Long defaultLength,
			MetadataBuildingContext context) {
		if ( elementColumns == null || elementColumns.getColumns().isEmpty() ) {
			final var columns = new AnnotatedColumns();
			columns.setBuildingContext( context );
			final var column = new AnnotatedColumn();
			column.setLogicalColumnName( defaultName );
			if ( defaultLength != null ) {
				column.setLength( defaultLength );
			}
			column.setImplicit( false );
			//not following the spec but more clean
			column.setNullable( true );
//			column.setContext( context );
			column.setParent( columns );
			column.bind();
			elementColumns = columns;
		}
		//override the table
		elementColumns.setTable( collection.getCollectionTable() );
		return elementColumns;
	}

	private ManyToOne handleCollectionOfEntities(
			TypeDetails elementType,
			PersistentClass collectionEntity,
			String hqlOrderBy) {
		final var element = new ManyToOne( buildingContext,  collection.getCollectionTable() );
		collection.setElement( element );
		element.setReferencedEntityName( elementType.getName() );
		//element.setFetchMode( fetchMode );
		//element.setLazy( fetchMode != FetchMode.JOIN );
		//make the second join non-lazy
		element.setFetchStyle( FetchStyle.JOIN );
		element.setLazy( false );
		element.setNotFoundAction( notFoundAction );
		// as per 11.1.38 of JPA 2.0 spec, default to primary key if no column is specified by @OrderBy.
		if ( hqlOrderBy != null ) {
			collection.setManyToManyOrdering( buildOrderByClauseFromHql( hqlOrderBy, collectionEntity ) );
		}

		final var joinTableAnn = joinTableForForeignKey( JoinTable::inverseForeignKey, JoinTable::inverseJoinColumns );
		if ( joinTableAnn != null ) {
			final var inverseForeignKey = joinTableAnn.inverseForeignKey();
			String foreignKeyName = inverseForeignKey.name();
			String foreignKeyDefinition = inverseForeignKey.foreignKeyDefinition();
			String foreignKeyOptions = inverseForeignKey.options();

			final var inverseJoinColumns = joinTableAnn.inverseJoinColumns();
			if ( !ArrayHelper.isEmpty( inverseJoinColumns ) ) {
				final var joinColumnAnn = inverseJoinColumns[0];
				if ( foreignKeyName.isBlank() ) {
					final var inverseJoinColumnForeignKey = joinColumnAnn.foreignKey();
					foreignKeyName = inverseJoinColumnForeignKey.name();
					foreignKeyDefinition = inverseJoinColumnForeignKey.foreignKeyDefinition();
					foreignKeyOptions = inverseJoinColumnForeignKey.options();
				}
			}

			final var constraintMode = inverseForeignKey.value();
			if ( constraintMode == NO_CONSTRAINT
					|| constraintMode == PROVIDER_DEFAULT
							&& buildingContext.getBuildingOptions().isNoConstraintByDefault() ) {
				element.disableForeignKey();
			}
			else {
				element.setForeignKeyName( nullIfEmpty( foreignKeyName ) );
				element.setForeignKeyDefinition( nullIfEmpty( foreignKeyDefinition ) );
				element.setForeignKeyOptions( foreignKeyOptions );
			}
		}
		return element;
	}

	private void handleManyToAny() {
		//@ManyToAny
		//Make sure that collTyp is never used during the @ManyToAny branch: it will be set to void.class
		final var inferredData = new PropertyInferredData(
				null,
				declaringClass,
				property,
				"unsupported",
				buildingContext
		);

		final var memberDetails = inferredData.getAttributeMember();
		final var discriminatorColumnAnn = memberDetails.getDirectAnnotationUsage( jakarta.persistence.Column.class );
		final var discriminatorFormulaAnn = getOverridableAnnotation( memberDetails, Formula.class, buildingContext );

		//override the table
		inverseJoinColumns.setTable( collection.getCollectionTable() );

		final var any = buildAnyValue(
				discriminatorColumnAnn,
				discriminatorFormulaAnn,
				inverseJoinColumns,
				inferredData,
				onDeleteAction,
				property.getDirectAnnotationUsage( ManyToAny.class ).fetch() == LAZY,
				Nullability.NO_CONSTRAINT,
				propertyHolder,
				new EntityBinder( buildingContext ),
				true,
				buildingContext
		);
		collection.setElement( any );
	}

	private PropertyData getSpecialMembers(TypeDetails elementClass) {
		if ( isMap() ) {
			//"value" is the JPA 2 prefix for map values (used to be "element")
			if ( isHibernateExtensionMapping() ) {
				return new PropertyPreloadedData( AccessType.PROPERTY, "element", elementClass );
			}
			else {
				return new PropertyPreloadedData( AccessType.PROPERTY, "value", elementClass );
			}
		}
		else {
			if ( isHibernateExtensionMapping() ) {
				return new PropertyPreloadedData( AccessType.PROPERTY, "element", elementClass );
			}
			else {
				//"{element}" is not a valid property name => placeholder
				return new PropertyPreloadedData( AccessType.PROPERTY, "{element}", elementClass );
			}
		}
	}

	private void handleOwnedManyToMany(PersistentClass collectionEntity, boolean isCollectionOfEntities) {
		final var collector = getMetadataCollector();
		//TODO: only for implicit columns?
		//FIXME NamingStrategy
		final var owner = collection.getOwner();
		joinColumns.setMappedBy(
				owner.getEntityName(),
				collector.getLogicalTableName( owner.getTable() ),
				collector.getFromMappedBy( owner.getEntityName(), joinColumns.getPropertyName() )
		);
		if ( isBlank( tableBinder.getName() ) ) {
			//default value
			tableBinder.setDefaultName(
					owner.getClassName(),
					owner.getEntityName(),
					owner.getJpaEntityName(),
					collector.getLogicalTableName( owner.getTable() ),
					collectionEntity == null ? null : collectionEntity.getClassName(),
					collectionEntity == null ? null : collectionEntity.getEntityName(),
					collectionEntity == null ? null : collectionEntity.getJpaEntityName(),
					collectionEntity == null ? null : collector.getLogicalTableName( collectionEntity.getTable() ),
					joinColumns.getPropertyName()
			);
		}
		tableBinder.setJPA2ElementCollection(
				!isCollectionOfEntities && property.hasDirectAnnotationUsage( ElementCollection.class )
		);
		final var collectionTable = tableBinder.bind();
		collection.setCollectionTable( collectionTable );
		handleCheckConstraints( collectionTable );
		processSoftDeletes();
		processTemporal();
		processAudited();
	}

	private void handleCheckConstraints(Table collectionTable) {
		property.forEachAnnotationUsage( Check.class, modelsContext(),
				usage -> addCheckToCollection( collectionTable, usage ) );
		property.forEachAnnotationUsage( jakarta.persistence.JoinTable.class, modelsContext(), usage -> {
			TableBinder.addTableCheck( collectionTable, usage.check() );
			TableBinder.addTableComment( collectionTable, usage.comment() );
			TableBinder.addTableOptions( collectionTable, usage.options() );
		} );
		property.forEachAnnotationUsage( CollectionTable.class, modelsContext(), usage -> {
			TableBinder.addTableCheck( collectionTable, usage.check() );
			TableBinder.addTableComment( collectionTable, usage.comment() );
			TableBinder.addTableOptions( collectionTable, usage.options() );
		} );
	}

	private static void addCheckToCollection(Table collectionTable, Check check) {
		final String name = check.name();
		final String constraint = check.constraints();
		collectionTable.addCheck( name.isBlank()
				? new CheckConstraint( constraint )
				: new CheckConstraint( name, constraint ) );
	}

	private void processSoftDeletes() {
		assert collection.getCollectionTable() != null;
		final var softDelete = extract( SoftDelete.class, property, buildingContext );
		if ( softDelete != null ) {
			SoftDeleteHelper.bindSoftDeleteIndicator(
					softDelete,
					collection,
					collection.getCollectionTable(),
					buildingContext
			);
		}
	}

	private void processTemporal() {
		assert collection.getCollectionTable() != null;
		final var temporal = extract( Temporal.class, property, buildingContext );
		if ( temporal != null ) {
			TemporalHelper.bindTemporalColumns(
					temporal,
					collection,
					collection.getCollectionTable(),
					property.getDirectAnnotationUsage( Temporal.HistoryTable.class ),
					property.getDirectAnnotationUsage( Temporal.HistoryPartitioning.class ),
					buildingContext
			);
		}
	}

	private void processAudited() {
		assert collection.getCollectionTable() != null;
		// Skip inverse collections (mappedBy): the FK is on the child entity's table,
		// and auditing is handled by the owning side
		if ( collection.isInverse() ) {
			return;
		}
		final var auditOverride = auditOverride();
		if ( isAudited( auditOverride ) ) {
			AuditHelper.bindCollectionAuditTable(
					collection,
					null,
					auditOverride == null ? null : auditOverride.collectionTable(),
					property.getDirectAnnotationUsage( Audited.CollectionTable.class ),
					buildingContext
			);
		}
	}

	private @Nullable Audited.Override auditOverride() {
		// Overrides name top-level attributes, never the members of an embeddable
		return propertyHolder.isComponent()
				? null
				: AuditHelper.findAuditOverride( propertyName, collection.getOwner(), buildingContext );
	}

	/**
	 * Whether the collection is audited. On an audited hierarchy, overrides were already
	 * applied to the owner's properties; on an unaudited one, the given override decides.
	 */
	private boolean isAudited(@Nullable Audited.Override auditOverride) {
		// Runs in a second pass, after the owner hierarchy is bound and its audit overrides are applied
		final var owner = collection.getOwner();
		if ( owner.getRootClass().getStateManagementType() != AuditStateManagement.class ) {
			// An override of a collection of an unaudited hierarchy takes precedence over its @Audited
			if ( auditOverride != null ) {
				return !auditOverride.excluded();
			}
			else if ( extract( Audited.class, property, buildingContext ) == null ) {
				return false;
			}
		}
		if ( propertyHolder instanceof ComponentPropertyHolder componentHolder ) {
			return !property.hasDirectAnnotationUsage( Audited.Excluded.class )
					&& isComponentAudited( owner, componentHolder.getComponent() );
		}
		return !owner.getProperty( propertyName ).isAuditedExcluded();
	}

	private static boolean isComponentAudited(PersistentClass owner, Component target) {
		for ( var property : owner.getPropertyClosure() ) {
			if ( property.getValue() instanceof Component component
					&& !property.isAuditedExcluded()
					&& containsAuditedComponent( component, target ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean containsAuditedComponent(Component component, Component target) {
		if ( component == target ) {
			return true;
		}
		for ( var property : component.getProperties() ) {
			if ( property.getValue() instanceof Component nested
					&& !property.isAuditedExcluded()
					&& containsAuditedComponent( nested, target ) ) {
				return true;
			}
		}
		return false;
	}

	private static <T extends Annotation> T extract(
			Class<T> annotationClass, MemberDetails property, MetadataBuildingContext context) {
		final var fromProperty = property.getDirectAnnotationUsage( annotationClass );
		if ( fromProperty != null ) {
			return fromProperty;
		}
		// Check the owning entity class hierarchy (class-level annotation propagates to collections)
		final var modelsContext = context.getBootstrapContext().getModelsContext();
		final var fromClass = property.getDeclaringType().getAnnotationUsage( annotationClass, modelsContext );
		return fromClass == null ?
				extractFromPackage( annotationClass, property.getDeclaringType(), context ) :
				fromClass;
	}

	private void handleUnownedManyToMany(
			TypeDetails elementType,
			PersistentClass collectionEntity,
			boolean isCollectionOfEntities) {
		if ( !isCollectionOfEntities ) {
			throw new AnnotationException( "Association '" + safeCollectionRole() + "'"
					+ targetEntityMessage( elementType ) );
		}

		joinColumns.setManyToManyOwnerSideEntityName( collectionEntity.getEntityName() );
		final var mappedByPropertyValue =
				getMappedByProperty( collectionEntity, mappedBy )
						.getValue();
		final var table =
				mappedByPropertyValue instanceof Collection collectionProperty
						// this is a collection on the other side
						? collectionProperty.getCollectionTable()
						// this is a ToOne with a @JoinTable or a regular property
						: mappedByPropertyValue.getTable();
		collection.setCollectionTable( table );

		processSoftDeletes();
		processTemporal();
		processAudited();
		checkCheckAnnotation();
	}

	private void checkCheckAnnotation() {
		if ( property.hasDirectAnnotationUsage( Checks.class )
			|| property.hasDirectAnnotationUsage( Check.class ) ) {
			throw new AnnotationException( "Association '" + safeCollectionRole()
					+ " is an unowned collection and may not be annotated '@Check'" );
		}
	}

	private void detectManyToManyProblems(
			TypeDetails elementType,
			boolean isCollectionOfEntities,
			boolean isManyToAny) {

		if ( !isCollectionOfEntities) {
			if ( property.hasDirectAnnotationUsage( ManyToMany.class )
					|| property.hasDirectAnnotationUsage( OneToMany.class ) ) {
				throw new AnnotationException( "Association '" + safeCollectionRole() + "'"
						+ targetEntityMessage( elementType ) );
			}
			else if (isManyToAny) {
				final var joinTable = propertyHolder.getJoinTable( property );
				if ( joinTable == null ) {
					throw new AnnotationException( "Association '" + safeCollectionRole()
							+ "' is a '@ManyToAny' and must specify a '@JoinTable'" );
				}
			}
			else {
				final var joinTableAnn = propertyHolder.getJoinTable( property );
				if ( joinTableAnn != null && !ArrayHelper.isEmpty( joinTableAnn.inverseJoinColumns() ) ) {
					throw new AnnotationException( "Association '" + safeCollectionRole()
							+ " has a '@JoinTable' with 'inverseJoinColumns' and"
							+ targetEntityMessage( elementType ) );
				}
			}
		}
	}

	static String targetEntityMessage(TypeDetails elementType) {
		final String problem =
				isEntity( elementType.determineRawClass() )
						? " which does not belong to the same persistence unit"
						: " which is not an '@Entity' type";
		return " targets the type '" + elementType.getName() + "'" + problem;
	}

	private static Class<? extends EmbeddableInstantiator> resolveCustomInstantiator(
			MemberDetails property,
			TypeDetails propertyClass,
			MetadataBuildingContext context) {
		final var propertyAnnotation =
				property.getDirectAnnotationUsage( org.hibernate.annotations.EmbeddableInstantiator.class );
		if ( propertyAnnotation != null ) {
			return propertyAnnotation.value();
		}

		final var rawPropertyClassDetails = propertyClass.determineRawClass();

		final var classAnnotation =
				rawPropertyClassDetails.getDirectAnnotationUsage( org.hibernate.annotations.EmbeddableInstantiator.class );
		if ( classAnnotation != null ) {
			return classAnnotation.value();
		}

		final var embeddableClass = rawPropertyClassDetails.toJavaClass();
		if ( embeddableClass != null ) {
			return context.getMetadataCollector().findRegisteredEmbeddableInstantiator( embeddableClass );
		}

		return null;
	}

	private static Class<? extends CompositeUserType<?>> resolveCompositeUserType(
			MemberDetails property,
			ClassDetails returnedClass,
			MetadataBuildingContext context) {
		final var compositeType = property.getDirectAnnotationUsage( CompositeType.class );
		if ( compositeType != null ) {
			return compositeType.value();
		}
		else if ( returnedClass != null ) {
			final var embeddableClass = returnedClass.toJavaClass();
			return embeddableClass == null
					? null
					: context.getMetadataCollector().findRegisteredCompositeUserType( embeddableClass );
		}
		else {
			return null;
		}
	}

	private static String extractHqlOrderBy(OrderBy jpaOrderBy) {
		return jpaOrderBy != null
				// Null not possible. In case of empty expression, apply default ordering.
				? jpaOrderBy.value()
				// @OrderBy not found.
				: null;
	}

	private static void checkFilterConditions(Collection collection) {
		//for now it can't happen, but sometime soon...
		if ( ( !collection.getFilters().isEmpty() || isNotBlank( collection.getWhere() ) )
				&& collection.getFetchStyle() == FetchStyle.JOIN
				&& !( collection.getElement() instanceof SimpleValue ) //SimpleValue (CollectionOfElements) are always SELECT but it does not matter
				&& collection.getElement().getFetchStyle() != FetchStyle.JOIN ) {
			throw new MappingException(
					"@ManyToMany or @ElementCollection defining filter or where without join fetching "
							+ "not valid within collection using join fetching[" + collection.getRole() + "]"
			);
		}
	}

	private static void checkConsistentColumnMutability(Collection collection) {
		checkConsistentColumnMutability( collection.getRole(), collection.getKey() );
		checkConsistentColumnMutability( collection.getRole(), collection.getElement() );
	}

	private static void checkConsistentColumnMutability(String collectionRole, Value value) {
		Boolean readOnly = null;
		for ( int i = 0; i < value.getColumnSpan(); i++ ) {
			final boolean insertable = value.isColumnInsertable( i );
			if ( insertable != value.isColumnUpdateable( i ) ) {
				throw new AnnotationException(
						"Join column '" + value.getColumns().get( i ).getName() + "' on collection property '"
								+ collectionRole + "' must be defined with the same insertable and updatable attributes"
				);
			}
			if ( readOnly == null ) {
				readOnly = insertable;
			}
			else if ( readOnly != insertable && !value.getColumns().get( i ).isFormula() ) {
				// We also assert that all join columns have the same mutability (except formulas)
				throw new AnnotationException(
						"All join columns on collection '" + collectionRole + "' should have" +
								" the same insertable and updatable setting"
				);
			}
		}
	}

	private void bindCollectionSecondPass(PersistentClass targetEntity, AnnotatedJoinColumns joinColumns) {

		if ( !isUnownedCollection() ) {
			createSyntheticPropertyReference(
					joinColumns,
					collection.getOwner(),
					collection.getOwner(),
					collection,
					propertyName,
					false,
					buildingContext
			);
		}

		if ( property.hasDirectAnnotationUsage( ElementCollection.class ) ) {
			joinColumns.setElementCollection( true );
		}

		final var key = buildCollectionKey( joinColumns, onDeleteAction );
		TableBinder.bindForeignKey(
				collection.getOwner(),
				targetEntity,
				joinColumns,
				key,
				false,
				buildingContext
		);
		key.sortProperties();
	}

	private void setOnDeleteActionAction(OnDeleteAction onDeleteAction) {
		this.onDeleteAction = onDeleteAction;
	}

	String safeCollectionRole() {
		return propertyHolder != null ? propertyHolder.getEntityName() + "." + propertyName : "";
	}

	/**
	 * Bind the inverse foreign key of a {@link ManyToMany}, that is, the columns
	 * specified by {@code @JoinTable(inverseJoinColumns=...)}, which are the
	 * columns that reference the target entity of the many-to-many association.
	 * If we are in a {@code mappedBy} case, read the columns from the associated
	 * collection element in the target entity.
	 */
	public void bindManyToManyInverseForeignKey(
			PersistentClass targetEntity,
			AnnotatedJoinColumns joinColumns,
			SimpleValue value,
			boolean unique) {
		// This method is also called for entity valued map keys, so we must consider
		// the mappedBy of the join columns instead of the collection's one
		if ( joinColumns.hasMappedBy() ) {
			bindUnownedManyToManyInverseForeignKey( targetEntity, joinColumns, value );
		}
		else {
			bindOwnedManyToManyForeignKeyMappedBy( targetEntity, joinColumns, value, unique );
		}
	}

	private void bindOwnedManyToManyForeignKeyMappedBy(
			PersistentClass targetEntity,
			AnnotatedJoinColumns joinColumns,
			SimpleValue value,
			boolean unique) { // true when it's actually a logical @OneToMany
		createSyntheticPropertyReference(
				joinColumns,
				targetEntity,
				collection.getOwner(),
				value,
				propertyName,
				true,
				buildingContext
		);
		if ( notFoundAction == NotFoundAction.IGNORE ) {
			value.disableForeignKey();
		}
		final boolean createPrimaryKey = unique && oneToMany && collection.isSet();
		TableBinder.bindForeignKey(
				targetEntity,
				collection.getOwner(),
				joinColumns,
				value,
				unique && !createPrimaryKey,
				buildingContext
		);
		if ( createPrimaryKey ) {
			final var table = value.getTable();
			final var primaryKey = new PrimaryKey( table );
			primaryKey.addColumns( value );
			table.setPrimaryKey( primaryKey );
		}
	}

	private void bindUnownedManyToManyInverseForeignKey(
			PersistentClass targetEntity,
			AnnotatedJoinColumns joinColumns,
			SimpleValue value) {
		final String mappedBy = joinColumns.getMappedBy();
		final var mappedByProperty = getMappedByProperty( targetEntity, mappedBy );
		final var firstColumn = joinColumns.getJoinColumns().get(0);
		for ( var selectable: mappedByColumns( targetEntity, mappedByProperty ) ) {
			firstColumn.linkValueUsingCopy( selectable, value );
		}
		final var manyToOne = (ManyToOne) value;
		setReferencedProperty( targetEntity.getEntityName(), mappedBy, manyToOne );
		// Ensure that we copy over the delete action from the owner side before creating the foreign key
		setOnDeleteAction( mappedByProperty, manyToOne );
		value.createForeignKey();
	}

	private void setReferencedProperty(String targetEntityName, String mappedBy, ManyToOne manyToOne) {
		final var metadataCollector = getMetadataCollector();
		final String referencedPropertyName =
				metadataCollector.getPropertyReferencedAssociation( targetEntityName, mappedBy );
		if ( referencedPropertyName != null ) {
			//TODO always a many to one?
			manyToOne.setReferencedPropertyName( referencedPropertyName );
			metadataCollector.addUniquePropertyReference( targetEntityName, referencedPropertyName );
		}
		manyToOne.setReferenceToPrimaryKey( referencedPropertyName == null );
	}

	private static void setOnDeleteAction(Property mappedByProperty, ManyToOne manyToOne) {
		final var mappedByPropertyValue = mappedByProperty.getValue();
		if ( mappedByPropertyValue instanceof Collection collectionValue ) {
			manyToOne.setOnDeleteAction( ( (SimpleValue) collectionValue.getKey() ).getOnDeleteAction() );
		}
		else if ( mappedByPropertyValue instanceof ToOne toOne ) {
			manyToOne.setOnDeleteAction( toOne.getOnDeleteAction() );
		}
	}

	private static List<Selectable> mappedByColumns(PersistentClass referencedEntity, Property property) {
		return property.getValue() instanceof Collection collection
				? collection.getKey().getSelectables()
				: getReferenceKey( referencedEntity, property ).getSelectables();
	}

	private static KeyValue getReferenceKey(PersistentClass referencedEntity, Property property) {
		//find the appropriate reference key, can be in a join
		for ( var join : referencedEntity.getJoins() ) {
			if ( join.containsProperty( property ) ) {
				return join.getKey();
			}
		}
		return property.getPersistentClass().getIdentifier();
	}

	private void setFkJoinColumns(AnnotatedJoinColumns annotatedJoinColumns) {
		this.foreignJoinColumns = annotatedJoinColumns;
	}

	private void setExplicitAssociationTable(boolean isExplicitAssociationTable) {
		this.isExplicitAssociationTable = isExplicitAssociationTable;
	}

	private void setElementColumns(AnnotatedColumns elementColumns) {
		this.elementColumns = elementColumns;
	}

	private void setEmbedded(boolean annotationPresent) {
		this.isEmbedded = annotationPresent;
	}

	private void setProperty(MemberDetails property) {
		this.property = property;
	}

	private void setNotFoundAction(NotFoundAction notFoundAction) {
		this.notFoundAction = notFoundAction;
	}

	private void setMapKeyColumns(AnnotatedColumns mapKeyColumns) {
		this.mapKeyColumns = mapKeyColumns;
	}

	private void setMapKeyManyToManyColumns(AnnotatedJoinColumns mapJoinColumns) {
		this.mapKeyManyToManyColumns = mapJoinColumns;
	}

	private void setLocalGenerators(Map<String, IdentifierGeneratorDefinition> localGenerators) {
		this.localGenerators = localGenerators;
	}

	private void logOneToManySecondPass() {
		if ( BOOT_LOGGER.isTraceEnabled() ) {
			BOOT_LOGGER.bindingOneToManyThroughForeignKey( safeCollectionRole() );
		}
	}

	private void logManyToManySecondPass(
			boolean isOneToMany,
			boolean isCollectionOfEntities,
			boolean isManyToAny) {
		if ( BOOT_LOGGER.isTraceEnabled() ) {
			final String role = safeCollectionRole();
			if ( isCollectionOfEntities && isOneToMany ) {
				BOOT_LOGGER.bindingOneToManyThroughAssociationTable( role );
			}
			else if ( isCollectionOfEntities ) {
				BOOT_LOGGER.bindingManyToManyThroughAssociationTable( role );
			}
			else if ( isManyToAny ) {
				BOOT_LOGGER.bindingManyToAny( role );
			}
			else {
				BOOT_LOGGER.bindingElementCollectionToCollectionTable( role );
			}
		}
	}
}
