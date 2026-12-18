package org.hibernate.loader.ast.internal;

import jakarta.annotation.Nullable;

import jakarta.annotation.Nonnull;
import org.hibernate.FindMultipleOption;
import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.spi.MultiIdEntityLoader;
import org.hibernate.loader.ast.spi.MultiIdLoadOptions;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslatorFactory;
import org.hibernate.sql.exec.spi.JdbcSelectExecutor;
import org.hibernate.type.descriptor.java.JavaType;

import java.util.ArrayList;
import java.util.List;

import static org.hibernate.engine.internal.CacheHelper.evictMissingEntity;
import static org.hibernate.event.spi.LoadEventListener.GET;
import static org.hibernate.internal.util.collections.CollectionHelper.arrayList;
import static org.hibernate.loader.ast.internal.MultiKeyLoadLogging.MULTI_KEY_LOAD_LOGGER;
import static org.hibernate.loader.internal.CacheLoadHelper.loadFromSessionCache;

/**
 * Base support for {@link MultiIdEntityLoader} implementations.
 *
 * @author Steve Ebersole
 */
public abstract class AbstractMultiIdEntityLoader<T> implements MultiIdEntityLoader<T> {
	private final EntityMappingType entityDescriptor;
	private final SessionFactoryImplementor sessionFactory;
	protected final EntityIdentifierMapping identifierMapping;
	private final boolean idCoercionEnabled;

	public AbstractMultiIdEntityLoader(@Nonnull EntityMappingType entityDescriptor, @Nonnull SessionFactoryImplementor sessionFactory) {
		this.entityDescriptor = entityDescriptor;
		this.sessionFactory = sessionFactory;
		identifierMapping = getLoadable().getIdentifierMapping();
		idCoercionEnabled =
				!sessionFactory.getSessionFactoryOptions()
						.getJpaCompliance().isLoadByIdComplianceEnabled()
				// special handling for entity with @IdClass
				&& !entityDescriptor.getIdentifierMapping().isVirtual();
	}

	@Nonnull
	protected EntityMappingType getEntityDescriptor() {
		return entityDescriptor;
	}

	@Nonnull
	protected SessionFactoryImplementor getSessionFactory() {
		return sessionFactory;
	}

	@Nonnull
	public EntityIdentifierMapping getIdentifierMapping() {
		return identifierMapping;
	}

	@Nonnull
	protected JdbcServices getJdbcServices() {
		return getSessionFactory().getJdbcServices();
	}

	@Nonnull
	protected SqlAstTranslatorFactory getSqlAstTranslatorFactory() {
		return getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory();
	}

	@Nonnull
	protected JdbcSelectExecutor getJdbcSelectExecutor() {
		return getJdbcServices().getJdbcSelectExecutor();
	}

	@Nonnull
	@Override
	public EntityMappingType getLoadable() {
		return getEntityDescriptor();
	}

	@Nonnull
	@Override
	public final <K> List<T> load(@Nonnull K[] ids, @Nonnull MultiIdLoadOptions loadOptions, @Nonnull SharedSessionContractImplementor session) {
		assert ids != null;
		return loadOptions.getOrderingMode() == FindMultipleOption.OrderingMode.ORDERED
				? performOrderedMultiLoad( ids, loadOptions, session )
				: performUnorderedMultiLoad( ids, loadOptions, session );
	}

	@Nonnull
	private List<T> performUnorderedMultiLoad(
			@Nonnull Object[] ids,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull SharedSessionContractImplementor session) {
		assert loadOptions.getOrderingMode() == FindMultipleOption.OrderingMode.UNORDERED;
		assert ids != null;
		if ( MULTI_KEY_LOAD_LOGGER.isTraceEnabled() ) {
			MULTI_KEY_LOAD_LOGGER.unorderedBatchLoadStarting( getLoadable().getEntityName() );
		}
		return unorderedMultiLoad( ids, loadOptions, session );
	}

	@Nonnull
	private List<T> performOrderedMultiLoad(
			@Nonnull Object[] ids,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull SharedSessionContractImplementor session) {
		assert loadOptions.getOrderingMode() == FindMultipleOption.OrderingMode.ORDERED;
		assert ids != null;
		if ( MULTI_KEY_LOAD_LOGGER.isTraceEnabled() ) {
			MULTI_KEY_LOAD_LOGGER.orderedMultiLoadStarting( getLoadable().getEntityName() );
		}
		return orderedMultiLoad( ids, loadOptions, session );
	}

