package org.hibernate.metamodel.model.domain.internal;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.EntityNameResolver;
import org.hibernate.HibernateException;
import org.hibernate.UnknownEntityTypeException;
import org.hibernate.action.queue.internal.constraint.ConstraintModel;
import org.hibernate.action.queue.internal.constraint.ConstraintModelBuilder;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cache.spi.CacheImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.Generator;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.metamodel.MappingMetamodel;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.internal.MappingModelCreationProcess;
import org.hibernate.metamodel.model.domain.BasicDomainType;
import org.hibernate.metamodel.model.domain.EmbeddableDomainType;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.metamodel.model.domain.JpaMetamodel;
import org.hibernate.metamodel.model.domain.ManagedDomainType;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.query.sqm.tree.spi.domain.SqmManagedDomainType;
import org.hibernate.type.BindingContext;
import org.hibernate.query.sqm.tuple.spi.TupleType;
import org.hibernate.metamodel.model.domain.spi.JpaMetamodelImplementor;
import org.hibernate.metamodel.spi.EntityRepresentationStrategy;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.spi.PersisterFactory;
import org.hibernate.type.BindableType;
import org.hibernate.query.spi.QueryParameterBindingTypeResolver;
import org.hibernate.query.sqm.tuple.internal.AnonymousTupleSimpleSqmPathSource;
import org.hibernate.query.sqm.tuple.internal.AnonymousTupleSqmPathSource;
import org.hibernate.query.sqm.spi.SqmExpressible;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.expression.SqmFieldLiteral;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.type.BasicType;
import org.hibernate.type.ComponentType;
import org.hibernate.type.descriptor.java.EnumJavaType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.TypeConfiguration;

import jakarta.persistence.metamodel.EmbeddableType;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.ManagedType;
import jakarta.persistence.metamodel.Metamodel;

import static org.hibernate.internal.util.collections.ArrayHelper.toStringArray;
import static org.hibernate.metamodel.internal.JpaMetamodelPopulationSetting.determineJpaMetaModelPopulationSetting;
import static org.hibernate.metamodel.internal.JpaStaticMetamodelPopulationSetting.determineJpaStaticMetaModelPopulationSetting;
import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;

/**
 * Implementation of the JPA-defined contract {@link jakarta.persistence.metamodel.Metamodel}.
 * <p>
 * Really more of the {@linkplain MappingMetamodel mapping model} than the domain model, though
 * it does have reference to the {@link org.hibernate.metamodel.model.domain.JpaMetamodel}.
 *
 * @author Steve Ebersole
 * @author Emmanuel Bernard
 * @author Andrea Boriero
 */
