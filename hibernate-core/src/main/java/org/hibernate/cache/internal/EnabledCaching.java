package org.hibernate.cache.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import jakarta.persistence.PersistenceException;

import org.hibernate.HibernateException;
import org.hibernate.cache.cfg.spi.DomainDataRegionBuildingContext;
import org.hibernate.cache.cfg.spi.DomainDataRegionConfig;
import org.hibernate.cache.spi.CacheImplementor;
import org.hibernate.cache.spi.CacheConstructionContext;
import org.hibernate.cache.spi.CacheKeysFactory;
import org.hibernate.cache.spi.DomainDataRegion;
import org.hibernate.cache.spi.QueryResultsCache;
import org.hibernate.cache.spi.QueryResultsRegion;
import org.hibernate.cache.spi.Region;
import org.hibernate.cache.spi.RegionFactory;
import org.hibernate.cache.spi.TimestampsCache;
import org.hibernate.cache.spi.access.CollectionDataAccess;
import org.hibernate.cache.spi.access.EntityDataAccess;
import org.hibernate.cache.spi.access.NaturalIdDataAccess;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.model.domain.NavigableRole;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;

import static org.hibernate.cache.spi.RegionFactory.DEFAULT_QUERY_RESULTS_REGION_UNQUALIFIED_NAME;
import static org.hibernate.cache.spi.RegionFactory.DEFAULT_UPDATE_TIMESTAMPS_REGION_UNQUALIFIED_NAME;
import static org.hibernate.internal.util.StringHelper.qualifyConditionally;
import static org.hibernate.pretty.MessageHelper.collectionInfoString;
import static org.hibernate.pretty.MessageHelper.infoString;
import static org.hibernate.cache.internal.CacheEvictionLogging.CACHE_EVICTION_LOGGER;

/**
 * A {@link CacheImplementor} service used when the second-level cache is enabled.
 *
 * @author Steve Ebersole
 * @author Strong Liu
 * @author Gail Badner
 */
public class EnabledCaching implements CacheImplementor, DomainDataRegionBuildingContext {


	private final SessionFactoryImplementor sessionFactory;
	private final RegionFactory regionFactory;

	private final Map<String,Region> regionsByName = new ConcurrentHashMap<>();

	// A map by name for QueryResultsRegion instances that have the same name as a Region
	// in #regionsByName.
	private final Map<String, QueryResultsRegion> queryResultsRegionsByDuplicateName = new ConcurrentHashMap<>();

	private final Map<NavigableRole,EntityDataAccess> entityAccessMap = new ConcurrentHashMap<>();
	private final Map<NavigableRole,NaturalIdDataAccess> naturalIdAccessMap = new ConcurrentHashMap<>();
	private final Map<NavigableRole,CollectionDataAccess> collectionAccessMap = new ConcurrentHashMap<>();

	private final TimestampsCache timestampsCache;

	private final QueryResultsCache defaultQueryResultsCache;
	private final Map<String, QueryResultsCache> namedQueryResultsCacheMap = new ConcurrentHashMap<>();


	public EnabledCaching(CacheConstructionContext constructionContext) {
		this.sessionFactory = constructionContext.getSessionFactory();
		final var options = sessionFactory.getSessionFactoryOptions();
		regionFactory = options.getServiceRegistry().requireService( RegionFactory.class );
		regionFactory.start( options, sessionFactory.getProperties() );
		if ( options.isQueryCacheEnabled() ) {
			timestampsCache = buildTimestampsCache( sessionFactory );
			defaultQueryResultsCache = buildQueryResultsCache( sessionFactory );
		}
		else {
			timestampsCache = new TimestampsCacheDisabledImpl();
			defaultQueryResultsCache = null;
		}
		initializeDomainDataRegions( constructionContext.getCacheRegionConfigs() );
	}

