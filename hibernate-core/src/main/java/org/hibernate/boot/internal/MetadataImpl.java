package org.hibernate.boot.internal;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.boot.model.IdentifierGeneratorRegistration;
import org.hibernate.boot.model.NamedEntityGraphDefinition;
import org.hibernate.boot.model.TypeDefinition;
import org.hibernate.boot.model.relational.ColumnOrderingStrategy;
import org.hibernate.boot.model.relational.ColumnOrderingStrategyLegacy;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.query.NamedHqlQueryDefinition;
import org.hibernate.boot.query.NamedNativeQueryDefinition;
import org.hibernate.boot.query.NamedProcedureCallDefinition;
import org.hibernate.boot.query.NamedResultSetMappingDescriptor;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.service.UnknownServiceException;
import org.hibernate.boot.pipeline.internal.MappingResolutionOptions;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.bytecode.enhance.internal.EnhancementCapabilityCheck;
import org.hibernate.bytecode.enhance.internal.EnhancementVersionCheck;
import org.hibernate.bytecode.enhance.internal.agent.AgentEnhancementReport;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.jpa.boot.spi.PersistenceUnitCallbackDefinition;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.FetchProfile;
import org.hibernate.mapping.FilterConfiguration;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PreparedGenerator;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.UserDefinedObjectType;
import org.hibernate.mapping.UserDefinedType;
import org.hibernate.metamodel.mapping.DiscriminatorType;
import org.hibernate.query.named.internal.NamedObjectRepositoryImpl;
import org.hibernate.query.named.spi.NamedObjectRepository;
import org.hibernate.query.sqm.function.SqmFunctionDescriptor;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator.ActionGrouping;
import org.hibernate.type.spi.TypeConfiguration;

import static java.util.Collections.emptySet;
import static org.hibernate.cfg.AvailableSettings.EVENT_LISTENER_PREFIX;
import static org.hibernate.internal.util.StringHelper.splitAtCommas;
import static org.hibernate.internal.util.collections.CollectionHelper.mapOfSize;

/**
 * Container for configuration data collected during binding the metamodel.
 *
 * @author Steve Ebersole
 * @author Hardy Ferentschik
 * @author Gail Badner
 */
public class MetadataImpl implements MetadataImplementor, Serializable {

	private final @Nonnull UUID uuid;
	private final MappingResolutionOptions metadataBuildingOptions;
	private Boolean temporalPreservationEnabled;
	private final BootstrapContext bootstrapContext;

	private final Map<String,PersistentClass> entityBindingMap;
	private final List<Component> composites;
	private final Map<Class<?>, Component> genericComponentsMap;
	private final Map<Class<?>, DiscriminatorType<?>> embeddableDiscriminatorTypesMap;
	private final Map<Class<?>, MappedSuperclass> mappedSuperclassMap;
	private final Map<String,Collection> collectionBindingMap;
	private final Map<String, TypeDefinition> typeDefinitionMap;
	private final Map<String, FilterDefinition> filterDefinitionMap;
	private final Map<String, FetchProfile> fetchProfileMap;
	private final Map<String, String> imports;
	private final Map<String, IdentifierGeneratorRegistration> identifierGeneratorRegistrationMap;
	private final Map<String, NamedHqlQueryDefinition<?>> namedQueryMap;
	private final Map<String, NamedNativeQueryDefinition<?>> namedNativeQueryMap;
	private final Map<String, NamedProcedureCallDefinition> namedProcedureCallMap;
	private final Map<String, NamedResultSetMappingDescriptor> sqlResultSetMappingMap;
	private final Map<String, NamedEntityGraphDefinition> namedEntityGraphMap;
	private final SqmFunctionRegistry functionRegistry;
	private final Map<String, SqmFunctionDescriptor> sqlFunctionMap;
	private final List<PersistenceUnitCallbackDefinition> persistenceUnitLifecycleCallbackDefinitions;
	private final Database database;
	private final transient Map<String, PreparedGenerator<?>> preparedEntityIdentifierGenerators;
	private final transient Map<String, PreparedGenerator<?>> preparedCollectionIdentifierGenerators;
	private final transient Map<MappingRole, PreparedGenerator<?>> preparedValueGenerators;