public class MappingMetamodelImpl
		implements MappingMetamodelImplementor, JpaMetamodel, Metamodel, QueryParameterBindingTypeResolver, BindingContext,
				Serializable {

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// JpaMetamodel

	private final JpaMetamodelImpl jpaMetamodel;

	private final Map<Class<?>, String> entityProxyInterfaceMap = new HashMap<>();

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// RuntimeModel

	// Populated during single-threaded bootstrap, then only read after factory publication.
	private final Map<String, EntityPersister> entityPersisterMap = new HashMap<>();
	private EntityPersister[] entityPersisters = new EntityPersister[0];
	private String[] entityNames = new String[0];
	private final Map<String, CollectionPersister> collectionPersisterMap = new HashMap<>();
	private final Map<String, Set<String>> collectionRolesByEntityParticipant = new HashMap<>();

	private final Map<NavigableRole, EmbeddableValuedModelPart> embeddableValuedModelPart = new HashMap<>();

	private ConstraintModel constraintModel;
	private IdentityHashMap<Generator, Integer> generatorOrder;

	private boolean hasColumnValueTransformers;

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// DomainMetamodel

	private final Set<EntityNameResolver> entityNameResolvers = new HashSet<>();


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// NOTE: Relational/mapping information is not part of the JPA metamodel
	// (type system). However, this relational/mapping info *is* part of the
	// Hibernate metamodel. This is a mismatch. Normally this is not a problem
	// - ignoring Hibernate's representation mode (entity mode), the Class
	// object for an entity (or mapped superclass) always refers to the same
	// JPA EntityType and Hibernate EntityPersister. The problem arises with
	// embeddables. For an embeddable type, as with the rest of its metamodel,
	// Hibernate combines the embeddable's relational/mapping while JPA does
	// not. This is perfectly consistent with each paradigm. But it results
	// in a mismatch since JPA expects a single "type descriptor" for a
	// given embeddable class, while Hibernate incorporates the
	// relational/mapping info, so we have a "type descriptor" for each usage
	// of that embeddable type. (Think embeddable versus embedded.)
	//
	// To account for this, we track both paradigms here.

	// There can be multiple instances of an Embeddable type, each one being relative to its parent entity.

	private final Map<TupleType<?>, MappingModelExpressible<?>> tupleTypeCache = new ConcurrentHashMap<>();

	public MappingMetamodelImpl(TypeConfiguration typeConfiguration, ServiceRegistry serviceRegistry) {
		jpaMetamodel = new JpaMetamodelImpl( typeConfiguration, this, serviceRegistry );
	}

	public JpaMetamodelImplementor getJpaMetamodel() {
		return jpaMetamodel;
	}

	public void finishInitialization(RuntimeModelCreationContext context) {
		final var bootModel = context.getBootModel();
		hasColumnValueTransformers = hasColumnValueTransformers( bootModel );
		bootModel.visitRegisteredComponents( Component::prepareForMappingModel );
		bootModel.getMappedSuperclassMappingsCopy()
				.forEach( MappedSuperclass::prepareForMappingModel );
		bootModel.getEntityBindings()
				.forEach( persistentClass -> persistentClass.prepareForMappingModel( context ) );

		final var persisterFactory =
				jpaMetamodel.getServiceRegistry()
						.requireService( PersisterFactory.class );
		final var cache = context.getCache();
		processBootEntities(
				bootModel.getEntityBindings(),
				cache,
				persisterFactory,
				context
		);

		final List<EntityPersister> list = new ArrayList<>();
		final List<String> result = new ArrayList<>();
		for ( var entry : entityPersisterMap.entrySet() ) {
			// skip the extra entries registered under the class name
			final var entityPersister = entry.getValue();
			final String entityName = entityPersister.getEntityName();
			if ( entry.getKey().equals( entityName ) ) {
				list.add( entityPersister );
				result.add( entityName );
			}
		}
		entityPersisters = list.toArray( EntityPersister[]::new );
		entityNames = result.toArray( String[]::new );

		processBootCollections(
				bootModel.getCollectionBindings(),
				cache,
				persisterFactory,
				context
		);

		// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
		// after *all* persisters and named queries are registered

		// triggers
		// 		- linkWithSuperType (which links persisters with others in their hierarchy)
		// 		- prepareMappingModel (which builds id-mappings, attribute mappings, fk-descriptors, etc.)
		MappingModelCreationProcess.process( entityPersisterMap, collectionPersisterMap, context );

		// triggers
		//      - build table mappings after the mapping model is ready and before the constraint model
		//		- collecting insert and update generated attributes
		//		- building insert and update generation delegates
		for ( var persister : entityPersisters ) {
			persister.initializeCacheRestrictions( bootModel );
			final var binding = bootModel.getEntityBinding( persister.getEntityName() );
			assert binding != null;
			persister.postInstantiate( binding );
			registerEntityNameResolvers( persister, entityNameResolvers );
		}

		generatorOrder = buildGeneratorOrder( context );

		// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
		// Build the constraint model AFTER tableMappings exist but BEFORE tableDescriptors are built
		// (which need the constraint model)
		constraintModel = ConstraintModelBuilder.buildConstraintModel(
				this,
				context.getGraphPlanningOptions(),
				bootModel,
				context.getSqlStringGenerationContext()
		);

		// Build tableDescriptors for all persisters BEFORE prepareLoaders()
		// This is necessary because subclass persisters may reference their root persister's
		// tableDescriptors (e.g., JoinedSubclassEntityPersister.getIdentifierTableDescriptor)
		for ( var persister : entityPersisters ) {
			persister.buildTableDescriptorsEarly();
		}

		// Now that all tableDescriptors exist, we can safely build loaders and decomposers
		for ( var persister : entityPersisters ) {
			persister.prepareLoaders();
		}

		collectionPersisterMap.values().forEach( CollectionPersister::postInstantiate );

		registerEmbeddableMappingType( bootModel );

		final var settings = context.getSettings();
		jpaMetamodel.processJpa(
				bootModel,
				this,
				entityProxyInterfaceMap,
				determineJpaStaticMetaModelPopulationSetting( settings ),
				determineJpaMetaModelPopulationSetting( settings ),
				bootModel.getNamedEntityGraphs().values(),
				context
		);
	}

	private static boolean hasColumnValueTransformers(MetadataImplementor bootModel) {
		for ( var table : bootModel.collectTableMappings() ) {
			for ( var column : table.getColumns() ) {
				if ( column.getValueTransformer() != null ) {
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean hasColumnValueTransformers() {
		return hasColumnValueTransformers;
	}

	private void registerEmbeddableMappingType(MetadataImplementor bootModel) {
		bootModel.visitRegisteredComponents(
				composite -> {
					final var compositeType = (ComponentType) composite.getType();
					final var mappingModelPart = compositeType.getMappingModelPart();
					embeddableValuedModelPart.put( mappingModelPart.getNavigableRole(), mappingModelPart );
				}
		);
	}

	private IdentityHashMap<Generator, Integer> buildGeneratorOrder(RuntimeModelCreationContext context) {
		if ( !context.getSessionFactoryOptions().isIdBatchGenerationEnabled() ) {
			// the order is only relevant for batch generation
			return null;
		}
		final var depGraph = new IdentityHashMap<BeforeExecutionGenerator, List<BeforeExecutionGenerator>>();
		final var visited = new HashSet<String>();
		for ( var persister : entityPersisterMap.values() ) {
			if ( visited.add( persister.getEntityName() ) ) {
				final Generator gen = persister.getGenerator();
				if ( gen instanceof BeforeExecutionGenerator beg ) {
					final List<BeforeExecutionGenerator> deps = beg.resolveGenerationDependencies( context );
					if ( !deps.isEmpty() ) {
						depGraph.put( beg, deps );
					}
				}
			}
		}
		if ( depGraph.isEmpty() ) {
			return null;
		}
		final var order = new IdentityHashMap<Generator, Integer>();
		final var computing = new IdentityHashMap<Generator, Boolean>();
		try {
			for ( var gen : depGraph.keySet() ) {
				computeDepth( gen, depGraph, order, computing );
			}
		}
		catch (CircularGeneratorDependencyException e) {
			// A cycle (e.g. a self-referencing @MapsId) can't be ordered,
			// so don't order generators at all rather than failing startup
			return null;
		}
		return order;
	}

	private int computeDepth(
			BeforeExecutionGenerator gen,
			IdentityHashMap<BeforeExecutionGenerator, List<BeforeExecutionGenerator>> depGraph,
			IdentityHashMap<Generator, Integer> order,
			IdentityHashMap<Generator, Boolean> computing) {
		final Integer existing = order.get( gen );
		if ( existing != null ) {
			return existing;
		}
		if ( computing.put( gen, Boolean.TRUE ) != null ) {
			throw new CircularGeneratorDependencyException();
		}
		final List<BeforeExecutionGenerator> deps = depGraph.get( gen );
		int maxDep = 0;
		if ( deps != null ) {
			for ( var dep : deps ) {
				maxDep = Math.max( maxDep, computeDepth( dep, depGraph, order, computing ) );
			}
		}
		final int depth = deps != null ? maxDep + 1 : 0;
		order.put( gen, depth );
		computing.remove( gen );
		return depth;
	}

	private static class CircularGeneratorDependencyException extends RuntimeException {
		CircularGeneratorDependencyException() {
			super( "Circular generator dependency detected", null, false, false );
		}
	}

	@Override
	public int getGeneratorOrder(Generator generator) {
		return generatorOrder != null ? generatorOrder.getOrDefault( generator, 0 ) : 0;
	}

	private void processBootEntities(
			java.util.Collection<PersistentClass> entityBindings,
			CacheImplementor cache,
			PersisterFactory persisterFactory,
			RuntimeModelCreationContext modelCreationContext) {
		for ( final var model : entityBindings ) {
			final var rootEntityRole = new NavigableRole( model.getRootClass().getEntityName() );
			final var entityPersister =
					persisterFactory.createEntityPersister(
							model,
							cache.getEntityRegionAccess( rootEntityRole ),
							cache.getNaturalIdCacheRegionAccessStrategy( rootEntityRole ),
							modelCreationContext
					);
			final String entityName = model.getEntityName();
			entityPersisterMap.put( entityName, entityPersister );
			// Also register the persister under the class name if available,
			// otherwise the getEntityDescriptor(Class) won't work for entities with custom entity names
			final String className = model.getClassName();
			if ( className != null && !className.equals( entityName ) ) {
				// But only if the class name is not registered already,
				// as we can have the same class mapped to multiple entity names
				entityPersisterMap.putIfAbsent( className, entityPersister );
			}

			final var concreteProxyClass = entityPersister.getConcreteProxyClass();
			final var mappedClass = entityPersister.getMappedClass();
			if ( concreteProxyClass != null
					&& concreteProxyClass.isInterface()
					// we exclude Map-based proxy interfaces here because that should indicate MAP entity mode
					&& !Map.class.isAssignableFrom( concreteProxyClass )
					&& mappedClass != concreteProxyClass ) {
				final String existing =
						entityProxyInterfaceMap.put( concreteProxyClass,
								entityPersister.getEntityName() );
				if ( existing != null ) {
					throw new HibernateException(
							String.format(
									Locale.ENGLISH,
									"Multiple entities [%s, %s] named the same interface [%s] as their proxy which is not supported",
									existing,
									entityPersister.getEntityName(),
									concreteProxyClass.getName()
							)
					);
				}
			}
		}
	}

	private void processBootCollections(
			java.util.Collection<Collection> collectionBindings,
			CacheImplementor cacheImplementor,
			PersisterFactory persisterFactory,
			RuntimeModelCreationContext modelCreationContext) {
		for ( final var model : collectionBindings ) {
			final String role = model.getRole();
			final var persister =
					persisterFactory.createCollectionPersister( model,
							cacheImplementor.getCollectionRegionAccess( new NavigableRole( role ) ),
							modelCreationContext );
			collectionPersisterMap.put( role, persister );
			if ( persister.getIndexType() instanceof org.hibernate.type.EntityType entityType ) {
				registerEntityParticipant( entityType, persister );
			}
			if ( persister.getElementType() instanceof org.hibernate.type.EntityType entityType ) {
				registerEntityParticipant( entityType, persister );
			}
		}
	}

	private void registerEntityParticipant(org.hibernate.type.EntityType entityType, CollectionPersister persister) {
		final String entityName = entityType.getAssociatedEntityName();
		collectionRolesByEntityParticipant.computeIfAbsent( entityName, k -> new HashSet<>() )
				.add( persister.getRole() );
	}

	private static void registerEntityNameResolvers(
			EntityPersister persister,
			Set<EntityNameResolver> entityNameResolvers) {
		final var representationStrategy = persister.getRepresentationStrategy();
		if ( representationStrategy != null ) {
			registerEntityNameResolvers( representationStrategy, entityNameResolvers );
		}
	}

	private static void registerEntityNameResolvers(
			EntityRepresentationStrategy representationStrategy,
			Set<EntityNameResolver> entityNameResolvers) {
		representationStrategy.visitEntityNameResolvers( entityNameResolvers::add );
	}

	@Override
	@Deprecated(forRemoval = true)
	@Nonnull
	public TypeConfiguration getTypeConfiguration() {
		return jpaMetamodel.getTypeConfiguration();
	}

	@Override
	@Deprecated(forRemoval = true)
	public MappingMetamodel getMappingMetamodel() {
		return this;
	}

	public ServiceRegistry getServiceRegistry() {
		return jpaMetamodel.getServiceRegistry();
	}

	@Override
	public void forEachEntityDescriptor(@Nonnull Consumer<EntityPersister> action) {
		for ( var value : entityPersisters ) {
			action.accept( value );
		}
	}

	@Override
	@Nonnull
	public EntityPersister getEntityDescriptor(@Nonnull String entityName) {
		final var entityPersister = entityPersisterMap.get( entityName );
		if ( entityPersister == null ) {
			throw new UnknownEntityTypeException( entityName );
		}
		return entityPersister;
	}

	@Override
	@Nonnull
	public EntityPersister getEntityDescriptor(@Nonnull NavigableRole name) {
		throw new UnsupportedOperationException();
	}

	@Override
	@Nonnull
	public EmbeddableValuedModelPart getEmbeddableValuedModelPart(@Nonnull NavigableRole role){
		final var embeddableMappingType = embeddableValuedModelPart.get( role );
		if ( embeddableMappingType == null ) {
			throw new IllegalArgumentException( "Unable to locate EmbeddableValuedModelPart: " + role );
		}
		return embeddableMappingType;
	}

	@Override
	@Nullable
	public EntityPersister findEntityDescriptor(@Nonnull String entityName) {
		return entityPersisterMap.get( entityName );
	}

	@Override
	@Nullable
	public EntityPersister findEntityDescriptor(@Nonnull Class<?> entityJavaType) {
		return findEntityDescriptor( entityJavaType.getName() );
	}

	@Override
	public boolean isEntityClass(@Nonnull Class<?> entityJavaType) {
		return entityPersisterMap.containsKey( entityJavaType.getName() );
	}

	@Override
	@Nonnull
	public EntityPersister getEntityDescriptor(@Nonnull Class<?> entityJavaType) {
		return getEntityPersister( entityJavaType );
	}

	private EntityPersister getEntityPersister(Class<?> byClass) {
		final var entityPersister = entityPersisterMap.get( byClass.getName() );
		if ( entityPersister != null ) {
			return entityPersister;
		}
		else {
			final String mappedEntityName = entityProxyInterfaceMap.get( byClass );
			if ( mappedEntityName != null ) {
				final var persister = entityPersisterMap.get( mappedEntityName );
				if ( persister != null ) {
					return persister;
				}
			}
			throw new UnknownEntityTypeException( byClass );
		}
	}

	@Override
	@Nonnull
	public <X> EntityDomainType<X> entity(@Nonnull Class<X> cls) {
		return jpaMetamodel.entity( cls );
	}

	@Override
	@Nonnull
	public <X> ManagedDomainType<X> managedType(@Nonnull Class<X> cls) {
		return jpaMetamodel.managedType( cls );
	}

	@Override
	@Nonnull
	public <X> EmbeddableDomainType<X> embeddable(@Nonnull Class<X> cls) {
		return jpaMetamodel.embeddable( cls );
	}

	@Override
	@Nonnull
	public Set<ManagedType<?>> getManagedTypes() {
		return jpaMetamodel.getManagedTypes();
	}

	@Override
	@Nonnull
	public Set<EntityType<?>> getEntities() {
		return jpaMetamodel.getEntities();
	}

	@Override
	@Nonnull
	public Set<EmbeddableType<?>> getEmbeddables() {
		return jpaMetamodel.getEmbeddables();
	}

	@Override
	public @Nullable ManagedDomainType<?> findManagedType(@Nullable String typeName) {
		return jpaMetamodel.findManagedType( typeName );
	}

	@Override
	@Nonnull
	public ManagedDomainType<?> managedType(@Nullable String typeName) {
		return jpaMetamodel.managedType( typeName );
	}

	@Override
	public @Nullable EntityDomainType<?> findEntityType(@Nullable String entityName) {
		return jpaMetamodel.findEntityType( entityName );
	}

	@Override
	@Nonnull
	public EntityDomainType<?> entity(@Nullable String entityName) {
		return jpaMetamodel.entity( entityName );
	}

	@Override
	public @Nullable EmbeddableDomainType<?> findEmbeddableType(@Nullable String embeddableName) {
		return jpaMetamodel.findEmbeddableType( embeddableName );
	}

	@Override
	@Nonnull
	public EmbeddableDomainType<?> embeddable(@Nullable String embeddableName) {
		return jpaMetamodel.embeddable( embeddableName );
	}

	@Override
	@Nullable
	public EntityDomainType<?> getHqlEntityReference(@Nonnull String entityName) {
		return jpaMetamodel.getHqlEntityReference( entityName );
	}

	@Override
	@Nonnull
	public EntityDomainType<?> resolveHqlEntityReference(@Nonnull String entityName) {
		return jpaMetamodel.resolveHqlEntityReference( entityName );
	}

	@Override
	public <X> ManagedDomainType<X> findManagedType(Class<X> cls) {
		return jpaMetamodel.findManagedType( cls );
	}

	@Override
	public <X> EntityDomainType<X> findEntityType(Class<X> cls) {
		return jpaMetamodel.findEntityType( cls );
	}

	@Override
	public @Nullable <X> EmbeddableDomainType<X> findEmbeddableType(Class<X> cls) {
		return jpaMetamodel.findEmbeddableType( cls );
	}

	@Nonnull
	public ConstraintModel getConstraintModel() {
		return constraintModel;
	}

	@Override
	public String qualifyImportableName(String queryName) {
		return jpaMetamodel.qualifyImportableName( queryName );
	}

	@Override
	public Set<String> getEnumTypesForValue(String enumValue) {
		return jpaMetamodel.getEnumTypesForValue(enumValue);
	}

	@Override
	public JavaType<?> getJavaConstantType(String className, String fieldName) {
		return jpaMetamodel.getJavaConstantType( className, fieldName );
	}

	@Override
	public <E> E getJavaConstant(String className, String fieldName, Class<E> javaTypeClass) {
		return jpaMetamodel.getJavaConstant( className, fieldName, javaTypeClass );
	}

	@Override
	public EnumJavaType<?> getEnumType(String className) {
		return jpaMetamodel.getEnumType(className);
	}

	@Override
	public <E extends Enum<E>> E enumValue(EnumJavaType<E> enumType, String enumValueName) {
		return jpaMetamodel.enumValue( enumType, enumValueName );
	}

	@Override
	@Nonnull
	public String getImportedName(@Nonnull String name) {
		final String qualifiedName = jpaMetamodel.qualifyImportableName( name );
		return qualifiedName == null ? name : qualifiedName;
	}

	@Override
	public void forEachCollectionDescriptor(@Nonnull Consumer<CollectionPersister> action) {
		collectionPersisterMap.values().forEach( action );
	}

	@Override
	@Nonnull
	public CollectionPersister getCollectionDescriptor(@Nonnull String role) {
		final var collectionPersister = collectionPersisterMap.get( role );
		if ( collectionPersister == null ) {
			throw new IllegalArgumentException( "Unable to locate persister: " + role );
		}
		return collectionPersister;
	}

	@Override
	@Nonnull
	public CollectionPersister getCollectionDescriptor(@Nonnull NavigableRole role) {
		throw new UnsupportedOperationException();
	}

	@Override
	@Nullable
	public CollectionPersister findCollectionDescriptor(@Nonnull NavigableRole role) {
		throw new UnsupportedOperationException();
	}

	@Override
	@Nullable
	public CollectionPersister findCollectionDescriptor(@Nonnull String role) {
		return collectionPersisterMap.get( role );
	}

	@Override
	@Nullable
	public MappingModelExpressible<?> resolveMappingExpressible(
			@Nullable SqmExpressible<?> sqmExpressible,
			@Nonnull Function<NavigablePath, TableGroup> tableGroupLocator) {
		if ( sqmExpressible instanceof SqmPath<?> sqmPath ) {
			if ( sqmPath.getResolvedModel().getPathType()
					instanceof MappingModelExpressible<?> mappingExpressible ) {
				return mappingExpressible;
			}
			else {
				final var navigablePath = sqmPath.getNavigablePath();
				final var parent = navigablePath.getParent();
				final var parentTableGroupModelPart = tableGroupLocator.apply( parent ).getModelPart();
				return parent == null
						? parentTableGroupModelPart
						: parentTableGroupModelPart.findSubPart( navigablePath.getLocalName(), null );
			}
		}

		else if ( sqmExpressible instanceof BasicType<?> basicType ) {
			return basicType;
		}

		else if ( sqmExpressible instanceof BasicDomainType<?> ) {
			return getTypeConfiguration()
					.getBasicTypeForJavaType( sqmExpressible.getRelationalJavaType().getJavaTypeClass() );
		}

		else if ( sqmExpressible instanceof BasicSqmPathSource<?>
				|| sqmExpressible instanceof AnonymousTupleSimpleSqmPathSource<?> ) {
			return resolveMappingExpressible( sqmExpressible.getSqmType(), tableGroupLocator );
		}

		else if ( sqmExpressible instanceof SqmFieldLiteral<?> sqmFieldLiteral ) {
			return getTypeConfiguration().getBasicTypeForJavaType( sqmFieldLiteral.getJavaType() );
		}

		else if ( sqmExpressible instanceof AnonymousTupleSqmPathSource<?> anonymousTupleSqmPathSource ) {
			return resolveMappingExpressible(
					resolveExpressible( anonymousTupleSqmPathSource.getPathType() ),
					tableGroupLocator
			);
		}

		else if ( sqmExpressible instanceof EntityDomainType<?> entityDomainType ) {
			return getEntityDescriptor( entityDomainType.getHibernateEntityName() );
		}

		else if ( sqmExpressible instanceof TupleType<?> tupleType ) {
			final var mappingModelExpressible = tupleTypeCache.get( sqmExpressible );
			if ( mappingModelExpressible != null ) {
				return mappingModelExpressible;
			}
			else {
				final int componentCount = tupleType.componentCount();
				final var components = new MappingModelExpressible<?>[componentCount];
				for ( int i = 0; i < componentCount; i++ ) {
					components[i] = resolveMappingExpressible( tupleType.get( i ), tableGroupLocator );
				}
				final var tupleMappingModelExpressible = new TupleMappingModelExpressible(
						tupleType instanceof ArrayTupleType ? null : tupleType.getComponentNames(),
						components
				);
				final var existingMappingModelExpressible =
						tupleTypeCache.putIfAbsent( tupleType, tupleMappingModelExpressible );
				return existingMappingModelExpressible == null
						? tupleMappingModelExpressible
						: existingMappingModelExpressible;
			}
		}
		else {
			return null;
		}
	}

	@Override
	@Nullable
	public Set<String> getCollectionRolesByEntityParticipant(@Nonnull String entityName) {
		return collectionRolesByEntityParticipant.get( entityName );
	}

	@Override
	@Nonnull
	public java.util.Collection<EntityNameResolver> getEntityNameResolvers() {
		return entityNameResolvers;
	}

	@Override
	@Nonnull
	public String[] getAllEntityNames() {
		return entityNames;
	}

	@Override
	@Nonnull
	public String[] getAllCollectionRoles() {
		return toStringArray( collectionPersisterMap.keySet() );
	}

	@Override
	public <T> @Nullable BindableType<T> resolveParameterBindType(Class<T> javaType) {
		final var typeConfiguration = getTypeConfiguration();

		final var basicType = typeConfiguration.getBasicTypeForJavaType( javaType );
		// For enums, we simply don't know the exact mapping if there is no basic type registered
		if ( basicType != null || javaType.isEnum() ) {
			return basicType;
		}

		final var managedType = jpaMetamodel.findManagedType( javaType );
		if ( managedType != null ) {
			return (SqmManagedDomainType<T>) managedType;
		}

		final var javaTypeRegistry = typeConfiguration.getJavaTypeRegistry();
		final var javaTypeDescriptor = javaTypeRegistry.findDescriptor( javaType );
		if ( javaTypeDescriptor != null ) {
			final var recommendedJdbcType =
					javaTypeDescriptor.getRecommendedJdbcType( typeConfiguration.getCurrentBaseSqlTypeIndicators() );
			if ( recommendedJdbcType != null ) {
				return typeConfiguration.getBasicTypeRegistry().resolve( javaTypeDescriptor, recommendedJdbcType );
			}
		}

		if ( javaType.isArray()
				&& javaTypeRegistry.findDescriptor( javaType.getComponentType() ) != null ) {
			final var resolvedJavaType = javaTypeRegistry.resolveDescriptor( javaType );
			final var recommendedJdbcType =
					resolvedJavaType.getRecommendedJdbcType( typeConfiguration.getCurrentBaseSqlTypeIndicators() );
			if ( recommendedJdbcType != null ) {
				return typeConfiguration.getBasicTypeRegistry().resolve( resolvedJavaType, recommendedJdbcType );
			}
		}

		return null;
	}

	@Override
	public <T> @Nullable BindableType<? super T> resolveParameterBindType(@Nullable T bindValue) {
		if ( bindValue == null ) {
			// we can't guess
			return null;
		}

		final var clazz = unproxiedClass( bindValue );
		// Resolve the superclass bindable type if necessary,
		// as we don't register types for e.g. Inet4Address
		var type = searchSupertypesForBindableType( clazz );
		if ( type != null ) {
			return type;
		}

		if ( clazz.isEnum() ) {
			return null; //createEnumType( (Class) clazz );
		}
		else if ( Serializable.class.isAssignableFrom( clazz ) ) {
			final var parameterBindType = resolveParameterBindType( Serializable.class );
			//noinspection unchecked (completely safe)
			return (BindableType<? super T>) parameterBindType;
		}
		else {
			return null;
		}
	}

	private <T> @Nullable BindableType<? super T> searchSupertypesForBindableType(Class<T> clazz) {
		Class<? super T> c = clazz;
		do {
			final var type = resolveParameterBindType( c );
			if ( type != null ) {
				return type;
			}
			c = c.getSuperclass();
		}
		while ( c != Object.class );
		return null;
	}

	private static <T> Class<T> unproxiedClass(T bindValue) {
		final var lazyInitializer = extractLazyInitializer( bindValue );
		final Class<?> result;
		if ( lazyInitializer != null ) {
			result = lazyInitializer.getPersistentClass();
		}
		else if ( bindValue instanceof Enum<?> enumValue ) {
			// The runtime class of an enum constant declared with a class body is an
			// anonymous subclass of the enum type, and Class.isEnum() returns false
			// for it, so we must obtain the enum type from the constant itself.
			result = enumValue.getDeclaringClass();
		}
		else {
			result = bindValue.getClass();
		}
		//noinspection unchecked
		return (Class<T>) result;
	}
}