	@Nonnull
	private List<T> orderedMultiLoad(
			@Nonnull Object[] ids,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull SharedSessionContractImplementor session) {
		final var loadable = getLoadable();
		final var persister = loadable.getEntityPersister();
		final var idType = loadable.getIdentifierMapping().getJavaType();

		final int maxBatchSize = maxBatchSize( ids, loadOptions );

		final List<Object> results = arrayList( ids.length );

		final List<Object> idsInBatch = new ArrayList<>();
		final List<Integer> elementPositionsLoadedByBatch = new ArrayList<>();

		final var lockOptions = lockOptions( loadOptions );

		for ( int i = 0; i < ids.length; i++ ) {
			final Object id = coerce( idType, ids[i] );
			final var entityKey = session.generateEntityKey( id, persister );
			if ( !loadFromEnabledCaches( loadOptions, session, lockOptions, entityKey, results, i ) ) {
				// if we did not hit any of the continues above,
				// then we need to batch load the entity state.
				idsInBatch.add( id );
				if ( idsInBatch.size() >= maxBatchSize ) {
					// we've hit the allotted max-batch-size, perform an "intermediate load"
					loadEntitiesById( idsInBatch, lockOptions, loadOptions, session );
					idsInBatch.clear();
				}
				// Save the EntityKey instance for use later
				results.add( i, entityKey );
				elementPositionsLoadedByBatch.add( i );
			}
		}

		if ( !idsInBatch.isEmpty() ) {
			// we still have ids to load from the processing above since
			// the last max-batch-size trigger, perform a load for them
			loadEntitiesById( idsInBatch, lockOptions, loadOptions, session );
		}

		// for each result where we set the EntityKey earlier, replace them
		handleResults( loadOptions, session, elementPositionsLoadedByBatch, results );

		//noinspection unchecked
		return (List<T>) results;
	}

	@Nonnull
	private Object coerce(@Nonnull JavaType<?> idType, @Nonnull Object id) {
		return idCoercionEnabled ? idType.coerce( id ) : id;
	}

	@Nonnull
	private static LockOptions lockOptions(@Nonnull MultiIdLoadOptions loadOptions) {
		final var lockOptions = loadOptions.getLockOptions();
		return lockOptions == null ? new LockOptions( LockMode.NONE ) : lockOptions;
	}

	protected abstract int maxBatchSize(@Nonnull Object[] ids, @Nonnull MultiIdLoadOptions loadOptions);

	private void handleResults(
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull List<Integer> elementPositionsLoadedByBatch,
			@Nonnull List<Object> results) {
		final var persistenceContext = session.getPersistenceContext();
		for ( Integer position : elementPositionsLoadedByBatch ) {
			// the element value at this position in the results List
			// should be the EntityKey for that entity - reuse it
			final var entityKey = (EntityKey) results.get( position );
			session.getPersistenceContextInternal().getBatchFetchQueue()
					.removeBatchLoadableEntityKey( entityKey );
			final Object entity = persistenceContext.getEntity( entityKey );
			if ( entity == null ) {
				evictMissingEntity( session, entityKey.getPersister(), entityKey.getIdentifier() );
			}
			final Object result =
					entity == null
						// the entity is locally deleted, and the options ask that we not return such entities
						|| loadOptions.getRemovalsMode() == FindMultipleOption.RemovalsMode.REPLACE
								&& persistenceContext.getEntry( entity ).getStatus().isDeletedOrGone()
							? null
							: persistenceContext.proxyFor( entity );
			results.set( position, result );
		}
	}


	protected abstract void loadEntitiesById(
			@Nonnull List<Object> idsInBatch,
			@Nonnull LockOptions lockOptions,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull SharedSessionContractImplementor session);

	private boolean loadFromEnabledCaches(
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull LockOptions lockOptions,
			@Nonnull EntityKey entityKey,
			@Nonnull List<Object> result,
			int i) {
		return !loadOptions.isRefreshSession()
			&& (loadOptions.getSessionCheckMode() == FindMultipleOption.SessionCheckMode.ENABLED
				|| loadOptions.isSecondLevelCacheCheckingEnabled() )
			&& isLoadFromCaches( loadOptions, entityKey, lockOptions, result, i, session );
	}