	public MetadataImpl(
			UUID uuid,
			MappingResolutionOptions metadataBuildingOptions,
			Map<String, PersistentClass> entityBindingMap,
			List<Component> composites,
			Map<Class<?>, Component> genericComponentsMap,
			Map<Class<?>, DiscriminatorType<?>> embeddableDiscriminatorTypesMap,
			Map<Class<?>, MappedSuperclass> mappedSuperclassMap,
			Map<String, Collection> collectionBindingMap,
			Map<String, TypeDefinition> typeDefinitionMap,
			Map<String, FilterDefinition> filterDefinitionMap,
			Map<String, FetchProfile> fetchProfileMap,
			Map<String, String> imports,
			Map<String, IdentifierGeneratorRegistration> identifierGeneratorRegistrationMap,
			Map<String, NamedHqlQueryDefinition<?>> namedQueryMap,
			Map<String, NamedNativeQueryDefinition<?>> namedNativeQueryMap,
			Map<String, NamedProcedureCallDefinition> namedProcedureCallMap,
			Map<String, NamedResultSetMappingDescriptor> sqlResultSetMappingMap,
			Map<String, NamedEntityGraphDefinition> namedEntityGraphMap,
			SqmFunctionRegistry functionRegistry,
			Map<String, SqmFunctionDescriptor> sqlFunctionMap,
			List<PersistenceUnitCallbackDefinition> persistenceUnitLifecycleCallbackDefinitions,
			Database database,
			BootstrapContext bootstrapContext) {
		this(
				uuid,
				metadataBuildingOptions,
				entityBindingMap,
				composites,
				genericComponentsMap,
				embeddableDiscriminatorTypesMap,
				mappedSuperclassMap,
				collectionBindingMap,
				typeDefinitionMap,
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
				persistenceUnitLifecycleCallbackDefinitions,
				database,
				null,
				null,
				null,
				bootstrapContext
		);
	}

	public MetadataImpl(
			UUID uuid,
			MappingResolutionOptions metadataBuildingOptions,
			Map<String, PersistentClass> entityBindingMap,
			List<Component> composites,
			Map<Class<?>, Component> genericComponentsMap,
			Map<Class<?>, DiscriminatorType<?>> embeddableDiscriminatorTypesMap,
			Map<Class<?>, MappedSuperclass> mappedSuperclassMap,
			Map<String, Collection> collectionBindingMap,
			Map<String, TypeDefinition> typeDefinitionMap,
			Map<String, FilterDefinition> filterDefinitionMap,
			Map<String, FetchProfile> fetchProfileMap,
			Map<String, String> imports,
			Map<String, IdentifierGeneratorRegistration> identifierGeneratorRegistrationMap,
			Map<String, NamedHqlQueryDefinition<?>> namedQueryMap,
			Map<String, NamedNativeQueryDefinition<?>> namedNativeQueryMap,
			Map<String, NamedProcedureCallDefinition> namedProcedureCallMap,
			Map<String, NamedResultSetMappingDescriptor> sqlResultSetMappingMap,
			Map<String, NamedEntityGraphDefinition> namedEntityGraphMap,
			SqmFunctionRegistry functionRegistry,
			Map<String, SqmFunctionDescriptor> sqlFunctionMap,
			List<PersistenceUnitCallbackDefinition> persistenceUnitLifecycleCallbackDefinitions,
			Database database,
			Map<String, PreparedGenerator<?>> preparedEntityIdentifierGenerators,
			Map<String, PreparedGenerator<?>> preparedCollectionIdentifierGenerators,
			Map<MappingRole, PreparedGenerator<?>> preparedValueGenerators,
			BootstrapContext bootstrapContext) {
		this.uuid = uuid;
		this.metadataBuildingOptions = metadataBuildingOptions;
		this.entityBindingMap = entityBindingMap;
		this.composites = composites;
		this.genericComponentsMap = genericComponentsMap;
		this.embeddableDiscriminatorTypesMap = embeddableDiscriminatorTypesMap;
		this.mappedSuperclassMap = mappedSuperclassMap;
		this.collectionBindingMap = collectionBindingMap;
		this.typeDefinitionMap = typeDefinitionMap;
		this.filterDefinitionMap = filterDefinitionMap;
		this.fetchProfileMap = fetchProfileMap;
		this.imports = imports;
		this.identifierGeneratorRegistrationMap = identifierGeneratorRegistrationMap;
		this.namedQueryMap = namedQueryMap;
		this.namedNativeQueryMap = namedNativeQueryMap;
		this.namedProcedureCallMap = namedProcedureCallMap;
		this.sqlResultSetMappingMap = sqlResultSetMappingMap;
		this.namedEntityGraphMap = namedEntityGraphMap;
		this.functionRegistry = functionRegistry;
		this.sqlFunctionMap = sqlFunctionMap;
		this.persistenceUnitLifecycleCallbackDefinitions = persistenceUnitLifecycleCallbackDefinitions;
		this.database = database;
		this.preparedEntityIdentifierGenerators = preparedEntityIdentifierGenerators;
		this.preparedCollectionIdentifierGenerators = preparedCollectionIdentifierGenerators;
		this.preparedValueGenerators = preparedValueGenerators;
		this.bootstrapContext = bootstrapContext;
	}