	private QueryResultsCache buildQueryResultsCache(SessionFactoryImplementor sessionFactory) {
		final var queryResultsRegion =
				regionFactory.buildQueryResultsRegion(
						DEFAULT_QUERY_RESULTS_REGION_UNQUALIFIED_NAME,
						sessionFactory
				);
		regionsByName.put( queryResultsRegion.getName(), queryResultsRegion );
		return new QueryResultsCacheImpl( queryResultsRegion, timestampsCache );
	}

	private TimestampsCache buildTimestampsCache(SessionFactoryImplementor sessionFactory) {
		final var timestampsRegion =
				regionFactory.buildTimestampsRegion(
						DEFAULT_UPDATE_TIMESTAMPS_REGION_UNQUALIFIED_NAME,
						sessionFactory
				);
		return sessionFactory.getSessionFactoryOptions().getTimestampsCacheFactory()
				.buildTimestampsCache( this, timestampsRegion );
	}

	private void initializeDomainDataRegions(Set<DomainDataRegionConfig> cacheRegionConfigs) {
		for ( var regionConfig : cacheRegionConfigs ) {
			final var region = buildRegion( regionConfig );
			regionsByName.put( region.getName(), region );
			if ( !Objects.equals( region.getName(), regionConfig.getRegionName() ) ) {
				throw new HibernateException(
						String.format(
								Locale.ROOT,
								"Region [%s] returned from RegionFactory [%s] was named differently than requested name.  Expecting `%s`, but found `%s`",
								region,
								getRegionFactory().getClass().getName(),
								regionConfig.getRegionName(),
								region.getName()
						)
				);
			}

			// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
			// Entity caching

			for ( var entityAccessConfig : regionConfig.getEntityCaching() ) {
				final var navigableRole = entityAccessConfig.getNavigableRole();
				entityAccessMap.put( navigableRole, region.getEntityDataAccess( navigableRole ) );
			}


			// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
			// Natural-id caching

			for ( var naturalIdAccessConfig : regionConfig.getNaturalIdCaching() ) {
				final var navigableRole = naturalIdAccessConfig.getNavigableRole();
				naturalIdAccessMap.put( navigableRole,
						region.getNaturalIdDataAccess( navigableRole ) );
			}


			// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
			// Collection caching

			for ( var collectionAccessConfig : regionConfig.getCollectionCaching() ) {
				final var navigableRole = collectionAccessConfig.getNavigableRole();
				collectionAccessMap.put( navigableRole,
						region.getCollectionDataAccess( navigableRole ) );
			}
		}

	}

	private String qualifiedRegionName(DomainDataRegion region) {
		return qualifyConditionally( getRegionPrefix(), region.getName() );
	}

	private String getRegionPrefix() {
		return sessionFactory.getSessionFactoryOptions().getCacheRegionPrefix();
	}

	private DomainDataRegion buildRegion(DomainDataRegionConfig regionConfig) {
		return regionFactory.buildDomainDataRegion( regionConfig, this );
	}

	@Override
	public CacheKeysFactory getEnforcedCacheKeysFactory() {
		// todo (6.0) : allow configuration of this
		return null;
	}

	@Override
	@Nonnull
	public SessionFactoryImplementor getSessionFactory() {
		return sessionFactory;
	}

	@Override
	@Nonnull
	public RegionFactory getRegionFactory() {
		return regionFactory;
	}

	@Override
	@Nonnull
	public TimestampsCache getTimestampsCache() {
		return timestampsCache;
	}