	private boolean isLoadFromCaches(
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull EntityKey entityKey,
			@Nonnull LockOptions lockOptions,
			@Nonnull List<Object> results, int i,
			@Nonnull SharedSessionContractImplementor session) {
		if ( loadOptions.getSessionCheckMode() == FindMultipleOption.SessionCheckMode.ENABLED ) {
			final var removalsMode = loadOptions.getRemovalsMode();
			if ( removalsMode == FindMultipleOption.RemovalsMode.EXCLUDE ) {
				// note, this method is only called from orderedMultiLoad()
				throw new IllegalArgumentException( "RemovalsMode.EXCLUDE is incompatible with OrderingMode.ORDERED" );
			}
			// look for it in the Session first
			final var entry = loadFromSessionCache( entityKey, lockOptions, GET, session );
			final Object entity = entry.entity();
			if ( entity != null ) {
				// put a null in the results
				final Object result =
						loadOptions.getRemovalsMode() == FindMultipleOption.RemovalsMode.INCLUDE
							|| entry.isManaged()
								? entity
								: null;
				results.add( i, result );
				return true;
			}
		}

		if ( loadOptions.isSecondLevelCacheCheckingEnabled() ) {
			// look for it in the second-level cache
			final Object entity =
					loadFromSecondLevelCache( entityKey, lockOptions, session );
			final var persistenceContext = session.getPersistenceContextInternal();
			if ( entity != null ) {
				results.add( i, persistenceContext.proxyFor( getLoadable().getEntityPersister(), entityKey, entity ) );
				return true;
			}
			else {
				// check if the PC contains a deleted entry, if so return true
				final var holder = persistenceContext.getEntityHolder( entityKey );
				final var entry = holder == null ? null : holder.getEntityEntry();
				if ( entry != null && entry.getStatus().isDeletedOrGone() ) {
					assert loadOptions.getRemovalsMode() != FindMultipleOption.RemovalsMode.INCLUDE;
					results.add( i, null );
					return true;
				}
			}
		}

		return false;
	}

	@Nonnull
	protected List<T> unorderedMultiLoad(
			@Nonnull Object[] ids,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull SharedSessionContractImplementor session) {
		final var lockOptions = lockOptions( loadOptions );
		final List<T> results = arrayList( ids.length );
		final var unresolvableIds = resolveInCachesIfEnabled(
				ids,
				loadOptions,
				lockOptions,
				session,
				(position, entityKey, resolvedRef) -> {
					//noinspection unchecked
					results.add( (T) resolvedRef );
				}
		);
		if ( unresolvableIds != null && unresolvableIds.length != 0 ) {
			loadEntitiesWithUnresolvedIds( unresolvableIds, loadOptions, lockOptions, results, session );
			final var persistenceContext = session.getPersistenceContextInternal();
			final var batchFetchQueue = persistenceContext.getBatchFetchQueue();
			final var persister = getLoadable().getEntityPersister();
			for ( Object id : unresolvableIds ) {
				// skip any of the null padded ids
				// (actually, we could probably even break on the first null)
				if ( id != null ) {
					// found or not, remove the key from the batch-fetch queue
					final var entityKey = session.generateEntityKey( id, persister );
					batchFetchQueue.removeBatchLoadableEntityKey( entityKey );
					if ( persistenceContext.getEntity( entityKey ) == null ) {
						evictMissingEntity( session, persister, id );
					}
				}
			}
		}
		return results;
	}

	protected abstract void loadEntitiesWithUnresolvedIds(
			@Nonnull Object[] unresolvableIds,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull LockOptions lockOptions,
			@Nonnull List<T> results,
			@Nonnull SharedSessionContractImplementor session);