	@Override
	public PreparedGenerator<?> consumePreparedEntityIdentifierGenerator(String rootEntityName) {
		return preparedEntityIdentifierGenerators == null
				? null
				: preparedEntityIdentifierGenerators.remove( rootEntityName );
	}

	@Override
	public PreparedGenerator<?> consumePreparedCollectionIdentifierGenerator(String collectionRole) {
		return preparedCollectionIdentifierGenerators == null
				? null
				: preparedCollectionIdentifierGenerators.remove( collectionRole );
	}

	@Override
	public PreparedGenerator<?> consumePreparedValueGenerator(MappingRole propertyRole) {
		return preparedValueGenerators == null || propertyRole == null
				? null
				: preparedValueGenerators.remove( propertyRole );
	}

	@Override
	public MappingResolutionOptions getMappingResolutionOptions() {
		return metadataBuildingOptions;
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
	public List<PersistenceUnitCallbackDefinition> getPersistenceUnitLifecycleCallbackDefinitions() {
		return persistenceUnitLifecycleCallbackDefinitions;
	}

	@Override
	public UUID getUUID() {
		return uuid;
	}

	@Override
	@Nonnull
	public Database getDatabase() {
		return database;
	}

	@Override
	@Nonnull
	public java.util.Collection<PersistentClass> getEntityBindings() {
		return entityBindingMap.values();
	}

	@Override
	@Nullable
	public PersistentClass getEntityBinding(@Nonnull String entityName) {
		return entityBindingMap.get( entityName );
	}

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
	@Nonnull
	public Map<String, String> getImports() {
		return imports;
	}

	@Override
	@Nullable
	public NamedHqlQueryDefinition<?> getNamedHqlQueryMapping(@Nonnull String name) {
		return namedQueryMap.get( name );
	}

	@Override
	public void visitNamedHqlQueryDefinitions(@Nonnull Consumer<NamedHqlQueryDefinition<?>> definitionConsumer) {
		namedQueryMap.values().forEach( definitionConsumer );
	}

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
	@Nullable
	public NamedProcedureCallDefinition getNamedProcedureCallMapping(@Nonnull String name) {
		return namedProcedureCallMap.get( name );
	}

	@Override
	public void visitNamedProcedureCallDefinition(@Nonnull Consumer<NamedProcedureCallDefinition> definitionConsumer) {
		namedProcedureCallMap.values().forEach( definitionConsumer );
	}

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
	@Nullable
	public TypeDefinition getTypeDefinition(@Nonnull String typeName) {
		return typeDefinitionMap.get( typeName );
	}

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
	@Nullable
	public FetchProfile getFetchProfile(@Nonnull String name) {
		return fetchProfileMap.get( name );
	}

	@Override
	@Nonnull
	public java.util.Collection<FetchProfile> getFetchProfiles() {
		return fetchProfileMap.values();
	}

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
	public IdentifierGeneratorRegistration getIdentifierGeneratorRegistration(String name) {
		return identifierGeneratorRegistrationMap.get( name );
	}

	@Override
	public Map<String, IdentifierGeneratorRegistration> getIdentifierGeneratorRegistrations() {
		return Map.copyOf( identifierGeneratorRegistrationMap );
	}

	@Override
	@Nonnull
	public Map<String, SqmFunctionDescriptor> getSqlFunctionMap() {
		return sqlFunctionMap;
	}

	@Override
	@Nonnull
	public Set<String> getContributors() {
		final HashSet<String> contributors = new HashSet<>();
		entityBindingMap.forEach( (s, persistentClass)
				-> contributors.add( persistentClass.getContributor() ) );
		for ( var namespace : database.getNamespaces() ) {
			for ( var table : namespace.getTables() ) {
				contributors.add( table.getContributor() );
			}
			for ( var sequence : namespace.getSequences() ) {
				contributors.add( sequence.getContributor() );
			}
		}
		return contributors;
	}

	@Override
	@Nonnull
	public java.util.Collection<Table> collectTableMappings() {
		final ArrayList<Table> tables = new ArrayList<>();
		for ( var namespace : database.getNamespaces() ) {
			tables.addAll( namespace.getTables() );
		}
		return tables;
	}

	@Override
	public NamedObjectRepository buildNamedQueryRepository() {
		return new NamedObjectRepositoryImpl(
				mapOfSize( namedQueryMap.size() ),
				mapOfSize( namedNativeQueryMap.size() ),
				mapOfSize( namedProcedureCallMap.size() ),
				mapOfSize( sqlResultSetMappingMap.size() )
		);
	}

	@Override
	public void orderColumns(boolean forceOrdering) {
		final var columnOrderingStrategy = metadataBuildingOptions.getColumnOrderingStrategy();
		// No need to order columns when using the no-op strategy
		if ( columnOrderingStrategy != ColumnOrderingStrategyLegacy.INSTANCE ) {
			final boolean shouldOrderTableColumns = forceOrdering || shouldOrderTableColumns();
			for ( var namespace : database.getNamespaces() ) {
				if ( shouldOrderTableColumns ) {
					for ( var table : namespace.getTables() ) {
						handleTable( table, columnOrderingStrategy );
						handlePrimaryKey( table, columnOrderingStrategy );
						handleForeignKeys( table, columnOrderingStrategy );
					}
				}
				for ( var userDefinedType : namespace.getUserDefinedTypes() ) {
					handleUDT( userDefinedType, columnOrderingStrategy );
				}
			}
		}
	}

	private void handleTable(Table table, ColumnOrderingStrategy columnOrderingStrategy) {
		final var tableColumns = columnOrderingStrategy.orderTableColumns( table, this );
		if ( tableColumns != null ) {
			table.reorderColumns( tableColumns );
		}
	}

	private void handleUDT(UserDefinedType userDefinedType, ColumnOrderingStrategy columnOrderingStrategy) {
		if ( userDefinedType instanceof UserDefinedObjectType objectType
				&& objectType.getColumns().size() > 1 ) {
			final var objectTypeColumns =
					columnOrderingStrategy.orderUserDefinedTypeColumns( objectType, this );
			if ( objectTypeColumns != null ) {
				objectType.reorderColumns( objectTypeColumns );
			}
		}
	}

	private void handleForeignKeys(Table table, ColumnOrderingStrategy columnOrderingStrategy) {
		for ( var foreignKey : table.getForeignKeyCollection() ) {
			final var columns = foreignKey.getColumns();
			if ( foreignKey.getResolvedColumnMappings() != null && foreignKey.isReferenceToPrimaryKey() ) {
				handlePrimaryKey( foreignKey.getReferencedTable(), columnOrderingStrategy );
				foreignKey.alignColumns();
				continue;
			}
			if ( columns.size() > 1 ) {
				if ( foreignKey.getReferencedColumns().isEmpty() ) {
					final var targetPrimaryKey =
							foreignKey.getReferencedTable().getPrimaryKey();
					// Make sure we order the columns of the primary key first,
					// so that foreign key ordering can rely on this
					if ( targetPrimaryKey.getOriginalOrder() == null ) {
						final var primaryKeyColumns =
								columnOrderingStrategy.orderConstraintColumns( targetPrimaryKey, this );
						if ( primaryKeyColumns != null ) {
							targetPrimaryKey.reorderColumns( primaryKeyColumns );
						}
					}

					// Patch up the order of foreign keys based on new order of the target primary key
					final int[] originalPrimaryKeyOrder = targetPrimaryKey.getOriginalOrder();
					if ( originalPrimaryKeyOrder != null ) {
						final var foreignKeyColumnsCopy = new ArrayList<>( columns );
						if ( originalPrimaryKeyOrder.length == foreignKeyColumnsCopy.size() ) {
							for ( int i = 0; i < foreignKeyColumnsCopy.size(); i++ ) {
								columns.set( i, foreignKeyColumnsCopy.get( originalPrimaryKeyOrder[i] ) );
							}
						}
					}
				}
			}
		}
	}

	private void handlePrimaryKey(Table table, ColumnOrderingStrategy columnOrderingStrategy) {
		final var primaryKey = table.getPrimaryKey();
		if ( primaryKey != null
				&& primaryKey.getColumns().size() > 1
				&& primaryKey.getOriginalOrder() == null ) {
			final var primaryKeyColumns =
					columnOrderingStrategy.orderConstraintColumns( primaryKey, this );
			if ( primaryKeyColumns != null ) {
				primaryKey.reorderColumns( primaryKeyColumns );
			}
		}
	}

	private boolean shouldOrderTableColumns() {
		final var settings =
				metadataBuildingOptions.getServiceRegistry()
						.requireService( ConfigurationService.class )
						.getSettings();
		for ( var grouping : ActionGrouping.interpret( this, settings ) ) {
			if ( isColumnOrderingRelevant( grouping.scriptAction() )
				|| isColumnOrderingRelevant( grouping.databaseAction() ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean isColumnOrderingRelevant(Action grouping) {
		return switch ( grouping ) {
			case CREATE, CREATE_DROP, CREATE_ONLY -> true;
			default -> false;
		};
	}

	/// Resolved the first time the model is validated, which building a factory
	/// always does, and remembered, because the service registry may have been
	/// shut down by the time of a later validation.
	private boolean isTemporalPreservationEnabled() {
		if ( temporalPreservationEnabled == null ) {
			boolean enabled;
			try {
				enabled = MetadataBuildingContext.isTemporalPreservationEnabled(
						metadataBuildingOptions.getServiceRegistry()
				);
			}
			catch (UnknownServiceException e) {
				// the registry is no longer active, so no factory can be built from this model
				enabled = false;
			}
			temporalPreservationEnabled = enabled;
		}
		return temporalPreservationEnabled;
	}

	@Override
	public void validate() throws MappingException {
		for ( var entityBinding : getEntityBindings() ) {
			entityBinding.validate( this );
			validateFilters( entityBinding.getFilters(), "Entity", entityBinding.getEntityName() );
		}

		for ( var collectionBinding : getCollectionBindings() ) {
			collectionBinding.validate( this );
			validateFilters( collectionBinding.getFilters(), "Collection", collectionBinding.getRole() );
			validateFilters( collectionBinding.getManyToManyFilters(), "Collection", collectionBinding.getRole() );
		}

		for ( var namespace : database.getNamespaces() ) {
			for ( var table : namespace.getTables() ) {
				for ( var foreignKey : table.getForeignKeyCollection() ) {
					if ( foreignKey.getResolvedColumnMappings() != null ) {
						foreignKey.alignColumns();
					}
				}
			}
		}

		final var javaClasses = collectJavaClasses();
		if ( AgentEnhancementReport.isAgentActive() ) {
			// before the checks, which could fail only as a result of what this reports
			AgentEnhancementReport.report( javaClasses );
		}
		EnhancementVersionCheck.verify( javaClasses );
		EnhancementCapabilityCheck.verify( getEntityBindings() );

		if ( isTemporalPreservationEnabled() ) {
			try {
				TemporalPreservationValidator.validate( this, bootstrapContext.getModelsContext() );
			}
			catch (UnknownServiceException e) {
				// the registry is no longer active, so no factory can be built from this model
			}
		}
	}

	/**
	 * The Java classes of the entities, mapped superclasses, and embeddables of this model,
	 * leaving out any which cannot be loaded.
	 */
	private Set<Class<?>> collectJavaClasses() {
		final var classes = new HashSet<Class<?>>();
		for ( var entityBinding : getEntityBindings() ) {
			try {
				addIfNotNull( classes, entityBinding.getMappedClass() );
			}
			catch (MappingException e) {
				// A class which cannot be loaded is not in use, enhanced or not.
				// Tooling builds a model from mappings alone, without the classes.
			}
		}
		if ( mappedSuperclassMap != null ) {
			for ( var mappedSuperclass : mappedSuperclassMap.values() ) {
				addIfNotNull( classes, mappedSuperclass.getMappedClass() );
			}
		}
		for ( var composite : composites ) {
			try {
				addIfNotNull( classes, composite.getComponentClass() );
			}
			catch (MappingException e) {
				// as for an entity class which cannot be loaded, though validation
				// of the attributes normally refuses such an embeddable before this
			}
		}
		return classes;
	}

	private static void addIfNotNull(Set<Class<?>> classes, Class<?> clazz) {
		if ( clazz != null ) {
			classes.add( clazz );
		}
	}

	private void validateFilters(List<FilterConfiguration> filters, String kind, String role) {
		for ( var filter : filters ) {
			if ( !filterDefinitionMap.containsKey( filter.getName() ) ) {
				throw new MappingException( kind + " '" + role
						+ "' refers to an undefined filter named '" + filter.getName() + "'" );
			}
		}
	}

	@Override
	public Set<MappedSuperclass> getMappedSuperclassMappingsCopy() {
		return mappedSuperclassMap == null
				? emptySet()
				: new HashSet<>( mappedSuperclassMap.values() );
	}

	@Override
	public void initSessionFactory(SessionFactoryImplementor sessionFactory) {
		// must not use BootstrapContext services here
		final var registry = sessionFactory.getServiceRegistry();
		assert registry != null;
		final var configurationService = registry.requireService( ConfigurationService.class );
		final var classLoaderService = registry.requireService( ClassLoaderService.class );
		final var eventListenerRegistry = sessionFactory.getEventListenerRegistry();
		configurationService.getSettings().forEach( (propertyName, value) -> {
			if ( propertyName.startsWith( EVENT_LISTENER_PREFIX ) ) {
				final String eventTypeName = propertyName.substring( EVENT_LISTENER_PREFIX.length() + 1 );
				final var eventType = EventType.resolveEventTypeByName( eventTypeName );
				final String listeners = (String) value;
				appendListeners( eventListenerRegistry, classLoaderService, listeners, eventType );
			}
		} );
	}

	private <T> void appendListeners(
			EventListenerRegistry eventListenerRegistry,
			ClassLoaderService classLoaderService,
			String listeners,
			EventType<T> eventType) {
		final var eventListenerGroup = eventListenerRegistry.getEventListenerGroup( eventType );
		for ( String listenerImpl : splitAtCommas( listeners ) ) {
			final var listener = instantiate( listenerImpl, classLoaderService );
			final var baseListenerInterface = eventType.baseListenerInterface();
			if ( !baseListenerInterface.isInstance( listener ) ) {
				throw new HibernateException( "Event listener '" + listenerImpl
						+ "' must implement '" + baseListenerInterface.getName() + "'");
			}
			eventListenerGroup.appendListener( baseListenerInterface.cast( listener ) );
		}
	}

	private static Object instantiate(String listenerImpl, ClassLoaderService classLoaderService) {
		try {
			return classLoaderService.classForName( listenerImpl ).newInstance();
		}
		catch (Exception e) {
			throw new HibernateException( "Could not instantiate event listener '" + listenerImpl + "'", e );
		}
	}

	@Override
	public void visitRegisteredComponents(Consumer<Component> consumer) {
		composites.forEach( consumer );
	}

	@Override
	public Component getGenericComponent(Class<?> componentClass) {
		return genericComponentsMap.get( componentClass );
	}

	@Override
	public DiscriminatorType<?> resolveEmbeddableDiscriminatorType(
			Class<?> embeddableClass,
			Supplier<DiscriminatorType<?>> supplier) {
		return embeddableDiscriminatorTypesMap.computeIfAbsent( embeddableClass, k -> supplier.get() );
	}

	@Override
	public org.hibernate.type.Type getIdentifierType(String entityName) throws MappingException {
		final var persistentClass = entityBindingMap.get( entityName );
		if ( persistentClass == null ) {
			throw new MappingException( "Persistent class not known: " + entityName );
		}
		return persistentClass.getIdentifier().getType();
	}

	@Override
	public String getIdentifierPropertyName(String entityName) throws MappingException {
		final var persistentClass = entityBindingMap.get( entityName );
		if ( persistentClass == null ) {
			throw new MappingException( "Persistent class not known: " + entityName );
		}
		if ( !persistentClass.hasIdentifierProperty() ) {
			return null;
		}
		return persistentClass.getIdentifierProperty().getName();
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

	//Specific for copies only:

	public Map<String,PersistentClass> getEntityBindingMap() {
		return entityBindingMap;
	}

	public Map<String, Collection> getCollectionBindingMap() {
		return collectionBindingMap;
	}

	public Map<String, TypeDefinition> getTypeDefinitionMap() {
		return typeDefinitionMap;
	}

	public Map<String, FetchProfile> getFetchProfileMap() {
		return fetchProfileMap;
	}

	public Map<Class<?>, MappedSuperclass> getMappedSuperclassMap() {
		return mappedSuperclassMap;
	}

	public Map<String, NamedEntityGraphDefinition> getNamedEntityGraphMap() {
		return namedEntityGraphMap;
	}

	public BootstrapContext getBootstrapContext() {
		return bootstrapContext;
	}

	public Map<String, NamedHqlQueryDefinition<?>> getNamedQueryMap() {
		return namedQueryMap;
	}

	public Map<String, NamedNativeQueryDefinition<?>> getNamedNativeQueryMap() {
		return namedNativeQueryMap;
	}

	public Map<String, NamedProcedureCallDefinition> getNamedProcedureCallMap() {
		return namedProcedureCallMap;
	}

	public Map<String, NamedResultSetMappingDescriptor> getSqlResultSetMappingMap() {
		return sqlResultSetMappingMap;
	}

	public java.util.List<org.hibernate.mapping.Component> getComposites() {
		return composites;
	}

	public Map<Class<?>, Component> getGenericComponentsMap() {
		return genericComponentsMap;
	}

	public Map<Class<?>, DiscriminatorType<?>> getEmbeddableDiscriminatorTypesMap() {
		return embeddableDiscriminatorTypesMap;
	}

}
