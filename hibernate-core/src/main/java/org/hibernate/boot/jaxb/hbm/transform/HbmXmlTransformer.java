package org.hibernate.boot.jaxb.hbm.transform;

import java.io.Serializable;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import org.hibernate.AssertionFailure;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.SourceType;
import org.hibernate.boot.MappingException;
import org.hibernate.boot.internal.LimitedCollectionClassification;
import org.hibernate.boot.jaxb.Origin;
import org.hibernate.boot.jaxb.hbm.spi.Discriminatable;
import org.hibernate.boot.jaxb.hbm.spi.EntityInfo;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmAnyAssociationType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmArrayType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmBagCollectionType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmBasicAttributeType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmBasicCollectionElementType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmCacheInclusionEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmColumnType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmCompositeAttributeType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmCompositeCollectionElementType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmCompositeIdType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmCompositeKeyBasicAttributeType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmCompositeKeyManyToOneType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmConfigParameterContainer;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmCustomSqlDmlType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmDiscriminatorSubclassEntityType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmDynamicComponentType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmEntityBaseDefinition;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmFetchProfileType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmFetchStyleEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmFetchStyleWithSubselectEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmFilterAliasMappingType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmFilterParameterType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmFilterType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmGeneratorSpecificationType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmHibernateMapping;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmIdBagCollectionType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmIndexType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmJoinedSubclassEntityType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmKeyType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmLazyWithExtraEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmLazyWithNoProxyEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmListIndexType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmListType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmTimestampSourceEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmManyToAnyCollectionElementType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmManyToManyCollectionElementType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmManyToOneType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmOnDeleteEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmMapKeyBasicType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmMapType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmNamedNativeQueryType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmNamedQueryType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmNativeQueryCollectionLoadReturnType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmNativeQueryJoinReturnType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmNativeQueryReturnType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmNativeQueryScalarReturnType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmNotFoundEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmOneToManyCollectionElementType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmOneToOneType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmOuterJoinEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmPolymorphismEnum;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmPrimitiveArrayType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmPropertiesType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmQueryParamType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmResultSetMappingType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmRootEntityType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmSecondaryTableType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmSetType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmSimpleIdType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmSynchronizeType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmTypeDefinitionType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmTypeSpecificationType;
import org.hibernate.boot.jaxb.hbm.spi.JaxbHbmUnionSubclassEntityType;
import org.hibernate.boot.jaxb.hbm.spi.SecondaryTableContainer;
import org.hibernate.boot.jaxb.hbm.spi.PluralAttributeInfo;
import org.hibernate.boot.jaxb.hbm.spi.ResultSetMappingContainer;
import org.hibernate.boot.jaxb.hbm.spi.ToolingHintContainer;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAnyDiscriminatorValueMappingImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAnyMappingDiscriminatorImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAnyMappingImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAnyMappingKeyImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAttributesContainer;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAttributesContainerImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbBasicImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbBasicMapping;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCachingImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCascadeTypeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCheckConstraintImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCollectionTableImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCollectionUserTypeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCollectionIdImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbJoinColumnImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAttributeOverrideImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbColumnImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbColumnResultImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbConfigurationParameterImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbConvertImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbCustomSqlImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbDatabaseObjectImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbDatabaseObjectScopeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbDiscriminatorColumnImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbDiscriminatorFormulaImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbElementCollectionImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEmbeddableAttributesContainerImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEmbeddableImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEmbeddedIdImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEmbeddedImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEmptyTypeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEntityImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEntityMappingsImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbEntityResultImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbFetchProfileImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbFieldResultImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbFilterDefImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbFilterImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbForeignKeyImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbGeneratedValueImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbGenericIdGeneratorImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbHqlImportImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbIdImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbIdClassImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbIndexImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbInheritanceImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbJoinTableImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbManyToManyImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbManyToOneImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbMapKeyColumnImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbMapKeyJoinColumnImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbMappedSuperclassImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbPersistentAttribute;
import org.hibernate.boot.jaxb.mapping.spi.JaxbNamedNativeQueryImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbNamedHqlQueryImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbNamedStoredProcedureQueryImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbStoredProcedureParameterImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbNaturalIdImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbOneToManyImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbOneToOneImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbOrderColumnImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbPluralAnyMappingImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbAssociationAttribute;
import org.hibernate.boot.jaxb.mapping.spi.JaxbJoinTableCapable;
import org.hibernate.boot.jaxb.mapping.spi.JaxbNotFoundCapable;
import org.hibernate.boot.jaxb.mapping.spi.JaxbPluralAttribute;
import org.hibernate.boot.jaxb.mapping.spi.JaxbPluralFetchModeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbPrimaryKeyJoinColumnImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbPropertyRefImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbQueryHintImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbQueryParamTypeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbSecondaryTableImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbSingularAssociationAttribute;
import org.hibernate.boot.jaxb.mapping.spi.JaxbSingularFetchModeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbSqlResultSetMappingImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbSqlSelectImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbSynchronizedTableImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbTableImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbTransientImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbUpdateTimestampImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbUserTypeImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbVersionImpl;
import org.hibernate.boot.jaxb.mapping.spi.db.JaxbTableMapping;
import org.hibernate.boot.jaxb.spi.Binding;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.ToOne;
import org.hibernate.mapping.OneToMany;
import org.hibernate.mapping.OneToOne;
import org.hibernate.type.ForeignKeyDirection;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.Value;
import org.hibernate.property.access.internal.PropertyAccessStrategyEmbeddedImpl;
import org.hibernate.property.access.internal.PropertyAccessStrategyMapImpl;
import org.hibernate.property.access.internal.PropertyAccessStrategyMixedImpl;
import org.hibernate.property.access.internal.PropertyAccessStrategyNoopImpl;
import org.hibernate.query.sql.internal.ParameterParser;
import org.hibernate.query.sql.spi.ParameterRecognizer;
import org.hibernate.type.BasicType;
import org.hibernate.type.ConvertedBasicType;
import org.hibernate.type.CustomType;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.hibernate.type.internal.BasicTypeImpl;

import jakarta.persistence.AccessType;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.EnumType;
import jakarta.persistence.FetchType;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ParameterMode;
import jakarta.persistence.TemporalType;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.Marshaller;

import static org.hibernate.boot.jaxb.hbm.transform.HbmTransformationLogging.TRANSFORMATION_LOGGER;
import static org.hibernate.jpa.HibernateHints.HINT_COMMENT;
import static org.hibernate.jpa.HibernateHints.HINT_FLUSH_MODE;
import static org.hibernate.jpa.SpecHints.HINT_SPEC_QUERY_TIMEOUT;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static org.hibernate.internal.util.StringHelper.isEmpty;
import static org.hibernate.internal.util.StringHelper.isNotEmpty;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.internal.util.LockModeConverter;
import static org.hibernate.internal.util.StringHelper.nullIfEmpty;
import static org.hibernate.internal.util.StringHelper.qualify;
import static org.hibernate.internal.util.StringHelper.split;
import static org.hibernate.internal.util.collections.CollectionHelper.isNotEmpty;

/**
 * Transforms {@code hbm.xml} {@linkplain JaxbHbmHibernateMapping JAXB} bindings into
 * {@code mapping.xml} {@linkplain JaxbEntityMappingsImpl JAXB} bindings
 *
 * @author Steve Ebersole
 * @author Brett Meyer
 */
public class HbmXmlTransformer {
	/**
	 * Transforms a list of {@code hbm.xml} JAXB bindings into a list of {@code mapping.xml} JAXB bindings
	 *
	 * @param hbmXmlBindings The list of {@code hbm.xml} JAXB bindings
	 * @param unsupportedFeatureHandling How to handle {@code hbm.xml} features we don't transform
	 *
	 * @return The list of {@code mapping.xml} JAXB bindings
	 */
	public static List<Binding<JaxbEntityMappingsImpl>> transform(
			List<Binding<JaxbHbmHibernateMapping>> hbmXmlBindings,
			MetadataImplementor bootModel,
			UnsupportedFeatureHandling unsupportedFeatureHandling) {
		// perform a first pass over the hbm.xml bindings building much of the transformation-state
		final var transformationState = new TransformationState();
		final var transformations = XmlPreprocessor.preprocessHbmXml( hbmXmlBindings, transformationState );

		// build and perform a pass over the boot model building the rest of the transformation-state
		BootModelPreprocessor.preprocessBooModel( bootModel, transformationState );

		// now we are ready to fully build the mapping.xml transformations
		for ( int i = 0; i < hbmXmlBindings.size(); i++ ) {
			final var hbmXmlTransformer = new HbmXmlTransformer(
					hbmXmlBindings.get( i ),
					transformations.get( i ),
					transformationState,
					unsupportedFeatureHandling
			);

			hbmXmlTransformer.performTransformation();
		}

		return transformations;
	}


	private final Binding<JaxbHbmHibernateMapping> hbmXmlBinding;
	private final Binding<JaxbEntityMappingsImpl> mappingXmlBinding;

	private final TransformationState transformationState;

	private final UnsupportedFeatureHandling unsupportedFeatureHandling;

	private final HbmXmlTransformerComponentHandler componentHandler;

	private Table currentBaseTable;

	private static final Set<String> IMMUTABLE_TYPE_ALIASES = Set.of(
			"imm_date",
			"imm_time",
			"imm_timestamp",
			"imm_calendar",
			"imm_calendar_date",
			"imm_calendar_time",
			"imm_binary",
			"imm_serializable"
	);

	private HbmXmlTransformer(
			Binding<JaxbHbmHibernateMapping> hbmXmlBinding,
			Binding<JaxbEntityMappingsImpl> mappingXmlBinding,
			TransformationState transformationState,
			UnsupportedFeatureHandling unsupportedFeatureHandling) {
		this.hbmXmlBinding = hbmXmlBinding;
		this.mappingXmlBinding = mappingXmlBinding;
		this.transformationState = transformationState;
		this.unsupportedFeatureHandling = unsupportedFeatureHandling;
		this.componentHandler = new HbmXmlTransformerComponentHandler(
				transformationState.getEmbeddableInfoByRole(),
				mappingXmlBinding.getRoot(),
				this::transferBaseAttributes,
				hbmXmlBinding.getRoot().getDefaultAccess()
		);
	}


	private void performTransformation() {
		final var hbmXmlRoot = hbmXmlBinding.getRoot();
		final var mappingXmlRoot = mappingXmlBinding.getRoot();

		TransformationHelper.transfer( hbmXmlRoot::getPackage, mappingXmlRoot::setPackage );
		TransformationHelper.transfer( hbmXmlRoot::getCatalog, mappingXmlRoot::setCatalog );
		TransformationHelper.transfer( hbmXmlRoot::getSchema, mappingXmlRoot::setSchema );
		TransformationHelper.transfer( hbmXmlRoot::getDefaultAccess, mappingXmlRoot::setAttributeAccessor );
		TransformationHelper.transfer( hbmXmlRoot::getDefaultCascade, mappingXmlRoot::setDefaultCascade );
		TransformationHelper.transfer( hbmXmlRoot::isDefaultLazy, mappingXmlRoot::setDefaultLazy );

		transferFilterDefinitions();
		transferImports();
		transferResultSetMappings();
		transferNamedQueries();
		transferNamedNativeQueries();
		transferFetchProfiles();
		transferDatabaseObjects();

		hbmXmlRoot.getClazz().forEach( (hbmEntity) -> {
			final String entityName = TransformationHelper.determineEntityName( hbmEntity, hbmXmlRoot );
			final var mappingEntity = transformationState.getMappingEntityByName().get( entityName );
			final var bootEntityInfo = transformationState.getEntityInfoByName().get( entityName );
			assert mappingEntity != null : "Unable to locate JaxbEntityImpl for " + entityName;
			assert bootEntityInfo != null : "Unable to locate EntityTypeInfo for " + entityName;

			transferRootEntity( hbmEntity, mappingEntity, bootEntityInfo );
		} );

		hbmXmlRoot.getSubclass().forEach( (hbmSubclass) -> {
			final String entityName = TransformationHelper.determineEntityName( hbmSubclass, hbmXmlRoot );
			final var mappingEntity = transformationState.getMappingEntityByName().get( entityName );
			final var bootEntityInfo = transformationState.getEntityInfoByName().get( entityName );
			assert mappingEntity != null : "Unable to locate JaxbEntityImpl for " + entityName;
			assert bootEntityInfo != null : "Unable to locate EntityTypeInfo for " + entityName;

			transferDiscriminatorSubclass( hbmSubclass, mappingEntity, bootEntityInfo );

			final String rootEntityName = bootEntityInfo.getPersistentClass().getRootClass().getEntityName();
			final var rootMappingEntity = transformationState.getMappingEntityByName().get( rootEntityName );
			defineInheritance( rootMappingEntity, InheritanceType.SINGLE_TABLE );
		} );

		hbmXmlRoot.getJoinedSubclass().forEach( (hbmSubclass) -> {
			final String entityName = TransformationHelper.determineEntityName( hbmSubclass, hbmXmlRoot );
			final var mappingEntity = transformationState.getMappingEntityByName().get( entityName );
			final var bootEntityInfo = transformationState.getEntityInfoByName().get( entityName );
			assert mappingEntity != null : "Unable to locate JaxbEntityImpl for " + entityName;
			assert bootEntityInfo != null : "Unable to locate EntityTypeInfo for " + entityName;

			transferJoinedSubclass( hbmSubclass, mappingEntity, bootEntityInfo );

			final String rootEntityName = bootEntityInfo.getPersistentClass().getRootClass().getEntityName();
			final var rootMappingEntity = transformationState.getMappingEntityByName().get( rootEntityName );
			defineInheritance( rootMappingEntity, InheritanceType.JOINED );
		} );

		hbmXmlRoot.getUnionSubclass().forEach( (hbmSubclass) -> {
			final String entityName = TransformationHelper.determineEntityName( hbmSubclass, hbmXmlRoot );
			final var mappingEntity = transformationState.getMappingEntityByName().get( entityName );
			final var bootEntityInfo = transformationState.getEntityInfoByName().get( entityName );
			assert mappingEntity != null : "Unable to locate JaxbEntityImpl for " + entityName;
			assert bootEntityInfo != null : "Unable to locate EntityTypeInfo for " + entityName;

			transferUnionSubclass( hbmSubclass, mappingEntity, bootEntityInfo );

			final String rootEntityName = bootEntityInfo.getPersistentClass().getRootClass().getEntityName();
			final var rootMappingEntity = transformationState.getMappingEntityByName().get( rootEntityName );
			defineInheritance( rootMappingEntity, InheritanceType.TABLE_PER_CLASS );
		} );

		generateMappedSuperclassesForUnmappedSuperclasses( mappingXmlRoot );

		if ( TRANSFORMATION_LOGGER.isDebugEnabled() ) {
			dumpTransformed( origin(), mappingXmlRoot );
		}
	}

	/**
	 * Bridges the gap between hbm.xml and orm.xml attribute-member resolution.
	 * <p>
	 * In hbm.xml, an entity can map properties whose Java member is declared on a plain
	 * (unmapped) superclass — the hbm processor walks the class hierarchy via reflection.
	 * In orm.xml, the XML processor requires each attribute's member to be declared on
	 * the entity class itself or on an explicitly declared {@code <mapped-superclass>}.
	 * <p>
	 * This method detects inherited attributes, generates {@code <mapped-superclass>}
	 * elements for unmapped Java superclasses, moves the inherited attributes there,
	 * and marks remaining unmapped properties as {@code <transient/>}.
	 */
	private void generateMappedSuperclassesForUnmappedSuperclasses(JaxbEntityMappingsImpl mappingXmlRoot) {
		final Set<String> mappedEntityClassNames = collectMappedEntityClassNames();
		final boolean fieldAccess = isFieldAccessDefault();

		final Map<String, JaxbMappedSuperclassImpl> generatedSuperclasses = new HashMap<>();
		final Map<String, Class<?>> superclassJavaTypes = new HashMap<>();

		for ( var entry : transformationState.getEntityInfoByName().entrySet() ) {
			final var entityMappingRoot = transformationState.getEntityToMappingXmlMap().get( entry.getKey() );
			if ( entityMappingRoot != mappingXmlRoot ) {
				continue;
			}
			final Class<?> javaClass = resolveMappedClass( entry.getValue().getPersistentClass() );
			final var entity = transformationState.getMappingEntityByName().get( entry.getKey() );
			final var attrs = entity != null ? entity.getAttributes() : null;

			if ( javaClass != null && attrs != null ) {
				Class<?> currentSuperclass = javaClass.getSuperclass();
				while ( currentSuperclass != null
						&& currentSuperclass != Object.class
						&& !mappedEntityClassNames.contains( currentSuperclass.getName() ) ) {
					final var mappedSuperclass = getOrCreateMappedSuperclass(
							currentSuperclass, fieldAccess,
							generatedSuperclasses, superclassJavaTypes, mappingXmlRoot );
					moveInheritedAttributesToSuperclass(
							entity, attrs, mappedSuperclass, currentSuperclass, javaClass, fieldAccess );
					currentSuperclass = currentSuperclass.getSuperclass();
				}
			}
		}

		resolveOrReportAttributeConflicts( mappingXmlRoot, generatedSuperclasses, mappedEntityClassNames );

		addTransientsForUnmappedProperties( generatedSuperclasses, superclassJavaTypes, fieldAccess );
	}

	/**
	 * Resolves or reports attribute overlaps between entities and their generated
	 * mapped-superclasses, produced by {@link #moveInheritedAttributesToSuperclass}.
	 * <p>
	 * In hbm.xml each {@code <class>} is self-contained, so sibling entities sharing
	 * an unmapped Java superclass can freely diverge.  In orm.xml the generated
	 * {@code <mapped-superclass>} is shared: one sibling's attribute is moved there,
	 * and the other sibling keeps its own version because it redeclares the field.
	 * <p>
	 * This method handles five cases for such overlaps:
	 * <ol>
	 *   <li><b>Id — same generator:</b> the entity's id is removed (inherited from
	 *       superclass).  If the column differs, an {@code <attribute-override>} is
	 *       generated so the entity keeps its own column mapping.</li>
	 *   <li><b>Basic attribute:</b> always resolvable — the entity's basic is removed
	 *       (inherited from superclass).  If the column differs, an
	 *       {@code <attribute-override>} is generated.</li>
	 *   <li><b>Association — same type and target entity:</b> the entity's association
	 *       is removed (inherited from superclass).</li>
	 *   <li><b>Id — different generators:</b> unsupported — reported via
	 *       {@link #handleUnsupported} because the generation strategy cannot be
	 *       overridden with {@code <attribute-override>}.</li>
	 *   <li><b>Association — different type or target:</b> unsupported — reported via
	 *       {@link #handleUnsupported} because association type and target cannot be
	 *       overridden.</li>
	 * </ol>
	 */
	private void resolveOrReportAttributeConflicts(
			JaxbEntityMappingsImpl mappingXmlRoot,
			Map<String, JaxbMappedSuperclassImpl> generatedSuperclasses,
			Set<String> mappedEntityClassNames) {
		for ( var entry : transformationState.getEntityInfoByName().entrySet() ) {
			final var entityMappingRoot = transformationState.getEntityToMappingXmlMap().get( entry.getKey() );
			if ( entityMappingRoot != mappingXmlRoot ) {
				continue;
			}
			final var entity = transformationState.getMappingEntityByName().get( entry.getKey() );
			if ( entity == null || entity.getAttributes() == null ) {
				continue;
			}
			final Class<?> javaClass = resolveMappedClass( entry.getValue().getPersistentClass() );
			if ( javaClass == null ) {
				continue;
			}
			Class<?> superclass = javaClass.getSuperclass();
			while ( superclass != null
					&& superclass != Object.class
					&& !mappedEntityClassNames.contains( superclass.getName() ) ) {
				final var mappedSuperclass = generatedSuperclasses.get( superclass.getName() );
				if ( mappedSuperclass != null ) {
					final var superAttrs = mappedSuperclass.getAttributes();
					final var entityAttrs = entity.getAttributes();

					resolveOrReportIdOverlaps( entity, entityAttrs, superAttrs, javaClass, superclass );
					resolveBasicOverlaps( entity, entityAttrs, superAttrs );
					resolveOrReportAssociationOverlaps(
							entityAttrs.getOneToOneAttributes(), superAttrs.getOneToOneAttributes(),
							JaxbOneToOneImpl::getTargetEntity, javaClass, superclass );
					resolveOrReportAssociationOverlaps(
							entityAttrs.getManyToOneAttributes(), superAttrs.getManyToOneAttributes(),
							JaxbManyToOneImpl::getTargetEntity, javaClass, superclass );
					resolveOrReportAssociationOverlaps(
							entityAttrs.getOneToManyAttributes(), superAttrs.getOneToManyAttributes(),
							JaxbOneToManyImpl::getTargetEntity, javaClass, superclass );
					resolveOrReportAssociationOverlaps(
							entityAttrs.getManyToManyAttributes(), superAttrs.getManyToManyAttributes(),
							JaxbManyToManyImpl::getTargetEntity, javaClass, superclass );
				}
				superclass = superclass.getSuperclass();
			}
		}
	}

	private void resolveOrReportIdOverlaps(
			JaxbEntityImpl entity,
			JaxbAttributesContainerImpl entityAttrs,
			JaxbAttributesContainerImpl superAttrs,
			Class<?> entityClass,
			Class<?> superclass) {
		final var superIds = superAttrs.getIdAttributes();
		if ( superIds.isEmpty() ) {
			return;
		}
		final Map<String, JaxbIdImpl> superIdByName = new HashMap<>();
		for ( var superId : superIds ) {
			superIdByName.put( superId.getName(), superId );
		}
		final var entityIds = new ArrayList<>( entityAttrs.getIdAttributes() );
		for ( var entityId : entityIds ) {
			final var superId = superIdByName.get( entityId.getName() );
			if ( superId == null ) {
				continue;
			}
			if ( sameIdGenerationStrategy( entityId, superId ) ) {
				entityAttrs.getIdAttributes().remove( entityId );
				addColumnOverrideIfNeeded( entity, entityId.getName(),
						entityId.getColumn(), superId.getColumn() );
			}
			else {
				handleUnsupported(
						"Entity '%s' and its mapped-superclass '%s' use different id generation "
								+ "strategies for attribute '%s' — this cannot be resolved with "
								+ "<attribute-override>. Declare the id field on each entity subclass "
								+ "so each can define its own strategy",
						entityClass.getName(), superclass.getName(), entityId.getName()
				);
			}
		}
	}

	private static boolean sameIdGenerationStrategy(JaxbIdImpl a, JaxbIdImpl b) {
		if ( !sameGeneratedValue( a.getGeneratedValue(), b.getGeneratedValue() ) ) {
			return false;
		}
		return sameGenericGenerator( a.getGenericGenerator(), b.getGenericGenerator() );
	}

	private static boolean sameGeneratedValue(JaxbGeneratedValueImpl a, JaxbGeneratedValueImpl b) {
		if ( a == b ) {
			return true;
		}
		if ( a == null || b == null ) {
			return false;
		}
		return Objects.equals( a.getStrategy(), b.getStrategy() )
				&& Objects.equals( a.getGenerator(), b.getGenerator() );
	}

	private static boolean sameGenericGenerator(JaxbGenericIdGeneratorImpl a, JaxbGenericIdGeneratorImpl b) {
		if ( a == b ) {
			return true;
		}
		if ( a == null || b == null ) {
			return false;
		}
		if ( !Objects.equals( a.getClazz(), b.getClazz() ) ) {
			return false;
		}
		return generatorParameters( a )
				.equals( generatorParameters( b ) );
	}

	/**
	 * Builds a {@link JaxbGenericIdGeneratorImpl} from an hbm {@code <generator>}, copying its
	 * class and configuration parameters. A {@code null} name leaves the generator anonymous
	 * (inline usage); a non-null name allows it to be referenced from a {@code <generated-value>}.
	 */
	private static JaxbGenericIdGeneratorImpl toGenericIdGenerator(
			String name,
			JaxbHbmGeneratorSpecificationType hbmGenerator) {
		final var generator = new JaxbGenericIdGeneratorImpl();
		generator.setName( name );
		generator.setClazz( hbmGenerator.getClazz() );
		for ( var hbmConfigParameter : hbmGenerator.getConfigParameters() ) {
			final var jaxbParam = new JaxbConfigurationParameterImpl();
			jaxbParam.setName( hbmConfigParameter.getName() );
			jaxbParam.setValue( hbmConfigParameter.getValue() );
			generator.getParameters().add( jaxbParam );
		}
		return generator;
	}

	private static List<String> generatorParameters(JaxbGenericIdGeneratorImpl generator) {
		final List<String> normalized = new ArrayList<>();
		for ( var parameter : generator.getParameters() ) {
			normalized.add( parameter.getName() + "=" + parameter.getValue() );
		}
		Collections.sort( normalized );
		return normalized;
	}

	private static void resolveBasicOverlaps(
			JaxbEntityImpl entity,
			JaxbAttributesContainerImpl entityAttrs,
			JaxbAttributesContainerImpl superAttrs) {
		final Map<String, JaxbBasicImpl> superBasicByName = new HashMap<>();
		for ( var superBasic : superAttrs.getBasicAttributes() ) {
			superBasicByName.put( superBasic.getName(), superBasic );
		}
		final var entityBasics = new ArrayList<>( entityAttrs.getBasicAttributes() );
		for ( var entityBasic : entityBasics ) {
			final var superBasic = superBasicByName.get( entityBasic.getName() );
			if ( superBasic != null ) {
				entityAttrs.getBasicAttributes().remove( entityBasic );
				addColumnOverrideIfNeeded( entity, entityBasic.getName(),
						entityBasic.getColumn(), superBasic.getColumn() );
			}
		}
	}

