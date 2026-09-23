package org.hibernate.boot.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.relational.naming.spi.PhysicalName;

import org.hibernate.mapping.PhysicalTable;
import org.hibernate.mapping.NamedTable;
import static org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper.identifier;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.MapsId;
import org.hibernate.AnnotationException;
import org.hibernate.AssertionFailure;
import org.hibernate.DuplicateMappingException;
import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.annotations.Imported;
import org.hibernate.boot.CacheRegionDefinition;
import org.hibernate.boot.mapping.internal.xml.PersistenceUnitMetadata;
import org.hibernate.boot.mapping.internal.xml.PersistenceUnitMetadataImpl;
import org.hibernate.boot.mapping.internal.context.MappingResolutionContributions;
import org.hibernate.boot.mapping.internal.context.TypeDefinitionRegistryStandardImpl;
import org.hibernate.boot.model.IdentifierGeneratorRegistration;
import org.hibernate.boot.model.NamedEntityGraphDefinition;
import org.hibernate.boot.model.TypeDefinition;
import org.hibernate.boot.model.TypeDefinitionRegistry;
import org.hibernate.boot.model.convert.internal.AttributeConverterManager;
import org.hibernate.boot.model.convert.internal.ConverterDescriptors;
import org.hibernate.boot.model.convert.spi.ConverterAutoApplyHandler;
import org.hibernate.boot.model.convert.spi.ConverterDescriptor;
import org.hibernate.boot.model.convert.spi.ConverterRegistry;
import org.hibernate.boot.model.convert.spi.RegisteredConversion;
import org.hibernate.boot.model.internal.AnnotatedClassType;
import org.hibernate.boot.model.internal.GeneratorBinder;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.AuxiliaryDatabaseObject;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.boot.query.NamedHqlQueryDefinition;
import org.hibernate.boot.query.NamedNativeQueryDefinition;
import org.hibernate.boot.query.NamedProcedureCallDefinition;
import org.hibernate.boot.query.NamedResultSetMappingDescriptor;
import org.hibernate.boot.query.internal.NamedProcedureCallDefinitionImpl;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.pipeline.internal.MappingResolutionOptions;
import org.hibernate.boot.spi.NaturalIdUniqueKeyBinder;
import org.hibernate.boot.spi.PropertyData;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.config.spi.StandardConverters;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.jpa.boot.spi.PersistenceUnitCallbackDefinition;
import org.hibernate.mapping.BasicValue;
import org.hibernate.generator.GeneratorCreationContext;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.DenormalizedTable;
import org.hibernate.mapping.FetchProfile;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.GeneratorSettings;
import org.hibernate.mapping.IdentifierCollection;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.KeyValue;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.PreparedGenerator;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.DiscriminatorType;
import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.property.access.spi.PropertyAccessStrategyResolver;
import org.hibernate.query.named.spi.NamedObjectRepository;
import org.hibernate.query.sqm.function.SqmFunctionDescriptor;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.usertype.CompositeUserType;
import org.hibernate.usertype.UserType;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.util.Collections.emptyList;
import static org.hibernate.boot.BootLogging.BOOT_LOGGER;
import static org.hibernate.boot.models.internal.ManagedTypeMetadata.isEmbeddable;
import static org.hibernate.boot.models.internal.ManagedTypeMetadata.isEntity;
import static org.hibernate.boot.models.internal.ManagedTypeMetadata.isMappedSuperclass;
import static org.hibernate.boot.model.naming.Identifier.toIdentifier;
import static org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl.fromExplicit;
import static org.hibernate.cfg.MappingSettings.DEFAULT_CATALOG;
import static org.hibernate.cfg.MappingSettings.DEFAULT_SCHEMA;

/**
 * The implementation of the {@linkplain InFlightMetadataCollector in-flight
 * metadata collector contract}.
 * <p>
 * The usage expectation is that this class is used until all Metadata info is
 * collected and then {@link #buildMetadataInstance} is called to generate
 * the complete (and immutable) Metadata object.
 *
 * @author Steve Ebersole
 */