	@Override
	@Nullable
	public Region getRegion(@Nonnull String regionName) {
		// The Region in regionsByName has precedence over the
		// QueryResultsRegion in #queryResultsRegionsByDuplicateName
		return regionsByName.get( regionName );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Entity data

	@Override
	public boolean containsEntity(@Nonnull Class<?> entityClass, @Nonnull Object identifier) {
		return containsEntity( entityClass.getName(), identifier );
	}

	@Override
	public boolean containsEntity(@Nonnull String entityName, @Nonnull Object identifier) {
		final var persister = getEntityDescriptor( entityName );
		final var cacheAccess = persister.getCacheAccessStrategy();
		if ( cacheAccess != null ) {
			final Object key = cacheAccess.generateCacheKey(
					persister.getIdentifierMapping().getJavaType()
							.coerce( identifier ),
					persister.getRootEntityDescriptor().getEntityPersister(),
					sessionFactory,
					null
			);
			return cacheAccess.contains( key );
		}
		else {
			return false;
		}
	}

	@Override
	public void evictEntityData(@Nonnull Class<?> entityClass, @Nonnull Object identifier) {
		evictEntityData( entityClass.getName(), identifier );
	}

	@Override
	public void evictEntityData(@Nonnull String entityName, @Nonnull Object identifier) {
		final var persister = getEntityDescriptor( entityName );
		final var cacheAccess = persister.getCacheAccessStrategy();
		if ( cacheAccess != null ) {
			CACHE_EVICTION_LOGGER.evictingEntityCacheEntry( infoString( persister, identifier, sessionFactory ) );
			final Object cacheKey =
					cacheAccess.generateCacheKey( identifier, persister, sessionFactory, null );
			cacheAccess.evict( cacheKey );
		}
	}

	@Override
	public void evictEntityData(@Nonnull Class<?> entityClass) {
		evictEntityData( entityClass.getName() );
	}

	@Override
	public void evictEntityData(@Nonnull String entityName) {
		evictEntityData( getEntityDescriptor( entityName ) );
	}

	private MappingMetamodelImplementor getMappingMetamodel() {
		return sessionFactory.getMappingMetamodel();
	}

	private EntityPersister getEntityDescriptor(String entityName) {
		return getMappingMetamodel().getEntityDescriptor( entityName );
	}

	private CollectionPersister getCollectionDescriptor(String role) {
		return getMappingMetamodel().getCollectionDescriptor( role );
	}

	protected void evictEntityData(EntityPersister entityDescriptor) {
		final var rootEntityDescriptor = rootEntityPersister( entityDescriptor );
		evictEntityData( rootEntityDescriptor.getNavigableRole(),
				rootEntityDescriptor.getCacheAccessStrategy() );
	}

	private static EntityPersister rootEntityPersister(EntityPersister entityDescriptor) {
		if ( entityDescriptor.isInherited()
				&& !entityDescriptor.getEntityName().equals( entityDescriptor.getRootEntityName() ) ) {
			return entityDescriptor.getRootEntityDescriptor().getEntityPersister();
		}
		else {
			return entityDescriptor;
		}
	}

	private void evictEntityData(NavigableRole navigableRole, EntityDataAccess cacheAccess) {
		if ( cacheAccess != null ) {
			CACHE_EVICTION_LOGGER.evictingEntityCacheRegionForRole( navigableRole.getFullPath() );
			cacheAccess.evictAll();
		}
	}

	@Override
	public void evictEntityData() {
		getMappingMetamodel().forEachEntityDescriptor( this::evictEntityData );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Natural-id data

	@Override
	public void evictNaturalIdData(@Nonnull Class<?> entityClass) {
		evictNaturalIdData( entityClass.getName() );
	}

	@Override
	public void evictNaturalIdData(@Nonnull String entityName) {
		evictNaturalIdData( getEntityDescriptor( entityName ) );
	}

	private void evictNaturalIdData(EntityPersister rootEntityDescriptor) {
		evictNaturalIdData( rootEntityDescriptor.getNavigableRole(),
				rootEntityDescriptor.getNaturalIdCacheAccessStrategy() );
	}

	@Override
	public void evictNaturalIdData() {
		naturalIdAccessMap.forEach( this::evictNaturalIdData );
	}

	private void evictNaturalIdData(NavigableRole rootEntityRole, NaturalIdDataAccess cacheAccess) {
		if ( cacheAccess != null ) {
			CACHE_EVICTION_LOGGER.evictingNaturalIdCacheRegionForRole( rootEntityRole.getFullPath() );
			cacheAccess.evictAll();
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Collection data

	@Override
	public boolean containsCollection(@Nonnull String role, @Nonnull Object ownerIdentifier) {
		final var persister = getCollectionDescriptor( role );
		final var cacheAccess = persister.getCacheAccessStrategy();
		if ( cacheAccess != null ) {
			final Object cacheKey =
					cacheAccess.generateCacheKey( ownerIdentifier, persister, sessionFactory, null );
			return cacheAccess.contains( cacheKey );
		}
		else {
			return false;
		}
	}

	@Override
	public void evictCollectionData(@Nonnull String role, @Nonnull Object ownerIdentifier) {
		final var persister = getCollectionDescriptor( role );
		final var cacheAccess = persister.getCacheAccessStrategy();
		if ( cacheAccess != null ) {
			CACHE_EVICTION_LOGGER.evictingCollectionCacheEntry( collectionInfoString( persister, ownerIdentifier, sessionFactory ) );
			final Object cacheKey =
					cacheAccess.generateCacheKey( ownerIdentifier, persister, sessionFactory, null );
			cacheAccess.evict( cacheKey );
		}
	}

	@Override
	public void evictCollectionData(@Nonnull String role) {
		evictCollectionData( getCollectionDescriptor( role ) );
	}

	private void evictCollectionData(CollectionPersister collectionDescriptor) {
		evictCollectionData( collectionDescriptor.getNavigableRole(),
				collectionDescriptor.getCacheAccessStrategy() );
	}

	private void evictCollectionData(NavigableRole navigableRole, CollectionDataAccess cacheAccess) {
		if ( cacheAccess != null ) {
			CACHE_EVICTION_LOGGER.evictingCollectionCacheRegionForRole( navigableRole.getFullPath() );
			cacheAccess.evictAll();
		}
	}

	@Override
	public void evictCollectionData() {
		collectionAccessMap.forEach( this::evictCollectionData );
	}



	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Query-results data

	@Override
	public boolean containsQuery(@Nonnull String regionName) {
		return getQueryResultsCacheStrictly( regionName ) != null;
	}

	@Override
	public void evictDefaultQueryRegion() {
		evictQueryResultRegion( defaultQueryResultsCache );
	}

	@Override
	public void evictQueryRegion(@Nonnull String regionName) {
		final var cache = getQueryResultsCache( regionName );
		if ( cache != null ) {
			evictQueryResultRegion( cache );
		}
	}

	private void evictQueryResultRegion(QueryResultsCache cache) {
		if ( cache != null ) {
			CACHE_EVICTION_LOGGER.evictingQueryCacheRegion( cache.getRegion().getName() );
			cache.clear();
		}
	}

	@Override
	public void evictQueryRegions() {
		CACHE_EVICTION_LOGGER.evictingAllQueryCacheRegions();
		evictQueryResultRegion( defaultQueryResultsCache );
		for ( var cache : namedQueryResultsCacheMap.values() ) {
			evictQueryResultRegion( cache );
		}
	}

	@Override
	public void evictAll() {
		// Evict only the "JPA cache", which is purely defined as the entity regions.
		evictEntityData();
	}

	@Override
	public void evictAllRegions() {
		evictEntityData();
		evictNaturalIdData();
		evictCollectionData();
		evictDefaultQueryRegion();
		evictQueryRegions();
	}

	@Override
	@Nullable
	public QueryResultsCache getDefaultQueryResultsCache() {
		return defaultQueryResultsCache;
	}

	private String getDefaultResultCacheName() {
		return defaultQueryResultsCache.getRegion().getName();
	}

	private boolean isQueryCacheEnabled() {
		return sessionFactory.getSessionFactoryOptions().isQueryCacheEnabled();
	}

	@Override
	@Nullable
	public QueryResultsCache getQueryResultsCache(@Nullable String regionName) throws HibernateException {
		if ( !isQueryCacheEnabled() ) {
			return null;
		}
		else if ( regionName == null || regionName.equals( getDefaultResultCacheName() ) ) {
			return getDefaultQueryResultsCache();
		}
		else {
			final var existing = namedQueryResultsCacheMap.get( regionName );
			return existing != null ? existing : makeQueryResultsCache( regionName );
		}
	}

	@Override
	@Nullable
	public QueryResultsCache getQueryResultsCacheStrictly(@Nullable String regionName) {
		if ( !isQueryCacheEnabled() ) {
			return null;
		}
		else if ( regionName == null || regionName.equals( getDefaultResultCacheName() ) ) {
			return getDefaultQueryResultsCache();
		}
		else {
			return namedQueryResultsCacheMap.get( regionName );
		}
	}

	protected QueryResultsCache makeQueryResultsCache(String regionName) {
		final var regionAccess = new QueryResultsCacheImpl( queryResultsRegion( regionName ), timestampsCache );
		namedQueryResultsCacheMap.put( regionName, regionAccess );
		return regionAccess;
	}

	private QueryResultsRegion queryResultsRegion(String regionName) {
		return regionsByName.computeIfAbsent( regionName, this::buildQueryResultsRegion )
					instanceof QueryResultsRegion queryResultsRegion
				? queryResultsRegion // There was already a different type of Region with the same name.
				: queryResultsRegionsByDuplicateName.computeIfAbsent( regionName, this::buildQueryResultsRegion );
	}

	protected QueryResultsRegion buildQueryResultsRegion(String regionName) {
		return regionFactory.buildQueryResultsRegion( regionName, getSessionFactory() );
	}

	@Override
	@Nonnull
	public Set<String> getCacheRegionNames() {
		return regionsByName.keySet();
	}

	@Override
	public void evictRegion(@Nonnull String regionName) {
		getRegion( regionName ).clear();
		final var queryResultsRegionWithDuplicateName =
				queryResultsRegionsByDuplicateName.get( regionName );
		if ( queryResultsRegionWithDuplicateName != null ) {
			queryResultsRegionWithDuplicateName.clear();
		}
	}

	@Override
	@Nonnull
	public <T> T unwrap(@Nonnull Class<T> type) {
		if ( type.isAssignableFrom( EnabledCaching.class ) ) {
			return type.cast( this );
		}
		else if ( type.isAssignableFrom( RegionFactory.class ) ) {
			return type.cast( regionFactory );
		}
		else {
			throw new PersistenceException( "Hibernate cannot unwrap Cache as '" + type.getName() + "'" );
		}
	}

	@Override
	public void close() {
		for ( var region : regionsByName.values() ) {
			region.destroy();
		}
		for ( var region : queryResultsRegionsByDuplicateName.values() ) {
			region.destroy();
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// JPA-defined methods

	@Override
	public boolean contains(@Nonnull Class<?> cls, @Nonnull Object primaryKey) {
		// JPA
		return containsEntity( cls, primaryKey );
	}

	@Override
	public void evict(@Nonnull Class<?> cls, @Nonnull Object primaryKey) {
		// JPA call
		evictEntityData( cls, primaryKey );
	}

	@Override
	public void evict(@Nonnull Class<?> cls) {
		// JPA
		evictEntityData( cls );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Deprecations

	@Override @Deprecated
	@Nullable
	public EntityDataAccess getEntityRegionAccess(@Nonnull NavigableRole rootEntityName) {
		return entityAccessMap.get( rootEntityName );
	}

	@Override @Deprecated
	@Nullable
	public NaturalIdDataAccess getNaturalIdCacheRegionAccessStrategy(@Nonnull NavigableRole rootEntityName) {
		return naturalIdAccessMap.get( rootEntityName );
	}

	@Override @Deprecated
	@Nullable
	public CollectionDataAccess getCollectionRegionAccess(@Nonnull NavigableRole collectionRole) {
		return collectionAccessMap.get( collectionRole );
	}
}