	private <T extends JaxbPersistentAttribute> void resolveOrReportAssociationOverlaps(
			List<T> entityAssocs,
			List<T> superAssocs,
			java.util.function.Function<T, String> targetEntityExtractor,
			Class<?> entityClass,
			Class<?> superclass) {
		if ( superAssocs.isEmpty() || entityAssocs.isEmpty() ) {
			return;
		}
		final Map<String, T> superByName = new HashMap<>();
		for ( var superAssoc : superAssocs ) {
			superByName.put( superAssoc.getName(), superAssoc );
		}
		final var snapshot = new ArrayList<>( entityAssocs );
		for ( var entityAssoc : snapshot ) {
			final var superAssoc = superByName.get( entityAssoc.getName() );
			if ( superAssoc == null ) {
				continue;
			}
			if ( Objects.equals(
					targetEntityExtractor.apply( entityAssoc ),
					targetEntityExtractor.apply( superAssoc ) ) ) {
				entityAssocs.remove( entityAssoc );
			}
			else {
				handleUnsupported(
						"Entity '%s' and its mapped-superclass '%s' map association '%s' to "
								+ "different target entities — this cannot be resolved with "
								+ "<attribute-override>. Declare the '%s' field on each entity "
								+ "subclass so each can define its own mapping",
						entityClass.getName(), superclass.getName(),
						entityAssoc.getName(), entityAssoc.getName()
				);
			}
		}
	}

	private static void addColumnOverrideIfNeeded(
			JaxbEntityImpl entity,
			String attrName,
			JaxbColumnImpl entityColumn,
			JaxbColumnImpl superColumn) {
		// Nothing to preserve when the entity relies on the default column
		if ( entityColumn == null ) {
			return;
		}
		// if superclass has no explicit column, compare against defaults as needed;
		// otherwise compare full explicit definitions
		if ( sameEffectiveColumn( entityColumn, superColumn ) ) {
			return;
		}

		final var override = new JaxbAttributeOverrideImpl();
		override.setName( attrName );
		override.setColumn( copyColumn( entityColumn ) );
		entity.getAttributeOverrides().add( override );
	}

	private static boolean sameEffectiveColumn(JaxbColumnImpl a, JaxbColumnImpl b) {
		if ( a == b ) {
			return true;
		}
		if ( a == null || b == null ) {
			return false;
		}
		return Objects.equals( a.getName(), b.getName() )
				&& Objects.equals( a.getTable(), b.getTable() )
				&& Objects.equals( a.isNullable(), b.isNullable() )
				&& Objects.equals( a.isUnique(), b.isUnique() )
				&& Objects.equals( a.isInsertable(), b.isInsertable() )
				&& Objects.equals( a.isUpdatable(), b.isUpdatable() )
				&& Objects.equals( a.getColumnDefinition(), b.getColumnDefinition() )
				&& Objects.equals( a.getOptions(), b.getOptions() )
				&& Objects.equals( a.getLength(), b.getLength() )
				&& Objects.equals( a.getPrecision(), b.getPrecision() )
				&& Objects.equals( a.getScale(), b.getScale() )
				&& Objects.equals( a.getSecondPrecision(), b.getSecondPrecision() )
				&& Objects.equals( a.getDefault(), b.getDefault() )
				&& Objects.equals( a.getComment(), b.getComment() )
				&& Objects.equals( a.getRead(), b.getRead() )
				&& Objects.equals( a.getWrite(), b.getWrite() )
				&& columnCheckConstraints( a ).equals( columnCheckConstraints( b ) );
	}

	private static List<String> columnCheckConstraints(JaxbColumnImpl column) {
		final List<String> normalized = new ArrayList<>();
		for ( var checkConstraint : column.getCheckConstraints() ) {
			normalized.add(
					checkConstraint.getName() + "="
							+ checkConstraint.getConstraint() + "="
							+ checkConstraint.getOptions()
			);
		}
		Collections.sort( normalized );
		return normalized;
	}

	private static JaxbColumnImpl copyColumn(JaxbColumnImpl source) {
		final var copy = new JaxbColumnImpl();
		copy.setName( source.getName() );
		copy.setTable( source.getTable() );
		copy.setNullable( source.isNullable() );
		copy.setUnique( source.isUnique() );
		copy.setInsertable( source.isInsertable() );
		copy.setUpdatable( source.isUpdatable() );
		copy.setColumnDefinition( source.getColumnDefinition() );
		copy.setOptions( source.getOptions() );
		copy.setLength( source.getLength() );
		copy.setPrecision( source.getPrecision() );
		copy.setScale( source.getScale() );
		copy.setSecondPrecision( source.getSecondPrecision() );
		copy.setDefault( source.getDefault() );
		copy.setComment( source.getComment() );
		copy.setRead( source.getRead() );
		copy.setWrite( source.getWrite() );
		for ( var sourceCheck : source.getCheckConstraints() ) {
			final var copiedCheck = new JaxbCheckConstraintImpl();
			copiedCheck.setName( sourceCheck.getName() );
			copiedCheck.setConstraint( sourceCheck.getConstraint() );
			copiedCheck.setOptions( sourceCheck.getOptions() );
			copy.getCheckConstraints().add( copiedCheck );
		}
		return copy;
	}

	/**
	 * Collects the class names of all already-mapped entities so that we never
	 * generate a {@code <mapped-superclass>} for a class that is itself an entity.
	 */
	private Set<String> collectMappedEntityClassNames() {
		final Set<String> classNames = new HashSet<>();
		for ( var entityInfo : transformationState.getEntityInfoByName().values() ) {
			final String className = entityInfo.getPersistentClass().getClassName();
			if ( className != null ) {
				classNames.add( className );
			}
		}
		return classNames;
	}

	/**
	 * Returns {@code true} when the hbm.xml mapping's default access type is {@code "field"}.
	 */
	private boolean isFieldAccessDefault() {
		final String access = hbmXmlBinding.getRoot().getDefaultAccess();
		return "field".equals( access != null ? access.toLowerCase( Locale.ROOT ) : "property" );
	}

	/**
	 * Resolves the Java class mapped by the given {@link PersistentClass},
	 * returning {@code null} when the class is not on the classpath
	 * (e.g. in the reverse-engineering tooling scenario).
	 */
	private static Class<?> resolveMappedClass(PersistentClass persistentClass) {
		try {
			return persistentClass.getMappedClass();
		}
		catch (org.hibernate.MappingException e) {
			return null;
		}
	}

	/**
	 * Looks up or creates a {@link JaxbMappedSuperclassImpl} for the given unmapped
	 * superclass, registering it in the tracking maps and adding it to the mapping root.
	 * When multiple entities share the same superclass, the existing instance is returned.
	 */
	private static JaxbMappedSuperclassImpl getOrCreateMappedSuperclass(
			Class<?> superclass,
			boolean fieldAccess,
			Map<String, JaxbMappedSuperclassImpl> generatedSuperclasses,
			Map<String, Class<?>> superclassJavaTypes,
			JaxbEntityMappingsImpl mappingXmlRoot) {
		final String superclassName = superclass.getName();
		var mappedSuperclass = generatedSuperclasses.get( superclassName );
		if ( mappedSuperclass == null ) {
			mappedSuperclass = new JaxbMappedSuperclassImpl();
			mappedSuperclass.setClazz( superclassName );
			mappedSuperclass.setMetadataComplete( true );
			mappedSuperclass.setAccess( fieldAccess
					? jakarta.persistence.AccessType.FIELD
					: jakarta.persistence.AccessType.PROPERTY );
			mappedSuperclass.setAttributes( new JaxbAttributesContainerImpl() );
			generatedSuperclasses.put( superclassName, mappedSuperclass );
			superclassJavaTypes.put( superclassName, superclass );
			mappingXmlRoot.getMappedSuperclasses().add( mappedSuperclass );
		}
		return mappedSuperclass;
	}

	/**
	 * Moves attributes (id, basic, associations, embedded, version, embedded-id)
	 * from the entity to the mapped-superclass when the member is declared on the
	 * given Java superclass. Also relocates the id-class when all id attributes
	 * have been moved, and removes entity-level transients for members that now
	 * belong to the superclass.
	 */
	private static void moveInheritedAttributesToSuperclass(
			JaxbEntityImpl entity,
			JaxbAttributesContainerImpl attrs,
			JaxbMappedSuperclassImpl mappedSuperclass,
			Class<?> superclass,
			Class<?> entityClass,
			boolean fieldAccess) {
		final var superAttrs = mappedSuperclass.getAttributes();

		moveInheritedAttributes( attrs.getIdAttributes(), superAttrs.getIdAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getBasicAttributes(), superAttrs.getBasicAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getManyToOneAttributes(), superAttrs.getManyToOneAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getOneToManyAttributes(), superAttrs.getOneToManyAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getOneToOneAttributes(), superAttrs.getOneToOneAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getManyToManyAttributes(), superAttrs.getManyToManyAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getEmbeddedAttributes(), superAttrs.getEmbeddedAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getElementCollectionAttributes(), superAttrs.getElementCollectionAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getAnyMappingAttributes(), superAttrs.getAnyMappingAttributes(), superclass, entityClass, fieldAccess );
		moveInheritedAttributes( attrs.getPluralAnyMappingAttributes(), superAttrs.getPluralAnyMappingAttributes(), superclass, entityClass, fieldAccess );

		moveVersionIfInherited( attrs, superAttrs, superclass, entityClass, fieldAccess );
		moveEmbeddedIdIfInherited( attrs, superAttrs, superclass, entityClass, fieldAccess );
		moveIdClassIfAllIdsMoved( entity, attrs, mappedSuperclass, superAttrs );

		attrs.getTransients().removeIf( t -> isMemberDeclaredOnClass( t.getName(), superclass, fieldAccess ) );
	}

	/**
	 * Moves the version attribute from the entity to the mapped-superclass
	 * when the version member is declared on the given superclass.
	 */
	private static void moveVersionIfInherited(
			JaxbAttributesContainerImpl attrs,
			JaxbAttributesContainerImpl superAttrs,
			Class<?> superclass,
			Class<?> entityClass,
			boolean fieldAccess) {
		final var version = attrs.getVersion();
		if ( version != null
				&& isMemberDeclaredOnClass( version.getName(), superclass, fieldAccess )
				&& !isMemberDeclaredOnClass( version.getName(), entityClass, fieldAccess ) ) {
			if ( superAttrs.getVersion() == null ) {
				superAttrs.setVersion( version );
			}
			attrs.setVersion( null );
		}
	}

	/**
	 * Moves the embedded-id attribute from the entity to the mapped-superclass
	 * when the embedded-id member is declared on the given superclass.
	 */
	private static void moveEmbeddedIdIfInherited(
			JaxbAttributesContainerImpl attrs,
			JaxbAttributesContainerImpl superAttrs,
			Class<?> superclass,
			Class<?> entityClass,
			boolean fieldAccess) {
		final var embeddedId = attrs.getEmbeddedIdAttribute();
		if ( embeddedId != null
				&& isMemberDeclaredOnClass( embeddedId.getName(), superclass, fieldAccess )
				&& !isMemberDeclaredOnClass( embeddedId.getName(), entityClass, fieldAccess ) ) {
			if ( superAttrs.getEmbeddedIdAttribute() == null ) {
				superAttrs.setEmbeddedIdAttribute( embeddedId );
			}
			attrs.setEmbeddedIdAttribute( null );
		}
	}

	/**
	 * Relocates the id-class declaration from the entity to the mapped-superclass
	 * when all id attributes have already been moved there.
	 */
	private static void moveIdClassIfAllIdsMoved(
			JaxbEntityImpl entity,
			JaxbAttributesContainerImpl attrs,
			JaxbMappedSuperclassImpl mappedSuperclass,
			JaxbAttributesContainerImpl superAttrs) {
		if ( entity.getIdClass() != null
				&& mappedSuperclass.getIdClass() == null
				&& attrs.getIdAttributes().isEmpty()
				&& attrs.getEmbeddedIdAttribute() == null
				&& !superAttrs.getIdAttributes().isEmpty() ) {
			mappedSuperclass.setIdClass( entity.getIdClass() );
			entity.setIdClass( null );
		}
	}

	/**
	 * Adds {@code <transient/>} declarations for properties on each generated
	 * mapped-superclass that are not mapped by any entity.
	 */
	private static void addTransientsForUnmappedProperties(
			Map<String, JaxbMappedSuperclassImpl> generatedSuperclasses,
			Map<String, Class<?>> superclassJavaTypes,
			boolean fieldAccess) {
		for ( var entry : generatedSuperclasses.entrySet() ) {
			final var mappedSuperclass = entry.getValue();
			final var superAttrs = mappedSuperclass.getAttributes();
			final Set<String> mappedNames = collectMappedAttributeNames( superAttrs );
			final Class<?> superclass = superclassJavaTypes.get( entry.getKey() );
			if ( superclass != null ) {
				final Set<String> transientNames = TransformationHelper.discoverUnmappedPropertyNames(
						superclass, mappedNames, fieldAccess
				);
				TransformationHelper.addTransients( transientNames, superAttrs.getTransients() );
			}
		}
	}

	/**
	 * Moves attributes whose member is declared on the given Java superclass
	 * from the entity's attribute list to the mapped-superclass attribute list.
	 * Duplicates (already present in the superclass) are skipped.
	 */
	private static <T extends JaxbPersistentAttribute> void moveInheritedAttributes(
			List<T> entityAttrs,
			List<T> superAttrs,
			Class<?> javaSuperclass,
			Class<?> entityClass,
			boolean fieldAccess) {
		final var toMove = new ArrayList<T>();
		for ( var attr : entityAttrs ) {
			if ( isMemberDeclaredOnClass( attr.getName(), javaSuperclass, fieldAccess )
					&& !isMemberDeclaredOnClass( attr.getName(), entityClass, fieldAccess ) ) {
				toMove.add( attr );
			}
		}
		final Set<String> existingNames = new HashSet<>();
		for ( var attr : superAttrs ) {
			existingNames.add( attr.getName() );
		}
		for ( var attr : toMove ) {
			entityAttrs.remove( attr );
			if ( existingNames.add( attr.getName() ) ) {
				superAttrs.add( attr );
			}
		}
	}

	private static Set<String> collectMappedAttributeNames(JaxbAttributesContainerImpl attrs) {
		final Set<String> names = new HashSet<>();
		addAttributeNames( names,
				attrs.getIdAttributes(),
				attrs.getBasicAttributes(),
				attrs.getManyToOneAttributes(),
				attrs.getOneToManyAttributes(),
				attrs.getOneToOneAttributes(),
				attrs.getManyToManyAttributes(),
				attrs.getEmbeddedAttributes(),
				attrs.getElementCollectionAttributes(),
				attrs.getAnyMappingAttributes(),
				attrs.getPluralAnyMappingAttributes()
		);
		if ( attrs.getVersion() != null ) {
			names.add( attrs.getVersion().getName() );
		}
		if ( attrs.getEmbeddedIdAttribute() != null ) {
			names.add( attrs.getEmbeddedIdAttribute().getName() );
		}
		return names;
	}

	@SafeVarargs
	private static void addAttributeNames(Set<String> names, List<? extends JaxbPersistentAttribute>... attrLists) {
		for ( var attrList : attrLists ) {
			for ( var attr : attrList ) {
				names.add( attr.getName() );
			}
		}
	}

	private static boolean isMemberDeclaredOnClass(String propertyName, Class<?> clazz, boolean fieldAccess) {
		if ( fieldAccess ) {
			try {
				clazz.getDeclaredField( propertyName );
				return true;
			}
			catch (NoSuchFieldException ignored) {
				return false;
			}
		}
		else {
			for ( var method : clazz.getDeclaredMethods() ) {
				if ( propertyName.equals( TransformationHelper.extractPropertyName( method ) ) ) {
					return true;
				}
			}
			return false;
		}
	}

	private static void dumpTransformed(Origin origin, JaxbEntityMappingsImpl ormRoot) {
		try {
			var ctx = JAXBContext.newInstance( JaxbEntityMappingsImpl.class );
			var marshaller = ctx.createMarshaller();
			marshaller.setProperty( Marshaller.JAXB_FORMATTED_OUTPUT, true );
			final var stringWriter = new StringWriter();
			marshaller.marshal( ormRoot, stringWriter );
			TRANSFORMATION_LOGGER.debugf( "Transformed hbm.xml (%s):\n%s", origin, stringWriter.toString() );
		}
		catch (JAXBException e) {
			throw new RuntimeException( e );
		}
	}

	private void transferRootEntity(
			JaxbHbmRootEntityType hbmClass,
			JaxbEntityImpl mappingEntity,
			EntityTypeInfo entityInfo) {
		currentBaseTable = entityInfo.table();

		transferBaseEntityInformation( hbmClass, mappingEntity, entityInfo );

		mappingEntity.setMutable( hbmClass.isMutable() );

		applyTable( entityInfo.getPersistentClass(), mappingEntity );

		for ( var hbmSync : hbmClass.getSynchronize() ) {
			final var synchronizedTable = new JaxbSynchronizedTableImpl();
			synchronizedTable.setTable( hbmSync.getTable() );
			mappingEntity.getSynchronizeTables().add( synchronizedTable );
		}

		transferEntityLoader( hbmClass, mappingEntity );

		validateEntity( hbmClass );

		if ( hbmClass.getPolymorphism() == JaxbHbmPolymorphismEnum.EXPLICIT ) {
			handleUnsupported( "explicit polymorphism no longer supported" );
		}

		if ( hbmClass.getSqlInsert() != null ) {
			final var sqlInsert = new JaxbCustomSqlImpl();
			sqlInsert.setValue( hbmClass.getSqlInsert().getValue() );
			sqlInsert.setResultCheck( hbmClass.getSqlInsert().getCheck() );
			sqlInsert.setCallable( hbmClass.getSqlInsert().isCallable() );
			mappingEntity.setSqlInsert( sqlInsert );
		}
		if ( hbmClass.getSqlUpdate() != null ) {
			final var sqlUpdate = new JaxbCustomSqlImpl();
			sqlUpdate.setValue( hbmClass.getSqlUpdate().getValue() );
			sqlUpdate.setResultCheck( hbmClass.getSqlUpdate().getCheck() );
			sqlUpdate.setCallable( hbmClass.getSqlUpdate().isCallable() );
			mappingEntity.setSqlUpdate( sqlUpdate );
		}
		if ( hbmClass.getSqlDelete() != null ) {
			final var sqlDelete = new JaxbCustomSqlImpl();
			sqlDelete.setValue( hbmClass.getSqlDelete().getValue() );
			sqlDelete.setResultCheck( hbmClass.getSqlDelete().getCheck() );
			sqlDelete.setCallable( hbmClass.getSqlDelete().isCallable() );
			mappingEntity.setSqlDelete( sqlDelete );
		}
		mappingEntity.setRowid( hbmClass.getRowid() );
		mappingEntity.setSqlRestriction( hbmClass.getWhere() );

		mappingEntity.setOptimisticLocking( hbmClass.getOptimisticLock() );

		mappingEntity.setDiscriminatorValue( hbmClass.getDiscriminatorValue() );

		transferDiscriminator( hbmClass, mappingEntity, entityInfo );
		transferEntityAttributes( hbmClass, mappingEntity, entityInfo );

		if ( hbmClass.getCache() != null ) {
			transformEntityCaching( hbmClass, mappingEntity );
		}

		for ( var hbmQuery : hbmClass.getQuery() ) {
			final String name = entityInfo.getPersistentClass().getEntityName() + "." + hbmQuery.getName();
			mappingEntity.getNamedQueries().add( transformNamedQuery( hbmQuery, name ) );
		}

		for ( var hbmQuery : hbmClass.getSqlQuery() ) {
			final String name = entityInfo.getPersistentClass().getEntityName() + "." + hbmQuery.getName();
			if ( hbmQuery.isCallable() ) {
				mappingEntity.getNamedStoredProcedureQueries().add( transformNamedStoredProcedureQuery( hbmQuery, name ) );
			}
			else {
				mappingEntity.getNamedNativeQueries().add( transformNamedNativeQuery( hbmQuery, name ) );
			}
		}

		final var filters = mappingEntity.getFilters();
		for ( var hbmFilter : hbmClass.getFilter() ) {
			filters.add( convert( hbmFilter ) );
		}

		final var fetchProfiles = mappingEntity.getFetchProfiles();
		for ( var hbmFetchProfile : hbmClass.getFetchProfile() ) {
			fetchProfiles.add( transferFetchProfile( hbmFetchProfile ) );
		}

		for ( var hbmSubclass : hbmClass.getSubclass() ) {
			validateEntity( hbmSubclass );
			final String subclassEntityName = TransformationHelper.determineEntityName( hbmSubclass,
					hbmXmlBinding.getRoot() );
			final var mappingSubclassEntity = transformationState.getMappingEntityByName().get( subclassEntityName );
			final var subclassEntityInfo = transformationState.getEntityInfoByName().get( subclassEntityName );
			transferDiscriminatorSubclass( hbmSubclass, mappingSubclassEntity, subclassEntityInfo );
			defineInheritance( mappingEntity, InheritanceType.SINGLE_TABLE );
		}

		for ( var hbmSubclass : hbmClass.getJoinedSubclass() ) {
			validateEntity( hbmSubclass );
			final String subclassEntityName = TransformationHelper.determineEntityName( hbmSubclass,
					hbmXmlBinding.getRoot() );
			final var mappingSubclassEntity = transformationState.getMappingEntityByName().get( subclassEntityName );
			final var subclassEntityInfo = transformationState.getEntityInfoByName().get( subclassEntityName );
			transferJoinedSubclass( hbmSubclass, mappingSubclassEntity, subclassEntityInfo );
			defineInheritance( mappingEntity, InheritanceType.JOINED );
		}

		for ( var hbmSubclass : hbmClass.getUnionSubclass() ) {
			validateEntity( hbmSubclass );
			final String subclassEntityName = TransformationHelper.determineEntityName( hbmSubclass,
					hbmXmlBinding.getRoot() );
			final var mappingSubclassEntity = transformationState.getMappingEntityByName().get( subclassEntityName );
			final var subclassEntityInfo = transformationState.getEntityInfoByName().get( subclassEntityName );
			transferUnionSubclass( hbmSubclass, mappingSubclassEntity, subclassEntityInfo );
			defineInheritance( mappingEntity, InheritanceType.TABLE_PER_CLASS );
		}

		for ( var hbmQuery : hbmClass.getQuery() ) {
			// Tests implied this was the case...
			final String name = hbmClass.getName() + "." + hbmQuery.getName();
			mappingXmlBinding.getRoot().getNamedQueries().add( transformNamedQuery( hbmQuery, name ) );
		}

		for ( var hbmQuery : hbmClass.getSqlQuery() ) {
			// Tests implied this was the case...
			final String name = hbmClass.getName() + "." + hbmQuery.getName();
			if ( hbmQuery.isCallable() ) {
				mappingXmlBinding.getRoot().getNamedProcedureQueries().add( transformNamedStoredProcedureQuery( hbmQuery, name ) );
			}
			else {
				mappingXmlBinding.getRoot().getNamedNativeQueries().add( transformNamedNativeQuery( hbmQuery, name ) );
			}
		}
	}

	private void defineInheritance(JaxbEntityImpl mappingEntity, InheritanceType strategy) {
		if ( mappingEntity.getInheritance() != null && mappingEntity.getInheritance().getStrategy() != strategy ) {
			throw new MappingException(
					String.format(
							Locale.ROOT,
							"Attempt to use multiple inheritance strategies : %s & %s",
							mappingEntity.getInheritance().getStrategy(),
							strategy
					),
					origin()
			);
		}
		else {
			mappingEntity.setInheritance( new JaxbInheritanceImpl() );
			mappingEntity.getInheritance().setStrategy( strategy );
		}
	}

	private void transferDiscriminatorSubclass(
			JaxbHbmDiscriminatorSubclassEntityType hbmSubclass,
			JaxbEntityImpl subclassEntity,
			EntityTypeInfo subclassEntityInfo) {
		transferBaseEntityInformation( hbmSubclass, subclassEntity, subclassEntityInfo );
		transferEntityAttributes( hbmSubclass, subclassEntity, subclassEntityInfo );

		if ( !hbmSubclass.getSubclass().isEmpty() ) {
			for ( var nestedHbmSubclass : hbmSubclass.getSubclass() ) {
				final String nestedSubclassEntityName = TransformationHelper.determineEntityName( nestedHbmSubclass, hbmXmlBinding.getRoot() );
				final var nestedSubclassSubclassEntity = transformationState.getMappingEntityByName().get( nestedSubclassEntityName );
				final var nestedSubclassInfo = transformationState.getEntityInfoByName().get( nestedSubclassEntityName );
				transferDiscriminatorSubclass( nestedHbmSubclass, nestedSubclassSubclassEntity, nestedSubclassInfo );
			}
		}
	}

	private void transferJoinedSubclass(
			JaxbHbmJoinedSubclassEntityType hbmSubclass,
			JaxbEntityImpl subclassEntity,
			EntityTypeInfo subclassEntityInfo) {
		currentBaseTable = subclassEntityInfo.table();

		transferBaseEntityInformation( hbmSubclass, subclassEntity, subclassEntityInfo );
		transferEntityAttributes( hbmSubclass, subclassEntity, subclassEntityInfo );

		applyTable( subclassEntityInfo.getPersistentClass(), subclassEntity );

		final var key = hbmSubclass.getKey();
		if ( key != null ) {
			transferKeyColumns( key, subclassEntity.getPrimaryKeyJoinColumns() );

			// Transfer on-delete from key to entity level
			final OnDeleteAction onDeleteAction = interpretOnDeleteAction( key.getOnDelete() );
			if ( onDeleteAction != null && onDeleteAction != OnDeleteAction.NO_ACTION ) {
				subclassEntity.setOnDelete( onDeleteAction );
			}
		}

		if ( !hbmSubclass.getJoinedSubclass().isEmpty() ) {
			for ( var nestedHbmSubclass : hbmSubclass.getJoinedSubclass() ) {
				final String nestedSubclassEntityName = TransformationHelper.determineEntityName( nestedHbmSubclass, hbmXmlBinding.getRoot() );
				final var nestedSubclassSubclassEntity = transformationState.getMappingEntityByName().get( nestedSubclassEntityName );
				final var nestedSubclassInfo = transformationState.getEntityInfoByName().get( nestedSubclassEntityName );
				transferJoinedSubclass( nestedHbmSubclass, nestedSubclassSubclassEntity, nestedSubclassInfo );
			}
		}
	}