	@Nullable
	private <R> Object[] resolveInCachesIfEnabled(
			@Nonnull Object[] ids,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull LockOptions lockOptions,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull ResolutionConsumer<R> resolutionConsumer) {
		return !loadOptions.isRefreshSession()
			&& (loadOptions.getSessionCheckMode() == FindMultipleOption.SessionCheckMode.ENABLED
				|| loadOptions.isSecondLevelCacheCheckingEnabled())
				// the user requested that we exclude ids corresponding to already managed
				// entities from the generated load SQL. So here we will iterate all
				// incoming id values and see whether it corresponds to an existing
				// entity associated with the PC. If it does, we add it to the result
				// list immediately and remove its id from the group of ids to load.
				// we'll load all of them from the database
				? resolveInCaches( ids, loadOptions, lockOptions, session, resolutionConsumer )
				: ids;
	}

	@Nullable
	private <R> Object[] resolveInCaches(
			@Nonnull Object[] ids,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull LockOptions lockOptions,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull ResolutionConsumer<R> resolutionConsumer) {
		final var unresolvedIds = unresolvedIds( ids, loadOptions, lockOptions, session, resolutionConsumer );
		if ( unresolvedIds == null || unresolvedIds.isEmpty() ) {
			// all the given ids were already associated with the Session
			return null;
		}
		else if ( unresolvedIds.size() == ids.length ) {
			// we need to load all the ids
			return ids;
		}
		else {
			// we need to load only some the ids
			return toIdArray( unresolvedIds );
		}
	}

	@Nullable
	private <R> List<Object> unresolvedIds(
			@Nonnull Object[] ids,
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull LockOptions lockOptions,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull ResolutionConsumer<R> resolutionConsumer) {
		final var loadable = getLoadable();
		final var persister = loadable.getEntityPersister();
		final var idType = loadable.getIdentifierMapping().getJavaType();
		List<Object> unresolvedIds = null;
		for ( int i = 0; i < ids.length; i++ ) {
			final Object id = coerce( idType, ids[i] );
			unresolvedIds =
					loadFromCaches(
							loadOptions,
							lockOptions,
							resolutionConsumer,
							id,
							session.generateEntityKey( id, persister ),
							unresolvedIds,
							i,
							session
					);
		}
		return unresolvedIds;
	}

	// Depending on the implementation, a specific subtype of Object[] (e.g. Integer[]) may be needed.
	@Nonnull
	protected abstract Object[] toIdArray(@Nonnull List<Object> ids);

	public interface ResolutionConsumer<T> {
		void consume(int position, @Nonnull EntityKey entityKey, @Nullable T resolvedRef);
	}

	@Nullable
	private <R> List<Object> loadFromCaches(
			@Nonnull MultiIdLoadOptions loadOptions,
			@Nonnull LockOptions lockOptions,
			@Nonnull ResolutionConsumer<R> resolutionConsumer,
			@Nonnull Object id,
			@Nonnull EntityKey entityKey,
			@Nullable List<Object> unresolvedIds, int i,
			@Nonnull SharedSessionContractImplementor session) {

		// look for it in the Session first
		final var entry = loadFromSessionCache( entityKey, lockOptions, GET, session );
		final Object sessionEntity;
		if ( loadOptions.getSessionCheckMode() == FindMultipleOption.SessionCheckMode.ENABLED ) {
			sessionEntity = entry.entity();
			if ( sessionEntity != null && !entry.isManaged() ) {
				switch ( loadOptions.getRemovalsMode() ) {
					case REPLACE :
						resolutionConsumer.consume( i, entityKey, null );
						return unresolvedIds;
					case EXCLUDE:
						return unresolvedIds;
				}
			}
		}
		else {
			sessionEntity = null;
		}

		final Object cachedEntity =
				sessionEntity == null
					&& loadOptions.isSecondLevelCacheCheckingEnabled()
						? loadFromSecondLevelCache( entityKey, lockOptions, session )
						: sessionEntity;

		if ( cachedEntity != null ) {
			//noinspection unchecked
			resolutionConsumer.consume( i, entityKey, (R) cachedEntity );
		}
		else {
			if ( unresolvedIds == null ) {
				unresolvedIds = new ArrayList<>();
			}
			unresolvedIds.add( id );
		}
		return unresolvedIds;
	}

	@Nullable
	private Object loadFromSecondLevelCache(
			@Nonnull EntityKey entityKey,
			@Nonnull LockOptions lockOptions,
			@Nonnull SharedSessionContractImplementor session) {
		return session.loadFromSecondLevelCache( getLoadable().getEntityPersister(),
				entityKey, null, lockOptions.getLockMode() );
	}
}