public class InFlightMetadataCollectorImpl
		implements InFlightMetadataCollector, ConverterRegistry, GeneratorSettings {

	private final BootstrapContext bootstrapContext;
	private final MappingResolutionOptions buildingPlan;
	private final MappingResolutionContributions mappingContributions;
	private final SqmFunctionRegistry functionRegistry;

	private final List<PersistenceUnitCallbackDefinition> persistenceUnitLifecycleCallbackDefinitions =
			new ArrayList<>();
	private final PersistenceUnitMetadata persistenceUnitMetadata;

	private final AttributeConverterManager attributeConverterManager = new AttributeConverterManager();

	private final UUID uuid;

	private final Map<String,PersistentClass> entityBindingMap = new HashMap<>();
	private final Map<String,PersistentClass> entityBindingMapByJpaName = new HashMap<>();
	private final List<Component> composites = new ArrayList<>();
	private final Map<Class<?>, Component> genericComponentsMap = new HashMap<>();
	private final Map<ClassDetails, List<ClassDetails>> embeddableSubtypes = new HashMap<>();
	private final Map<Class<?>, DiscriminatorType<?>> embeddableDiscriminatorTypesMap = new HashMap<>();
	private final Map<String,Collection> collectionBindingMap = new HashMap<>();
	private final Map<String, PreparedGenerator<?>> preparedEntityIdentifierGenerators = new ConcurrentHashMap<>();
	private final Map<String, PreparedGenerator<?>> preparedCollectionIdentifierGenerators = new ConcurrentHashMap<>();
	private final Map<MappingRole, PreparedGenerator<?>> preparedValueGenerators = new ConcurrentHashMap<>();

	private final Map<String, FilterDefinition> filterDefinitionMap = new HashMap<>();
	private final Map<String, String> imports = new HashMap<>();

	private final TypeDefinitionRegistry typeDefRegistry = new TypeDefinitionRegistryStandardImpl();

	private Database database;

	private final Map<String, NamedHqlQueryDefinition<?>> namedQueryMap = new HashMap<>();
	private final Map<String, NamedNativeQueryDefinition<?>> namedNativeQueryMap = new HashMap<>();
	private final Map<String, NamedProcedureCallDefinition> namedProcedureCallMap = new HashMap<>();
	private final Map<String, NamedResultSetMappingDescriptor> sqlResultSetMappingMap = new HashMap<>();

	private final Map<String, NamedEntityGraphDefinition> namedEntityGraphMap = new HashMap<>();
	private final Map<String, FetchProfile> fetchProfileMap = new HashMap<>();
	private final Map<String, IdentifierGeneratorRegistration> identifierGeneratorRegistrationMap = new HashMap<>();

	private final Map<String, SqmFunctionDescriptor> sqlFunctionMap;

	final ConfigurationService configurationService;
	private final SerializedValueCollector serializedValues;

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// All the annotation-processing-specific state :(
	private final Set<String> defaultIdentifierGeneratorNames = new HashSet<>();
	private final Set<String> defaultNamedQueryNames = new HashSet<>();
	private final Set<String> defaultNamedNativeQueryNames = new HashSet<>();
	private final Set<String> defaultSqlResultSetMappingNames = new HashSet<>();
	private final Set<String> defaultNamedProcedureNames = new HashSet<>();
	private Map<String, MappedSuperclass> mappedSuperClasses;
	private Map<ClassDetails, Map<String, PropertyData>> propertiesAnnotatedWithMapsId;
	private Map<ClassDetails, Map<String, PropertyData>> propertiesAnnotatedWithIdAndToOne;
	private Map<String, String> mappedByResolver;
	private Map<String, String> propertyRefResolver;
	private Set<DelayedPropertyReferenceHandler> delayedPropertyReferenceHandlers;

	public InFlightMetadataCollectorImpl(
			BootstrapContext bootstrapContext,
			MappingResolutionOptions buildingPlan) {
		this( bootstrapContext, buildingPlan, MappingResolutionContributions.EMPTY );
	}

	public InFlightMetadataCollectorImpl(
			BootstrapContext bootstrapContext,
			MappingResolutionOptions buildingPlan,
			MappingResolutionContributions mappingContributions) {
		this.bootstrapContext = bootstrapContext;
		this.buildingPlan = buildingPlan;
		this.mappingContributions = mappingContributions == null ? MappingResolutionContributions.EMPTY : mappingContributions;

		uuid = UUID.randomUUID();

		persistenceUnitMetadata = new PersistenceUnitMetadataImpl();

		// we need this to be a ConcurrentHashMap for the one we ultimately pass along to the SF,
		// but is this the reference that gets passed along?
		sqlFunctionMap = new ConcurrentHashMap<>( this.mappingContributions.sqlFunctions() );
		functionRegistry = this.mappingContributions.functionRegistry() == null
				? new SqmFunctionRegistry()
				: this.mappingContributions.functionRegistry();

		this.mappingContributions.auxiliaryDatabaseObjects()
				.forEach( getDatabase()::addAuxiliaryDatabaseObject );

		this.mappingContributions.attributeConverters()
				.forEach( getConverterRegistry()::addAttributeConverter );

		configurationService = bootstrapContext.getConfigurationService();

		serializedValues = new SerializedValueCollector(
				JavaSerializationHandling.interpret(
						configurationService.getSettings().get( MappingSettings.JAVA_SERIALIZATION ) ) );
	}

	private Dialect getDialect() {
		return getDatabase().getJdbcEnvironment().getDialect();
	}

	@Override
	@Nullable
	public UUID getUUID() {
		return null;
	}

	@Override
	public MappingResolutionOptions getMappingResolutionOptions() {
		return buildingPlan;
	}

	@Override
	public BootstrapContext getBootstrapContext() {
		return bootstrapContext;
	}

	@Override
	public PersistenceUnitMetadata getPersistenceUnitMetadata() {
		return persistenceUnitMetadata;
	}

	@Override
	public TypeConfiguration getTypeConfiguration() {
		return bootstrapContext.getTypeConfiguration();
	}

	@Override
	public SqmFunctionRegistry getFunctionRegistry() {
		return functionRegistry;
	}

	@Override
	@Nonnull
	public Database getDatabase() {
		// important to delay this instantiation until as late as possible.
		if ( database == null ) {
			database = new Database( buildingPlan );
		}
		return database;
	}

	@Override
	public NamedObjectRepository buildNamedQueryRepository() {
		throw new UnsupportedOperationException( "#buildNamedQueryRepository should not be called on InFlightMetadataCollector" );
	}

	@Override
	public List<PersistenceUnitCallbackDefinition> getPersistenceUnitLifecycleCallbackDefinitions() {
		return List.copyOf( persistenceUnitLifecycleCallbackDefinitions );
	}

	@Override
	public void addPersistenceUnitLifecycleCallbackDefinition(PersistenceUnitCallbackDefinition callbackDefinition) {
		persistenceUnitLifecycleCallbackDefinitions.add( callbackDefinition );
	}

	@Override
	@Nonnull
	public Map<String, SqmFunctionDescriptor> getSqlFunctionMap() {
		return sqlFunctionMap;
	}

	@Override
	@Nonnull
	public Set<String> getContributors() {
		throw new UnsupportedOperationException();
	}

	@Override
	public void orderColumns(boolean forceOrdering) {
		// nothing to do
	}

	@Override
	public void validate() throws MappingException {
		// nothing to do
	}

	@Override
	public Set<MappedSuperclass> getMappedSuperclassMappingsCopy() {
		return new HashSet<>( mappedSuperClasses.values() );
	}

	@Override
	public void initSessionFactory(SessionFactoryImplementor sessionFactory) {
		throw new UnsupportedOperationException(
				"""
				You should not be building a SessionFactory from an in-flight metadata collector; \
				and of course we should better segment this in the API :)
				"""
		);
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Composite handling

	@Override
	public void registerComponent(Component component) {
		composites.add( component );
	}

	@Override
	public void visitRegisteredComponents(Consumer<Component> consumer) {
		composites.forEach( consumer );
	}

	@Override
	public void registerGenericComponent(Component component) {
		genericComponentsMap.put( component.getComponentClass(), component );
	}

	@Override
	public Component getGenericComponent(Class<?> componentClass) {
		return genericComponentsMap.get( componentClass );
	}

	@Override
	public void registerEmbeddableSubclass(ClassDetails superclass, ClassDetails subclass) {
		embeddableSubtypes.computeIfAbsent( superclass, c -> new ArrayList<>() ).add( subclass );
	}

	@Override
	public List<ClassDetails> getEmbeddableSubclasses(ClassDetails superclass) {
		final var subclasses = embeddableSubtypes.get( superclass );
		return subclasses != null ? subclasses : emptyList();
	}

	@Override
	public DiscriminatorType<?> resolveEmbeddableDiscriminatorType(
			Class<?> embeddableClass,
			Supplier<DiscriminatorType<?>> supplier) {
		return embeddableDiscriminatorTypesMap.computeIfAbsent( embeddableClass, k -> supplier.get() );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Entity handling

	@Override
	@Nonnull
	public java.util.Collection<PersistentClass> getEntityBindings() {
		return entityBindingMap.values();
	}

	@Override
	public Map<String, PersistentClass> getEntityBindingMap() {
		return entityBindingMap;
	}

	@Override
	@Nullable
	public PersistentClass getEntityBinding(@Nonnull String entityName) {
		return entityBindingMap.get( entityName );
	}

	@Override
	public void addEntityBinding(PersistentClass persistentClass) throws DuplicateMappingException {
		final String entityName = persistentClass.getEntityName();
		final String jpaEntityName = persistentClass.getJpaEntityName();
		if ( entityBindingMap.containsKey( entityName ) ) {
			throw new DuplicateMappingException( DuplicateMappingException.Type.ENTITY, entityName );
		}

		final var existingPersistentClass = entityBindingMapByJpaName.get( jpaEntityName );
		if ( existingPersistentClass != null ) {
			throw new DuplicateMappingException(
					String.format(
							"Entity classes [%s] and [%s] share the entity name '%s' (entity names must be distinct)",
							existingPersistentClass.getClassName(),
							persistentClass.getClassName(),
							jpaEntityName
					),
					DuplicateMappingException.Type.ENTITY,
					jpaEntityName
			);
		}

		entityBindingMap.put( entityName, persistentClass );
		entityBindingMapByJpaName.put( jpaEntityName, persistentClass );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Collection handling

	@Override
	@Nonnull
	public java.util.Collection<Collection> getCollectionBindings() {
		return collectionBindingMap.values();
	}

	@Override
	@Nullable
	public Collection getCollectionBinding(@Nonnull String role) {
		return collectionBindingMap.get( role );
	}

	@Override
	public void addCollectionBinding(Collection collection) throws DuplicateMappingException {
		final String collectionRole = collection.getRole();
		if ( collectionBindingMap.containsKey( collectionRole ) ) {
			throw new DuplicateMappingException( DuplicateMappingException.Type.COLLECTION, collectionRole );
		}
		collectionBindingMap.put( collectionRole, collection );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Hibernate Type handling


	@Override
	public TypeDefinitionRegistry getTypeDefinitionRegistry() {
		return typeDefRegistry;
	}

	@Override
	@Nullable
	public TypeDefinition getTypeDefinition(@Nonnull String registrationKey) {
		return typeDefRegistry.resolve( registrationKey );
	}

	@Override
	public void addTypeDefinition(TypeDefinition typeDefinition) {
		typeDefRegistry.register( typeDefinition );
	}

	@Override
	public void addJavaTypeRegistration(Class<?> javaType, JavaType<?> jtd) {
		getTypeConfiguration().getJavaTypeRegistry().addBaselineDescriptor( javaType, jtd );
	}

	@Override
	public void addJdbcTypeRegistration(int typeCode, JdbcType jdbcType) {
		getTypeConfiguration().getJdbcTypeRegistry().addDescriptor( typeCode, jdbcType );
	}

	private Map<Class<?>, Class<? extends EmbeddableInstantiator>> registeredInstantiators;

	@Override
	public void registerEmbeddableInstantiator(Class<?> embeddableType, Class<? extends EmbeddableInstantiator> instantiator) {
		if ( registeredInstantiators == null ) {
			registeredInstantiators = new HashMap<>();
		}
		registeredInstantiators.put( embeddableType, instantiator );
	}

	@Override
	public Class<? extends EmbeddableInstantiator> findRegisteredEmbeddableInstantiator(Class<?> embeddableType) {
		return registeredInstantiators == null ? null : registeredInstantiators.get( embeddableType );

	}

	private Map<Class<?>, Class<? extends CompositeUserType<?>>> registeredCompositeUserTypes;

	@Override
	public void registerCompositeUserType(Class<?> embeddableType, Class<? extends CompositeUserType<?>> userType) {
		if ( registeredCompositeUserTypes == null ) {
			registeredCompositeUserTypes = new HashMap<>();
		}
		registeredCompositeUserTypes.put( embeddableType, userType );
	}

	@Override
	public Class<? extends CompositeUserType<?>> findRegisteredCompositeUserType(Class<?> embeddableType) {
		return registeredCompositeUserTypes == null ? null : registeredCompositeUserTypes.get( embeddableType );

	}

	private Map<Class<?>, Class<? extends UserType<?>>> registeredUserTypes;
	@Override
	public void registerUserType(Class<?> basicType, Class<? extends UserType<?>> userType) {
		if ( registeredUserTypes == null ) {
			registeredUserTypes = new HashMap<>();
		}
		registeredUserTypes.put( basicType, userType );
	}

	@Override
	public Class<? extends UserType<?>> findRegisteredUserType(Class<?> basicType) {
		return registeredUserTypes == null ? null : registeredUserTypes.get( basicType );

	}

	private Map<CollectionClassification, CollectionTypeRegistrationDescriptor> collectionTypeRegistrations;

	@Override
	public void addCollectionTypeRegistration(
			CollectionClassification classification, CollectionTypeRegistrationDescriptor descriptor) {
		if ( collectionTypeRegistrations == null ) {
			collectionTypeRegistrations = new HashMap<>();
		}
		collectionTypeRegistrations.put( classification, descriptor );
	}

	@Override
	public CollectionTypeRegistrationDescriptor findCollectionTypeRegistration(CollectionClassification classification) {
		return collectionTypeRegistrations == null ? null : collectionTypeRegistrations.get( classification );

	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// attribute converters


	@Override
	public ConverterRegistry getConverterRegistry() {
		return this;
	}

	public AttributeConverterManager getAttributeConverterManager() {
		return attributeConverterManager;
	}

	@Override
	public void addAttributeConverter(Class<? extends AttributeConverter<?, ?>> converterClass) {
		attributeConverterManager.addConverter(
				ConverterDescriptors.of( converterClass, null, false ) );
	}

	@Override
	public void addOverridableConverter(Class<? extends AttributeConverter<?, ?>> converterClass) {
		attributeConverterManager.addConverter(
				ConverterDescriptors.of( converterClass, null, true ) );
	}

	@Override
	public void addAttributeConverter(ConverterDescriptor<?,?> descriptor) {
		attributeConverterManager.addConverter( descriptor );
	}

	@Override
	public void addRegisteredConversion(RegisteredConversion conversion) {
		attributeConverterManager.addRegistration( conversion );
	}

	@Override
	public ConverterAutoApplyHandler getAttributeConverterAutoApplyHandler() {
		return attributeConverterManager;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// filter definitions

	@Override
	@Nonnull
	public Map<String, FilterDefinition> getFilterDefinitions() {
		return filterDefinitionMap;
	}

	@Override
	@Nullable
	public FilterDefinition getFilterDefinition(@Nonnull String name) {
		return filterDefinitionMap.get( name );
	}

	@Override
	public void addFilterDefinition(FilterDefinition filterDefinition) {
		if ( filterDefinition == null || filterDefinition.getFilterName() == null ) {
			throw new IllegalArgumentException( "Filter definition object or name is null: "  + filterDefinition );
		}
		filterDefinitionMap.put( filterDefinition.getFilterName(), filterDefinition );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// fetch profiles

	@Override
	@Nonnull
	public java.util.Collection<FetchProfile> getFetchProfiles() {
		return fetchProfileMap.values();
	}

	@Override
	@Nullable
	public FetchProfile getFetchProfile(@Nonnull String name) {
		return fetchProfileMap.get( name );
	}

	@Override
	public void addFetchProfile(FetchProfile profile) {
		if ( profile == null || profile.getName() == null ) {
			throw new IllegalArgumentException( "Fetch profile object or name is null: " + profile );
		}
		final var old = fetchProfileMap.put( profile.getName(), profile );
		if ( old != null ) {
			BOOT_LOGGER.duplicatedFetchProfile( profile.getName() );
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// identifier generators

	@Override
	public IdentifierGeneratorRegistration getIdentifierGeneratorRegistration(String name) {
		if ( name == null ) {
			throw new IllegalArgumentException( "null is not a valid generator name" );
		}
		return identifierGeneratorRegistrationMap.get( name );
	}

	@Override
	public Map<String, IdentifierGeneratorRegistration> getIdentifierGeneratorRegistrations() {
		return Map.copyOf( identifierGeneratorRegistrationMap );
	}

	@Override
	@Nonnull
	public java.util.Collection<Table> collectTableMappings() {
		final ArrayList<Table> tables = new ArrayList<>();
		for ( Namespace namespace : getDatabase().getNamespaces() ) {
			tables.addAll( namespace.getTables() );
		}
		return tables;
	}

	@Override
	public void addIdentifierGeneratorRegistration(IdentifierGeneratorRegistration generator) {
		if ( generator == null || generator.getName() == null ) {
			throw new IllegalArgumentException( "Id generator object or name is null" );
		}
		else if ( !generator.getName().isEmpty()
					&& !defaultIdentifierGeneratorNames.contains( generator.getName() ) ) {
			final var old = identifierGeneratorRegistrationMap.put( generator.getName(), generator );
			if ( old != null && !old.equals( generator ) ) {
				throw new IllegalArgumentException( "Duplicate generator name '" + old.getName() + "'" );
			}
		}

	}

	@Override
	public void addDefaultIdentifierGeneratorRegistration(IdentifierGeneratorRegistration generator) {
		addIdentifierGeneratorRegistration( generator );
		defaultIdentifierGeneratorNames.add( generator.getName() );
	}



	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Named EntityGraph handling

	@Override
	@Nullable
	public NamedEntityGraphDefinition getNamedEntityGraph(@Nonnull String name) {
		return namedEntityGraphMap.get( name );
	}

	@Override
	@Nonnull
	public Map<String, NamedEntityGraphDefinition> getNamedEntityGraphs() {
		return namedEntityGraphMap;
	}

	@Override
	public void addNamedEntityGraph(NamedEntityGraphDefinition definition) {
		final String name = definition.name();
		final var previous = namedEntityGraphMap.put( name, definition );
		if ( previous != null ) {
			throw new DuplicateMappingException( DuplicateMappingException.Type.NAMED_ENTITY_GRAPH, name );
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Named query handling

	@Nullable
	public NamedHqlQueryDefinition<?> getNamedHqlQueryMapping(@Nonnull String name) {
		if ( name == null ) {
			throw new IllegalArgumentException( "null is not a valid query name" );
		}
		return namedQueryMap.get( name );
	}

	@Override
	public void visitNamedHqlQueryDefinitions(@Nonnull Consumer<NamedHqlQueryDefinition<?>> definitionConsumer) {
		namedQueryMap.values().forEach( definitionConsumer );
	}

	@Override
	public void addNamedQuery(NamedHqlQueryDefinition<?> def) {
		if ( def == null ) {
			throw new IllegalArgumentException( "Named query definition is null" );
		}
		else if ( def.getRegistrationName() == null ) {
			throw new IllegalArgumentException( "Named query definition name is null: " + def.getHqlString() );
		}
		else if ( !defaultNamedQueryNames.contains( def.getRegistrationName() ) ) {
			applyNamedQuery( def.getRegistrationName(), def );
		}
	}

	private void applyNamedQuery(String name, NamedHqlQueryDefinition<?> query) {
		checkQueryName( name );
		namedQueryMap.put( name.intern(), query );
	}

	private void checkQueryName(String name) throws DuplicateMappingException {
		if ( namedQueryMap.containsKey( name ) || namedNativeQueryMap.containsKey( name ) ) {
			throw new DuplicateMappingException( DuplicateMappingException.Type.QUERY, name );
		}
	}

	@Override
	public void addDefaultQuery(NamedHqlQueryDefinition<?> queryDefinition) {
		applyNamedQuery( queryDefinition.getRegistrationName(), queryDefinition );
		defaultNamedQueryNames.add( queryDefinition.getRegistrationName() );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Named native-query handling

	@Override
	@Nullable
	public NamedNativeQueryDefinition<?> getNamedNativeQueryMapping(@Nonnull String name) {
		return namedNativeQueryMap.get( name );
	}

	@Override
	public void visitNamedNativeQueryDefinitions(@Nonnull Consumer<NamedNativeQueryDefinition<?>> definitionConsumer) {
		namedNativeQueryMap.values().forEach( definitionConsumer );
	}

	@Override
	public void addNamedNativeQuery(NamedNativeQueryDefinition<?> def) {
		if ( def == null ) {
			throw new IllegalArgumentException( "Named native query definition object is null" );
		}
		else if ( def.getRegistrationName() == null ) {
			throw new IllegalArgumentException( "Named native query definition name is null: " + def.getSqlQueryString() );
		}
		else if ( !defaultNamedNativeQueryNames.contains( def.getRegistrationName() ) ) {
			applyNamedNativeQuery( def.getRegistrationName(), def );
		}
	}

	private void applyNamedNativeQuery(String name, NamedNativeQueryDefinition<?> query) {
		checkQueryName( name );
		namedNativeQueryMap.put( name.intern(), query );
	}

	@Override
	public void addDefaultNamedNativeQuery(NamedNativeQueryDefinition<?> query) {
		applyNamedNativeQuery( query.getRegistrationName(), query );
		defaultNamedNativeQueryNames.add( query.getRegistrationName() );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Named stored-procedure handling


	@Override
	@Nullable
	public NamedProcedureCallDefinition getNamedProcedureCallMapping(@Nonnull String name) {
		return namedProcedureCallMap.get( name );
	}

	@Override
	public void visitNamedProcedureCallDefinition(@Nonnull Consumer<NamedProcedureCallDefinition> definitionConsumer) {
		namedProcedureCallMap.values().forEach( definitionConsumer );
	}

	@Override
	public void addNamedProcedureCallDefinition(NamedProcedureCallDefinition definition) {
		if ( definition == null ) {
			throw new IllegalArgumentException( "Named query definition is null" );
		}
		else {
			final String name = definition.getRegistrationName();
			if ( !defaultNamedProcedureNames.contains( name ) ) {
				final var previous = namedProcedureCallMap.put( name, definition );
				if ( previous != null ) {
					throw new DuplicateMappingException( DuplicateMappingException.Type.PROCEDURE, name );
				}
			}
		}
	}

	@Override
	public void addDefaultNamedProcedureCall(NamedProcedureCallDefinitionImpl definition) {
		addNamedProcedureCallDefinition( definition );
		defaultNamedProcedureNames.add( definition.getRegistrationName() );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// result-set mapping handling

	@Override
	@Nullable
	public NamedResultSetMappingDescriptor getResultSetMapping(@Nonnull String name) {
		return sqlResultSetMappingMap.get( name );
	}

	@Override
	public void visitNamedResultSetMappingDefinition(
			@Nonnull Consumer<NamedResultSetMappingDescriptor> definitionConsumer) {
		sqlResultSetMappingMap.values().forEach( definitionConsumer );
	}

	@Override
	public void addResultSetMapping(NamedResultSetMappingDescriptor resultSetMappingDescriptor) {
		if ( resultSetMappingDescriptor == null ) {
			throw new IllegalArgumentException( "Result-set mapping was null" );
		}
		else {
			final String name = resultSetMappingDescriptor.getRegistrationName();
			if ( name == null ) {
				throw new IllegalArgumentException( "Result-set mapping name is null: " + resultSetMappingDescriptor );
			}
			else if ( !defaultSqlResultSetMappingNames.contains( name ) ) {
				applyResultSetMapping( resultSetMappingDescriptor );
			}
		}
	}

	public void applyResultSetMapping(NamedResultSetMappingDescriptor resultSetMappingDescriptor) {
		final var old = sqlResultSetMappingMap.put(
				resultSetMappingDescriptor.getRegistrationName(),
				resultSetMappingDescriptor
		);
		if ( old != null ) {
			throw new DuplicateMappingException(
					DuplicateMappingException.Type.RESULT_SET_MAPPING,
					resultSetMappingDescriptor.getRegistrationName()
			);
		}
	}

	@Override
	public void addDefaultResultSetMapping(NamedResultSetMappingDescriptor definition) {
		final String name = definition.getRegistrationName();
		if ( !defaultSqlResultSetMappingNames.contains( name ) ) {
			sqlResultSetMappingMap.remove( name );
		}
		applyResultSetMapping( definition );
		defaultSqlResultSetMappingNames.add( name );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// imports

	@Override
	@Nonnull
	public Map<String,String> getImports() {
		return imports;
	}

	@Override
	public void addImport(String importName, String className) {
		if ( importName == null || className == null ) {
			throw new IllegalArgumentException( "Import name or entity name is null" );
		}
		BOOT_LOGGER.importEntry( importName, className );
		final String old = imports.put( importName, className);
		if ( old != null ) {
			BOOT_LOGGER.importOverrodePrevious( importName, old );
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Table handling

	@Override
	public Table addTable(
			String schemaName,
			String catalogName,
			String name,
			String subselectFragment,
			boolean isAbstract,
			MetadataBuildingContext buildingContext,
			boolean isExplicit,
			String viewQuery) {
		final var database = getDatabase();
		final var namespace = locateNamespace( schemaName, catalogName, database, isExplicit );
		final var logicalName = name == null ? null : database.toLogicalName( name, isExplicit );
		if ( subselectFragment != null ) {
			return new org.hibernate.mapping.InlineView( buildingContext.getCurrentContributorName(),
					logicalName, subselectFragment, namespace );
		}
		else {
			final var existing = namespace.locateTable( logicalName );
			if ( existing != null ) {
				if ( existing.isView() != (viewQuery != null) ) {
					throw new MappingException( "Conflicting table and view mappings for " + logicalName );
				}
				if ( !isAbstract ) {
					existing.setAbstract( false );
				}
				return existing;
			}
			else {
				final var created = namespace.createTable(
						logicalName,
						physicalName ->
								viewQuery == null
										? new PhysicalTable( buildingContext.getCurrentContributorName(), namespace, physicalName, isAbstract )
										: new org.hibernate.mapping.DatabaseView( buildingContext.getCurrentContributorName(), namespace, physicalName, viewQuery )
				);
				getRelationalModelCorrespondences().registerTableCreationName( created, logicalName );
				return created;
			}
		}
	}

	private static Namespace locateNamespace(String schemaName, String catalogName, Database database) {
		return database.locateNamespace( database.toLogicalName( catalogName, false ), database.toLogicalName( schemaName, false ) );
	}

	private static Namespace locateNamespace(
			String schemaName,
			String catalogName,
			Database database,
			boolean isExplicit) {
		return database.locateNamespace(
				database.toLogicalName( catalogName, isExplicit ),
				database.toLogicalName( schemaName, isExplicit )
		);
	}

	@Override
	public DenormalizedTable addDenormalizedTable(
			String schemaName,
			String catalogName,
			String name,
			boolean isAbstract,
			PhysicalTable includedTable,
			MetadataBuildingContext buildingContext) throws DuplicateMappingException {
		final var database = getDatabase();
		final var namespace = locateNamespace( schemaName, catalogName, database );
		final var logicalName = name != null ? database.toLogicalName( name, false ) : null;

		if ( namespace.locateTable( logicalName ) != null ) {
			assert logicalName != null;
			throw new DuplicateMappingException( DuplicateMappingException.Type.TABLE, logicalName.toString() );
		}
		else {
			return namespace.createDenormalizedTable(
					logicalName,
					physicalTableName -> new DenormalizedTable(
							buildingContext.getCurrentContributorName(),
							namespace,
							physicalTableName,
							isAbstract,
							includedTable
					)
			);
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Mapping impl

	@Override
	public org.hibernate.type.Type getIdentifierType(String entityName) throws MappingException {
		final var persistentClass = entityBindingMap.get( entityName );
		if ( persistentClass == null ) {
			throw new MappingException( "persistent class not known: " + entityName );
		}
		return persistentClass.getIdentifier().getType();
	}

	@Override
	public String getIdentifierPropertyName(String entityName) throws MappingException {
		final var persistentClass = entityBindingMap.get( entityName );
		if ( persistentClass == null ) {
			throw new MappingException( "persistent class not known: " + entityName );
		}
		return persistentClass.hasIdentifierProperty()
				? persistentClass.getIdentifierProperty().getName()
				: null;
	}

	@Override
	public org.hibernate.type.Type getReferencedPropertyType(String entityName, String propertyName) throws MappingException {
		final var persistentClass = entityBindingMap.get( entityName );
		if ( persistentClass == null ) {
			throw new MappingException( "Persistent class not known: " + entityName );
		}
		final var referencedProperty = persistentClass.getReferencedProperty( propertyName );
		if ( referencedProperty == null ) {
			throw new MappingException( "Property not known: " + entityName + '.' + propertyName );
		}
		return referencedProperty.getType();
	}


	private org.hibernate.boot.mapping.internal.relational.RelationalModelCorrespondences relationalModelCorrespondences;

	@Override
	public org.hibernate.boot.mapping.internal.relational.RelationalModelCorrespondences getRelationalModelCorrespondences() {
		if ( relationalModelCorrespondences == null ) {
			relationalModelCorrespondences = new org.hibernate.boot.mapping.internal.relational.RelationalModelCorrespondences( getDatabase() );
		}
		return relationalModelCorrespondences;
	}

	private final Map<org.hibernate.relational.naming.spi.LogicalName,PhysicalName> logicalToPhysicalTableNameMap = new HashMap<>();
	private final Map<PhysicalName,org.hibernate.relational.naming.spi.LogicalName> physicalToLogicalTableNameMap = new HashMap<>();

	@Override
	public void addTableNameBinding(Identifier logicalName, Table table) {
		getRelationalModelCorrespondences().registerTableName( table,
				org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper.logicalName( logicalName ) );
		if ( table instanceof NamedTable namedTable ) {
			final var name = org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper.logicalName( logicalName );
			logicalToPhysicalTableNameMap.put( name, namedTable.getPhysicalName().objectName() );
			physicalToLogicalTableNameMap.put( namedTable.getPhysicalName().objectName(), name );
		}
	}

	@Override
	public void addTableNameBinding(String schema, String catalog, String logicalName, String realTableName, Table denormalizedSuperTable) {
		final var logicalNameIdentifier = getDatabase().toLogicalName( logicalName );
		final var identifier = getDatabase().toIdentifier( realTableName );
		final var physicalNameIdentifier = getDatabase().getJdbcEnvironment().getIdentifierHelper()
				.getPhysicalNameFactory().create( identifier.getText(), identifier.isQuoted() );

		logicalToPhysicalTableNameMap.put( logicalNameIdentifier, physicalNameIdentifier );
		physicalToLogicalTableNameMap.put( physicalNameIdentifier, logicalNameIdentifier );
	}

	@Override
	public String getLogicalTableName(Table ownerTable) {
		if ( ownerTable instanceof org.hibernate.mapping.InlineView view ) {
			return view.getLogicalName().toString();
		}
		final var logicalName = physicalToLogicalTableNameMap.get( ((NamedTable) ownerTable).getPhysicalName().objectName() );
		if ( logicalName == null ) {
			throw new MappingException( "Unable to find physical table: " + ownerTable.getName() );
		}
		return logicalName.toString();
	}

	@Override
	public String getPhysicalTableName(Identifier logicalName) {
		final var physicalName = logicalToPhysicalTableNameMap.get( org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper.logicalName( logicalName ) );
		return physicalName == null ? null : physicalName.toString();
	}

	@Override
	public String getPhysicalTableName(String logicalName) {
		return getPhysicalTableName( getDatabase().toIdentifier( logicalName ) );
	}

	/**
	 * Internal struct used to maintain xref between physical and logical column
	 * names for a table.  Mainly this is used to ensure that the defined NamingStrategy
	 * is not creating duplicate column names.
	 */
	private class TableColumnNameBinding implements Serializable {
		private final String tableName;
		private final Map<Identifier, Column> logicalToPhysical = new HashMap<>();

		private TableColumnNameBinding(String tableName) {
			this.tableName = tableName;
		}

		public void addBinding(Identifier logicalName, Column physicalColumn) {
			final String physicalName = physicalColumn.getQuotedName( getDialect() );
			final Column existing = logicalToPhysical.get( logicalName );
			if ( existing != null ) {
				final String existingName = existing.getQuotedName( getDialect() );
				final boolean same = logicalName.isQuoted()
						? physicalName.equals( existingName ) : physicalName.equalsIgnoreCase( existingName );
				if ( !same ) {
					throw new DuplicateMappingException(
							"Table [" + tableName + "] contains logical column name [" + logicalName
									+ "] referring to multiple physical column names: [" + existingName + "], [" + physicalName + "]",
							DuplicateMappingException.Type.COLUMN_BINDING, tableName + "." + logicalName );
				}
			}
			final Identifier existingLogical = findLogicalName( physicalName );
			if ( existingLogical != null && !existingLogical.equals( logicalName ) ) {
				throw new DuplicateMappingException(
						"Table [" + tableName + "] contains physical column name [" + physicalName
								+ "] referred to by multiple logical column names: [" + logicalName + "], [" + existingLogical + "]",
						DuplicateMappingException.Type.COLUMN_BINDING, tableName + "." + physicalName );
			}
			logicalToPhysical.put( logicalName, physicalColumn );
		}

		private Identifier findLogicalName(String physicalName) {
			for ( var entry : logicalToPhysical.entrySet() ) {
				if ( entry.getValue().getQuotedName( getDialect() ).equals( physicalName ) ) {
					return entry.getKey();
				}
			}
			return null;
		}
	}

	private Map<Table,TableColumnNameBinding> columnNameBindingByTableMap;

	@Override
	public void addColumnNameBinding(Table table, String logicalName, Column column) throws DuplicateMappingException {
		addColumnNameBinding( table, getDatabase().toIdentifier( logicalName ), column );
	}

	@Override
	public void addColumnNameBinding(Table table, Identifier logicalName, Column column) throws DuplicateMappingException {
		getRelationalModelCorrespondences().columnNames().register( table,
				org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper.logicalName( logicalName ), column );
		TableColumnNameBinding binding;

		if ( columnNameBindingByTableMap == null ) {
			columnNameBindingByTableMap = new HashMap<>();
			binding = null;
		}
		else {
			binding = columnNameBindingByTableMap.get( table );
		}

		if ( binding == null ) {
			binding = new TableColumnNameBinding( table.getName() );
			columnNameBindingByTableMap.put( table, binding );
		}

		binding.addBinding( logicalName, column );
	}

	@Override
	public String getPhysicalColumnName(Table table, String logicalName) throws MappingException {
		final Identifier identifier = getDatabase().toIdentifier( logicalName );
		if ( identifier == null ) {
			throw new MappingException( String.format(
					Locale.ENGLISH,
					"Column with logical name '%s' in table '%s' cannot be mapped to column identifier",
					logicalName,
					table.getName()
			) );
		}
		return getPhysicalColumnName( table, identifier );
	}

	@Override
	public String getPhysicalColumnName(Table table, Identifier logicalName) throws MappingException {
		if ( logicalName == null ) {
			throw new MappingException( "Logical column name cannot be null" );
		}

		Table currentTable = table;
		while ( currentTable != null ) {
			final TableColumnNameBinding binding = columnNameBindingByTableMap.get( currentTable );
			if ( binding != null ) {
				final Column physicalColumn = binding.logicalToPhysical.get( logicalName );
				if ( physicalColumn != null ) {
					return physicalColumn.getQuotedName( getDialect() );
				}
			}
			currentTable =
					currentTable instanceof DenormalizedTable denormalizedTable
							? denormalizedTable.getIncludedTable()
							: null;
		}

		assert table != null;
		throw new MappingException( "Unable to find column with logical name " + logicalName.render()
				+ " in table " + table.getName() );
	}

	@Override
	public String getLogicalColumnName(Table table, String physicalName) throws MappingException {
		return getLogicalColumnName( table, getDatabase().toIdentifier( physicalName ) );
	}


	@Override
	public String getLogicalColumnName(Table table, Identifier physicalName) throws MappingException {
		final String physicalNameString = physicalName.render( getDialect() );
		Identifier logicalName = null;
		Table currentTable = table;
		while ( currentTable != null ) {
			final TableColumnNameBinding binding = columnNameBindingByTableMap.get( currentTable );
			if ( binding != null ) {
				logicalName = binding.findLogicalName( physicalNameString );
				if ( logicalName != null ) {
					break;
				}
			}
			currentTable =
					currentTable instanceof DenormalizedTable denormalizedTable
							? denormalizedTable.getIncludedTable()
							: null;
		}

		if ( logicalName == null ) {
			assert table != null;
			throw new MappingException( "Unable to find column with physical name '"
					+ physicalNameString + "' in table '" + table.getName() + "'" );
		}

		return logicalName.toString();
	}

	@Override
	public void addAuxiliaryDatabaseObject(AuxiliaryDatabaseObject auxiliaryDatabaseObject) {
		getDatabase().addAuxiliaryDatabaseObject( auxiliaryDatabaseObject );
	}

	private final Map<String,AnnotatedClassType> annotatedClassTypeMap = new HashMap<>();

	@Override
	public AnnotatedClassType getClassType(ClassDetails clazz) {
		final var type = annotatedClassTypeMap.get( clazz.getName() );
		return type == null ? addClassType( clazz ) : type;
	}

	@Override
	public AnnotatedClassType addClassType(ClassDetails clazz) {
		final var type = getAnnotatedClassType( clazz );
		annotatedClassTypeMap.put( clazz.getName(), type );
		return type;
	}

	private static AnnotatedClassType getAnnotatedClassType(ClassDetails clazz) {
		if ( isEntity( clazz) ) {
			if ( isEmbeddable( clazz ) ) {
				throw new AnnotationException( "Invalid class annotated both '@Entity' and '@Embeddable': '" + clazz.getName() + "'" );
			}
			else if ( isMappedSuperclass( clazz ) ) {
				throw new AnnotationException( "Invalid class annotated both '@Entity' and '@MappedSuperclass': '" + clazz.getName() + "'" );
			}
			return AnnotatedClassType.ENTITY;
		}
		else if ( isEmbeddable( clazz ) ) {
			if ( isMappedSuperclass( clazz ) ) {
				throw new AnnotationException( "Invalid class annotated both '@Embeddable' and '@MappedSuperclass': '" + clazz.getName() + "'" );
			}
			return AnnotatedClassType.EMBEDDABLE;
		}
		else if ( isMappedSuperclass( clazz ) ) {
			return AnnotatedClassType.MAPPED_SUPERCLASS;
		}
		else if ( clazz.hasDirectAnnotationUsage( Imported.class ) ) {
			return AnnotatedClassType.IMPORTED;
		}
		else {
			return AnnotatedClassType.NONE;
		}
	}

	@Override
	public void addMappedSuperclass(ClassDetails type, MappedSuperclass mappedSuperclass) {
		if ( mappedSuperClasses == null ) {
			mappedSuperClasses = new HashMap<>();
		}
		mappedSuperClasses.put( type.getName(), mappedSuperclass );
	}

	@Override
	public void addMappedSuperclass(Class<?> type, MappedSuperclass mappedSuperclass) {
		if ( mappedSuperClasses == null ) {
			mappedSuperClasses = new HashMap<>();
		}
		mappedSuperClasses.put( type.getName(), mappedSuperclass );
	}

	@Override
	public MappedSuperclass getMappedSuperclass(ClassDetails type) {
		return mappedSuperClasses == null ? null : mappedSuperClasses.get( type.getName() );
	}

	@Override
	public MappedSuperclass getMappedSuperclass(Class<?> type) {
		return mappedSuperClasses == null ? null : mappedSuperClasses.get( type.getName() );
	}

	@Override
	public PropertyData getPropertyAnnotatedWithMapsId(ClassDetails entityType, String propertyName) {
		if ( propertiesAnnotatedWithMapsId == null ) {
			return null;
		}
		else {
			final var map = propertiesAnnotatedWithMapsId.get( entityType );
			return map == null ? null : map.get( propertyName );
		}
	}

	@Override
	public void addPropertyAnnotatedWithMapsId(ClassDetails entityType, PropertyData property) {
		if ( propertiesAnnotatedWithMapsId == null ) {
			propertiesAnnotatedWithMapsId = new HashMap<>();
		}
		propertiesAnnotatedWithMapsId.computeIfAbsent( entityType, k -> new HashMap<>() )
				.put( property.getAttributeMember().getDirectAnnotationUsage( MapsId.class ).value(), property );
	}

	@Override
	public PropertyData getPropertyAnnotatedWithIdAndToOne(ClassDetails entityType, String propertyName) {
		if ( propertiesAnnotatedWithIdAndToOne == null ) {
			return null;
		}
		else {
			final var map = propertiesAnnotatedWithIdAndToOne.get( entityType );
			return map == null ? null : map.get( propertyName );
		}
	}

	@Override
	public void addToOneAndIdProperty(ClassDetails entityType, PropertyData property) {
		if ( propertiesAnnotatedWithIdAndToOne == null ) {
			propertiesAnnotatedWithIdAndToOne = new HashMap<>();
		}
		propertiesAnnotatedWithIdAndToOne.computeIfAbsent( entityType, k -> new HashMap<>() )
				.put( property.getPropertyName(), property );
	}

	@Override
	public void addMappedBy(String entityName, String propertyName, String inversePropertyName) {
		if ( mappedByResolver == null ) {
			mappedByResolver = new HashMap<>();
		}
		mappedByResolver.put( entityName + "." + propertyName, inversePropertyName );
	}

	@Override
	public String getFromMappedBy(String entityName, String propertyName) {
		return mappedByResolver == null ? null : mappedByResolver.get( entityName + "." + propertyName );
	}

	@Override
	public void addPropertyReferencedAssociation(String entityName, String propertyName, String propertyRef) {
		if ( propertyRefResolver == null ) {
			propertyRefResolver = new HashMap<>();
		}
		propertyRefResolver.put( entityName + "." + propertyName, propertyRef );
	}

	@Override
	public String getPropertyReferencedAssociation(String entityName, String propertyName) {
		return propertyRefResolver == null ? null : propertyRefResolver.get( entityName + "." + propertyName );
	}

	private static class DelayedPropertyReferenceHandlerAnnotationImpl implements DelayedPropertyReferenceHandler {
		public final String referencedClass;
		public final String propertyName;
		public final boolean unique;

		public DelayedPropertyReferenceHandlerAnnotationImpl(String referencedClass, String propertyName, boolean unique) {
			this.referencedClass = referencedClass;
			this.propertyName = propertyName;
			this.unique = unique;
		}

		@Override
		public void process(InFlightMetadataCollector metadataCollector) {
			final var persistentClass = metadataCollector.getEntityBinding( referencedClass );
			if ( persistentClass == null ) {
				throw new MappingException( "property-ref to unmapped class: " + referencedClass );
			}

			final var property = persistentClass.getReferencedProperty( propertyName );
			if ( unique ) {
				( (SimpleValue) property.getValue() ).setAlternateUniqueKey( true );
			}
		}
	}

	@Override
	public void addPropertyReference(String referencedClass, String propertyName) {
		addDelayedPropertyReferenceHandler(
				new DelayedPropertyReferenceHandlerAnnotationImpl( referencedClass, propertyName, false )
		);
	}

	@Override
	public void addDelayedPropertyReferenceHandler(DelayedPropertyReferenceHandler handler) {
		if ( delayedPropertyReferenceHandlers == null ) {
			delayedPropertyReferenceHandlers = new HashSet<>();
		}
		delayedPropertyReferenceHandlers.add( handler );
	}

	@Override
	public void addUniquePropertyReference(String referencedClass, String propertyName) {
		addDelayedPropertyReferenceHandler(
				new DelayedPropertyReferenceHandlerAnnotationImpl( referencedClass, propertyName, true )
		);
	}

	private final Map<String,EntityTableXrefImpl> entityTableXrefMap = new HashMap<>();

	@Override
	public EntityTableXref getEntityTableXref(String entityName) {
		return entityTableXrefMap.get( entityName );
	}

	@Override
	public EntityTableXref addEntityTableXref(
			String entityName,
			Identifier primaryTableLogicalName,
			Table primaryTable,
			EntityTableXref superEntityTableXref) {
		final var entry = new EntityTableXrefImpl(
				primaryTableLogicalName,
				primaryTable,
				(EntityTableXrefImpl) superEntityTableXref
		);
		entityTableXrefMap.put( entityName, entry );
		return entry;
	}

	@Override
	public Map<String, Join> getJoins(String entityName) {
		final var xrefEntry = entityTableXrefMap.get( entityName );
		return xrefEntry == null ? null : xrefEntry.secondaryTableJoinMap;
	}

	private static final class EntityTableXrefImpl implements EntityTableXref {
		private final Identifier primaryTableLogicalName;
		private final Table primaryTable;
		private final EntityTableXrefImpl superEntityTableXref;

		//annotations needs a Map<String,Join>
		//private Map<Identifier,Join> secondaryTableJoinMap;
		private Map<String,Join> secondaryTableJoinMap;

		public EntityTableXrefImpl(
				Identifier primaryTableLogicalName, Table primaryTable, EntityTableXrefImpl superEntityTableXref) {
			this.primaryTableLogicalName = primaryTableLogicalName;
			this.primaryTable = primaryTable;
			this.superEntityTableXref = superEntityTableXref;
		}

		@Override
		public void addSecondaryTable(QualifiedTableName logicalQualifiedTableName, Join secondaryTableJoin) {
			final Identifier tableName = logicalQualifiedTableName.getTableName();

			if ( Identifier.areEqual(
				toIdentifier(
					new QualifiedTableName(
						toIdentifier( primaryTable.getCatalog() ),
						toIdentifier( primaryTable.getSchema() ),
						primaryTableLogicalName
					).render()
				),
				toIdentifier( logicalQualifiedTableName.render() ) ) ) {
				throw new DuplicateSecondaryTableException( tableName );
			}

			if ( secondaryTableJoinMap == null ) {
				//secondaryTableJoinMap = new HashMap<Identifier,Join>();
				//secondaryTableJoinMap.put( logicalName, secondaryTableJoin );
				secondaryTableJoinMap = new HashMap<>();
				secondaryTableJoinMap.put( tableName.getCanonicalName(), secondaryTableJoin );
			}
			else {
				//final Join existing = secondaryTableJoinMap.put( logicalName, secondaryTableJoin );
				final Join existing =
						secondaryTableJoinMap.put( tableName.getCanonicalName(), secondaryTableJoin );
				if ( existing != null ) {
					throw new DuplicateSecondaryTableException( tableName );
				}
			}
		}

		@Override
		public Table getPrimaryTable() {
			return primaryTable;
		}

		@Override
		public Table resolveTable(Identifier tableName) {
			if ( tableName == null ) {
				return primaryTable;
			}

			if ( Identifier.areEqual( primaryTableLogicalName, tableName ) ) {
				return primaryTable;
			}

			Join secondaryTableJoin = null;
			if ( secondaryTableJoinMap != null ) {
				//secondaryTableJoin = secondaryTableJoinMap.get( tableName );
				secondaryTableJoin = secondaryTableJoinMap.get( tableName.getCanonicalName() );
			}

			if ( secondaryTableJoin != null ) {
				return secondaryTableJoin.getTable();
			}

			if ( superEntityTableXref != null ) {
				return superEntityTableXref.resolveTable( tableName );
			}

			return null;
		}

		public Join locateJoin(Identifier tableName) {
			if ( tableName == null ) {
				return null;
			}

			Join join = null;
			if ( secondaryTableJoinMap != null ) {
				join = secondaryTableJoinMap.get( tableName.getCanonicalName() );
			}

			if ( join != null ) {
				return join;
			}

			if ( superEntityTableXref != null ) {
				return superEntityTableXref.locateJoin( tableName );
			}

			return null;
		}
	}

	/**
	 * Ugh!  But we need this done before we ask Envers to produce its entities.
	 */
	public void processSecondPasses(MetadataBuildingContext buildingContext) {
		composites.forEach( Component::completeShape );

		processPropertyReferences();

		secondPassCompileForeignKeys( buildingContext );

		processNaturalIdUniqueKeyBinders();

		processCachingOverrides();

	}

	@Override
	public void registerSerializedValue(BasicValue value) {
		serializedValues.register( value );
	}

	private void secondPassCompileForeignKeys(MetadataBuildingContext buildingContext) {
		int uniqueInteger = 0;
		final Set<ForeignKey> done = new HashSet<>();
		for ( var table : collectTableMappings() ) {
			table.setUniqueInteger( uniqueInteger++ );
			secondPassCompileForeignKeys( table, done, buildingContext );
		}
	}

	protected void secondPassCompileForeignKeys(Table table, Set<ForeignKey> done, MetadataBuildingContext buildingContext)
			throws MappingException {
		if ( table instanceof DenormalizedTable denormalizedTable ) {
			denormalizedTable.createDenormalizedForeignKeys( buildingContext );
		}
		final var dialect = getDialect();
		for ( var foreignKey : table.getForeignKeyCollection() ) {
			if ( !done.contains( foreignKey ) ) {
				done.add( foreignKey );
				final var referencedClass = foreignKey.resolveReferencedClass(this);
				if ( referencedClass.isJoinedSubclass() ) {
					secondPassCompileForeignKeys( referencedClass.getSuperclass().getTable(), done, buildingContext );
				}
				// the ForeignKeys created in the first pass did not have their referenced table initialized
				if ( foreignKey.getReferencedTable() == null ) {
					foreignKey.setReferencedTable( referencedClass.getTable() );
				}
				org.hibernate.boot.model.naming.internal.ForeignKeyNaming.finish( foreignKey, buildingContext );
				foreignKey.alignColumns();
			}
		}
	}

	private void processPropertyReferences() {
		if ( delayedPropertyReferenceHandlers != null ) {
			BOOT_LOGGER.processingAssociationPropertyReferences();
			for ( var delayedPropertyReferenceHandler : delayedPropertyReferenceHandlers ) {
				delayedPropertyReferenceHandler.process( this );
			}
			delayedPropertyReferenceHandlers.clear();
		}
	}

	private Map<String,NaturalIdUniqueKeyBinder> naturalIdUniqueKeyBinderMap;

	@Override
	public NaturalIdUniqueKeyBinder locateNaturalIdUniqueKeyBinder(String entityName) {
		return naturalIdUniqueKeyBinderMap == null ? null : naturalIdUniqueKeyBinderMap.get( entityName );
	}

	@Override
	public void registerNaturalIdUniqueKeyBinder(String entityName, NaturalIdUniqueKeyBinder ukBinder) {
		if ( naturalIdUniqueKeyBinderMap == null ) {
			naturalIdUniqueKeyBinderMap = new HashMap<>();
		}
		final var previous = naturalIdUniqueKeyBinderMap.put( entityName, ukBinder );
		if ( previous != null ) {
			throw new AssertionFailure( "Previous NaturalIdUniqueKeyBinder already registered for entity name : " + entityName );
		}
	}

	private void processNaturalIdUniqueKeyBinders() {
		if ( naturalIdUniqueKeyBinderMap != null ) {
			for ( var naturalIdUniqueKeyBinder : naturalIdUniqueKeyBinderMap.values() ) {
				naturalIdUniqueKeyBinder.process();
			}
			naturalIdUniqueKeyBinderMap.clear();
		}
	}

	private void processCachingOverrides() {
		if ( !mappingContributions.cacheRegionDefinitions().isEmpty() ) {
			for ( var cacheRegionDefinition : mappingContributions.cacheRegionDefinitions() ) {
				if ( cacheRegionDefinition.regionType() == CacheRegionDefinition.CacheRegionType.ENTITY ) {
					final var entityBinding = getEntityBinding( cacheRegionDefinition.role() );
					if ( entityBinding == null ) {
						throw new HibernateException(
								"Cache override referenced an unknown entity : " + cacheRegionDefinition.role()
						);
					}
					if ( !(entityBinding instanceof RootClass rootClass) ) {
						throw new HibernateException(
								"Cache override referenced a non-root entity : " + cacheRegionDefinition.role()
						);
					}
					entityBinding.setCached( true );
					rootClass.setCacheRegionName( cacheRegionDefinition.region() );
					rootClass.setCacheConcurrencyStrategy( cacheRegionDefinition.usage() );
					rootClass.setLazyPropertiesCacheable( cacheRegionDefinition.cacheLazy() );
				}
				else if ( cacheRegionDefinition.regionType() == CacheRegionDefinition.CacheRegionType.COLLECTION ) {
					final var collectionBinding = getCollectionBinding( cacheRegionDefinition.role() );
					if ( collectionBinding == null ) {
						throw new HibernateException(
								"Cache override referenced an unknown collection role : " + cacheRegionDefinition.role()
						);
					}
					collectionBinding.setCacheRegionName( cacheRegionDefinition.region() );
					collectionBinding.setCacheConcurrencyStrategy( cacheRegionDefinition.usage() );
				}
			}
		}
	}

	/**
	 * Builds the complete and immutable Metadata instance from the collected info.
	 *
	 * @return The complete and immutable Metadata instance
	 */
	public MetadataImpl buildMetadataInstance(MetadataBuildingContext buildingContext) {
		processSecondPasses( buildingContext );
		processGeneratorContributions();
		org.hibernate.boot.mapping.internal.materialize.IndexMappingMaterializer.finishIndexes( buildingContext );
		org.hibernate.boot.mapping.internal.materialize.UniqueKeyMappingMaterializer.finishColumnUniqueKeys(
				collectTableMappings(), buildingContext );

		try {
			serializedValues.report( bootstrapContext.getTypeConfiguration() );
			return new MetadataImpl(
					uuid,
					buildingPlan,
					entityBindingMap,
					composites,
					genericComponentsMap,
					embeddableDiscriminatorTypesMap,
					classKeyedMappedSuperclasses(),
					collectionBindingMap,
					typeDefRegistry.copyRegistrationMap(),
					filterDefinitionMap,
					fetchProfileMap,
					imports,
					identifierGeneratorRegistrationMap,
					namedQueryMap,
					namedNativeQueryMap,
					namedProcedureCallMap,
					sqlResultSetMappingMap,
					namedEntityGraphMap,
					functionRegistry,
					sqlFunctionMap,
					getPersistenceUnitLifecycleCallbackDefinitions(),
					getDatabase(),
					preparedEntityIdentifierGenerators,
					preparedCollectionIdentifierGenerators,
					preparedValueGenerators,
					bootstrapContext
			);
		}
		finally {
			getBootstrapContext().release();
		}
	}

	private void processGeneratorContributions() {
		final var dialect = getDialect();

		for ( var entityBinding : entityBindingMap.values() ) {
			entityBinding.assignCheckConstraintsToTable( dialect, bootstrapContext.getTypeConfiguration() );
			if ( entityBinding instanceof RootClass rootClass ) {
				handleIdentifierValueBinding(
						entityBinding.getIdentifier(),
						dialect,
						rootClass,
						entityBinding.getIdentifierProperty(),
						rootClass.getEntityName(),
						preparedEntityIdentifierGenerators
				);
			}
			for ( var property : entityBinding.getProperties() ) {
				handleValueGenerator( property );
			}
		}

		for ( var collection : collectionBindingMap.values() ) {
			if ( collection instanceof IdentifierCollection identifierCollection ) {
				handleIdentifierValueBinding(
						identifierCollection.getIdentifier(),
						dialect,
						null,
						null,
						collection.getRole(),
						preparedCollectionIdentifierGenerators
				);
			}
		}
	}

	private void handleValueGenerator(Property property) {
		final var descriptor = property.getValueGeneratorCreator();
		final MappingRole role = property.getMappingRole();
		if ( descriptor != null && role != null ) {
			final var context = new BootPropertyGeneratorCreationContext(
					property,
					this,
					getDatabase(),
					bootstrapContext.getServiceRegistry()
			);
			if ( descriptor.isExportable( context ) && !preparedValueGenerators.containsKey( role ) ) {
				preparedValueGenerators.put( role, descriptor.prepareGenerator( context ) );
			}
		}
		if ( property.getValue() instanceof Component component ) {
			component.getProperties().forEach( this::handleValueGenerator );
		}
	}

	private record BootPropertyGeneratorCreationContext(
			Property property,
			GeneratorSettings defaults,
			Database database,
			ServiceRegistry serviceRegistry)
			implements GeneratorCreationContext {
		@Override
		public Database getDatabase() {
			return database;
		}

		@Override
		public ServiceRegistry getServiceRegistry() {
			return serviceRegistry;
		}

		@Override
		public String getDefaultCatalog() {
			return defaults.getDefaultCatalog();
		}

		@Override
		public String getDefaultSchema() {
			return defaults.getDefaultSchema();
		}

		@Override
		public RootClass getRootClass() {
			return property.getPersistentClass().getRootClass();
		}

		@Override
		public PersistentClass getPersistentClass() {
			return property.getPersistentClass();
		}

		@Override
		public Property getProperty() {
			return property;
		}

		@Override
		public Value getValue() {
			return property.getValue();
		}

		@Override
		public MemberDetails getMemberDetails() {
			return property.getMemberDetails();
		}

		@Override
		public SqlStringGenerationContext getSqlStringGenerationContext() {
			return defaults.getSqlStringGenerationContext();
		}
	}

	private Map<Class<?>, MappedSuperclass> classKeyedMappedSuperclasses() {
		if ( mappedSuperClasses == null ) {
			return null;
		}
		final Map<Class<?>, MappedSuperclass> result = new HashMap<>();
		mappedSuperClasses.values().forEach( mappedSuperclass -> result.put( mappedSuperclass.getMappedClass(), mappedSuperclass ) );
		return result;
	}

	private void handleIdentifierValueBinding(
			KeyValue identifierValueBinding,
			Dialect dialect,
			RootClass entityBinding,
			Property identifierProperty,
			String role,
			Map<String, PreparedGenerator<?>> preparedGenerators) {
		try {
			final var preparedGenerator = GeneratorBinder.prepareIdentifierGeneratorForRelationalModel(
					identifierValueBinding,
					dialect,
					entityBinding,
					identifierProperty,
					this,
					getDatabase(),
					bootstrapContext.getServiceRegistry(),
					bootstrapContext.getServiceRegistry().requireService( PropertyAccessStrategyResolver.class )
			);
			if ( preparedGenerator != null ) {
				preparedGenerators.put( role, preparedGenerator );
			}
		}
		catch (MappingException e) {
			// Ignore this for now, the reasoning being "non-reflective" binding as needed
			// by tools. We want to hold off requiring classes being present until we
			// try to build the SF. Here, just building the Metadata, it is "ok" for an
			// exception to occur, the same exception will happen later as we build the SF.
			BOOT_LOGGER.ignoringExceptionBuildingIdentifierGenerator( e );
		}
	}

	@Override
	public String getDefaultCatalog() {
		final String defaultCatalog = configurationService.getSetting( DEFAULT_CATALOG, StandardConverters.STRING );
		return defaultCatalog == null ? persistenceUnitMetadata.getDefaultCatalog() : defaultCatalog;
	}

	@Override
	public String getDefaultSchema() {
		final String defaultSchema = configurationService.getSetting( DEFAULT_SCHEMA, StandardConverters.STRING );
		return defaultSchema == null ? persistenceUnitMetadata.getDefaultSchema() : defaultSchema;
	}

	@Override
	public SqlStringGenerationContext getSqlStringGenerationContext() {
		return fromExplicit( database.getJdbcEnvironment(), database, getDefaultCatalog(), getDefaultSchema() );
	}
}