	private void transferUnionSubclass(
			JaxbHbmUnionSubclassEntityType hbmSubclass,
			JaxbEntityImpl subclassEntity,
			EntityTypeInfo subclassEntityInfo) {
		currentBaseTable = subclassEntityInfo.table();

		transferBaseEntityInformation( hbmSubclass, subclassEntity, subclassEntityInfo );
		transferEntityAttributes( hbmSubclass, subclassEntity, subclassEntityInfo );

		applyTable( subclassEntityInfo.getPersistentClass(), subclassEntity );

		if ( !hbmSubclass.getUnionSubclass().isEmpty() ) {
			for ( var nestedHbmSubclass : hbmSubclass.getUnionSubclass() ) {
				final String nestedSubclassEntityName = TransformationHelper.determineEntityName( nestedHbmSubclass, hbmXmlBinding.getRoot() );
				final var nestedSubclassSubclassEntity = transformationState.getMappingEntityByName().get( nestedSubclassEntityName );
				final var nestedSubclassInfo = transformationState.getEntityInfoByName().get( nestedSubclassEntityName );
				transferUnionSubclass( nestedHbmSubclass, nestedSubclassSubclassEntity, nestedSubclassInfo );
			}
		}
	}

	private void transferBaseEntityInformation(
			JaxbHbmEntityBaseDefinition hbmEntity,
			JaxbEntityImpl mappingEntity,
			EntityTypeInfo bootEntityInfo) {
		mappingEntity.setMetadataComplete( true );

		final var persistentClass = bootEntityInfo.getPersistentClass();
		if ( persistentClass.getSuperclass() != null ) {
			mappingEntity.setExtends( persistentClass.getSuperclass().getEntityName() );
		}

		if ( hbmEntity instanceof Discriminatable discriminatable ) {
			TransformationHelper.transfer( discriminatable::getDiscriminatorValue,
					mappingEntity::setDiscriminatorValue );
		}

		if ( hbmEntity.isAbstract() != null ) {
			// todo : handle hbm abstract as mapping abstract or as mapped-superclass?
			mappingEntity.setAbstract( hbmEntity.isAbstract() );
		}

		if ( hbmEntity.getPersister() != null ) {
			handleUnsupported( "<persister/> mappings are not supported" );
			return;
		}

		TransformationHelper.transfer( hbmEntity::isLazy, mappingEntity::setLazy );

		TransformationHelper.transfer( hbmEntity::getBatchSize, mappingEntity::setBatchSize );

		TransformationHelper.transfer( hbmEntity::isDynamicInsert, mappingEntity::setDynamicInsert );
		TransformationHelper.transfer( hbmEntity::isDynamicUpdate, mappingEntity::setDynamicUpdate );
		TransformationHelper.transfer( hbmEntity::isSelectBeforeUpdate, mappingEntity::setSelectBeforeUpdate );

		transferToolingHints( hbmEntity );
		transferResultSetMappings( mappingEntity.getName(), hbmEntity );
	}

	private void applyBasicTypeMapping(
			BasicValue basicValue,
			JaxbBasicMapping jaxbBasicMapping,
			String hbmTypeAttribute,
			JaxbHbmTypeSpecificationType hbmType,
			Consumer<EnumType> enumTypeConsumer,
			Consumer<BasicValueConverter<?,?>> converterConsumer) {
		final var basicType = (BasicType<?>) basicValue.getType();
		if ( basicType instanceof BasicTypeImpl<?> standardBasicType ) {
			if ( enumTypeConsumer != null && basicType.getReturnedClass().isEnum() ) {
				enumTypeConsumer.accept( standardBasicType.getJdbcType().isString() ? EnumType.STRING : EnumType.ORDINAL );
			}
			else {
				jaxbBasicMapping.setJavaType( standardBasicType.getMappedJavaType().getClass().getName() );
				jaxbBasicMapping.setJdbcType( standardBasicType.getJdbcType().getClass().getName() );
			}
		}
		else if ( basicType instanceof CustomType<?> ) {
			if ( isNotEmpty( hbmTypeAttribute ) ) {
				jaxbBasicMapping.setType( interpretBasicType(
						hbmTypeAttribute,
						null,
						transformationState.getTypeDefMap().get( hbmTypeAttribute )
				) );
			}

			if ( hbmType != null ) {
				jaxbBasicMapping.setType( interpretBasicType(
						hbmType.getName(),
						hbmType,
						transformationState.getTypeDefMap().get( hbmType.getName() )
				) );
			}
		}
		else if ( basicType instanceof ConvertedBasicType<?> convertedType ) {
			if ( converterConsumer == null ) {
				throw new AssertionFailure( "Unexpected context for converted value" );
			}
			converterConsumer.accept( convertedType.getValueConverter() );
		}

		// The hbm immutable type aliases register a BasicType with ImmutableMutabilityPlan
		// for types that are mutable by nature (Date, Calendar, byte[], Serializable).
		// Mark the property as not mutable so the orm.xml processing applies @Immutable.
		if ( isNotEmpty( hbmTypeAttribute ) && IMMUTABLE_TYPE_ALIASES.contains( hbmTypeAttribute ) ) {
			jaxbBasicMapping.setMutable( false );
		}
	}



	private static void applyTable(PersistentClass bootBinding, JaxbEntityImpl jaxbEntity) {
		final Table table = bootBinding.getTable();
		if ( table.isSubselect() ) {
			jaxbEntity.setTableExpression( table.getSubselect() );
		}
		else if ( table.isView() ) {
			jaxbEntity.setTableExpression( table.getViewQuery() );
		}
		else {
			final var jaxbTable = new JaxbTableImpl();
			jaxbEntity.setTable( jaxbTable );
			jaxbTable.setName( table.getQuotedName() );
			jaxbTable.setComment( table.getComment() );
			transferBaseTableInfo( table, jaxbTable );
		}
	}

	private static void transferBaseTableInfo(Table table, JaxbTableMapping jaxbTableMapping) {
		jaxbTableMapping.setCatalog( table.getCatalog() );
		jaxbTableMapping.setSchema( table.getSchema() );

		for ( var check : table.getChecks() ) {
			final var jaxbCheckConstraint = new JaxbCheckConstraintImpl();
			jaxbTableMapping.getCheckConstraints().add( jaxbCheckConstraint );
			jaxbCheckConstraint.setName( check.getName() );
			jaxbCheckConstraint.setConstraint( check.getConstraint() );
			jaxbCheckConstraint.setOptions( check.getOptions() );
		}

	}

	@SuppressWarnings("unchecked")
	private void transferFilterDefinitions() {
		final var filterDefs = hbmXmlBinding.getRoot().getFilterDef();
		final var ormRoot = mappingXmlBinding.getRoot();

		if ( !filterDefs.isEmpty() ) {
			for ( var hbmFilterDef : filterDefs ) {
				final var filterDef = new JaxbFilterDefImpl();
				ormRoot.getFilterDefinitions().add( filterDef );
				filterDef.setName( hbmFilterDef.getName() );

				boolean foundCondition = false;
				for ( Object content : hbmFilterDef.getContent() ) {
					if ( content instanceof String string ) {
						if ( !isBlank( string ) ) {
							foundCondition = true;
							filterDef.setDefaultCondition( string.trim() );
						}
					}
					else {
						final var hbmFilterParam = ((JAXBElement<JaxbHbmFilterParameterType>) content).getValue();
						final var filterParam = new JaxbFilterDefImpl.JaxbFilterParamImpl();
						filterDef.getFilterParams().add( filterParam );
						filterParam.setName( hbmFilterParam.getParameterName() );
						filterParam.setType( resolveHbmTypeName( hbmFilterParam.getParameterValueTypeName() ) );
					}
				}

				if ( !foundCondition ) {
					filterDef.setDefaultCondition( hbmFilterDef.getCondition() );
				}
			}
		}
	}

	private static String resolveHbmTypeName(String hbmTypeName) {
		if ( hbmTypeName == null ) {
			return null;
		}
		return switch ( hbmTypeName ) {
			case "string", "text" -> String.class.getName();
			case "character", "char" -> Character.class.getName();
			case "boolean", "yes_no", "true_false", "numeric_boolean" -> boolean.class.getName();
			case "byte" -> byte.class.getName();
			case "short" -> short.class.getName();
			case "integer", "int" -> int.class.getName();
			case "long" -> long.class.getName();
			case "float" -> float.class.getName();
			case "double" -> double.class.getName();
			case "timestamp" -> java.util.Date.class.getName();
			case "date" -> java.util.Date.class.getName();
			case "time" -> java.util.Date.class.getName();
			case "big_decimal" -> java.math.BigDecimal.class.getName();
			case "big_integer" -> java.math.BigInteger.class.getName();
			case "locale" -> java.util.Locale.class.getName();
			case "currency" -> java.util.Currency.class.getName();
			case "uuid", "uuid-binary", "uuid-char" -> java.util.UUID.class.getName();
			case "class" -> Class.class.getName();
			default -> hbmTypeName;
		};
	}

	private void transferImports() {
		final var hbmImports = hbmXmlBinding.getRoot().getImport();
		if ( !hbmImports.isEmpty() ) {
			final var ormRoot = mappingXmlBinding.getRoot();
			for ( var hbmImport : hbmImports ) {
				final var ormImport = new JaxbHqlImportImpl();
				ormRoot.getHqlImports().add( ormImport );
				ormImport.setClazz( hbmImport.getClazz() );
				final String rename = hbmImport.getRename();
				// In hbm.xml rename is optional and defaults to the unqualified class name
				ormImport.setRename( rename != null ? rename : StringHelper.unqualify( hbmImport.getClazz() ) );
			}
		}
	}

	private void transferResultSetMappings() {
		final var hbmResultMappings = hbmXmlBinding.getRoot().getResultset();
		if ( !hbmResultMappings.isEmpty() ) {
			final var ormRoot = mappingXmlBinding.getRoot();
			for ( var hbmResultSet : hbmResultMappings ) {
				final var mapping = transformResultSetMapping( null, hbmResultSet );
				ormRoot.getSqlResultSetMappings().add( mapping );
			}
		}
	}

	private JaxbSqlResultSetMappingImpl transformResultSetMapping(
			String namePrefix,
			JaxbHbmResultSetMappingType hbmResultSet) {
		final String resultMappingName = namePrefix == null
				? hbmResultSet.getName()
				: namePrefix + "." + hbmResultSet.getName();

		final var mapping = new JaxbSqlResultSetMappingImpl();
		mapping.setName( resultMappingName );
		mapping.setDescription( "SQL ResultSet mapping - " + resultMappingName );

		for ( Serializable hbmReturn : hbmResultSet.getValueMappingSources() ) {
			if ( hbmReturn instanceof JaxbHbmNativeQueryReturnType returnType ) {
				mapping.getEntityResult()
						.add( transferEntityReturnElement( resultMappingName, returnType ) );
			}
			else if ( hbmReturn instanceof JaxbHbmNativeQueryScalarReturnType scalarReturnType) {
				mapping.getColumnResult()
						.add( transferScalarReturnElement( resultMappingName, scalarReturnType ) );
			}
			else if ( hbmReturn instanceof JaxbHbmNativeQueryJoinReturnType ) {
				handleUnsupportedContent(
						String.format(
								"SQL ResultSet mapping [name=%s] contained a <return-join/> element, " +
										"which is not supported for transformation",
								resultMappingName
						)
				);
			}
			else if ( hbmReturn instanceof JaxbHbmNativeQueryCollectionLoadReturnType ) {
				handleUnsupportedContent(
						String.format(
								"SQL ResultSet mapping [name=%s] contained a <collection-load/> element, " +
										"which is not supported for transformation",
								resultMappingName
						)
				);
			}
			else {
				// should never happen thanks to XSD
				handleUnsupportedContent(
						String.format(
								"SQL ResultSet mapping [name=%s] contained an unexpected element type",
								resultMappingName
						)
				);
			}
		}
		return mapping;
	}

	private JaxbEntityResultImpl transferEntityReturnElement(
			String resultMappingName,
			JaxbHbmNativeQueryReturnType hbmReturn) {
		final var entityResult = new JaxbEntityResultImpl();
		final String entityName = hbmReturn.getClazz() != null
				? hbmReturn.getClazz()
				: hbmReturn.getEntityName();
		entityResult.setEntityClass( getFullyQualifiedClassName( entityName ) );

		// Transfer lock mode if specified
		if ( hbmReturn.getLockMode() != null ) {
			entityResult.setLockMode(
					LockModeConverter.convertToLockModeType( hbmReturn.getLockMode() )
			);
		}

		for ( var propertyReturn : hbmReturn.getReturnProperty() ) {
			final var field = new JaxbFieldResultImpl();
			final List<String> columns = new ArrayList<>();
			if ( !isEmpty( propertyReturn.getColumn() ) ) {
				columns.add( propertyReturn.getColumn() );
			}

			for ( var returnColumn : propertyReturn.getReturnColumn() ) {
				columns.add( returnColumn.getName() );
			}

			if ( columns.size() > 1 ) {
				handleUnsupportedContent(
						String.format(
								"SQL ResultSet mapping [name=%s] contained a <return-property name='%s'/> element " +
										"declaring multiple 1 column mapping, which is not supported for transformation;" +
										"skipping that return-property mapping",
								resultMappingName,
								propertyReturn.getName()
						)
				);
				continue;
			}

			field.setColumn( columns.get( 0 ) );
			field.setName( propertyReturn.getName() );
			entityResult.getFieldResult().add( field );
		}
		return entityResult;
	}

	private JaxbColumnResultImpl transferScalarReturnElement(
			String resultMappingName,
			JaxbHbmNativeQueryScalarReturnType hbmReturn) {
		final var columnResult = new JaxbColumnResultImpl();
		columnResult.setName( hbmReturn.getColumn() );
		if ( hbmReturn.getType() != null ) {
			columnResult.setClazz( resolveHbmTypeName( hbmReturn.getType() ) );
		}
		return columnResult;
	}

	private void transferFetchProfiles() {
		final List<JaxbHbmFetchProfileType> hbmFetchProfiles = hbmXmlBinding.getRoot().getFetchProfile();
		if ( hbmFetchProfiles.isEmpty() ) {
			return;
		}

		for ( JaxbHbmFetchProfileType hbmFetchProfile : hbmFetchProfiles ) {
			mappingXmlBinding.getRoot().getFetchProfiles().add( transferFetchProfile( hbmFetchProfile ) );
		}
	}

	private static JaxbFetchProfileImpl transferFetchProfile(JaxbHbmFetchProfileType hbmFetchProfile) {
		final var fetchProfile = new JaxbFetchProfileImpl();
		fetchProfile.setName( hbmFetchProfile.getName() );
		for ( var hbmFetch : hbmFetchProfile.getFetch() ) {
			final var fetch = new JaxbFetchProfileImpl.JaxbFetchImpl();
			fetchProfile.getFetch().add( fetch );
			fetch.setEntity( hbmFetch.getEntity() );
			fetch.setAssociation( hbmFetch.getAssociation() );
			fetch.setStyle( hbmFetch.getStyle().value() );
		}
		return fetchProfile;
	}

	private void transferNamedQueries() {
		final var hbmHqlQueries = hbmXmlBinding.getRoot().getQuery();
		if ( !hbmHqlQueries.isEmpty() ) {
			for ( var hbmHqlQuery : hbmHqlQueries ) {
				mappingXmlBinding.getRoot().getNamedQueries()
						.add( transformNamedQuery( hbmHqlQuery, hbmHqlQuery.getName() ) );
			}
		}
	}

	private static JaxbNamedHqlQueryImpl transformNamedQuery(JaxbHbmNamedQueryType hbmQuery, String name) {
		final var query = new JaxbNamedHqlQueryImpl();
		query.setName( name );
		query.setCacheable( hbmQuery.isCacheable() );
		query.setCacheMode( hbmQuery.getCacheMode() );
		query.setCacheRegion( hbmQuery.getCacheRegion() );
		query.setComment( hbmQuery.getComment() );
		query.setFetchSize( hbmQuery.getFetchSize() );
		query.setFlushMode( hbmQuery.getFlushMode() );
		query.setFetchSize( hbmQuery.getFetchSize() );
		query.setReadOnly( hbmQuery.isReadOnly() );
		query.setTimeout( hbmQuery.getTimeout() );

		for ( Object content : hbmQuery.getContent() ) {
			if ( content instanceof String qryString ) {
				qryString = qryString.trim();
				query.setQuery( qryString );
			}
			else {
				@SuppressWarnings("unchecked")
				final var element = (JAXBElement<JaxbHbmQueryParamType>) content;
				final var hbmQueryParam = element.getValue();
				final var queryParam = new JaxbQueryParamTypeImpl();
				query.getQueryParam().add( queryParam );
				queryParam.setName( hbmQueryParam.getName() );
				queryParam.setType( hbmQueryParam.getType() );
			}
		}

		return query;
	}

	private void transferNamedNativeQueries() {
		final var hbmNativeQueries = hbmXmlBinding.getRoot().getSqlQuery();
		if ( !hbmNativeQueries.isEmpty() ) {
			for ( var hbmQuery : hbmNativeQueries ) {
				// A <sql-query> containing <load-collection> is a collection loader, not a standalone
				// named query - it is inlined as <sql-select> on the collection that references it.
				if ( isCollectionLoaderQuery( hbmQuery ) ) {
					continue;
				}
				// A callable <sql-query> maps to a <named-stored-procedure-query>, everything else
				// maps to a <named-native-query>.
				if ( hbmQuery.isCallable() ) {
					mappingXmlBinding.getRoot().getNamedProcedureQueries()
							.add( transformNamedStoredProcedureQuery( hbmQuery, hbmQuery.getName() ) );
				}
				else {
					mappingXmlBinding.getRoot().getNamedNativeQueries()
							.add( transformNamedNativeQuery( hbmQuery, hbmQuery.getName() ) );
				}
			}
		}
	}

	private static boolean isCollectionLoaderQuery(JaxbHbmNamedNativeQueryType hbmQuery) {
		for ( Object content : hbmQuery.getContent() ) {
			if ( content instanceof JAXBElement<?> contentElement
					&& contentElement.getValue() instanceof JaxbHbmNativeQueryCollectionLoadReturnType ) {
				return true;
			}
		}
		return false;
	}

	private JaxbNamedNativeQueryImpl transformNamedNativeQuery(JaxbHbmNamedNativeQueryType hbmQuery, String queryName) {
		final String implicitResultSetMappingName = queryName + "-implicitResultSetMapping";

		final var query = new JaxbNamedNativeQueryImpl();
		query.setName( queryName );
		query.setCacheable( hbmQuery.isCacheable() );
		query.setCacheMode( hbmQuery.getCacheMode() );
		query.setCacheRegion( hbmQuery.getCacheRegion() );
		query.setComment( hbmQuery.getComment() );
		query.setFetchSize( hbmQuery.getFetchSize() );
		query.setFlushMode( hbmQuery.getFlushMode() );
		query.setFetchSize( hbmQuery.getFetchSize() );
		query.setReadOnly( hbmQuery.isReadOnly() );
		query.setTimeout( hbmQuery.getTimeout() );

		JaxbSqlResultSetMappingImpl implicitResultSetMapping = null;

		// JaxbQueryElement#content elements can be either the query or parameters
		for ( Object content : hbmQuery.getContent() ) {
			if ( content instanceof String qryString ) {
				qryString = qryString.trim();
				if ( !qryString.isEmpty() ) {
					query.setQuery( qryString );
				}
			}
			else if ( content instanceof JAXBElement<?> contentElement ) {
				final Object element = contentElement.getValue();
				if ( element instanceof JaxbHbmQueryParamType hbmQueryParam ) {
					final var queryParam = new JaxbQueryParamTypeImpl();
					queryParam.setName( hbmQueryParam.getName() );
					queryParam.setType( hbmQueryParam.getType() );
					query.getQueryParam().add( queryParam );
				}
				else if ( element instanceof JaxbHbmNativeQueryScalarReturnType scalarReturnType ) {
					implicitResultSetMapping =
							getOrCreateImplicitResultSetMapping( implicitResultSetMapping, implicitResultSetMappingName, queryName );
					implicitResultSetMapping.getColumnResult()
							.add( transferScalarReturnElement( implicitResultSetMappingName, scalarReturnType ) );
				}
				else if ( element instanceof JaxbHbmNativeQueryReturnType returnType ) {
					implicitResultSetMapping =
							getOrCreateImplicitResultSetMapping( implicitResultSetMapping, implicitResultSetMappingName, queryName );
					implicitResultSetMapping.getEntityResult()
							.add( transferEntityReturnElement( implicitResultSetMappingName, returnType ) );
				}
				else if ( element instanceof JaxbHbmNativeQueryCollectionLoadReturnType ) {
					handleUnsupportedContent(
							String.format(
									"Named native query [name=%s] contained a <collection-load/> element, " +
											"which is not supported for transformation",
									queryName
							)
					);
				}
				else if ( element instanceof JaxbHbmNativeQueryJoinReturnType ) {
					handleUnsupportedContent(
							String.format(
									"Named native query [name=%s] contained a <return-join/> element, " +
											"which is not supported for transformation",
									queryName
							)
					);
				}
				else if ( element instanceof JaxbHbmSynchronizeType hbmSynchronize ) {
					final var synchronize = new JaxbSynchronizedTableImpl();
					synchronize.setTable( hbmSynchronize.getTable() );
					query.getSynchronizations().add( synchronize );
				}
				else {
					// should never happen thanks to XSD
					handleUnsupportedContent(
							String.format(
									"Named native query [name=%s] contained an unexpected element type",
									queryName
							)
					);
				}
			}
		}

		if ( implicitResultSetMapping != null ) {
			query.setResultSetMapping( implicitResultSetMappingName );
		}

		return query;
	}

	private JaxbSqlResultSetMappingImpl getOrCreateImplicitResultSetMapping(
			JaxbSqlResultSetMappingImpl current,
			String implicitResultSetMappingName,
			String queryName) {
		if ( current != null ) {
			return current;
		}
		final var implicitResultSetMapping = new JaxbSqlResultSetMappingImpl();
		implicitResultSetMapping.setName( implicitResultSetMappingName );
		implicitResultSetMapping.setDescription(
				String.format(
						Locale.ROOT,
						"ResultSet mapping implicitly created for named native query `%s` during hbm.xml transformation",
						queryName
				)
		);
		mappingXmlBinding.getRoot().getSqlResultSetMappings().add( implicitResultSetMapping );
		return implicitResultSetMapping;
	}

	/**
	 * Transforms a callable {@code <sql-query callable="true">} into a {@code <named-stored-procedure-query>}.
	 * The JDBC escape call syntax (e.g. {@code { call proc(?, :name) }}) is parsed to extract the procedure
	 * name and its parameters, while any {@code <return>}/{@code <return-scalar>} elements are transformed into
	 * an implicit result-set mapping - reusing the same helpers as {@link #transformNamedNativeQuery}.
	 */
	private JaxbNamedStoredProcedureQueryImpl transformNamedStoredProcedureQuery(
			JaxbHbmNamedNativeQueryType hbmQuery,
			String queryName) {
		final String implicitResultSetMappingName = queryName + "-implicitResultSetMapping";

		final var query = new JaxbNamedStoredProcedureQueryImpl();
		query.setName( queryName );
		transferProcedureQueryHints( query, hbmQuery );

		JaxbSqlResultSetMappingImpl implicitResultSetMapping = null;
		String callString = null;
		// <query-param> elements carry (Hibernate) type information keyed by parameter name; collect them so a
		// named procedure parameter can be given a matching Java class.
		final Map<String, String> queryParamTypes = new HashMap<>();

		// JaxbQueryElement#content elements can be either the call string or the result mappings
		for ( Object content : hbmQuery.getContent() ) {
			if ( content instanceof String qryString ) {
				qryString = qryString.trim();
				if ( !qryString.isEmpty() ) {
					callString = qryString;
				}
			}
			else if ( content instanceof JAXBElement<?> contentElement ) {
				final Object element = contentElement.getValue();
				if ( element instanceof JaxbHbmNativeQueryScalarReturnType scalarReturnType ) {
					implicitResultSetMapping =
							getOrCreateImplicitResultSetMapping( implicitResultSetMapping, implicitResultSetMappingName, queryName );
					implicitResultSetMapping.getColumnResult()
							.add( transferScalarReturnElement( implicitResultSetMappingName, scalarReturnType ) );
				}
				else if ( element instanceof JaxbHbmNativeQueryReturnType returnType ) {
					implicitResultSetMapping =
							getOrCreateImplicitResultSetMapping( implicitResultSetMapping, implicitResultSetMappingName, queryName );
					implicitResultSetMapping.getEntityResult()
							.add( transferEntityReturnElement( implicitResultSetMappingName, returnType ) );
				}
				else if ( element instanceof JaxbHbmQueryParamType hbmQueryParam ) {
					// Remember the declared type so it can be applied to the matching (named) procedure parameter.
					if ( isNotEmpty( hbmQueryParam.getName() ) && isNotEmpty( hbmQueryParam.getType() ) ) {
						queryParamTypes.put( hbmQueryParam.getName(), hbmQueryParam.getType() );
					}
				}
				else {
					handleUnsupportedContent(
							String.format(
									"Named stored procedure query [name=%s] contained an unsupported element type",
									queryName
							)
					);
				}
			}
		}

		if ( callString == null ) {
			handleUnsupportedContent(
					String.format(
							"Callable named native query [name=%s] did not specify a query string",
							queryName
					)
			);
			return query;
		}

		transferProcedureCall( query, callString, queryName, queryParamTypes );

		if ( implicitResultSetMapping != null ) {
			query.getResultSetMappings().add( implicitResultSetMappingName );
		}

		return query;
	}

	/**
	 * Transfers the hbm.xml query settings that a {@code ProcedureCall} actually honours as query hints. The
	 * result-caching ({@code cacheable}/{@code cache-mode}/{@code cache-region}), {@code read-only} and
	 * {@code fetch-size} settings are intentionally dropped, since {@code ProcedureCall} rejects those hints.
	 */
	private void transferProcedureQueryHints(JaxbNamedStoredProcedureQueryImpl query, JaxbHbmNamedNativeQueryType hbmQuery) {
		addQueryHint( query, HINT_COMMENT, hbmQuery.getComment() );
		if ( hbmQuery.getFlushMode() != null ) {
			addQueryHint( query, HINT_FLUSH_MODE, hbmQuery.getFlushMode().name() );
		}
		if ( hbmQuery.getTimeout() != null ) {
			addQueryHint( query, HINT_SPEC_QUERY_TIMEOUT, Integer.toString( hbmQuery.getTimeout().milliseconds() ) );
		}
	}

	private static void addQueryHint(JaxbNamedStoredProcedureQueryImpl query, String name, String value) {
		if ( isNotEmpty( value ) ) {
			final var hint = new JaxbQueryHintImpl();
			hint.setName( name );
			hint.setValue( value );
			query.getHints().add( hint );
		}
	}

	/**
	 * Parses the JDBC escape call syntax {@code { [?=] call procedureName(param, ...) }} and populates the
	 * given stored-procedure-query with the procedure name and its (IN) parameters. Positional parameters are
	 * left unnamed while named parameters retain their name. A named parameter is given the Java class derived
	 * from a matching {@code <query-param>} declaration when one is present; otherwise the type defaults to
	 * {@code void} (matching the legacy binding behaviour) so that it is inferred from the bound argument.
	 */
	private void transferProcedureCall(
			JaxbNamedStoredProcedureQueryImpl query,
			String callString,
			String queryName,
			Map<String, String> queryParamTypes) {
		if ( !callString.startsWith( "{" ) || !callString.endsWith( "}" ) ) {
			handleUnsupportedContent(
					String.format(
							"Callable named native query [name=%s] does not use the JDBC call syntax: %s",
							queryName,
							callString
					)
			);
			return;
		}

		int index = skipWhitespace( callString, 1 );
		// Skip the optional out param `?=` (function return) portion
		if ( index < callString.length() && callString.charAt( index ) == '?' ) {
			index = skipWhitespace( callString, index + 1 );
			if ( index < callString.length() && callString.charAt( index ) == '=' ) {
				index = skipWhitespace( callString, index + 1 );
			}
		}
		// Skip the `call` keyword
		if ( callString.regionMatches( true, index, "call", 0, 4 ) ) {
			index = skipWhitespace( callString, index + 4 );
		}
		// Parse the procedure name (up to the opening parenthesis or whitespace)
		final int procedureStart = index;
		for ( ; index < callString.length(); index++ ) {
			final char c = callString.charAt( index );
			if ( c == '(' || Character.isWhitespace( c ) ) {
				break;
			}
		}
		query.setProcedureName( callString.substring( procedureStart, index ) );

		index = skipWhitespace( callString, index );
		// Reuse the shared parameter recognition for the remaining `(param, ...)` portion. Each recognised
		// parameter becomes a <stored-procedure-parameter>, added in the order they appear in the call string.
		ParameterParser.parse(
				callString.substring( index, callString.length() - 1 ),
				new ParameterRecognizer() {
					@Override
					public void ordinalParameter(int sourcePosition) {
						// A JDBC `?` placeholder has no name, so it cannot be correlated with a <query-param>.
						query.getProcedureParameters().add( createProcedureParameter( null, queryParamTypes ) );
					}

					@Override
					public void namedParameter(String name, int sourcePosition) {
						// A `:name` parameter can be matched (by name) against a declared <query-param> type.
						query.getProcedureParameters().add( createProcedureParameter( name, queryParamTypes ) );
					}

					@Override
					public void jpaPositionalParameter(int label, int sourcePosition) {
						// A JPA `?1` ordinal placeholder is likewise unnamed and cannot be correlated by name.
						query.getProcedureParameters().add( createProcedureParameter( null, queryParamTypes ) );
					}

					@Override
					public void other(char character) {
						// Non-parameter characters (e.g. commas/whitespace) are not relevant here.
					}
				}
		);
	}

	private static JaxbStoredProcedureParameterImpl createProcedureParameter(String name, Map<String, String> queryParamTypes) {
		final var parameter = new JaxbStoredProcedureParameterImpl();
		String clazz = null;
		if ( isNotEmpty( name ) ) {
			parameter.setName( name );
			// A <query-param> can only be correlated with a named parameter, since it is keyed by name.
			clazz = resolveHbmTypeName( queryParamTypes.get( name ) );
		}
		parameter.setMode( ParameterMode.IN );
		// Fall back to void when the type is unknown; the legacy binding then infers it from the bound argument.
		parameter.setClazz( isNotEmpty( clazz ) ? clazz : void.class.getName() );
		return parameter;
	}

	private static int skipWhitespace(String string, int index) {
		while ( index < string.length() && Character.isWhitespace( string.charAt( index ) ) ) {
			index++;
		}
		return index;
	}

	private void transferDatabaseObjects() {
		final var hbmDatabaseObjects = hbmXmlBinding.getRoot().getDatabaseObject();
		if ( !hbmDatabaseObjects.isEmpty() ) {
			for ( var hbmDatabaseObject : hbmDatabaseObjects ) {
				// NOTE: database-object does not define a name nor a good "identifier" for logging (exportable)

				final var databaseObject = new JaxbDatabaseObjectImpl();
				mappingXmlBinding.getRoot().getDatabaseObjects().add( databaseObject );

				databaseObject.setCreate( hbmDatabaseObject.getCreate() );
				databaseObject.setDrop( hbmDatabaseObject.getDrop() );

				if ( !hbmDatabaseObject.getDialectScope().isEmpty() ) {
					hbmDatabaseObject.getDialectScope().forEach( (hbmScope) -> {
						final var scope = new JaxbDatabaseObjectScopeImpl();
						scope.setName( hbmScope.getName() );
						databaseObject.getDialectScopes().add( scope );
						// hbm.xml does not define min/max versions for its dialect-scope type
					} );
				}
			}
		}
	}


	private void transformEntityCaching(JaxbHbmRootEntityType hbmClass, JaxbEntityImpl entity) {
		final var caching = new JaxbCachingImpl();
		caching.setRegion( hbmClass.getCache().getRegion() );
		caching.setAccess( hbmClass.getCache().getUsage() );
		caching.setIncludeLazy( convert( hbmClass.getCache().getInclude() ) );
		entity.setCaching( caching );
	}

	private boolean convert(JaxbHbmCacheInclusionEnum hbmInclusion) {
		if ( hbmInclusion == null ) {
			return true;
		}

		if ( hbmInclusion == JaxbHbmCacheInclusionEnum.NON_LAZY ) {
			return false;
		}

		if ( hbmInclusion == JaxbHbmCacheInclusionEnum.ALL ) {
			return true;
		}

		throw new IllegalArgumentException( "Unrecognized cache-inclusions value : " + hbmInclusion );
	}

	private void transferResultSetMappings(String namePrefix, ResultSetMappingContainer container) {
		final var resultSetMappings = container.getResultset();
		resultSetMappings.forEach( (hbmMapping) -> {
					final var mapping = transformResultSetMapping( namePrefix, hbmMapping );
					mappingXmlBinding.getRoot().getSqlResultSetMappings().add( mapping );
		} );
	}

	private void transferToolingHints(ToolingHintContainer container) {
		if ( isNotEmpty( container.getToolingHints() ) ) {
			handleUnsupported(
					"Transformation of <meta/> (tooling hint) is not supported - `%s`",
					hbmXmlBinding.getOrigin()
			);
		}
	}

	private void transferColumnsAndFormulas(
			Value value,
			ColumnAndFormulaTarget target,
			ColumnDefaults columnDefaults,
			String table) {
		if ( table != null
				&& currentBaseTable != null
				&& ( currentBaseTable.isPhysicalTable() || currentBaseTable.isSubselect() )
				&& currentBaseTable.getName().equals( table ) ) {
			table = null;
		}
		for ( int i = 0; i < value.getSelectables().size(); i++ ) {
			final var selectable = value.getSelectables().get( i );
			if ( selectable instanceof Formula formula ) {
				target.addFormula( formula.getFormula() );
			}
			else if ( selectable instanceof Column column ) {
				final var targetColumnAdapter = target.makeColumnAdapter( columnDefaults );
				targetColumnAdapter.setName( column.getQuotedName() );
				targetColumnAdapter.setTable( table );
				if ( column.isUnique() ) {
					targetColumnAdapter.setUnique( true );
				}
				targetColumnAdapter.setColumnDefinition( column.getSqlType() );
				targetColumnAdapter.setLength( convertColumnLength( column.getLength() ) );
				targetColumnAdapter.setPrecision( column.getPrecision() );
				targetColumnAdapter.setScale( column.getScale() );
				target.addColumn( targetColumnAdapter );
			}
		}
	}

	private Integer convertColumnLength(Long length) {
		return length == null ? null : length.intValue();
	}

	private void transferColumnsAndFormulas(
			PropertyInfo propertyInfo,
			ColumnAndFormulaSource source,
			ColumnAndFormulaTarget target,
			ColumnDefaults columnDefaults,
			String tableName) {
		if ( tableName != null
				&& currentBaseTable != null
				&& ( currentBaseTable.isPhysicalTable() || currentBaseTable.isSubselect() )
				&& currentBaseTable.getName().equals( tableName ) ) {
			tableName = null;
		}

		if ( isNotEmpty( source.getFormulaAttribute() ) ) {
			target.addFormula( source.getFormulaAttribute() );
		}
		else if ( isNotEmpty( source.getColumnAttribute() ) ) {
			final var targetColumnAdapter = target.makeColumnAdapter( columnDefaults );
			targetColumnAdapter.setName( source.getColumnAttribute() );
			targetColumnAdapter.setTable( tableName );
			target.addColumn( targetColumnAdapter );
		}
		else if ( !source.getColumnOrFormula().isEmpty() ) {
			for ( Serializable columnOrFormula : source.getColumnOrFormula() ) {
				if ( columnOrFormula instanceof String string ) {
					target.addFormula( string );
				}
				else {
					final var hbmColumn = (JaxbHbmColumnType) columnOrFormula;
					final var targetColumnAdapter = target.makeColumnAdapter( columnDefaults );
					targetColumnAdapter.setTable( tableName );
					transferColumn( source.wrap( hbmColumn ), targetColumnAdapter );
					target.addColumn( targetColumnAdapter );
				}
			}
		}
		else if ( isNotEmpty( tableName )
				|| Boolean.FALSE.equals( columnDefaults.isInsertable() )
				|| Boolean.FALSE.equals( columnDefaults.isUpdatable() )
				|| Boolean.TRUE.equals( columnDefaults.isUnique() )
				|| propertyInfo != null && propertyInfo.bootModelProperty().isNaturalIdentifier() ) {
			// No explicit column/formula specified, but we still need to generate a column to carry
			// the secondary table name (for <join/>) or non-default insertable/updatable settings
			// (e.g. <property update="false"/> inside a <component/>) or unique/not-null constraints
			// or explicit nullable override (e.g. natural-id properties with not-null="false")
			final var targetColumnAdapter = target.makeColumnAdapter( columnDefaults );
			targetColumnAdapter.setTable( tableName );
			target.addColumn( targetColumnAdapter );
		}
	}

	private void transferColumn(
			SourceColumnAdapter source,
			TargetColumnAdapter target) {
		target.setName( source.getName() );

		target.setNullable( invert( source.isNotNull() ) );
		target.setUnique( source.isUnique() );

		target.setLength( source.getLength() );
		target.setScale( source.getScale() );
		target.setPrecision( source.getPrecision() );

		target.setComment( source.getComment() );

		target.setCheck( source.getCheck() );
		target.setDefault( source.getDefault() );

		target.setColumnDefinition( source.getSqlType() );

		target.setRead( source.getRead() );
		target.setWrite( source.getWrite() );

	}

	private void transferColumn(
			Column source,
			TargetColumnAdapter target) {
		target.setName( source.getQuotedName() );

		target.setNullable( source.isNullable() );
		target.setUnique( source.isUnique() );

		if ( source.getLength() != null ) {
			target.setLength( source.getLength().intValue() );
		}
		target.setScale( source.getScale() );
		target.setPrecision( source.getPrecision() );

		target.setComment( source.getComment() );

		if ( source.hasCheckConstraint() ) {
			if ( source.getCheckConstraints().size() > 1 ) {
				handleUnsupported( "Cannot transform multiple column-level check-constraints : " + source.getName() );
			}
			target.setCheck( source.getCheckConstraints().get( 0 ).getConstraint() );
		}
		target.setDefault( source.getDefaultValue() );

		target.setColumnDefinition( source.getSqlType() );

		target.setRead( source.getCustomRead() );
		target.setWrite( source.getCustomWrite() );

	}

	private void transferDiscriminator(
			JaxbHbmRootEntityType hbmClass,
			JaxbEntityImpl mappingEntity,
			EntityTypeInfo bootEntityInfo) {
		if ( hbmClass.getDiscriminator() == null ) {
			return;
		}

		final Value discriminatorValue = bootEntityInfo.getPersistentClass().getDiscriminator();
		assert discriminatorValue.getSelectables().size() == 1;

		final boolean forceDiscriminator = bootEntityInfo.getPersistentClass().isForceDiscriminator();
		final var discriminatorType = determineDiscriminatorType( discriminatorValue );
		if ( discriminatorValue.hasFormula() ) {
			final var jaxbFormula = new JaxbDiscriminatorFormulaImpl();
			mappingEntity.setDiscriminatorFormula( jaxbFormula );
			jaxbFormula.setFragment( ( (Formula) discriminatorValue.getSelectables().get( 0 ) ).getFormula() );
			jaxbFormula.setDiscriminatorType( discriminatorType );
			jaxbFormula.setForceSelection( forceDiscriminator );
		}
		else {
			assert discriminatorValue.getColumns().size() == 1;
			final var column = discriminatorValue.getColumns().get( 0 );
			final var jaxbColumn = new JaxbDiscriminatorColumnImpl();
			mappingEntity.setDiscriminatorColumn( jaxbColumn );
			jaxbColumn.setName( column.getName() );
			jaxbColumn.setDiscriminatorType( discriminatorType );
			jaxbColumn.setForceSelection( forceDiscriminator );
			jaxbColumn.setOptions( column.getOptions() );
			if ( column.getLength() != null ) {
				jaxbColumn.setLength( column.getLength().intValue() );
			}
			else if ( discriminatorType == DiscriminatorType.STRING ) {
				final Integer length = determineDiscriminatorLength( bootEntityInfo.getPersistentClass() );
				if ( length != null ) {
					jaxbColumn.setLength( length );
				}
			}
		}
	}

	// The JPA default for @DiscriminatorColumn.length is 31. HBM mappings have no such
	// limit and often use fully-qualified class names as discriminator values. When the
	// longest value exceeds 31 we must set the length explicitly to avoid truncation.
	private static Integer determineDiscriminatorLength(PersistentClass rootClass) {
		int maxLength = 0;
		final String rootValue = rootClass.getDiscriminatorValue();
		if ( rootValue != null ) {
			maxLength = rootValue.length();
		}
		for ( var subclass : rootClass.getSubclasses() ) {
			final String value = subclass.getDiscriminatorValue();
			if ( value != null && value.length() > maxLength ) {
				maxLength = value.length();
			}
		}
		return maxLength > 31 ? maxLength : null;
	}

	private static DiscriminatorType determineDiscriminatorType(Value discriminatorBinding) {
		final Class<?> returnedClass = discriminatorBinding.getType().getReturnedClass();
		if ( Character.class.equals( returnedClass )
				|| char.class.equals( returnedClass ) ) {
			return DiscriminatorType.CHAR;
		}
		if ( Integer.class.equals( returnedClass )
				|| int.class.equals( returnedClass ) ) {
			return DiscriminatorType.INTEGER;
		}

		return DiscriminatorType.STRING;
	}

	private void transferEntityAttributes(
			JaxbHbmEntityBaseDefinition hbmEntity,
			JaxbEntityImpl mappingEntity,
			EntityTypeInfo bootEntityInfo) {
		transferBaseEntityAttributes( hbmEntity, mappingEntity, bootEntityInfo );

		if ( bootEntityInfo.getPersistentClass() instanceof RootClass rootClass ) {
			assert hbmEntity instanceof JaxbHbmRootEntityType;

			transferIdentifier( (JaxbHbmRootEntityType) hbmEntity, mappingEntity, bootEntityInfo, rootClass );
			transferNaturalIdentifiers( (JaxbHbmRootEntityType) hbmEntity, mappingEntity, bootEntityInfo, rootClass );
			transferVersion( (JaxbHbmRootEntityType) hbmEntity, mappingEntity, bootEntityInfo, rootClass );
		}
		if ( hbmEntity instanceof SecondaryTableContainer hbmSubclass ) {
			transferJoins( hbmSubclass, mappingEntity, bootEntityInfo );
		}
		transferTransients( bootEntityInfo, mappingEntity );
		transferPropertyIndexes( hbmEntity, mappingEntity );
	}

	private void transferPropertyIndexes(JaxbHbmEntityBaseDefinition hbmEntity, JaxbEntityImpl mappingEntity) {
		if ( mappingEntity.getTable() == null ) {
			return;
		}
		for ( Object attr : hbmEntity.getAttributes() ) {
			if ( attr instanceof JaxbHbmBasicAttributeType basic ) {
				if ( isNotEmpty( basic.getIndex() ) ) {
					addTableIndex( mappingEntity, basic.getIndex(),
							isNotEmpty( basic.getColumnAttribute() ) ? basic.getColumnAttribute() : basic.getName() );
				}
				for ( Serializable colOrFormula : basic.getColumnOrFormula() ) {
					if ( colOrFormula instanceof JaxbHbmColumnType column && isNotEmpty( column.getIndex() ) ) {
						addTableIndex( mappingEntity, column.getIndex(), column.getName() );
					}
				}
			}
			else if ( attr instanceof JaxbHbmManyToOneType manyToOne && isNotEmpty( manyToOne.getIndex() ) ) {
				addTableIndex( mappingEntity, manyToOne.getIndex(),
						isNotEmpty( manyToOne.getColumnAttribute() ) ? manyToOne.getColumnAttribute() : manyToOne.getName() );
			}
			else if ( attr instanceof JaxbHbmAnyAssociationType any && isNotEmpty( any.getIndex() ) ) {
				addTableIndex( mappingEntity, any.getIndex(), any.getName() );
			}
		}
	}

	private void addTableIndex(JaxbEntityImpl mappingEntity, String indexName, String columnName) {
		final var index = new JaxbIndexImpl();
		index.setName( indexName );
		index.setColumnList( columnName );
		mappingEntity.getTable().getIndexes().add( index );
	}

	private void transferTransients(EntityTypeInfo entityInfo, JaxbEntityImpl mappingEntity) {
		final var persistentClass = entityInfo.getPersistentClass();
		final var className = persistentClass.getClassName();
		if ( className == null ) {
			return;
		}

		final Set<String> mappedPropertyNames = new HashSet<>();
		// Use getPropertyClosure() (not getProperties()) to include inherited properties
		// from parent entities — otherwise subclass entities would generate <transient/>
		// for properties already mapped on the parent
		for ( var property : persistentClass.getPropertyClosure() ) {
			mappedPropertyNames.add( property.getName() );
		}
		if ( persistentClass.getIdentifierProperty() != null ) {
			mappedPropertyNames.add( persistentClass.getIdentifierProperty().getName() );
		}
		else if ( persistentClass instanceof RootClass rootClass
				&& rootClass.getIdentifier() instanceof Component compositeId ) {
			compositeId.getProperties().forEach( p -> mappedPropertyNames.add( p.getName() ) );
		}
		if ( persistentClass instanceof RootClass rootClass && rootClass.getVersion() != null ) {
			mappedPropertyNames.add( rootClass.getVersion().getName() );
		}

		try {
			final var javaClass = persistentClass.getMappedClass();
			if ( javaClass == null ) {
				return;
			}

			final boolean fieldAccess = "field".equals(
					hbmXmlBinding.getRoot().getDefaultAccess().toLowerCase( Locale.ROOT )
			);

			// For subclass entities, also mark all parent class properties as mapped
			// so we don't generate duplicate <transient/> for inherited properties
			if ( persistentClass.getSuperclass() != null ) {
				final var superClass = persistentClass.getSuperclass().getMappedClass();
				if ( superClass != null ) {
					final Set<String> parentPropertyNames = TransformationHelper.discoverAllPropertyNames(
							superClass, fieldAccess
					);
					mappedPropertyNames.addAll( parentPropertyNames );
				}
			}

			final Set<String> transientNames = TransformationHelper.discoverUnmappedPropertyNames(
					javaClass, mappedPropertyNames, fieldAccess
			);
			TransformationHelper.addTransients( transientNames, mappingEntity.getAttributes().getTransients() );
		}
		catch (Exception e) {
			// if we can't load the class, skip transient generation
		}
	}

	private void transferBaseEntityAttributes(
			EntityInfo hbmEntity,
			JaxbEntityImpl mappingEntity,
			EntityTypeInfo entityTypeInfo) {
		try {
			mappingEntity.setAttributes( new JaxbAttributesContainerImpl() );
			transferBaseAttributes(
					entityTypeInfo.getPersistentClass().getEntityName(),
					hbmEntity.getAttributes(),
					entityTypeInfo,
					mappingEntity.getAttributes()
			);
		}
		catch (Exception e) {
			throw new TransformationException( "Error processing entity attributes : " + entityTypeInfo.getPersistentClass().getEntityName(), e, origin() );
		}
	}

	private void transferBaseAttributes(
			String roleBase,
			List<?> hbmAttributeMappings,
			ManagedTypeInfo managedTypeInfo,
			JaxbAttributesContainer attributes) {
		for ( Object hbmAttributeMapping : hbmAttributeMappings ) {
			if ( hbmAttributeMapping instanceof JaxbHbmBasicAttributeType basic ) {
				try {
					final var propertyInfo = managedTypeInfo.propertyInfoMap().get( basic.getName() );
					attributes.getBasicAttributes().add( transformBasicAttribute( basic, propertyInfo ) );
				}
				catch (Exception e) {
					throw new TransformationException( "Error transforming <property/> : " + basic.getName(), e, origin() );
				}
			}
			else if ( hbmAttributeMapping instanceof JaxbHbmCompositeAttributeType hbmComponent ) {
				try {
					final String componentRole = roleBase + "." + hbmComponent.getName();
					final var componentTypeInfo = transformationState.getEmbeddableInfoByRole().get( componentRole );
					final var jaxbEmbeddable = componentHandler.applyEmbeddable(
							roleBase,
							hbmComponent,
							componentTypeInfo
					);
					final var embedded = componentHandler.transformEmbedded( jaxbEmbeddable, hbmComponent, componentTypeInfo );
					transferAccess(
							hbmComponent.getAccess(),
							embedded::setAccess,
							embedded::setAttributeAccessor
					);
					attributes.getEmbeddedAttributes().add( embedded );
				}
				catch (Exception e) {
					throw new TransformationException( "Error transforming <component/> : " + hbmComponent.getName(), e, origin() );
				}
			}
			else if ( hbmAttributeMapping instanceof JaxbHbmPropertiesType hbmProperties ) {
				// while we could simply "unwrap" the <properties/> itself and inline the attributes,
				// <properties/> is most often used to create a target for property-ref mappings - that
				// we could not support without a new sort of annotation - e.g.
				//
				// @interface PropertyGroup {
				// 		String name();
				//		String[] propertyNames();
				// }
				//
				// where the `name` could then be used for `@PropertyRef`
				handleUnsupported( "<properties/> mappings not supported for transformation [name=%s]", hbmProperties.getName() );
			}
			else if ( hbmAttributeMapping instanceof JaxbHbmDynamicComponentType dynamicComponentType) {
				final String name = dynamicComponentType.getName();
				handleUnsupported(
						"<dynamic-component/> mappings not supported for transformation [name=%s]",
						name
				);
			}
			else if ( hbmAttributeMapping instanceof JaxbHbmOneToOneType hbmOneToOne ) {
				try {
					final var propertyInfo = managedTypeInfo.propertyInfoMap().get( hbmOneToOne.getName() );
					transferOneToOne( hbmOneToOne, propertyInfo, attributes );
				}
				catch (Exception e) {
					throw new TransformationException( "Error transforming <one-to-one/> : " + hbmOneToOne.getName(), e, origin() );
				}
			}
			else if ( hbmAttributeMapping instanceof JaxbHbmManyToOneType hbmManyToOne ) {
				try {
					transferManyToOne( managedTypeInfo, attributes, hbmManyToOne );
				}
				catch (Exception e) {
					throw new TransformationException( "Error transforming <many-to-one/> : " + hbmManyToOne.getName(), e, origin() );
				}
			}
			else if ( hbmAttributeMapping instanceof JaxbHbmAnyAssociationType any ) {
				try {
					final var propertyInfo = managedTypeInfo.propertyInfoMap().get( any.getName() );
					attributes.getAnyMappingAttributes().add( transformAnyAttribute( any, propertyInfo ) );
				}
				catch (Exception e) {
					throw new TransformationException( "Error transforming <any/> : " + any.getName(), e, origin() );
				}
			}
			else if ( hbmAttributeMapping instanceof PluralAttributeInfo hbmCollection ) {
				final var propertyInfo = managedTypeInfo.propertyInfoMap().get( hbmCollection.getName() );
				if ( hbmCollection.getElement() != null || hbmCollection.getCompositeElement() != null ) {
					try {
						attributes.getElementCollectionAttributes().add( transformElementCollection( roleBase, hbmCollection, propertyInfo ) );
					}
					catch (Exception e) {
						throw new TransformationException( "Error transforming element-collection : " + hbmCollection.getName(), e, origin() );
					}
				}
				else if ( hbmCollection.getOneToMany() != null ) {
					try {
						attributes.getOneToManyAttributes().add( transformOneToMany( hbmCollection, propertyInfo ) );
					}
					catch (Exception e) {
						throw new TransformationException( "Error transforming one-to-many : " + hbmCollection.getName(), e, origin() );
					}
				}
				else if ( hbmCollection.getManyToMany() != null ) {
					try {
						if ( hbmCollection.getManyToMany().isUnique() ) {
							attributes.getOneToManyAttributes().add( transformManyToManyToOneToMany( hbmCollection, propertyInfo ) );
						}
						else {
							attributes.getManyToManyAttributes().add( transformManyToMany( hbmCollection, propertyInfo ) );
						}
					}
					catch (Exception e) {
						throw new TransformationException( "Error transforming many-to-many : " + hbmCollection.getName(), e, origin() );
					}
				}
				else if ( hbmCollection.getManyToAny() != null ) {
					try {
						attributes.getPluralAnyMappingAttributes().add( transformPluralAny( hbmCollection ) );
					}
					catch (Exception e) {
						throw new TransformationException( "Error transforming many-to-any : " + hbmCollection.getName(), e, origin() );
					}
				}
				else {
					throw new UnsupportedOperationException( "Unexpected node type - " + hbmCollection );
				}
			}
		}
	}

	private JaxbBasicImpl transformBasicAttribute(final JaxbHbmBasicAttributeType hbmProp, PropertyInfo propertyInfo) {
		final var basic = new JaxbBasicImpl();
		transferBasicAttribute( hbmProp, basic, propertyInfo );
		return basic;
	}

	private void transferBasicAttribute(
			JaxbHbmBasicAttributeType hbmProp,
			JaxbBasicImpl basic,
			PropertyInfo propertyInfo) {
		basic.setName( hbmProp.getName() );
		basic.setOptional( propertyInfo.bootModelProperty().isOptional() );
		basic.setFetch( FetchType.EAGER );
		transferAccess(
				hbmProp.getAccess() ,
				basic::setAccess,
				basic::setAttributeAccessor
		);
		basic.setOptimisticLock( hbmProp.isOptimisticLock() );

		basic.setGenerated( hbmProp.getGenerated() );

		applyBasicTypeMapping(
				(BasicValue) propertyInfo.bootModelProperty().getValue(),
				basic,
				hbmProp.getTypeAttribute(),
				hbmProp.getType(),
				basic::setEnumerated,
				basicValueConverter -> {
					if ( basicValueConverter instanceof AttributeConverter<?,?> jpaAttributeConverter ) {
						final var jaxbConvert = new JaxbConvertImpl();
						jaxbConvert.setConverter( jpaAttributeConverter.getClass().getName() );
						basic.setConvert( jaxbConvert );
					}
					else if ( basicValueConverter instanceof JpaAttributeConverter<?, ?> jpaAttributeConverter ) {
						final var jaxbConvert = new JaxbConvertImpl();
						jaxbConvert.setConverter( jpaAttributeConverter.getConverterJavaType().getTypeName() );
						basic.setConvert( jaxbConvert );
					}
				}
		);

		transferColumnsAndFormulas(
				propertyInfo,
				new ColumnAndFormulaSource() {
					@Override
					public String getColumnAttribute() {
						return hbmProp.getColumnAttribute();
					}

					@Override
					public String getFormulaAttribute() {
						return hbmProp.getFormulaAttribute();
					}

					@Override
					public List<Serializable> getColumnOrFormula() {
						return hbmProp.getColumnOrFormula();
					}

					@Override
					public SourceColumnAdapter wrap(Serializable column) {
						return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
					}
				},
				new ColumnAndFormulaTarget() {
					@Override
					public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
						return new TargetColumnAdapterJaxbColumn( columnDefaults );
					}

					@Override
					public void addColumn(TargetColumnAdapter column) {
						basic.setColumn( ( (TargetColumnAdapterJaxbColumn) column ).getTargetColumn() );
					}

					@Override
					public void addFormula(String formula) {
						basic.setFormula( formula );
					}
				},
				new ColumnDefaults() {
					@Override
					public Boolean isNullable() {
						final boolean optional = propertyInfo.bootModelProperty().isOptional();
						return propertyInfo.bootModelProperty().isOptional();
					}

					@Override
					public Integer getLength() {
						return hbmProp.getLength();
					}

					@Override
					public Integer getScale() {
						return isNotEmpty( hbmProp.getScale() )
								? Integer.parseInt( hbmProp.getScale() )
								: null;
					}

					@Override
					public Integer getPrecision() {
						return isNotEmpty( hbmProp.getPrecision() )
								? Integer.parseInt( hbmProp.getPrecision() )
								: null;
					}

					@Override
					public Boolean isUnique() {
						return hbmProp.isUnique();
					}

					@Override
					public Boolean isInsertable() {
						return hbmProp.isInsert();
					}

					@Override
					public Boolean isUpdatable() {
						return hbmProp.isUpdate();
					}
				},
				propertyInfo.tableName()
		);
	}

	private JaxbUserTypeImpl interpretBasicType(String typeName, JaxbHbmConfigParameterContainer typeLocalParams, JaxbHbmTypeDefinitionType typeDef) {
		assert isNotEmpty( typeName );

		final var typeNode = new JaxbUserTypeImpl();

		if ( typeDef == null ) {
			typeNode.setValue( typeName );
		}
		else {
			typeNode.setValue( typeDef.getClazz() );
			for ( var hbmParam : typeDef.getConfigParameters() ) {
				final var param = new JaxbConfigurationParameterImpl();
				param.setName( hbmParam.getName() );
				param.setValue( hbmParam.getValue() );
				typeNode.getParameters().add( param );
			}
		}

		if ( typeLocalParams != null ) {
			for ( var hbmParam : typeLocalParams.getConfigParameters() ) {
				final var param = new JaxbConfigurationParameterImpl();
				param.setName( hbmParam.getName() );
				param.setValue( hbmParam.getValue() );
				typeNode.getParameters().add( param );
			}
		}

		return typeNode;
	}


	private void transferOneToOne(JaxbHbmOneToOneType hbmOneToOne, PropertyInfo propertyInfo, JaxbAttributesContainer attributes) {
		if ( isNotEmpty( hbmOneToOne.getPropertyRef() )
				&& hbmOneToOne.getFormula().isEmpty()
				&& propertyInfo.bootModelProperty().getValue() instanceof OneToOne oneToOneValue
				&& !isPropertyRefBackReference( hbmOneToOne, propertyInfo ) ) {
			attributes.getManyToOneAttributes()
					.add( transformOneToOneAsManyToOne( hbmOneToOne, oneToOneValue, propertyInfo ) );
			return;
		}

		final var oneToOne = new JaxbOneToOneImpl();
		transferAccess(
				hbmOneToOne.getAccess(),
				oneToOne::setAccess,
				oneToOne::setAttributeAccessor
		);
		oneToOne.setOptional( propertyInfo.bootModelProperty().isOptional() );
		oneToOne.setCascade( convertCascadeType( hbmOneToOne.getCascade() ) );
		oneToOne.setOrphanRemoval( isOrphanRemoval( hbmOneToOne.getCascade() ) );
		if ( isNotEmpty( hbmOneToOne.getPropertyRef() ) ) {
			if ( isPropertyRefBackReference( hbmOneToOne, propertyInfo ) ) {
				oneToOne.setMappedBy( hbmOneToOne.getPropertyRef() );
			}
			else {
				oneToOne.setPropertyRef( new JaxbPropertyRefImpl() );
				oneToOne.getPropertyRef().setName( hbmOneToOne.getPropertyRef() );
			}
		}
		else {
			// For bidirectional one-to-one without property-ref, check if:
			// 1. The boot model resolved a mapped-by (e.g. property-ref on the other side)
			// 2. The FK direction is TO_PARENT (meaning the other side owns the FK via constrained="true")
			final Value value = propertyInfo.bootModelProperty().getValue();
			if ( value instanceof OneToOne oneToOneValue ) {
				if ( isNotEmpty( oneToOneValue.getMappedByProperty() ) ) {
					oneToOne.setMappedBy( oneToOneValue.getMappedByProperty() );
				}
				else if ( oneToOneValue.getForeignKeyType() == ForeignKeyDirection.TO_PARENT ) {
					final String mappedBy = findConstrainedOneToOnePropertyName(
							oneToOneValue.getReferencedEntityName(),
							propertyInfo.bootModelProperty().getPersistentClass().getEntityName()
					);
					if ( mappedBy != null ) {
						oneToOne.setMappedBy( mappedBy );
					}
				}
			}
		}
		final var foreignKey = new JaxbForeignKeyImpl();
		foreignKey.setName( hbmOneToOne.getForeignKey() );
		if ( oneToOne.getMappedBy() == null
				&& hbmOneToOne.getFormula().isEmpty()
				&& propertyInfo.bootModelProperty().getValue() instanceof OneToOne ) {
			// a join on the primary key, which cannot be combined with <foreign-key/>
			oneToOne.getPrimaryKeyJoinColumn().add( new JaxbPrimaryKeyJoinColumnImpl() );
			oneToOne.setPrimaryKeyForeignKey( foreignKey );
			if ( hbmOneToOne.getOnDelete() == JaxbHbmOnDeleteEnum.CASCADE ) {
				oneToOne.setOnDelete( OnDeleteAction.CASCADE );
			}
		}
		else {
			oneToOne.setForeignKey( foreignKey );
		}
		for ( String formula : hbmOneToOne.getFormula() ) {
			oneToOne.getJoinColumnOrJoinFormula().add( formula );
		}
		oneToOne.setName( hbmOneToOne.getName() );
		oneToOne.setTargetEntity( determineOneToOneTargetEntityName( hbmOneToOne, propertyInfo ) );

		transferFetchable( hbmOneToOne.getLazy(), hbmOneToOne.getFetch(), hbmOneToOne.getOuterJoin(), hbmOneToOne.isConstrained(), oneToOne );

		attributes.getOneToOneAttributes().add( oneToOne );
	}

	/**
	 * Transforms a {@code <one-to-one/>} with a {@code property-ref} which is not an
	 * association back to its owner. It joins the primary key of its owner to a unique
	 * key of the target, that is, the primary key columns hold a foreign key, and so it
	 * is a many-to-one with read-only join columns.
	 */
	private JaxbManyToOneImpl transformOneToOneAsManyToOne(
			JaxbHbmOneToOneType hbmOneToOne,
			OneToOne oneToOneValue,
			PropertyInfo propertyInfo) {
		if ( isOrphanRemoval( hbmOneToOne.getCascade() ) ) {
			handleUnsupported(
					"Orphan removal is not supported for <one-to-one/> '%s' with a property-ref which is not an association (%s)",
					hbmOneToOne.getName(),
					origin()
			);
		}

		final var manyToOne = new JaxbManyToOneImpl();
		manyToOne.setName( hbmOneToOne.getName() );
		manyToOne.setTargetEntity( determineOneToOneTargetEntityName( hbmOneToOne, propertyInfo ) );
		manyToOne.setOptional( propertyInfo.bootModelProperty().isOptional() );
		transferAccess(
				hbmOneToOne.getAccess(),
				manyToOne::setAccess,
				manyToOne::setAttributeAccessor
		);
		manyToOne.setCascade( convertCascadeType( hbmOneToOne.getCascade() ) );
		transferFetchable( hbmOneToOne.getLazy(), hbmOneToOne.getFetch(), hbmOneToOne.getOuterJoin(), hbmOneToOne.isConstrained(), manyToOne );

		for ( var column : oneToOneValue.getConstraintColumns() ) {
			final var joinColumn = new JaxbJoinColumnImpl();
			joinColumn.setName( column.getQuotedName() );
			joinColumn.setInsertable( false );
			joinColumn.setUpdatable( false );
			manyToOne.getJoinColumnOrJoinFormula().add( joinColumn );
		}
		final var propertyRef = new JaxbPropertyRefImpl();
		propertyRef.setName( hbmOneToOne.getPropertyRef() );
		manyToOne.setPropertyRef( propertyRef );

		if ( hbmOneToOne.isConstrained() ) {
			manyToOne.setForeignKey( transformForeignKey( hbmOneToOne.getForeignKey() ) );
			if ( hbmOneToOne.getOnDelete() == JaxbHbmOnDeleteEnum.CASCADE ) {
				manyToOne.setOnDelete( OnDeleteAction.CASCADE );
			}
		}
		else {
			// there need not be a matching row of the target
			manyToOne.setNotFound( NotFoundAction.IGNORE );
		}
		return manyToOne;
	}

	/**
	 * Determines the name of the entity targeted by a {@code <one-to-one/>} association.
	 * <p>
	 * The target is normally given explicitly, either via {@code entity-name}, which names
	 * the entity directly, or via {@code class}, which names the Java class and therefore
	 * needs qualifying with the mapping's default package. When neither attribute is
	 * present, as is legal in hbm.xml, the target has to be inferred from the boot model,
	 * which resolved it from the Java member type while processing the hbm.xml mapping.
	 *
	 * @throws MappingException if the target entity cannot be determined
	 */
	private String determineOneToOneTargetEntityName(JaxbHbmOneToOneType hbmOneToOne, PropertyInfo propertyInfo) {
		if ( isNotEmpty( hbmOneToOne.getEntityName() ) ) {
			return hbmOneToOne.getEntityName();
		}
		if ( isNotEmpty( hbmOneToOne.getClazz() ) ) {
			return StringHelper.qualifyConditionallyIfNot(
					hbmXmlBinding.getRoot().getPackage(),
					hbmOneToOne.getClazz()
			);
		}
		// Neither attribute given -- fall back to the association target resolved by the boot
		// model, which is any ToOne, not just a OneToOne.
		final Value value = propertyInfo.bootModelProperty().getValue();
		if ( value instanceof ToOne toOne && isNotEmpty( toOne.getReferencedEntityName() ) ) {
			return toOne.getReferencedEntityName();
		}
		throw new MappingException(
				String.format(
						Locale.ROOT,
						"Unable to determine the target entity of <one-to-one/> '%s': neither the 'entity-name' nor the 'class' attribute was given, and the target could not be inferred from the mapped member type",
						hbmOneToOne.getName()
				),
				origin()
		);
	}

	private boolean isPropertyRefBackReference(JaxbHbmOneToOneType hbmOneToOne, PropertyInfo propertyInfo) {
		final String targetEntityName = determineOneToOneTargetEntityName( hbmOneToOne, propertyInfo );
		final var targetEntityInfo = transformationState.getEntityInfoByName().get( targetEntityName );
		if ( targetEntityInfo == null ) {
			return false;
		}
		final var refPropertyInfo = targetEntityInfo.propertyInfoMap().get( hbmOneToOne.getPropertyRef() );
		if ( refPropertyInfo == null ) {
			return false;
		}
		final Value refValue = refPropertyInfo.bootModelProperty().getValue();
		if ( !( refValue instanceof ToOne refToOne ) ) {
			return false;
		}
		final String declaringEntityName = propertyInfo.bootModelProperty().getPersistentClass().getEntityName();
		return declaringEntityName.equals( refToOne.getReferencedEntityName() );
	}

	private String findConstrainedOneToOnePropertyName(String targetEntityName, String ownerEntityName) {
		final var targetEntityInfo = transformationState.getEntityInfoByName().get( targetEntityName );
		if ( targetEntityInfo == null ) {
			return null;
		}
		for ( Property prop : targetEntityInfo.getPersistentClass().getPropertyClosure() ) {
			if ( prop.getValue() instanceof OneToOne oto
					&& oto.isConstrained()
					&& ownerEntityName.equals( oto.getReferencedEntityName() ) ) {
				return prop.getName();
			}
		}
		return null;
	}

	/**
	 * Resolve the columns targeted by a {@code property-ref}, which names a property of the
	 * entity the foreign key points at. Unlike {@code <many-to-one/>}, a collection has no
	 * {@code property-ref} construct in {@code mapping.xml}, so the reference has to be
	 * expanded into {@code referenced-column-name} on each generated {@code <join-column/>}.
	 *
	 * @return the referenced column names, or {@code null} when they cannot be determined
	 */
	private List<String> resolvePropertyRefColumnNames(
			String propertyRef,
			ManagedTypeInfo referencedEntityInfo) {
		if ( !isNotEmpty( propertyRef ) || referencedEntityInfo == null ) {
			return null;
		}
		final var refPropertyInfo = referencedEntityInfo.propertyInfoMap().get( propertyRef );
		if ( refPropertyInfo == null ) {
			return null;
		}
		final Value refValue = refPropertyInfo.bootModelProperty().getValue();
		if ( !( refValue instanceof SimpleValue ) ) {
			// a `property-ref` naming an association would target the referenced entity's
			// key rather than this property's own columns
			return null;
		}
		final List<String> columnNames = new ArrayList<>();
		for ( Selectable selectable : refValue.getSelectables() ) {
			if ( !( selectable instanceof Column column ) ) {
				return null;
			}
			columnNames.add( column.getName() );
		}
		return columnNames.isEmpty() ? null : columnNames;
	}

	/**
	 * Applies a {@code property-ref} to the given {@code <join-column/>}s, matching the
	 * referenced columns positionally.
	 */
	private void applyReferencedColumnNames(
			String propertyRef,
			ManagedTypeInfo referencedEntityInfo,
			List<JaxbJoinColumnImpl> joinColumns,
			String description) {
		final List<String> referencedColumnNames =
				resolvePropertyRefColumnNames( propertyRef, referencedEntityInfo );
		if ( referencedColumnNames == null || referencedColumnNames.size() != joinColumns.size() ) {
			handleUnsupportedContent(
					"property-ref=" + propertyRef + " for " + description +
							" could not be resolved to matching referenced columns; " +
							"transformed <join-column/> will need manual adjustment of referenced-column-name"
			);
			return;
		}
		for ( int i = 0; i < joinColumns.size(); i++ ) {
			joinColumns.get( i ).setReferencedColumnName( referencedColumnNames.get( i ) );
		}
	}

	private ManagedTypeInfo ownerEntityInfo(PropertyInfo propertyInfo) {
		if ( propertyInfo == null ) {
			return null;
		}
		return transformationState.getEntityInfoByName()
				.get( propertyInfo.bootModelProperty().getPersistentClass().getEntityName() );
	}

	private void transferManyToOne(
			ManagedTypeInfo managedTypeInfo,
			JaxbAttributesContainer attributes,
			JaxbHbmManyToOneType hbmManyToOne) {
		final var propertyInfo = managedTypeInfo.propertyInfoMap().get( hbmManyToOne.getName() );

		// Check if this many-to-one should be treated as one-to-one
		// (i.e., unique="true" with orphan-removal cascade)
		if ( Boolean.TRUE.equals( hbmManyToOne.isUnique() ) && isOrphanRemoval( hbmManyToOne.getCascade() ) ) {
			// Convert to one-to-one instead
			attributes.getOneToOneAttributes().add( transformManyToOneAsOneToOne( hbmManyToOne, propertyInfo ) );
		}
		else {
			attributes.getManyToOneAttributes().add( transformManyToOne( hbmManyToOne, propertyInfo ) );
		}
	}

	private JaxbManyToOneImpl transformManyToOne(JaxbHbmManyToOneType hbmNode, PropertyInfo propertyInfo) {
		final var jaxbManyToOne = new JaxbManyToOneImpl();
		jaxbManyToOne.setName( hbmNode.getName() );
		jaxbManyToOne.setOptional( propertyInfo.bootModelProperty().isOptional() );
		if ( isNotEmpty( hbmNode.getEntityName() ) ) {
			jaxbManyToOne.setTargetEntity( hbmNode.getEntityName() );
		}
		else {
			jaxbManyToOne.setTargetEntity( hbmNode.getClazz() );
		}
		transferFetchable( hbmNode.getLazy(), hbmNode.getFetch(), hbmNode.getOuterJoin(), null, jaxbManyToOne );

		transferAccess(
				hbmNode.getAccess(),
				jaxbManyToOne::setAccess,
				jaxbManyToOne::setAttributeAccessor
		);
		jaxbManyToOne.setCascade( convertCascadeType( hbmNode.getCascade() ) );

		final var manyToOneProperty = propertyInfo.bootModelProperty();
		final var manyToOne = (ManyToOne) manyToOneProperty.getValue();
		if ( isNotEmpty( hbmNode.getPropertyRef() ) ) {
			final JaxbPropertyRefImpl propertyRef = new JaxbPropertyRefImpl();
			propertyRef.setName( hbmNode.getPropertyRef() );
			jaxbManyToOne.setPropertyRef( propertyRef );
		}
		else {
			transferColumnsAndFormulas(
					manyToOne,
					new ColumnAndFormulaTarget() {
						@Override
						public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
							return new TargetColumnAdapterJaxbJoinColumn( columnDefaults );
						}

						@Override
						public void addColumn(TargetColumnAdapter column) {
							jaxbManyToOne.getJoinColumnOrJoinFormula()
									.add( ((TargetColumnAdapterJaxbJoinColumn) column).getTargetColumn() );
						}

						@Override
						public void addFormula(String formula) {
							jaxbManyToOne.getJoinColumnOrJoinFormula().add( formula );
						}
					},
					new ColumnDefaultsProperty( manyToOneProperty ),
					propertyInfo.tableName()
			);
		}

		jaxbManyToOne.setForeignKey( transformForeignKey( hbmNode.getForeignKey() ) );

		if ( hbmNode.getOnDelete() == JaxbHbmOnDeleteEnum.CASCADE ) {
			jaxbManyToOne.setOnDelete( OnDeleteAction.CASCADE );
		}

		if ( hbmNode.getNotFound() != null ) {
			jaxbManyToOne.setNotFound( interpretNotFoundAction( hbmNode.getNotFound() ) );
		}

		return jaxbManyToOne;
	}

	/**
	 * Transforms a many-to-one with unique="true" and orphan-removal cascade into a one-to-one.
	 * This handles the semantic equivalence where a unique many-to-one with orphan removal
	 * is effectively a one-to-one relationship.
	 */
	private JaxbOneToOneImpl transformManyToOneAsOneToOne(JaxbHbmManyToOneType hbmManyToOne, PropertyInfo propertyInfo) {
		final var oneToOne = new JaxbOneToOneImpl();

		oneToOne.setName( hbmManyToOne.getName() );
		oneToOne.setOptional( propertyInfo.bootModelProperty().isOptional() );

		if ( isNotEmpty( hbmManyToOne.getEntityName() ) ) {
			oneToOne.setTargetEntity( hbmManyToOne.getEntityName() );
		}
		else {
			oneToOne.setTargetEntity( hbmManyToOne.getClazz() );
		}

		transferAccess(
				hbmManyToOne.getAccess(),
				oneToOne::setAccess,
				oneToOne::setAttributeAccessor
		);

		oneToOne.setCascade( convertCascadeType( hbmManyToOne.getCascade() ) );
		oneToOne.setOrphanRemoval( isOrphanRemoval( hbmManyToOne.getCascade() ) );

		transferFetchable( hbmManyToOne.getLazy(), hbmManyToOne.getFetch(), hbmManyToOne.getOuterJoin(), true, oneToOne );

		// Handle property-ref (for the inverse side of bidirectional one-to-one)
		if ( isNotEmpty( hbmManyToOne.getPropertyRef() ) ) {
			final JaxbPropertyRefImpl propertyRef = new JaxbPropertyRefImpl();
			propertyRef.setName( hbmManyToOne.getPropertyRef() );
			oneToOne.setPropertyRef( propertyRef );
		}
		else {
			// Transfer join columns for the owning side
			final var manyToOneProperty = propertyInfo.bootModelProperty();
			final var manyToOne = (ManyToOne) manyToOneProperty.getValue();
			transferColumnsAndFormulas(
					manyToOne,
					new ColumnAndFormulaTarget() {
						@Override
						public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
							return new TargetColumnAdapterJaxbJoinColumn( columnDefaults );
						}

						@Override
						public void addColumn(TargetColumnAdapter column) {
							oneToOne.getJoinColumnOrJoinFormula()
									.add( ((TargetColumnAdapterJaxbJoinColumn) column).getTargetColumn() );
						}

						@Override
						public void addFormula(String formula) {
							oneToOne.getJoinColumnOrJoinFormula().add( formula );
						}
					},
					new ColumnDefaultsProperty( manyToOneProperty ),
					propertyInfo.tableName()
			);
		}

		oneToOne.setForeignKey( new JaxbForeignKeyImpl() );
		oneToOne.getForeignKey().setName( hbmManyToOne.getForeignKey() );

		return oneToOne;
	}

	private NotFoundAction interpretNotFoundAction(JaxbHbmNotFoundEnum hbmNotFound) {
		return switch ( hbmNotFound ) {
			case EXCEPTION -> NotFoundAction.EXCEPTION;
			case IGNORE -> NotFoundAction.IGNORE;
		};
	}

	private OnDeleteAction interpretOnDeleteAction(JaxbHbmOnDeleteEnum hbmOnDelete) {
		if ( hbmOnDelete == null ) {
			return null;
		}
		return switch ( hbmOnDelete ) {
			case CASCADE -> OnDeleteAction.CASCADE;
			case NOACTION -> OnDeleteAction.NO_ACTION;
		};
	}


	private JaxbAnyMappingImpl transformAnyAttribute(JaxbHbmAnyAssociationType source, PropertyInfo propertyInfo) {
		final var target = new JaxbAnyMappingImpl();

		target.setName( source.getName() );
		transferAccess(
				source.getAccess(),
				target::setAccess,
				target::setAttributeAccessor
		);
		target.setOptimisticLock( source.isOptimisticLock() );
		target.setOptional( propertyInfo.bootModelProperty().isOptional() );

		// todo : cascade
		// todo : discriminator column
		// todo : key column

		target.setDiscriminator( new JaxbAnyMappingDiscriminatorImpl() );
		source.getMetaValue().forEach( (sourceMapping) -> {
			final var mapping = new JaxbAnyDiscriminatorValueMappingImpl();
			mapping.setDiscriminatorValue( sourceMapping.getValue() );
			mapping.setCorrespondingEntityName( sourceMapping.getClazz() );
			target.getDiscriminator().getValueMappings().add( mapping );
		} );

		target.setKey( new JaxbAnyMappingKeyImpl() );

		return target;
	}

	private JaxbElementCollectionImpl transformElementCollection(
			String roleBase,
			PluralAttributeInfo source,
			PropertyInfo propertyInfo) {
		final var target = new JaxbElementCollectionImpl();
		transferCollectionCommonInfo( source, target, propertyInfo );
		transferCollectionTable( source, target, propertyInfo );

		if ( source.getElement() != null ) {
			transferElementInfo( source.getElement(), propertyInfo, target );
		}
		else {
			target.setTargetClass( source.getCompositeElement().getClazz() );
			transferElementInfo( roleBase, source, source.getCompositeElement(), target );
		}

		if ( isNotEmpty( source.getWhere() ) ) {
			target.setSqlRestriction( source.getWhere() );
		}

		return target;
	}

	private void transferCollectionTable(
			final PluralAttributeInfo source,
			final JaxbElementCollectionImpl target,
			final PropertyInfo propertyInfo) {
		target.setCollectionTable( new JaxbCollectionTableImpl() );

		final var collectionTable = target.getCollectionTable();
		if ( isNotEmpty( source.getTable() ) ) {
			collectionTable.setName( source.getTable() );
			collectionTable.setCatalog( source.getCatalog() );
			collectionTable.setSchema( source.getSchema() );
		}
		final var key = source.getKey();
		if ( key != null ) {
			// Transfer on-delete from key to element-collection
			final OnDeleteAction onDeleteAction = interpretOnDeleteAction( key.getOnDelete() );
			if ( onDeleteAction != null && onDeleteAction != OnDeleteAction.NO_ACTION ) {
				target.setOnDelete( onDeleteAction );
			}
			collectionTable.setForeignKeys( transformForeignKey( key.getForeignKey() ) );
			transferColumnsAndFormulas(
					null,
					new ColumnAndFormulaSource() {
						@Override
						public String getColumnAttribute() {
							return key.getColumnAttribute();
						}

						@Override
						public String getFormulaAttribute() {
							return null;
						}

						@Override
						public List<Serializable> getColumnOrFormula() {
							return new ArrayList<>( key.getColumn() );
						}

						@Override
						public SourceColumnAdapter wrap(Serializable column) {
							return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
						}
					},
					new ColumnAndFormulaTarget() {
						@Override
						public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
							return new TargetColumnAdapterJaxbJoinColumn( columnDefaults );
						}

						@Override
						public void addColumn(TargetColumnAdapter column) {
							collectionTable.getJoinColumns()
									.add( ( (TargetColumnAdapterJaxbJoinColumn) column ).getTargetColumn() );
						}

						@Override
						public void addFormula(String formula) {
							handleUnsupportedContent(
									"formula as part of element-collection key is not supported for transformation; skipping"
							);
						}
					},
					new ColumnDefaultsCollectionKeyImpl( key ),
//					source.getTable()
					null

			);

			if ( isNotEmpty( key.getPropertyRef() ) ) {
				applyReferencedColumnNames(
						key.getPropertyRef(),
						ownerEntityInfo( propertyInfo ),
						collectionTable.getJoinColumns(),
						"collection <key/> (name=" + source.getName() + ")"
				);
			}
		}
	}


	private void transferCollectionCommonInfo(PluralAttributeInfo source, JaxbPluralAttribute target, PropertyInfo propertyInfo) {
		target.setName( source.getName() );
		transferAccess(
				source.getAccess(),
				target::setAccess,
				target::setAttributeAccessor
		);
		final var fetchMode = convert( source.getFetch(), source.getOuterJoin() );
		final var fetchType = convert( source.getLazy() );
		// In hbm.xml, fetch="join" and lazy="true" are independent: the collection stays lazy
		// and uses join fetching only when initialized. In orm.xml, fetch-mode="JOIN" maps to
		// @Fetch(FetchMode.JOIN) which forces eager loading (CollectionBinder overrides lazy to
		// false for JOIN). Since a lazy collection uses a separate SELECT regardless of fetch
		// style, we drop fetch-mode="JOIN" for lazy collections to preserve the lazy semantics.
		if ( fetchMode != JaxbPluralFetchModeImpl.JOIN || fetchType != FetchType.LAZY ) {
			target.setFetchMode( fetchMode );
		}
		target.setFetch( fetchType );
		target.setOptimisticLock( source.isOptimisticLock() );
		target.setMutable( source.isMutable() );
		TransformationHelper.transfer( source::getBatchSize, target::setBatchSize );

		if ( isNotEmpty( source.getCollectionType() ) ) {
			final var jaxbCollectionUserType = new JaxbCollectionUserTypeImpl();
			target.setCollectionType( jaxbCollectionUserType );
			// resolve typedef alias to the actual implementation class and transfer parameters
			final var typeDef = transformationState.getTypeDefMap().get( source.getCollectionType() );
			if ( typeDef != null ) {
				jaxbCollectionUserType.setType( typeDef.getClazz() );
				for ( var param : typeDef.getConfigParameters() ) {
					final var jaxbParam = new JaxbConfigurationParameterImpl();
					jaxbParam.setName( param.getName() );
					jaxbParam.setValue( param.getValue() );
					jaxbCollectionUserType.getParameters().add( jaxbParam );
				}
			}
			else {
				jaxbCollectionUserType.setType( source.getCollectionType() );
			}
		}

		if ( source instanceof JaxbHbmSetType set ) {
			transferSort( set.getSort(), target );
			target.setOrderBy( set.getOrderBy() );
			target.setClassification( LimitedCollectionClassification.SET );
		}
		else if ( source instanceof JaxbHbmMapType map ) {
			transferSort( map.getSort(), target );
			target.setOrderBy( map.getOrderBy() );

			transferMapKey( map, target, propertyInfo );
			target.setClassification( LimitedCollectionClassification.MAP );
		}
		else if ( source instanceof JaxbHbmIdBagCollectionType idBag ) {
			// Do not set classification to BAG — the presence of <collection-id> on
			// the target will cause CollectionBinder to classify it as ID_BAG.
			// Setting BAG explicitly would bypass the CollectionId annotation check.
			transferCollectionId( idBag, target );
			target.setOrderBy( idBag.getOrderBy() );
		}
		else if ( source instanceof JaxbHbmBagCollectionType bag ) {
			target.setClassification( LimitedCollectionClassification.BAG );
			target.setOrderBy( bag.getOrderBy() );
		}
		else if ( source instanceof JaxbHbmListType listType ) {
			transferListIndex(
					listType.getIndex(),
					listType.getListIndex(),
					target
			);
			target.setClassification( LimitedCollectionClassification.LIST );
		}
		else if ( source instanceof JaxbHbmArrayType arrayType ) {
			transferListIndex(
					arrayType.getIndex(),
					arrayType.getListIndex(),
					target
			);
			target.setClassification( LimitedCollectionClassification.LIST );
		}
		else if ( source instanceof JaxbHbmPrimitiveArrayType primitiveArrayType ) {
			transferListIndex(
					primitiveArrayType.getIndex(),
					primitiveArrayType.getListIndex(),
					target
			);
			target.setClassification( LimitedCollectionClassification.LIST );
		}

		transferCollectionLoader( source, target );
	}

	private void transferEntityLoader(EntityInfo hbmClass, JaxbEntityImpl mappingEntity) {
		final var loader = hbmClass.getLoader();
		if ( loader == null || isEmpty( loader.getQueryRef() ) ) {
			return;
		}
		final String queryRef = loader.getQueryRef();

		final var nativeQuery = findNamedNativeQuery( queryRef );
		if ( nativeQuery != null ) {
			mappingEntity.setSqlSelect( toSqlSelect( nativeQuery, queryRef ) );
			return;
		}

		final var hqlQuery = findNamedHqlQuery( queryRef );
		if ( hqlQuery != null ) {
			mappingEntity.setHqlSelect( extractQueryText( hqlQuery.getContent() ) );
			return;
		}

		handleUnsupported(
				"Entity <loader query-ref=\"%s\"> could not be resolved to a named query",
				queryRef
		);
	}

	private void transferCollectionLoader(PluralAttributeInfo source, JaxbPluralAttribute target) {
		final var loader = source.getLoader();
		if ( loader == null || isEmpty( loader.getQueryRef() ) ) {
			return;
		}
		final String queryRef = loader.getQueryRef();

		final var nativeQuery = findNamedNativeQuery( queryRef );
		if ( nativeQuery != null ) {
			target.setSqlSelect( toSqlSelect( nativeQuery, queryRef ) );
			return;
		}

		final var hqlQuery = findNamedHqlQuery( queryRef );
		if ( hqlQuery != null ) {
			target.setHqlSelect( extractQueryText( hqlQuery.getContent() ) );
			return;
		}

		handleUnsupported(
				"Collection <loader query-ref=\"%s\"> could not be resolved to a named query",
				queryRef
		);
	}

	private JaxbHbmNamedNativeQueryType findNamedNativeQuery(String queryName) {
		for ( var hbmQuery : hbmXmlBinding.getRoot().getSqlQuery() ) {
			if ( queryName.equals( hbmQuery.getName() ) ) {
				return hbmQuery;
			}
		}
		return null;
	}

	private JaxbHbmNamedQueryType findNamedHqlQuery(String queryName) {
		for ( var hbmQuery : hbmXmlBinding.getRoot().getQuery() ) {
			if ( queryName.equals( hbmQuery.getName() ) ) {
				return hbmQuery;
			}
		}
		return null;
	}

	private JaxbSqlSelectImpl toSqlSelect(JaxbHbmNamedNativeQueryType nativeQuery, String queryRef) {
		final var sqlSelect = new JaxbSqlSelectImpl();
		JaxbHbmNativeQueryCollectionLoadReturnType collectionLoadReturn = null;

		for ( Object content : nativeQuery.getContent() ) {
			if ( content instanceof String sql ) {
				final String trimmed = sql.trim();
				if ( !trimmed.isEmpty() ) {
					sqlSelect.setSql( trimmed );
				}
			}
			else if ( content instanceof JAXBElement<?> element ) {
				if ( element.getValue() instanceof JaxbHbmSynchronizeType hbmSynchronize ) {
					final var synchronize = new JaxbSynchronizedTableImpl();
					synchronize.setTable( hbmSynchronize.getTable() );
					sqlSelect.getSynchronize().add( synchronize );
				}
				else if ( element.getValue() instanceof JaxbHbmNativeQueryCollectionLoadReturnType loadReturn ) {
					collectionLoadReturn = loadReturn;
				}
			}
		}

		// If this is a collection loader query, create an implicit result-set-mapping
		if ( collectionLoadReturn != null ) {
			final String implicitResultSetMappingName = queryRef + "-collectionLoader-implicitResultSetMapping";
			final var resultSetMapping = createCollectionLoaderResultSetMapping(
					implicitResultSetMappingName,
					collectionLoadReturn
			);
			mappingXmlBinding.getRoot().getSqlResultSetMappings().add( resultSetMapping );
			sqlSelect.setResultSetMapping( resultSetMapping );
		}

		return sqlSelect;
	}

	private JaxbSqlResultSetMappingImpl createCollectionLoaderResultSetMapping(
			String mappingName,
			JaxbHbmNativeQueryCollectionLoadReturnType collectionLoadReturn) {
		final var resultSetMapping = new JaxbSqlResultSetMappingImpl();
		resultSetMapping.setName( mappingName );

		// Extract the entity class from the role (e.g., "Owner.employments" -> "Employment")
		// The role format is "EntityName.collectionProperty"
		final String role = collectionLoadReturn.getRole();
		final String entityClassName = extractCollectionElementType( role );

		// Create an entity-result for the collection element
		final var entityResult = new JaxbEntityResultImpl();
		entityResult.setEntityClass( getFullyQualifiedClassName( entityClassName ) );

		// Transfer lock mode if specified
		if ( collectionLoadReturn.getLockMode() != null ) {
			entityResult.setLockMode(
				LockModeConverter.convertToLockModeType( collectionLoadReturn.getLockMode() )
			);
		}

		// Transfer field results if any
		for ( var propertyReturn : collectionLoadReturn.getReturnProperty() ) {
			final var field = new JaxbFieldResultImpl();
			field.setName( propertyReturn.getName() );
			if ( !isEmpty( propertyReturn.getColumn() ) ) {
				field.setColumn( propertyReturn.getColumn() );
			}
			entityResult.getFieldResult().add( field );
		}

		resultSetMapping.getEntityResult().add( entityResult );
		return resultSetMapping;
	}

	private String extractCollectionElementType(String role) {
		// The role is in format "OwnerEntityName.collectionPropertyName"
		// We need to find the collection's element type from the boot model
		final int dotIndex = role.lastIndexOf( '.' );
		if ( dotIndex == -1 ) {
			handleUnsupported(
				"Invalid collection role format: %s. Expected 'EntityName.propertyName'",
				role
			);
			return null;
		}

		final String ownerEntityName = role.substring( 0, dotIndex );
		final String propertyName = role.substring( dotIndex + 1 );

		// Look up the entity in the transformation state
		final var entityInfo = transformationState.getEntityInfoByName().get(
			getFullyQualifiedClassName( ownerEntityName )
		);

		if ( entityInfo == null ) {
			handleUnsupported(
				"Could not find entity info for collection role: %s",
				role
			);
			return null;
		}

		// Get the collection property from the boot model
		final var bootEntity = entityInfo.getPersistentClass();
		try {
			final var property = bootEntity.getProperty( propertyName );
			if ( property.getValue() instanceof org.hibernate.mapping.Collection collection ) {
				final var elementValue = collection.getElement();
				if ( elementValue instanceof org.hibernate.mapping.OneToMany oneToMany ) {
					return oneToMany.getReferencedEntityName();
				}
				else if ( elementValue instanceof org.hibernate.mapping.ManyToOne manyToOne ) {
					return manyToOne.getReferencedEntityName();
				}
			}
		}
		catch ( Exception e ) {
			handleUnsupported(
				"Could not determine element type for collection role: %s - %s",
				role,
				e.getMessage()
			);
		}

		return null;
	}

	private static String extractQueryText(List<?> content) {
		for ( Object element : content ) {
			if ( element instanceof String queryText ) {
				final String trimmed = queryText.trim();
				if ( !trimmed.isEmpty() ) {
					return trimmed;
				}
			}
		}
		return null;
	}

	private void transferCollectionId(JaxbHbmIdBagCollectionType idBag, JaxbPluralAttribute target) {
		final var hbmCollectionId = idBag.getCollectionId();
		if ( hbmCollectionId == null ) {
			return;
		}

		final var collectionId = new JaxbCollectionIdImpl();

		final var column = new JaxbColumnImpl();
		column.setName( hbmCollectionId.getColumnAttribute() );
		if ( hbmCollectionId.getLength() != null ) {
			column.setLength( hbmCollectionId.getLength() );
		}
		collectionId.setColumn( column );

		final var hbmGenerator = hbmCollectionId.getGenerator();
		if ( hbmGenerator != null ) {
			final var generatedValue = new JaxbGeneratedValueImpl();

			if ( !hbmGenerator.getConfigParameters().isEmpty() ) {
				final var generatorName = target.getName() + "-collection-id-generator";
				generatedValue.setGenerator( generatorName );
				mappingXmlBinding.getRoot().getGenericGenerators()
						.add( toGenericIdGenerator( generatorName, hbmGenerator ) );
			}
			else {
				generatedValue.setGenerator( hbmGenerator.getClazz() );
			}

			collectionId.setGenerator( generatedValue );
		}

		final String hbmType = hbmCollectionId.getType();
		if ( isNotEmpty( hbmType ) ) {
			collectionId.setTarget( Character.toUpperCase( hbmType.charAt( 0 ) ) + hbmType.substring( 1 ) );
		}

		target.setCollectionId( collectionId );
	}

	private void transferSort(String sort, JaxbPluralAttribute target) {
		if ( isNotEmpty( sort ) && !"unsorted".equals( sort ) ) {
			if ( "natural".equals( sort ) ) {
				target.setSortNatural( new JaxbPluralAnyMappingImpl.JaxbSortNaturalImpl() );
			}
			else {
				target.setSort( sort );
			}
		}
	}

	private FetchType convert(JaxbHbmLazyWithExtraEnum lazy) {
		return lazy == null
			|| lazy == JaxbHbmLazyWithExtraEnum.TRUE
				? FetchType.LAZY
				: FetchType.EAGER;
	}

	private void transferListIndex(
			JaxbHbmIndexType index,
			JaxbHbmListIndexType listIndex,
			JaxbPluralAttribute target) {
		final var orderColumn = new JaxbOrderColumnImpl();
		target.setOrderColumn( orderColumn );

		if ( index != null ) {
			// <index/> (legacy form) has no `base` attribute - it is always 0-based
			if ( isNotEmpty( index.getColumnAttribute() ) ) {
				orderColumn.setName( index.getColumnAttribute() );
			}
			else if ( index.getColumn().size() == 1 ) {
				final var hbmColumn = index.getColumn().get( 0 );
				orderColumn.setName( hbmColumn.getName() );
				orderColumn.setNullable( invert( hbmColumn.isNotNull() ) );
				orderColumn.setColumnDefinition( hbmColumn.getSqlType() );
			}
		}
		else if ( listIndex != null ) {
			if ( isNotEmpty( listIndex.getColumnAttribute() ) ) {
				orderColumn.setName( listIndex.getColumnAttribute() );
			}
			else if ( listIndex.getColumn() != null ) {
				orderColumn.setName( listIndex.getColumn().getName() );
				orderColumn.setNullable( invert( listIndex.getColumn().isNotNull() ) );
				orderColumn.setColumnDefinition( listIndex.getColumn().getSqlType() );
			}

			// <list-index base="N"/> indicates the value stored in the index column for the
			// first element of the list; it defaults to "0" and has no equivalent on
			// <order-column/> in mapping.xml - it must be transferred as <list-index-base/>
			// (@org.hibernate.annotations.ListIndexBase) instead.
			final var base = listIndex.getBase();
			if ( isNotEmpty( base ) ) {
				final var baseValue = Integer.parseInt( base );
				if ( baseValue != 0 ) {
					target.setListIndexBase( baseValue );
				}
			}
		}
	}

	private void transferMapKey(JaxbHbmMapType source, JaxbPluralAttribute target, PropertyInfo propertyInfo) {
		if ( source.getIndex() != null ) {
			final var mapKey = new JaxbMapKeyColumnImpl();
			// TODO: multiple columns?
			mapKey.setName( source.getIndex().getColumnAttribute() );
			target.setMapKeyColumn( mapKey );
		}
		else if ( source.getMapKeyManyToMany() != null ) {
			final var hbmMapKeyManyToMany = source.getMapKeyManyToMany();
			if ( isNotEmpty( hbmMapKeyManyToMany.getColumnAttribute() ) ) {
				final var mapKeyJoinColumn = new JaxbMapKeyJoinColumnImpl();
				mapKeyJoinColumn.setName( hbmMapKeyManyToMany.getColumnAttribute() );
				target.getMapKeyJoinColumns().add( mapKeyJoinColumn );
			}
			else if ( isNotEmpty( hbmMapKeyManyToMany.getColumnOrFormula() ) ) {
				for ( Serializable columnOrFormula : hbmMapKeyManyToMany.getColumnOrFormula() ) {
					if ( columnOrFormula instanceof JaxbHbmColumnType column ) {
						final var mapKeyJoinColumn = new JaxbMapKeyJoinColumnImpl();
						mapKeyJoinColumn.setName( column.getName() );
						target.getMapKeyJoinColumns().add( mapKeyJoinColumn );
					}
					else {
						handleUnsupported(
								"Transformation of formula within map-key-many-to-many is not supported - `%s`",
								origin()
						);
					}
				}
			}
			if ( isNotEmpty( hbmMapKeyManyToMany.getForeignKey() ) ) {
				target.setMapKeyForeignKey( transformForeignKey( hbmMapKeyManyToMany.getForeignKey() ) );
			}
		}
		else if ( source.getMapKey() != null ) {
			if ( ! isEmpty( source.getMapKey().getFormulaAttribute() ) ) {
				handleUnsupported(
						"Transformation of formula attribute within map-keys is not supported - `%s`",
						origin()
				);
				return;
			}

			if ( isNotEmpty( source.getMapKey().getColumnOrFormula() ) ) {
				handleUnsupported(
						"Transformation of column/formula elements within map-keys is not supported - `%s`",
						origin()
				);
				return;
			}

			if ( isNotEmpty( source.getMapKey().getNode() ) ) {
				handleUnsupported(
						"Transformation of `node` attribute is not supported - %s",
						origin()
				);
				return;
			}

			final String rawMapKeyType = resolveRawMapKeyType( source.getMapKey() );
			if ( rawMapKeyType != null ) {
				if ( propertyInfo != null ) {
					applyMapKeyBasicTypeMapping( source.getMapKey(), rawMapKeyType, propertyInfo, target );
				}
				else if ( transformationState.getTypeDefMap().containsKey( rawMapKeyType ) ) {
					target.setMapKeyType( interpretBasicType(
							rawMapKeyType,
							source.getMapKey().getType(),
							transformationState.getTypeDefMap().get( rawMapKeyType )
					) );
				}
			}

			if ( isNotEmpty( source.getMapKey().getColumnAttribute() ) ) {
				final JaxbMapKeyColumnImpl mapKeyColumn = new JaxbMapKeyColumnImpl();
				mapKeyColumn.setName( source.getMapKey().getColumnAttribute() );
				target.setMapKeyColumn( mapKeyColumn );
			}
		}
	}

	private String resolveRawMapKeyType(JaxbHbmMapKeyBasicType mapKey) {
		if ( isNotEmpty( mapKey.getTypeAttribute() ) ) {
			return mapKey.getTypeAttribute();
		}
		else if ( mapKey.getType() != null ) {
			return nullIfEmpty( mapKey.getType().getName() );
		}
		return null;
	}

	private void applyMapKeyBasicTypeMapping(
			JaxbHbmMapKeyBasicType mapKey,
			String rawMapKeyType,
			PropertyInfo propertyInfo,
			JaxbPluralAttribute target) {
		final var collectionValue = (Collection) propertyInfo.bootModelProperty().getValue();
		final var indexValue = (BasicValue) ((IndexedCollection) collectionValue).getIndex();
		final var basicType = (BasicType<?>) indexValue.getType();
		if ( basicType instanceof BasicTypeImpl<?> standardBasicType ) {
			target.setMapKeyJavaType( standardBasicType.getMappedJavaType().getClass().getName() );
			target.setMapKeyJdbcType( standardBasicType.getJdbcType().getClass().getName() );
		}
		else if ( basicType instanceof CustomType<?> ) {
			target.setMapKeyType( interpretBasicType(
					rawMapKeyType,
					mapKey.getType(),
					transformationState.getTypeDefMap().get( rawMapKeyType )
			) );
		}
	}

	private Boolean invert(Boolean value) {
		return value == null ? null : !value;
	}

	private JaxbPluralFetchModeImpl convert(JaxbHbmFetchStyleWithSubselectEnum fetch,JaxbHbmOuterJoinEnum outerJoin) {
		if ( fetch == null ) {
			if ( outerJoin == JaxbHbmOuterJoinEnum.TRUE ) {
				return JaxbPluralFetchModeImpl.JOIN;
			}
			return null;
		}
		else {
			return switch ( fetch ) {
				case SELECT -> JaxbPluralFetchModeImpl.SELECT;
				case JOIN -> JaxbPluralFetchModeImpl.JOIN;
				case SUBSELECT -> JaxbPluralFetchModeImpl.SUBSELECT;
			};
		}
	}


	private void transferElementInfo(
			JaxbHbmBasicCollectionElementType element,
			PropertyInfo propertyInfo,
			JaxbElementCollectionImpl target) {
		transferElementTypeInfo( element, propertyInfo, target );

		transferColumnsAndFormulas(
				propertyInfo,
				new ColumnAndFormulaSource() {
					@Override
					public String getColumnAttribute() {
						return element.getColumnAttribute();
					}

					@Override
					public String getFormulaAttribute() {
						return element.getFormulaAttribute();
					}

					@Override
					public List<Serializable> getColumnOrFormula() {
						return element.getColumnOrFormula();
					}

					@Override
					public SourceColumnAdapter wrap(Serializable column) {
						return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
					}
				},
				new ColumnAndFormulaTarget() {
					@Override
					public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
						return new TargetColumnAdapterJaxbColumn( columnDefaults );
					}

					@Override
					public void addColumn(TargetColumnAdapter column) {
						target.setColumn( ( (TargetColumnAdapterJaxbColumn) column ).getTargetColumn() );
					}

					@Override
					public void addFormula(String formula) {
						target.setFormula( formula );
					}
				},
				new ColumnDefaults() {
					@Override
					public Boolean isNullable() {
						return !element.isNotNull();
					}

					@Override
					public Integer getLength() {
						return element.getLength();
					}

					@Override
					public Integer getScale() {
						return element.getScale();
					}

					@Override
					public Integer getPrecision() {
						return element.getPrecision();
					}

					@Override
					public Boolean isUnique() {
						return element.isUnique();
					}

					@Override
					public Boolean isInsertable() {
						return Boolean.TRUE;
					}

					@Override
					public Boolean isUpdatable() {
						return Boolean.TRUE;
					}
				},
				null
		);
	}

	private void transferElementTypeInfo(
			JaxbHbmBasicCollectionElementType element,
			PropertyInfo propertyInfo,
			JaxbElementCollectionImpl target) {
		final var collectionValue = (Collection) propertyInfo.bootModelProperty().getValue();
		final var basicValue = (BasicValue) collectionValue.getElement();
		applyBasicTypeMapping(
				basicValue,
				target,
				element.getTypeAttribute(),
				element.getType(),
				target::setEnumerated,
				basicValueConverter -> {
					if ( basicValueConverter instanceof AttributeConverter<?,?> jpaAttributeConverter ) {
						final var jaxbConvert = new JaxbConvertImpl();
						jaxbConvert.setConverter( jpaAttributeConverter.getClass().getName() );
						target.getConverts().add( jaxbConvert );
					}
					else if ( basicValueConverter instanceof JpaAttributeConverter<?, ?> jpaAttributeConverter ) {
						final var jaxbConvert = new JaxbConvertImpl();
						jaxbConvert.setConverter( jpaAttributeConverter.getConverterJavaType().getTypeName() );
						target.getConverts().add( jaxbConvert );
					}
				}
		);
		target.setTargetClass( basicValue.resolve().getDomainJavaType().getTypeName() );
	}

	private void transferElementInfo(
			String roleBase,
			PluralAttributeInfo hbmCollection,
			JaxbHbmCompositeCollectionElementType compositeElement,
			JaxbElementCollectionImpl target) {
		final String embeddableClassName = compositeElement.getClazz();
		final String embeddableName = componentHandler.determineEmbeddableName( embeddableClassName, hbmCollection.getName() );

		final String partRole = roleBase + "." + hbmCollection.getName() + ".value";
		final var componentTypeInfo = transformationState.getEmbeddableInfoByRole().get( partRole );

		target.setTarget( embeddableName );
		if ( isNotEmpty( embeddableClassName ) ) {
			target.setTargetClass( embeddableClassName );
		}

		final var embeddable = new JaxbEmbeddableImpl();
		embeddable.setMetadataComplete( true );
		embeddable.setClazz( embeddableClassName );
		embeddable.setName( embeddableName );

		final String defaultAccess = hbmXmlBinding.getRoot().getDefaultAccess();
		if ( defaultAccess == null || "property".equalsIgnoreCase( defaultAccess ) ) {
			embeddable.setAccess( AccessType.PROPERTY );
		}

		embeddable.setAttributes( new JaxbEmbeddableAttributesContainerImpl() );

		final var previousBaseTable = currentBaseTable;
		currentBaseTable = componentTypeInfo.table();
		try {
			transferBaseAttributes(
					partRole,
					compositeElement.getAttributes(),
					componentTypeInfo,
					embeddable.getAttributes()
			);
		}
		finally {
			currentBaseTable = previousBaseTable;
		}

		if ( compositeElement.getParent() != null ) {
			embeddable.getAttributes().setParent( compositeElement.getParent().getName() );
		}

		mappingXmlBinding.getRoot().getEmbeddables().add( embeddable );
	}

	private JaxbOneToManyImpl transformOneToMany(PluralAttributeInfo hbmCollection, PropertyInfo propertyInfo) {
		final var target = new JaxbOneToManyImpl();
		transferOneToManyInfo( hbmCollection, hbmCollection.getOneToMany(), target , propertyInfo);
		return target;
	}

	private void transferOneToManyInfo(
			PluralAttributeInfo hbmAttributeInfo,
			JaxbHbmOneToManyCollectionElementType hbmOneToMany,
			JaxbOneToManyImpl target,
			PropertyInfo propertyInfo) {
		if ( hbmOneToMany.isEmbedXml() != null ) {
			handleUnsupported( "`embed-xml` not supported" );
		}
		if ( !(hbmOneToMany.getNode() == null || hbmOneToMany.getNode().isBlank() ) ) {
			handleUnsupported( "`node` not supported" );
		}

		transferCollectionCommonInfo( hbmAttributeInfo, target, propertyInfo );
		target.setTargetEntity( isNotEmpty( hbmOneToMany.getClazz() ) ? hbmOneToMany.getClazz() : hbmOneToMany.getEntityName() );

		final var bootModelProperty = propertyInfo.bootModelProperty();
		final var bootModelValue = (Collection) bootModelProperty.getValue();

		final var key = hbmAttributeInfo.getKey();

		if ( bootModelValue.isInverse() ) {
			target.setMappedBy( resolveMappedBy( hbmAttributeInfo, bootModelProperty, bootModelValue ) );
		}
		else {

			// columns + formulas --> do we need similar for lists, sets, etc?
			// ~~> hbmListNode.getElement()
			//transferCollectionTable( source, oneToMany )

			if ( key != null ) {
				target.setForeignKey( transformForeignKey( key.getForeignKey() ) );
				transferColumnsAndFormulas(
						propertyInfo,
						new ColumnAndFormulaSource() {
							@Override
							public String getColumnAttribute() {
								return key.getColumnAttribute();
							}

							@Override
							public String getFormulaAttribute() {
								return null;
							}

							@Override
							public List<Serializable> getColumnOrFormula() {
								return new ArrayList<>( key.getColumn() );
							}

							@Override
							public SourceColumnAdapter wrap(Serializable column) {
								return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
							}
						},
						new ColumnAndFormulaTarget() {
							@Override
							public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
								return new TargetColumnAdapterJaxbJoinColumn( columnDefaults );
							}

							@Override
							public void addColumn(TargetColumnAdapter column) {
								target.getJoinColumn()
										.add( ((TargetColumnAdapterJaxbJoinColumn) column).getTargetColumn() );
							}

							@Override
							public void addFormula(String formula) {

							}
						},
						new ColumnDefaultsCollectionKeyImpl( key ),
						null
				);

				if ( isNotEmpty( key.getPropertyRef() ) ) {
					applyReferencedColumnNames(
							key.getPropertyRef(),
							ownerEntityInfo( propertyInfo ),
							target.getJoinColumn(),
							"collection <key/> (name=" + hbmAttributeInfo.getName() + ")"
					);
				}
			}
		}

		if ( hbmOneToMany.getNotFound() != null ) {
			target.setNotFound( interpretNotFoundAction( hbmOneToMany.getNotFound() ) );
		}

		target.setOrphanRemoval( isOrphanRemoval( hbmAttributeInfo.getCascade() ) );
		target.setCascade( convertCascadeType( hbmAttributeInfo.getCascade() ) );

		for ( var hbmFilter : hbmAttributeInfo.getFilter() ) {
			target.getFilters().add( convert( hbmFilter ) );
		}

		if ( isNotEmpty( hbmAttributeInfo.getWhere() ) ) {
			target.setSqlRestriction( hbmAttributeInfo.getWhere() );
		}
		if ( hbmAttributeInfo.getSqlInsert() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlInsert( jaxbCustomSql );
			transferCustomSql( hbmAttributeInfo.getSqlInsert(), jaxbCustomSql );
		}
		if ( hbmAttributeInfo.getSqlUpdate() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlUpdate( jaxbCustomSql );
			transferCustomSql( hbmAttributeInfo.getSqlUpdate(), jaxbCustomSql );
		}
		if ( hbmAttributeInfo.getSqlDelete() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlDelete( jaxbCustomSql );
			transferCustomSql( hbmAttributeInfo.getSqlDelete(), jaxbCustomSql );
		}
		if ( hbmAttributeInfo.getSqlDeleteAll() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlDeleteAll( jaxbCustomSql );
			transferCustomSql( hbmAttributeInfo.getSqlDeleteAll(), jaxbCustomSql );
		}
		if ( key != null ) {
			// Transfer on-delete from key to one-to-many
			final OnDeleteAction onDeleteAction = interpretOnDeleteAction( key.getOnDelete() );
			if ( onDeleteAction != null && onDeleteAction != OnDeleteAction.NO_ACTION ) {
				target.setOnDelete( onDeleteAction );
			}
		}
	}

	private String resolveMappedBy(
			PluralAttributeInfo hbmAttributeInfo,
			Property bootModelProperty,
			Collection bootModelValue) {
		if ( isNotEmpty( bootModelValue.getMappedByProperty() ) ) {
			return bootModelValue.getMappedByProperty();
		}

		final var element = (OneToMany) bootModelValue.getElement();
		final var referencedEntityName = element.getReferencedEntityName();
		return resolveMappedBy(
				bootModelProperty,
				bootModelValue,
				transformationState.getMappableAttributesByColumns( referencedEntityName ),
				referencedEntityName,
				bootModelProperty.getPersistentClass().getEntityName() );
	}

	private String resolveMappedBy(
			Property bootModelProperty,
			Collection bootModelValue,
			Map<List<Selectable>, String> attributeMap,
			String referencedEntityName,
			String ownerEntityName) {
		// first, try to find the owning many-to-one on the target entity by matching key columns
		if ( attributeMap != null ) {
			final KeyValue collectionKey = bootModelValue.getKey();
			final var targetEntity = transformationState.getEntityInfoByName().get( referencedEntityName );
			for ( var attributeEntry : attributeMap.entrySet() ) {
				if ( matches( collectionKey, attributeEntry.getKey() ) ) {
					// verify the candidate many-to-one actually points back to the owning entity;
					// skip self-referential associations that happen to share the same column
					if ( targetEntity != null ) {
						final var candidateProp = targetEntity.getPersistentClass()
								.getProperty( attributeEntry.getValue() );
						if ( candidateProp.getValue() instanceof ToOne toOne
								&& !ownerEntityName.equals( toOne.getReferencedEntityName() ) ) {
							continue;
						}
					}
					return attributeEntry.getValue();
				}
			}
		}

		// the FK may map to a composite-id key-property (basic, not many-to-one) on the
		// target entity — these are not registered in the attributeMap, so search directly
		final var targetEntity = transformationState.getEntityInfoByName().get( referencedEntityName );
		if ( targetEntity != null ) {
			final var targetClass = targetEntity.getPersistentClass();
			if ( targetClass instanceof RootClass rootClass
					&& rootClass.getIdentifier() instanceof Component compositeId ) {
				final var collectionKey = bootModelValue.getKey();
				for ( Property idProp : compositeId.getProperties() ) {
					if ( matches( collectionKey, idProp.getValue().getSelectables() ) ) {
						return idProp.getName();
					}
				}
			}
		}

		throw new AssertionFailure(
				String.format(
						Locale.ROOT,
						"Unable to determine mapped-by name for inverse one-to-many : %s.%s",
						bootModelProperty.getPersistentClass().getEntityName(),
						bootModelProperty.getName()
				)
		);
	}

	private String resolveManyToManyMappedBy(
			Property bootModelProperty,
			Collection bootModelValue) {
		if ( isNotEmpty( bootModelValue.getMappedByProperty() ) ) {
			return bootModelValue.getMappedByProperty();
		}

		final var toOneElement = (ToOne) bootModelValue.getElement();
		final var targetEntityName = toOneElement.getReferencedEntityName();
		final var targetEntity = transformationState.getEntityInfoByName().get( targetEntityName );
		if ( targetEntity != null ) {
			for ( Property targetProp : targetEntity.getPersistentClass().getProperties() ) {
				if ( targetProp.getValue() instanceof Collection targetCollection
						&& !targetCollection.isInverse()
						&& matches( bootModelValue.getKey(), targetCollection.getElement().getSelectables() ) ) {
					return targetProp.getName();
				}
			}
		}

		throw new AssertionFailure(
				String.format(
						Locale.ROOT,
						"Unable to determine mapped-by name for inverse many-to-many : %s.%s",
						bootModelProperty.getPersistentClass().getEntityName(),
						bootModelProperty.getName()
				)
		);
	}

	private boolean matches(KeyValue collectionKey, List<Selectable> candidate) {
		final var collectionKeySelectables = collectionKey.getSelectables();
		if ( collectionKeySelectables.size() != candidate.size() ) {
			return false;
		}

		// opt-out checking -> looking for a non-match
		for ( int i = 0; i < collectionKeySelectables.size(); i++ ) {
			final var collectionKeySelectable = collectionKeySelectables.get( i );
			final var candidateSelectable = candidate.get( i );
			if ( !(collectionKeySelectable instanceof Formula) && !(candidateSelectable instanceof Formula) ) {
				final var collectionKeyColumn = (Column) collectionKeySelectable;
				final var candidateColumn = (Column) candidateSelectable;
				assert isNotEmpty( collectionKeyColumn.getCanonicalName() );
				assert isNotEmpty( candidateColumn.getCanonicalName() );
				if ( !collectionKeyColumn.getCanonicalName().equals( candidateColumn.getCanonicalName() ) ) {
					return false;
				}
			}
		}

		// as best we can tell, this is the match
		return true;
	}

	private void transferCustomSql(JaxbHbmCustomSqlDmlType hbmCustomSql, JaxbCustomSqlImpl mappingCustomSql) {
		mappingCustomSql.setValue( hbmCustomSql.getValue() );
		mappingCustomSql.setCallable( hbmCustomSql.isCallable() );
		mappingCustomSql.setResultCheck( hbmCustomSql.getCheck() );
	}

	private JaxbManyToManyImpl transformManyToMany(PluralAttributeInfo hbmCollection, PropertyInfo propertyInfo) {
		final var target = new JaxbManyToManyImpl();
		final var bootModelProperty = propertyInfo.bootModelProperty();
		final var bootValue = (Collection) bootModelProperty.getValue();
		if ( bootValue.isInverse() ) {
			target.setMappedBy( resolveManyToManyMappedBy( bootModelProperty, bootValue ) );
		}
		transferManyToManyInfo(
				hbmCollection,
				hbmCollection.getManyToMany(),
				propertyInfo,
				target,
				target::setCascade,
				null,
				target::setSqlJoinTableRestriction
		);
		return target;
	}

	private JaxbOneToManyImpl transformManyToManyToOneToMany(PluralAttributeInfo hbmCollection, PropertyInfo propertyInfo) {
		final var target = new JaxbOneToManyImpl();
		transferManyToManyInfo(
				hbmCollection,
				hbmCollection.getManyToMany(),
				propertyInfo,
				target,
				target::setCascade,
				target::setOrphanRemoval,
				target::setSqlJoinTableRestriction
		);
		return target;
	}

	private <T extends JaxbPluralAttribute & JaxbJoinTableCapable & JaxbAssociationAttribute & JaxbNotFoundCapable> void transferManyToManyInfo(
			PluralAttributeInfo hbmCollection,
			JaxbHbmManyToManyCollectionElementType manyToMany,
			PropertyInfo propertyInfo,
			T target,
			Consumer<JaxbCascadeTypeImpl> cascadeSetter,
			Consumer<Boolean> orphanRemovalSetter,
			Consumer<String> joinTableRestrictionSetter) {
		if ( manyToMany.isEmbedXml() != null ) {
			handleUnsupported( "`embed-xml` no longer supported" );
		}
		if ( isNotEmpty( manyToMany.getNode() ) ) {
			handleUnsupported( "`node` no longer supported" );
		}

		final var bootModelProperty = propertyInfo.bootModelProperty();
		final var bootValue = (Collection) bootModelProperty.getValue();

		final var joinTable = new JaxbJoinTableImpl();
		final String tableName = hbmCollection.getTable();
		if ( isNotEmpty( tableName ) ) {
			joinTable.setName( tableName );
		}

		final var key = hbmCollection.getKey();
		if ( bootValue.isInverse() ) {
			// skip join table setup — mapped-by is set by the caller
		}
		else {
			target.setJoinTable( joinTable );
			if ( key != null ) {
				joinTable.setForeignKey( transformForeignKey( key.getForeignKey() ) );
			}
		}

		if ( key != null ) {
			final OnDeleteAction onDeleteAction = interpretOnDeleteAction( key.getOnDelete() );
			if ( onDeleteAction != null && onDeleteAction != OnDeleteAction.NO_ACTION ) {
				if ( target instanceof JaxbManyToManyImpl jaxbManyToMany ) {
					jaxbManyToMany.setOnDelete( onDeleteAction );
				}
				else if ( target instanceof JaxbManyToOneImpl jaxbManyToOne ) {
					jaxbManyToOne.setOnDelete( onDeleteAction );
				}
			}
			transferColumnsAndFormulas(
					propertyInfo,
					new ColumnAndFormulaSource() {
						@Override
						public String getColumnAttribute() {
							return key.getColumnAttribute();
						}

						@Override
						public String getFormulaAttribute() {
							return "";
						}

						@Override
						public List<Serializable> getColumnOrFormula() {
							return new ArrayList<>(key.getColumn());
						}

						@Override
						public SourceColumnAdapter wrap(Serializable column) {
							return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
						}
					},
					new ColumnAndFormulaTarget() {
						@Override
						public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
							return new TargetColumnAdapterJaxbJoinColumn( columnDefaults );
						}

						@Override
						public void addColumn(TargetColumnAdapter column) {
							joinTable.getJoinColumn().add( ( (TargetColumnAdapterJaxbJoinColumn) column ).getTargetColumn() );
						}

						@Override
						public void addFormula(String formula) {

						}
					},
					new ColumnDefaultsCollectionKeyImpl( key ),
					bootValue.getKey().getTable().getName()
			);
		}

		transferColumnsAndFormulas(
				propertyInfo,
				new ColumnAndFormulaSource() {
					@Override
					public String getColumnAttribute() {
						return manyToMany.getColumnAttribute();
					}

					@Override
					public String getFormulaAttribute() {
						return manyToMany.getFormulaAttribute();
					}

					@Override
					public List<Serializable> getColumnOrFormula() {
						return manyToMany.getColumnOrFormula();
					}

					@Override
					public SourceColumnAdapter wrap(Serializable column) {
						return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
					}
				},
				new ColumnAndFormulaTarget() {
					@Override
					public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
						return new TargetColumnAdapterJaxbJoinColumn( columnDefaults );
					}

					@Override
					public void addColumn(TargetColumnAdapter column) {
						joinTable.getInverseJoinColumn().add( ( (TargetColumnAdapterJaxbJoinColumn) column ).getTargetColumn() );
					}

					@Override
					public void addFormula(String formula) {
						handleUnsupported( "<many-to-many formula> not supported skipping" );
					}
				},
				ColumnDefaultsBasicImpl.INSTANCE,
				joinTable.getName()
		);

		if ( isNotEmpty( manyToMany.getForeignKey() ) ) {
			joinTable.setInverseForeignKey( transformForeignKey( manyToMany.getForeignKey() ) );
		}

		if ( isNotEmpty( manyToMany.getPropertyRef() ) ) {
			// the boot model records both the entity and the property named by the element's
			// `property-ref`, which is what the inverse-join-column has to reference
			if ( bootValue.getElement() instanceof ToOne elementToOne ) {
				applyReferencedColumnNames(
						elementToOne.getReferencedPropertyName(),
						transformationState.getEntityInfoByName()
								.get( elementToOne.getReferencedEntityName() ),
						joinTable.getInverseJoinColumn(),
						"<many-to-many> element (name=" + hbmCollection.getName() + ")"
				);
			}
			else {
				handleUnsupportedContent(
						"property-ref=" + manyToMany.getPropertyRef() + " for <many-to-many> element (name=" +
								hbmCollection.getName() + ") could not be resolved; transformed " +
								"<inverse-join-column/> will need manual adjustment of referenced-column-name"
				);
			}
		}

		transferCollectionCommonInfo( hbmCollection, target, propertyInfo );
		target.setTargetEntity( isNotEmpty( manyToMany.getClazz() )
				? manyToMany.getClazz()
				: manyToMany.getEntityName() );

		if ( orphanRemovalSetter != null ) {
			orphanRemovalSetter.accept( isOrphanRemoval( hbmCollection.getCascade() ) );
		}
		cascadeSetter.accept( convertCascadeType( hbmCollection.getCascade() ) );

		if ( manyToMany.getNotFound() == JaxbHbmNotFoundEnum.IGNORE ) {
			target.setNotFound( NotFoundAction.IGNORE );
		}

		for ( var hbmFilter : hbmCollection.getFilter() ) {
			target.getFilters().add( convert( hbmFilter ) );
		}
		for ( var hbmFilter : manyToMany.getFilter() ) {
			target.getFilters().add( convert( hbmFilter ) );
		}

		if ( isNotEmpty( manyToMany.getWhere() ) ) {
			target.setSqlRestriction( manyToMany.getWhere() );
		}
		if ( isNotEmpty( hbmCollection.getWhere() ) ) {
			joinTableRestrictionSetter.accept( hbmCollection.getWhere() );
		}
		if ( hbmCollection.getSqlInsert() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlInsert( jaxbCustomSql );
			transferCustomSql( hbmCollection.getSqlInsert(), jaxbCustomSql );
		}
		if ( hbmCollection.getSqlUpdate() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlUpdate( jaxbCustomSql );
			transferCustomSql( hbmCollection.getSqlUpdate(), jaxbCustomSql );
		}
		if ( hbmCollection.getSqlDelete() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlDelete( jaxbCustomSql );
			transferCustomSql( hbmCollection.getSqlDelete(), jaxbCustomSql );
		}
		if ( hbmCollection.getSqlDeleteAll() != null ) {
			final var jaxbCustomSql = new JaxbCustomSqlImpl();
			target.setSqlDeleteAll( jaxbCustomSql );
			transferCustomSql( hbmCollection.getSqlDeleteAll(), jaxbCustomSql );
		}
	}

	private JaxbPluralAnyMappingImpl transformPluralAny(PluralAttributeInfo hbmCollection) {
		final var target = new JaxbPluralAnyMappingImpl();
		transferPluralAny( hbmCollection, hbmCollection.getManyToAny(), target );
		return target;
	}

	private void transferPluralAny(
			PluralAttributeInfo hbmCollection,
			JaxbHbmManyToAnyCollectionElementType manyToAny,
			JaxbPluralAnyMappingImpl target) {
		throw new UnsupportedOperationException( "Not yet implemented" );
	}

	private void transferIdentifier(
			JaxbHbmRootEntityType hbmEntity,
			JaxbEntityImpl mappingXmlEntity,
			EntityTypeInfo bootEntityInfo,
			RootClass rootClass) {
		final var identifierProperty = rootClass.getIdentifierProperty();
		if ( identifierProperty != null ) {
			// we have either a simple id or an embedded id
			transferSinglePropertyIdentifier( hbmEntity, mappingXmlEntity, bootEntityInfo, rootClass, identifierProperty );
		}
		else {
			transferNonAggregatedCompositeId( hbmEntity, mappingXmlEntity, bootEntityInfo, rootClass );
		}
	}

	private void transferSinglePropertyIdentifier(
			JaxbHbmRootEntityType hbmEntity,
			JaxbEntityImpl mappingXmlEntity,
			EntityTypeInfo bootEntityInfo,
			RootClass rootClass,
			Property identifierProperty) {
		if ( identifierProperty.getValue() instanceof BasicValue basicValue ) {
			final var simpleId = new JaxbIdImpl();
			transferSimpleId( hbmEntity.getId(), simpleId, identifierProperty, basicValue );
			mappingXmlEntity.getAttributes().getIdAttributes().add( simpleId );
		}
		else {
			final var embeddedId = new JaxbEmbeddedIdImpl();
			transferEmbeddedId( hbmEntity.getCompositeId(), embeddedId, bootEntityInfo, identifierProperty );
			mappingXmlEntity.getAttributes().setEmbeddedIdAttribute( embeddedId );
		}
	}

	private void transferSimpleId(
			JaxbHbmSimpleIdType source,
			JaxbIdImpl target,
			Property identifierProperty,
			BasicValue basicValue) {
		target.setName( isNotEmpty( source.getName() ) ? source.getName() : identifierProperty.getName() );
		transferAccess(
				source.getAccess(),
				target::setAccess,
				target::setAttributeAccessor
		);

		applyBasicTypeMapping( basicValue, target, source.getTypeAttribute(), source.getType(), null,null );

		final var hbmGenerator = source.getGenerator();
		if ( hbmGenerator != null && !"assigned".equals( hbmGenerator.getClazz() ) ) {
			final var generatorName = target.getName() + "-id-generator";
			final var jaxbGeneratedValue = new JaxbGeneratedValueImpl();
			jaxbGeneratedValue.setGenerator( generatorName );
			target.setGeneratedValue( jaxbGeneratedValue );
			target.setGenericGenerator( toGenericIdGenerator( generatorName, hbmGenerator ) );
		}

		target.setUnsavedValue( source.getUnsavedValue() );

		target.setColumn( new JaxbColumnImpl() );
		transferColumn(
				identifierProperty.getColumns().get( 0 ),
				new TargetColumnAdapterJaxbColumn( target.getColumn(), ColumnDefaultsInsertableNonUpdateableImpl.INSTANCE )
		);
	}

	private void transferEmbeddedId(
			JaxbHbmCompositeIdType hbmCompositeId,
			JaxbEmbeddedIdImpl jaxbEmbeddedId,
			EntityTypeInfo bootEntityInfo,
			Property identifierProperty) {
		final JaxbEmbeddableImpl jaxbEmbeddable = transformEmbeddedIdEmbeddable(
				hbmCompositeId,
				bootEntityInfo,
				identifierProperty
		);

		jaxbEmbeddedId.setName( identifierProperty.getName() );
		transferAccess(
				hbmCompositeId.getAccess(),
				jaxbEmbeddedId::setAccess,
				jaxbEmbeddedId::setAttributeAccessor
		);
		jaxbEmbeddedId.setTarget( jaxbEmbeddable.getName() );

		final var hbmGenerator = hbmCompositeId.getGenerator();
		if ( hbmGenerator != null && !"assigned".equals( hbmGenerator.getClazz() ) ) {
			final var generatorName = jaxbEmbeddedId.getName() + "-composite-id-generator";
			final var jaxbGeneratedValue = new JaxbGeneratedValueImpl();
			jaxbGeneratedValue.setGenerator( generatorName );
			jaxbEmbeddedId.setGeneratedValue( jaxbGeneratedValue );
			jaxbEmbeddedId.setGenericGenerator( toGenericIdGenerator( generatorName, hbmGenerator ) );
		}
	}

	private void transferAccess(
			String hbmAccess,
			Consumer<AccessType> accessTypeConsumer,
			Consumer<String> propertyAccessConsumer) {
		if( hbmAccess == null ) {
			return;
		}
		switch ( hbmAccess.toLowerCase( Locale.ROOT )) {
			case "field" -> accessTypeConsumer.accept( AccessType.FIELD );
			case "property" -> accessTypeConsumer.accept( AccessType.PROPERTY );
			case "mixed" -> {
				if ( propertyAccessConsumer != null ) {
					propertyAccessConsumer.accept( PropertyAccessStrategyMixedImpl.class.getName() );
				}
			}
			case "noop" -> {
				if ( propertyAccessConsumer != null ) {
					propertyAccessConsumer.accept( PropertyAccessStrategyNoopImpl.class.getName() );
				}
			}
			case "map" -> {
				if ( propertyAccessConsumer != null ) {
					propertyAccessConsumer.accept( PropertyAccessStrategyMapImpl.class.getName() );
				}
			}
			case "embedded" -> {
				if ( propertyAccessConsumer != null ) {
					propertyAccessConsumer.accept( PropertyAccessStrategyEmbeddedImpl.class.getName() );
				}
			}
		}
	}

	private JaxbEmbeddableImpl transformEmbeddedIdEmbeddable(
			JaxbHbmCompositeIdType hbmCompositeId,
			EntityTypeInfo bootEntityInfo,
			Property idProperty) {
		final String embeddableClassName = hbmCompositeId.getClazz();
		if ( isNotEmpty( embeddableClassName ) ) {
			final var existing = componentHandler.getJaxbEmbeddableByClassName().get( embeddableClassName );
			if ( existing != null ) {
				return existing;
			}
		}

		final String role = bootEntityInfo.getPersistentClass().getEntityName() + "." + hbmCompositeId.getName();
		final String embeddableName = componentHandler.determineEmbeddableName( embeddableClassName, hbmCompositeId.getName() );
		final var componentTypeInfo = transformationState.getEmbeddableInfoByRole().get( role );
		final var created = transferEmbeddedIdEmbeddable(
				role,
				embeddableName,
				embeddableClassName,
				componentTypeInfo,
				hbmCompositeId
		);
		mappingXmlBinding.getRoot().getEmbeddables().add( created );
		return created;
	}

	private JaxbEmbeddableImpl transferEmbeddedIdEmbeddable(
			String role,
			String embeddableName,
			String embeddableClassName,
			ComponentTypeInfo componentTypeInfo,
			JaxbHbmCompositeIdType hbmCompositeId) {
		final var jaxbEmbeddable = new JaxbEmbeddableImpl();

		jaxbEmbeddable.setName( embeddableName );
		jaxbEmbeddable.setClazz( embeddableClassName );
		jaxbEmbeddable.setMetadataComplete( true );

		transferAccess(
				hbmCompositeId.getAccess(),
				jaxbEmbeddable::setAccess,
				null
		);

		if ( jaxbEmbeddable.getAttributes() == null ) {
			jaxbEmbeddable.setAttributes( new JaxbEmbeddableAttributesContainerImpl() );
		}

		hbmCompositeId.getKeyPropertyOrKeyManyToOne().forEach( (hbmIdProperty) -> {
			if ( hbmIdProperty instanceof JaxbHbmCompositeKeyBasicAttributeType hbmKeyProperty ) {
				final var keyPropertyInfo = componentTypeInfo.propertyInfoMap().get( hbmKeyProperty.getName() );
				jaxbEmbeddable.getAttributes().getBasicAttributes().add( transformCompositeKeyProperty(
						hbmKeyProperty,
						keyPropertyInfo
				) );
			}
			else if ( hbmIdProperty instanceof JaxbHbmCompositeKeyManyToOneType hbmKeyManyToOne ) {
				final var keyPropertyInfo = componentTypeInfo.propertyInfoMap().get( hbmKeyManyToOne.getName() );
				jaxbEmbeddable.getAttributes().getManyToOneAttributes().add( transformCompositeKeyManyToOne(
						hbmKeyManyToOne,
						keyPropertyInfo
				) );

			}
			else {
				throw new AssertionFailure( "Unexpected" );
			}
		} );

		return jaxbEmbeddable;
	}

	private JaxbBasicImpl transformCompositeKeyProperty(
			JaxbHbmCompositeKeyBasicAttributeType hbmKeyProperty,
			PropertyInfo keyPropertyInfo) {
		final var jaxbBasic = new JaxbBasicImpl();

		jaxbBasic.setName( hbmKeyProperty.getName() );
		jaxbBasic.setOptional( false );
		jaxbBasic.setFetch( FetchType.EAGER );
		transferAccess(
				hbmKeyProperty.getAccess(),
				jaxbBasic::setAccess,
				jaxbBasic::setAttributeAccessor
		);

		applyBasicTypeMapping(
				(BasicValue) keyPropertyInfo.bootModelProperty().getValue(),
				jaxbBasic,
				hbmKeyProperty.getTypeAttribute(),
				hbmKeyProperty.getType(),
				jaxbBasic::setEnumerated,
				basicValueConverter -> {
					if ( basicValueConverter instanceof JpaAttributeConverter<?, ?> jpaAttributeConverter ) {
						final JaxbConvertImpl jaxbConvert = new JaxbConvertImpl();
						jaxbConvert.setConverter( jpaAttributeConverter.getConverterJavaType().getTypeName() );
						jaxbBasic.setConvert( jaxbConvert );
					}
				}
		);

		transferColumnsAndFormulas(
				keyPropertyInfo,
				new ColumnAndFormulaSource() {
					@Override
					public String getColumnAttribute() {
						return hbmKeyProperty.getColumnAttribute();
					}

					@Override
					public String getFormulaAttribute() {
						return null;
					}

					@Override
					public List<Serializable> getColumnOrFormula() {
						return new ArrayList<>( hbmKeyProperty.getColumn() );
					}

					@Override
					public SourceColumnAdapter wrap(Serializable column) {
						return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
					}
				},
				new ColumnAndFormulaTarget() {
					@Override
					public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
						return new TargetColumnAdapterJaxbColumn( columnDefaults );
					}

					@Override
					public void addColumn(TargetColumnAdapter column) {
						jaxbBasic.setColumn( ( (TargetColumnAdapterJaxbColumn) column ).getTargetColumn() );
					}

					@Override
					public void addFormula(String formula) {
						jaxbBasic.setFormula( formula );
					}
				},
				new ColumnDefaults() {
					@Override
					public Boolean isNullable() {
						return false;
					}

					@Override
					public Integer getLength() {
						return hbmKeyProperty.getLength();
					}

					@Override
					public Integer getScale() {
						return null;
					}

					@Override
					public Integer getPrecision() {
						return null;
					}

					@Override
					public Boolean isUnique() {
						return false;
					}

					@Override
					public Boolean isInsertable() {
						return true;
					}

					@Override
					public Boolean isUpdatable() {
						return true;
					}
				},
				null
		);

		return jaxbBasic;
	}

	private JaxbManyToOneImpl transformCompositeKeyManyToOne(
			JaxbHbmCompositeKeyManyToOneType hbmKeyManyToOne,
			PropertyInfo keyManyToOneInfo) {
		final var jaxbKyManyToOne = new JaxbManyToOneImpl();

		jaxbKyManyToOne.setName( hbmKeyManyToOne.getName() );
		if ( isNotEmpty( hbmKeyManyToOne.getEntityName() ) ) {
			jaxbKyManyToOne.setTargetEntity( hbmKeyManyToOne.getEntityName() );
		}
		else {
			jaxbKyManyToOne.setTargetEntity( hbmKeyManyToOne.getClazz() );
		}

		jaxbKyManyToOne.setOptional( false );
		jaxbKyManyToOne.setFetch( FetchType.LAZY );
		jaxbKyManyToOne.setFetchMode( JaxbSingularFetchModeImpl.SELECT );
		jaxbKyManyToOne.setNotFound( NotFoundAction.EXCEPTION );

		transferAccess(
				hbmKeyManyToOne.getAccess(),
				jaxbKyManyToOne::setAccess,
				jaxbKyManyToOne::setAttributeAccessor
		);

		transferColumnsAndFormulas(
				keyManyToOneInfo,
				new ColumnAndFormulaSource() {
					@Override
					public String getColumnAttribute() {
						return hbmKeyManyToOne.getColumnAttribute();
					}

					@Override
					public String getFormulaAttribute() {
						return null;
					}

					@Override
					public List<Serializable> getColumnOrFormula() {
						return new ArrayList<>( hbmKeyManyToOne.getColumn() );
					}

					@Override
					public SourceColumnAdapter wrap(Serializable column) {
						return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
					}
				},
				new ColumnAndFormulaTarget() {
					@Override
					public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
						return new TargetColumnAdapterJaxbJoinColumn( columnDefaults );
					}

					@Override
					public void addColumn(TargetColumnAdapter column) {
						jaxbKyManyToOne.getJoinColumnOrJoinFormula()
								.add( ( (TargetColumnAdapterJaxbJoinColumn) column ).getTargetColumn() );
					}

					@Override
					public void addFormula(String formula) {
						jaxbKyManyToOne.getJoinColumnOrJoinFormula().add( formula );
					}
				},
				ColumnDefaultsBasicImpl.INSTANCE,
				null
		);

		jaxbKyManyToOne.setForeignKey( transformForeignKey( hbmKeyManyToOne.getForeignKey() ) );

		return jaxbKyManyToOne;
	}

	private JaxbForeignKeyImpl transformForeignKey(String hbmForeignKeyName) {
		if ( isEmpty( hbmForeignKeyName ) ) {
			return null;
		}

		final var jaxbForeignKey = new JaxbForeignKeyImpl();
		if ( "none".equalsIgnoreCase( hbmForeignKeyName ) ) {
			jaxbForeignKey.setConstraintMode( ConstraintMode.NO_CONSTRAINT );
		}
		else {
			jaxbForeignKey.setName( hbmForeignKeyName );
		}
		return jaxbForeignKey;
	}

	private void transferNonAggregatedCompositeId(
			JaxbHbmRootEntityType hbmEntity,
			JaxbEntityImpl mappingXmlEntity,
			EntityTypeInfo bootEntityInfo,
			RootClass rootClass) {
		final var hbmCompositeId = hbmEntity.getCompositeId();

		final var idClassMapping = rootClass.getIdentifierMapper();
		if ( idClassMapping != null ) {
			transferIdClass( hbmCompositeId, idClassMapping, mappingXmlEntity );
		}

		final String idRole = rootClass.getEntityName() + ".id";
		final var componentTypeInfo = transformationState.getEmbeddableInfoByRole().get( idRole );
		assert componentTypeInfo != null;

		hbmCompositeId.getKeyPropertyOrKeyManyToOne().forEach( (hbmIdProperty) -> {
			if ( hbmIdProperty instanceof JaxbHbmCompositeKeyBasicAttributeType hbmKeyProperty ) {
				final PropertyInfo keyPropertyInfo = componentTypeInfo.propertyInfoMap().get( hbmKeyProperty.getName() );
				mappingXmlEntity.getAttributes().getIdAttributes().add( transformNonAggregatedKeyProperty(
						hbmKeyProperty,
						keyPropertyInfo
				) );
			}
			else if ( hbmIdProperty instanceof JaxbHbmCompositeKeyManyToOneType hbmKeyManyToOne ) {
				final PropertyInfo keyManyToOneInfo = componentTypeInfo.propertyInfoMap().get( hbmKeyManyToOne.getName() );
				final var jaxbManyToOne = transformCompositeKeyManyToOne( hbmKeyManyToOne, keyManyToOneInfo );
				jaxbManyToOne.setId( true );
				mappingXmlEntity.getAttributes().getManyToOneAttributes().add( jaxbManyToOne );
			}
			else {
				throw new AssertionFailure( "Unexpected non-aggregated composite id property kind : " + hbmIdProperty );
			}
		} );
	}

	private void transferIdClass(
			JaxbHbmCompositeIdType hbmCompositeId,
			Component idClassMapping,
			JaxbEntityImpl mappingXmlEntity) {
		final var idClass = new JaxbIdClassImpl();
		idClass.setClazz( getFullyQualifiedClassName( hbmCompositeId.getClazz() ) );
		mappingXmlEntity.setIdClass( idClass );
	}

	private JaxbIdImpl transformNonAggregatedKeyProperty(
			JaxbHbmCompositeKeyBasicAttributeType hbmIdProperty,
			PropertyInfo idPropertyInfo) {
		final var jaxbBasic = new JaxbIdImpl();
		jaxbBasic.setName( hbmIdProperty.getName() );
		transferAccess(
				hbmIdProperty.getAccess(),
				jaxbBasic::setAccess,
				jaxbBasic::setAttributeAccessor
		);

		applyBasicTypeMapping(
				(BasicValue) idPropertyInfo.bootModelProperty().getValue(),
				jaxbBasic,
				hbmIdProperty.getTypeAttribute(),
				hbmIdProperty.getType(),
				null,
				basicValueConverter -> {
					throw new UnsupportedOperationException( "Conversion of id attributes not supported" );
				}
		);

		transferColumnsAndFormulas(
				idPropertyInfo,
				new ColumnAndFormulaSource() {
					@Override
					public String getColumnAttribute() {
						return hbmIdProperty.getColumnAttribute();
					}

					@Override
					public String getFormulaAttribute() {
						return null;
					}

					@Override
					public List<Serializable> getColumnOrFormula() {
						//noinspection unchecked,rawtypes
						return (List) hbmIdProperty.getColumn();
					}

					@Override
					public SourceColumnAdapter wrap(Serializable column) {
						return new SourceColumnAdapterJaxbHbmColumnType( (JaxbHbmColumnType) column );
					}
				},
				new ColumnAndFormulaTarget() {
					@Override
					public TargetColumnAdapter makeColumnAdapter(ColumnDefaults columnDefaults) {
						return new TargetColumnAdapterJaxbColumn( columnDefaults );
					}

					@Override
					public void addColumn(TargetColumnAdapter column) {
						jaxbBasic.setColumn( ( (TargetColumnAdapterJaxbColumn) column ).getTargetColumn() );
					}

					@Override
					public void addFormula(String formula) {
						handleUnsupported( "formula not supported in id mappings" );
					}
				},
				new ColumnDefaults() {
					@Override
					public Boolean isNullable() {
						return false;
					}

					@Override
					public Integer getLength() {
						return hbmIdProperty.getLength();
					}

					@Override
					public Integer getScale() {
						return null;
					}

					@Override
					public Integer getPrecision() {
						return null;
					}

					@Override
					public Boolean isUnique() {
						return null;
					}

					@Override
					public Boolean isInsertable() {
						return true;
					}

					@Override
					public Boolean isUpdatable() {
						return true;
					}
				},
				null
		);

		return jaxbBasic;
	}


	private void transferNaturalIdentifiers(
			JaxbHbmRootEntityType source,
			JaxbEntityImpl target,
			EntityTypeInfo bootEntityInfo,
			RootClass rootClass) {
		if ( source.getNaturalId() == null ) {
			return;
		}

		final var naturalId = new JaxbNaturalIdImpl();
		transferBaseAttributes(
				rootClass.getEntityName(),
				source.getNaturalId().getAttributes(),
				bootEntityInfo,
				new JaxbAttributesContainer() {
					@Override
					public List<JaxbBasicImpl> getBasicAttributes() {
						return naturalId.getBasicAttributes();
					}

					@Override
					public List<JaxbEmbeddedImpl> getEmbeddedAttributes() {
						return naturalId.getEmbeddedAttributes();
					}

					@Override
					public List<JaxbOneToOneImpl> getOneToOneAttributes() {
						return null;
					}

					@Override
					public List<JaxbManyToOneImpl> getManyToOneAttributes() {
						return naturalId.getManyToOneAttributes();
					}

					@Override
					public List<JaxbAnyMappingImpl> getAnyMappingAttributes() {
						return naturalId.getAnyMappingAttributes();
					}

					@Override
					public List<JaxbElementCollectionImpl> getElementCollectionAttributes() {
						return null;
					}

					@Override
					public List<JaxbOneToManyImpl> getOneToManyAttributes() {
						return null;
					}

					@Override
					public List<JaxbManyToManyImpl> getManyToManyAttributes() {
						return null;
					}

					@Override
					public List<JaxbPluralAnyMappingImpl> getPluralAnyMappingAttributes() {
						return null;
					}

					@Override
					public List<JaxbTransientImpl> getTransients() {
						return null;
					}
				}
		);

		naturalId.setMutable( source.getNaturalId().isMutable() );
		target.getAttributes().setNaturalId( naturalId );
	}

	private void transferVersion(
			JaxbHbmRootEntityType source,
			JaxbEntityImpl target,
			EntityTypeInfo bootEntityInfo,
			RootClass rootClass) {
		final var hbmVersion = source.getVersion();
		final var hbmTimestamp = source.getTimestamp();

		if ( hbmVersion != null ) {
			final var version = new JaxbVersionImpl();
			version.setName( hbmVersion.getName() );
			if ( isNotEmpty( hbmVersion.getColumnAttribute() ) ) {
				version.setColumn( new JaxbColumnImpl() );
				version.getColumn().setName( hbmVersion.getColumnAttribute() );
			}
			target.getAttributes().setVersion( version );
		}
		else if ( hbmTimestamp != null ) {
			final var version = new JaxbVersionImpl();
			version.setName( hbmTimestamp.getName() );
			// TODO: multiple columns?
			if ( isNotEmpty( hbmTimestamp.getColumnAttribute() ) ) {
				version.setColumn( new JaxbColumnImpl() );
				version.getColumn().setName( hbmTimestamp.getColumnAttribute() );
			}
			//noinspection deprecation
			version.setTemporal( TemporalType.TIMESTAMP );
			if ( hbmTimestamp.getSource() == JaxbHbmTimestampSourceEnum.DB ) {
				final var updateTimestamp = new JaxbUpdateTimestampImpl();
				updateTimestamp.setSource( SourceType.DB );
				version.setUpdateTimestamp( updateTimestamp );
			}
			target.getAttributes().setVersion( version );
		}
	}

	private void transferJoins(
			SecondaryTableContainer hbmEntity,
			JaxbEntityImpl mappingEntity,
			EntityTypeInfo bootEntityInfo) {
		for ( var hbmJoin : hbmEntity.getJoin() ) {
			transferSecondaryTable( hbmJoin, mappingEntity );

			for ( Serializable hbmProperty : hbmJoin.getAttributes() ) {
				if ( hbmProperty instanceof JaxbHbmBasicAttributeType hbmBasicAttribute) {
					final var propertyInfo = bootEntityInfo.propertyInfoMap().get( hbmBasicAttribute.getName() );
					final var prop = transformBasicAttribute( hbmBasicAttribute, propertyInfo );
					if ( prop.getColumn() == null && prop.getFormula() == null ) {
						final var column = new JaxbColumnImpl();
						column.setTable( propertyInfo.bootModelProperty().getValue().getTable().getName() );
						prop.setColumn( column );
					}
					mappingEntity.getAttributes().getBasicAttributes().add( prop );
				}
				else if ( hbmProperty instanceof JaxbHbmCompositeAttributeType hbmComponent ) {
					final String componentRole = bootEntityInfo.getPersistentClass().getEntityName() + "." + hbmComponent.getName();
					final var componentTypeInfo = transformationState.getEmbeddableInfoByRole().get( componentRole );
					final var jaxbEmbeddable = componentHandler.applyEmbeddable(
							bootEntityInfo.getPersistentClass().getEntityName(),
							hbmComponent,
							componentTypeInfo
					);
					final var embedded = componentHandler.transformEmbedded( jaxbEmbeddable, hbmComponent, componentTypeInfo );
					transferAccess(
							hbmComponent.getAccess(),
							embedded::setAccess,
							embedded::setAttributeAccessor
					);
					mappingEntity.getAttributes().getEmbeddedAttributes().add( embedded );
				}
				else if ( hbmProperty instanceof JaxbHbmManyToOneType hbmManyToOne ) {
					final var propertyInfo = bootEntityInfo.propertyInfoMap().get( hbmManyToOne.getName() );
					final var jaxbManyToOne = transformManyToOne( hbmManyToOne, propertyInfo );
					mappingEntity.getAttributes().getManyToOneAttributes().add( jaxbManyToOne );
				}
				else if ( hbmProperty instanceof JaxbHbmAnyAssociationType ) {
					throw new MappingException(
							"transformation of <any/> as part of <join/> (secondary-table) not yet implemented",
							origin()
					);
				}
				else if ( hbmProperty instanceof JaxbHbmDynamicComponentType ) {
					handleUnsupportedContent( "<dynamic-component/> mappings not supported" );
				}
			}
		}
	}

	private void transferSecondaryTable(JaxbHbmSecondaryTableType hbmJoin, JaxbEntityImpl mappingEntity) {
		final var secondaryTable = new JaxbSecondaryTableImpl();
		secondaryTable.setCatalog( hbmJoin.getCatalog() );
		secondaryTable.setComment( hbmJoin.getComment() );
		secondaryTable.setName( hbmJoin.getTable() );
		secondaryTable.setSchema( hbmJoin.getSchema() );
		secondaryTable.setOptional( hbmJoin.isOptional() );
		secondaryTable.setOwned( !hbmJoin.isInverse() );
		final JaxbHbmKeyType key = hbmJoin.getKey();
		if ( key != null ) {
			transferKeyColumns( key, secondaryTable.getPrimaryKeyJoinColumn() );
		}
		mappingEntity.getSecondaryTables().add( secondaryTable );
	}


	private void transferKeyColumns(JaxbHbmKeyType key, List<JaxbPrimaryKeyJoinColumnImpl> targetColumns) {
		final String columnName = key.getColumnAttribute();
		if ( columnName != null || key.getColumn().size() <= 1 ) {
			final var joinColumn = new JaxbPrimaryKeyJoinColumnImpl();
			if ( columnName == null && !key.getColumn().isEmpty() ) {
				joinColumn.setName( key.getColumn().get( 0 ).getName() );
			}
			else {
				joinColumn.setName( columnName );
			}
			joinColumn.setForeignKey( transformForeignKey( key.getForeignKey() ) );
			targetColumns.add( joinColumn );
		}
		else {
			for ( JaxbHbmColumnType column : key.getColumn() ) {
				final var joinColumn = new JaxbPrimaryKeyJoinColumnImpl();
				joinColumn.setName( column.getName() );
				targetColumns.add( joinColumn );
			}
		}
	}

	// ToOne
	private void transferFetchable(
			JaxbHbmLazyWithNoProxyEnum hbmLazy,
			JaxbHbmFetchStyleEnum hbmFetch,
			JaxbHbmOuterJoinEnum hbmOuterJoin,
			Boolean constrained,
			JaxbSingularAssociationAttribute fetchable) {
		FetchType laziness = FetchType.LAZY;
		JaxbSingularFetchModeImpl fetch = JaxbSingularFetchModeImpl.SELECT;

		if (hbmLazy != null) {
			if (hbmLazy.equals( JaxbHbmLazyWithNoProxyEnum.FALSE )) {
				laziness = FetchType.EAGER;
			}
			else if (hbmLazy.equals( JaxbHbmLazyWithNoProxyEnum.NO_PROXY )) {
				// TODO: @LazyToOne(LazyToOneOption.PROXY) or @LazyToOne(LazyToOneOption.NO_PROXY)
			}
		}

		// allow fetch style to override laziness, if necessary
		if (constrained != null && ! constrained) {
			// NOTE SPECIAL CASE: one-to-one constrained=false cannot be proxied, so default to join and non-lazy
			laziness = FetchType.EAGER;
			fetch = JaxbSingularFetchModeImpl.JOIN;
		}
		else {
			if (hbmFetch == null) {
				if (hbmOuterJoin != null && hbmOuterJoin.equals( JaxbHbmOuterJoinEnum.TRUE ) ) {
					laziness = FetchType.EAGER;
					fetch = JaxbSingularFetchModeImpl.JOIN;
				}
			}
			else {
				if (hbmFetch.equals( JaxbHbmFetchStyleEnum.JOIN ) ) {
					laziness = FetchType.EAGER;
					fetch = JaxbSingularFetchModeImpl.JOIN;
				}
			}
		}

		fetchable.setFetch( laziness );
		fetchable.setFetchMode( fetch );
	}

	private static JaxbFilterImpl convert(JaxbHbmFilterType hbmFilter) {
		final var filter = new JaxbFilterImpl();
		filter.setName( hbmFilter.getName() );

		final boolean shouldAutoInjectAliases = hbmFilter.getAutoAliasInjection() == null
				|| hbmFilter.getAutoAliasInjection().equalsIgnoreCase( "true" );

		filter.setAutoAliasInjection( shouldAutoInjectAliases );
		filter.setCondition( hbmFilter.getCondition() );

		for ( Serializable content : hbmFilter.getContent() ) {
			if ( content instanceof String string ) {
				filter.setCondition( string );
			}
			else {
				final var hbmAliasMapping = (JaxbHbmFilterAliasMappingType) content;
				final var aliasMapping = new JaxbFilterImpl.JaxbAliasesImpl();
				aliasMapping.setAlias( hbmAliasMapping.getAlias() );
				aliasMapping.setEntity( hbmAliasMapping.getEntity() );
				aliasMapping.setTable( hbmAliasMapping.getTable() );
				filter.getAliases().add( aliasMapping );
			}
		}

		return filter;
	}

	private JaxbCascadeTypeImpl convertCascadeType(String cascadeStyleName) {
		final var cascadeType = new JaxbCascadeTypeImpl();

		if ( isNotEmpty( cascadeStyleName ) ) {
			cascadeStyleName =
					cascadeStyleName.toLowerCase( Locale.ROOT )
							.replaceAll( " ", "" );
			final String[] split = split( ",", cascadeStyleName );
			for ( String hbmCascade : split ) {
				boolean matched = false;
				if ( hbmCascade.contains( "all" ) ) {
					cascadeType.setCascadeAll( new JaxbEmptyTypeImpl() );
					matched = true;
				}
				if ( hbmCascade.contains( "persist" ) ) {
					cascadeType.setCascadePersist( new JaxbEmptyTypeImpl() );
					matched = true;
				}
				if (hbmCascade.contains( "merge" ) ) {
					cascadeType.setCascadeMerge( new JaxbEmptyTypeImpl() );
					matched = true;
				}
				if (hbmCascade.contains( "refresh" ) ) {
					cascadeType.setCascadeRefresh( new JaxbEmptyTypeImpl() );
					matched = true;
				}
				if (hbmCascade.contains( "evict" ) || hbmCascade.contains( "detach" ) ) {
					cascadeType.setCascadeDetach( new JaxbEmptyTypeImpl() );
					matched = true;
				}
				if (hbmCascade.contains( "delete" ) ) {
					cascadeType.setCascadeRemove( new JaxbEmptyTypeImpl() );
					matched = true;
				}
				if ( hbmCascade.contains( "none" ) ) {
					matched = true;
				}
				if ( !matched ) {
					handleUnsupported( "Unsupported cascade style: %s", hbmCascade );
				}
			}
		}
		return cascadeType;
	}

	private boolean isOrphanRemoval(String cascadeStyleName) {
		return isNotEmpty( cascadeStyleName )
			&& cascadeStyleName.toLowerCase( Locale.ROOT ).contains( "orphan" );
	}

	private String getFullyQualifiedClassName(String className) {
		// todo : right now we do both, we set the package into the XML and qualify the names; pick one...
		//		1) pass the names through as-is and set the package into the XML; the orm.xml reader
		//			would apply the package as needed
		//		2) qualify the name that we write into the XML, but the do not set the package into the XML;
		//			if going this route, would be better to leverage the normal hierarchical lookup for package
		// 			names which would mean passing along MappingDefaults (or maybe even the full "binding context")

		final String defaultPackageName = mappingXmlBinding.getRoot().getPackage();
		if ( isNotEmpty( className )
				&& className.indexOf( '.' ) < 0
				&& isNotEmpty( defaultPackageName ) ) {
			className = qualify( defaultPackageName, className );
		}
		return className;
	}


	private void validateEntity(JaxbHbmEntityBaseDefinition hbmEntity) {
		if ( !hbmEntity.getTuplizer().isEmpty() ) {
			handleUnsupported( "<tuplizer/> is not supported" );
		}
		if ( hbmEntity.getProxy() != null ) {
			handleUnsupported( "proxy attribute no longer supported" );
		}
	}

	private void handleUnsupportedContent(String description) {
		handleUnsupported(
				"Transformation of hbm.xml `%s` encountered unsupported content : %s",
				origin().toString(),
				description
		);
	}

	private Origin origin() {
		return hbmXmlBinding.getOrigin();
	}

	private void handleUnsupported(String message, Object... messageArgs) {
		handleUnsupported(
				null,
				message,
				messageArgs
		);
	}

	@FunctionalInterface
	private interface PickHandler {
		void handlePick(String message, Object... messageArgs);
	}

	private void handleUnsupported(PickHandler pickHandler, String message, Object... messageArgs) {
		switch ( unsupportedFeatureHandling ) {
			case ERROR -> throw new UnsupportedOperationException(
					String.format(
							Locale.ROOT,
							message,
							messageArgs
					)  + " (" + origin().getName() + " [" + origin().getType() + "]" + ")"
			);
			case PICK -> {
				if ( pickHandler != null ) {
					pickHandler.handlePick( message, messageArgs );
				}
			}
			case IGNORE -> TRANSFORMATION_LOGGER.debugf( message, messageArgs );
			case WARN -> TRANSFORMATION_LOGGER.warnf( message, messageArgs );
		}
	}

}
