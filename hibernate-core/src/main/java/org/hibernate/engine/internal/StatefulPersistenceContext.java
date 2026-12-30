package org.hibernate.engine.internal;

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Map.Entry;
import java.util.NoSuchElementException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.AssertionFailure;
import org.hibernate.Hibernate;
import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.MappingException;
import org.hibernate.NonUniqueObjectException;
import org.hibernate.UnmanagedObjectException;
import org.hibernate.bytecode.enhance.spi.interceptor.BytecodeLazyAttributeInterceptor;
import org.hibernate.bytecode.enhance.spi.interceptor.EnhancementAsProxyLazinessInterceptor;
import org.hibernate.bytecode.enhance.spi.interceptor.LazyAttributeLoadingInterceptor;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.AssociationKey;
import org.hibernate.engine.spi.BatchFetchQueue;
import org.hibernate.engine.spi.CollectionEntry;
import org.hibernate.engine.spi.CollectionFlushActionTracker;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.EntityUniqueKey;
import org.hibernate.engine.spi.ManagedEntity;
import org.hibernate.engine.spi.NaturalIdResolutions;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.PersistentAttributeInterceptable;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.Status;
import org.hibernate.event.service.spi.EventListenerGroup;
import org.hibernate.event.spi.PostLoadEvent;
import org.hibernate.event.spi.PostLoadEventListener;
import org.hibernate.internal.util.collections.InstanceIdentityMap;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.LazyInitializer;
import org.hibernate.sql.exec.spi.Callback;
import org.hibernate.sql.results.graph.entity.EntityInitializer;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;
import org.hibernate.sql.results.spi.LoadContexts;
import org.hibernate.type.CollectionType;
import org.hibernate.type.CompositeType;
import org.hibernate.type.Type;


import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;
import static org.hibernate.metamodel.mapping.internal.CurrentState.keyChangesetId;
import static java.util.Collections.emptyIterator;
import static java.util.Collections.emptyMap;
import static org.hibernate.engine.internal.ManagedTypeHelper.asHibernateProxy;
import static org.hibernate.engine.internal.ManagedTypeHelper.asManagedEntity;
import static org.hibernate.engine.internal.ManagedTypeHelper.asPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.ManagedTypeHelper.isPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.PersistenceContextLogging.PERSISTENCE_CONTEXT_LOGGER;
import static org.hibernate.internal.util.collections.CollectionHelper.mapOfSize;
import static org.hibernate.internal.util.collections.CollectionHelper.setOfSize;
import static org.hibernate.pretty.MessageHelper.infoString;
import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;

/**
 * A <em>stateful</em> implementation of the {@link PersistenceContext} contract, meaning that we maintain this
 * state throughout the life of the persistence context.
 *
 * @implNote  There is meant to be a one-to-one correspondence between a {@link org.hibernate.internal.SessionImpl}
 *            and a {@link PersistenceContext}. Event listeners and other session collaborators then use the
 *            {@code PersistenceContext} to drive their processing.
 *
 * @author Steve Ebersole
 * @author Sanne Grinovero
 */
class StatefulPersistenceContext implements PersistenceContext {

	/**
	 * Marker object used to indicate (via reference checking) that no row was returned.
	 */
	private static final Serializable NO_ROW = new Serializable() {
		@Override
		public String toString() {
			return "NO_ROW";
		}

		@Serial
		public Object readResolve() {
			return NO_ROW;
		}
	};

	private static final int INIT_COLL_SIZE = 8;

	// Eagerly initialized fields. The following fields are used in every circumstance
	// and are not worth (or not suited) to being converted to lazy initialization.

	private final SharedSessionContractImplementor session;
	private EntityEntryContext entityEntryContext;

	// Everything else below should be carefully initialized only on first need.
	// This optimization is very effective as null checks are free, while allocation
	// costs are very often the dominating cost of an application using ORM.

	// Loaded entity instances, by EntityKey
	private HashMap<EntityKey, EntityHolderImpl> entitiesByKey;

	// New entity holder cached instance
	private EntityHolderImpl newEntityHolder;

	// Loaded entity instances, by EntityUniqueKey
	private HashMap<EntityUniqueKey, Object> entitiesByUniqueKey;

	// Snapshots of the current database state for entities
	// that have *not* been loaded
	private HashMap<EntityKey, Object> entitySnapshotsByKey;

	// Identity map of array holder ArrayHolder instances, by the array instance
	private IdentityHashMap<Object, PersistentCollection<?>> arrayHolders;

	// Identity map of CollectionEntry instances, by the collection wrapper
	private InstanceIdentityMap<PersistentCollection<?>, CollectionEntry> collectionEntries;

	// Current collection instance id
	private transient int currentCollectionInstanceId = 1;

	// Collection wrappers, by the CollectionKey
	private HashMap<CollectionKey, PersistentCollection<?>> collectionsByKey;

	// Set of EntityKeys of deleted objects
	private HashSet<EntityKey> nullifiableEntityKeys;

	// Set of EntityKeys of deleted unloaded proxies
	private HashSet<EntityKey> deletedUnloadedEntityKeys;

	// properties that we have tried to load and not found in the database
	private HashSet<AssociationKey> nullAssociations;

	// A list of collection wrappers that were instantiating during result set
	// processing, that we will need to initialize at the end of the query
	private ArrayList<PersistentCollection<?>> nonlazyCollections;

	// A container for collections we load up when the owning entity is not
	// yet loaded ... for now, this is purely transient!
	private HashMap<CollectionKey,PersistentCollection<?>> unownedCollections;

	// Parent entities cache by their child for cascading
	// May be empty or not contains all relation
	private IdentityHashMap<Object,Object> parentsByChild;

	private int cascading;
	private int loadCounter;
	private int removeOrphanBeforeUpdatesCounter;
	private boolean flushing;
	private @Nullable CollectionFlushActionTracker collectionFlushActionTracker;

	private boolean defaultReadOnly;
	private boolean hasNonReadOnlyEntities;

	private LoadContexts loadContexts;
	private BatchFetchQueue batchFetchQueue;

	/**
	 * Constructs a PersistentContext, bound to the given session.
	 *
	 * @param session The session "owning" this context.
	 */
	StatefulPersistenceContext(SharedSessionContractImplementor session) {
		this.session = session;
		this.entityEntryContext = new EntityEntryContext( this );
	}

	private Map<EntityKey, EntityHolderImpl> getOrInitializeEntitiesByKey() {
		if ( entitiesByKey == null ) {
			entitiesByKey = mapOfSize( INIT_COLL_SIZE );
		}
		return entitiesByKey;
	}

	private EntityHolderImpl getOrInitializeNewHolder() {
		if ( newEntityHolder == null ) {
			return newEntityHolder = new EntityHolderImpl();
		}
		return newEntityHolder;
	}

	@Override
	public boolean isStateless() {
		return false;
	}

	@Override
	@Nonnull
	public SharedSessionContractImplementor getSession() {
		return session;
	}

	@Override
	@Nonnull
	public LoadContexts getLoadContexts() {
		if ( loadContexts == null ) {
			loadContexts = new LoadContexts( this );
		}
		return loadContexts;
	}

	@Override
	public boolean hasLoadContext() {
		return loadContexts != null;
	}

	@Override
	@Nullable
	public PersistentCollection<?> useUnownedCollection(@Nonnull CollectionKey key) {
		return unownedCollections == null ? null : unownedCollections.remove( key );
	}

	@Override
	@Nonnull
	public BatchFetchQueue getBatchFetchQueue() {
		if ( batchFetchQueue == null ) {
			batchFetchQueue = new BatchFetchQueue( this );
		}
		return batchFetchQueue;
	}

	@Override
	public void clear() {
		if ( entitiesByKey != null ) {
			//Strictly avoid lambdas in this case
			for ( var value : entitiesByKey.values() ) {
				if ( value != null ) {
					value.state = EntityHolderState.DETACHED;
					if ( value.proxy != null ) {
						final var lazyInitializer = extractLazyInitializer( value.proxy );
						if ( lazyInitializer != null ) {
							lazyInitializer.unsetSession();
						}
					}
				}
			}
		}

		final var session = getSession();
		if ( collectionEntries != null ) {
			collectionEntries.forEach( (k, v) -> {
				k.$$_hibernate_setInstanceId( 0 );
				k.unsetSession( session );
			} );
		}

		arrayHolders = null;
		entitiesByKey = null;
		entitiesByUniqueKey = null;
		newEntityHolder = null;
		entityEntryContext.clear();
		parentsByChild = null;
		entitySnapshotsByKey = null;
		collectionsByKey = null;
		nonlazyCollections = null;
		collectionEntries = null;
		currentCollectionInstanceId = 1;
		unownedCollections = null;
		nullifiableEntityKeys = null;
		deletedUnloadedEntityKeys = null;
		if ( batchFetchQueue != null ) {
			batchFetchQueue.clear();
		}
		// defaultReadOnly is unaffected by clear()
		hasNonReadOnlyEntities = false;
		if ( loadContexts != null && isLoadFinished() ) {
			loadContexts.cleanup();
		}
		naturalIdResolutions = null;
	}

	@Override
	public boolean isDefaultReadOnly() {
		return defaultReadOnly;
	}

	@Override
	public void setDefaultReadOnly(boolean defaultReadOnly) {
		this.defaultReadOnly = defaultReadOnly;
	}

//	@Override
//	public boolean hasNonReadOnlyEntities() {
//		return hasNonReadOnlyEntities;
//	}

	@Override
	public void setEntryStatus(@Nonnull EntityEntry entry, @Nonnull Status status) {
		entry.setStatus( status );
		setHasNonReadOnlyEntities( status );
		// TODO: can/should we also set its collections to read-only?
	}

	private void setHasNonReadOnlyEntities(Status status) {
		if ( status==Status.DELETED || status==Status.MANAGED || status==Status.SAVING ) {
			hasNonReadOnlyEntities = true;
		}
	}

	@Override
	public void afterTransactionCompletion() {
		cleanUpInsertedKeysAfterTransaction();
		updatedTemporalRevisions = null;
		// Downgrade locks
		entityEntryContext.downgradeLocks();
	}

	@Override
	@Nullable
	public Object[] getDatabaseSnapshot(
			@Nonnull Object id,
			@Nonnull EntityPersister persister) throws HibernateException {
		final var key = session.generateEntityKey( id, persister );
		final Object cached = entitySnapshotsByKey == null ? null : entitySnapshotsByKey.get( key );
		if ( cached != null ) {
			return cached == NO_ROW ? null : (Object[]) cached;
		}
		else {
			final Object[] snapshot = persister.getDatabaseSnapshot( id, session );
			getOrInitializeEntitySnapshotsByKey().put( key, snapshot == null ? NO_ROW : snapshot );
			return snapshot;
		}
	}

	@Override
	@Nullable
	public Object getNaturalIdSnapshot(
			@Nonnull Object id,
			@Nonnull EntityPersister persister) throws HibernateException {
		if ( !persister.hasNaturalIdentifier() ) {
			return null;
		}

		persister = locateProperPersister( persister );

		// let's first see if it is part of the natural id cache...
		final Object cachedValue = getNaturalIdResolutions().findCachedNaturalIdById( id, persister );
		if ( cachedValue != null ) {
			return cachedValue;
		}
		// check to see if the natural id is mutable/immutable
		else if ( persister.hasImmutableNaturalId() || !hasOnlyBasicNaturalIdAttributes( persister ) ) {
			// an immutable natural-id is not retrieved during a normal database-snapshot operation,
			// and the database snapshot of some natural ids does not hold their domain value, which
			// the cached resolutions hold, so it must not be returned or cached in their place
			final Object naturalIdFromDb = persister.getNaturalIdentifierSnapshot( id, session );
			naturalIdResolutions.cacheResolutionFromLoad( id, naturalIdFromDb, persister );
			return naturalIdFromDb;
		}
		else {
			// for a mutable natural id there is a likelihood that the information will already be
			// snapshot-cached.
			final Object[] entitySnapshot = getDatabaseSnapshot( id, persister );
			if ( entitySnapshot == NO_ROW || entitySnapshot == null ) {
				return null;
			}
			else {
				final Object naturalIdSnapshot =
						persister.requireNaturalIdMapping().extractNaturalIdFromEntityState( entitySnapshot );
				naturalIdResolutions.cacheResolutionFromLoad( id, naturalIdSnapshot, persister );
				return naturalIdSnapshot;
			}
		}
	}

	private static boolean hasOnlyBasicNaturalIdAttributes(EntityPersister persister) {
		for ( var attribute : persister.requireNaturalIdMapping().getNaturalIdAttributes() ) {
			if ( attribute.asBasicValuedModelPart() == null ) {
				return false;
			}
		}
		return true;
	}

	private EntityPersister locateProperPersister(EntityPersister persister) {
		return persister.getRootEntityDescriptor().getEntityPersister();
	}

	@Override
	@Nullable
	public Object[] getCachedDatabaseSnapshot(@Nonnull EntityKey key) {
		final Object snapshot = entitySnapshotsByKey == null ? null : entitySnapshotsByKey.get( key );
		if ( snapshot == NO_ROW ) {
			throw new IllegalStateException(
					"persistence context reported no row snapshot for "
							+ infoString( key.getEntityName(), key.getIdentifier() )
			);
		}
		return (Object[]) snapshot;
	}

	@Override
	@Nonnull
	public EntityHolder claimEntityHolderIfPossible(
			@Nonnull EntityKey key,
			@Nullable Object entity,
			@Nonnull JdbcValuesSourceProcessingState processingState,
			@Nonnull EntityInitializer<?> initializer) {
		final var entityHolderMap = getOrInitializeEntitiesByKey();
		var holder = getOrInitializeNewHolder().withEntity( key, key.getPersister(), entity );
		final var oldHolder = entityHolderMap.putIfAbsent( key, newEntityHolder );
		if ( oldHolder != null ) {
			// An initializer can't claim an entity holder if it's already initialized
			if ( oldHolder.isInitialized() ) {
				return oldHolder;
			}
			if ( entity != null ) {
				assert oldHolder.entity == null || oldHolder.entity == entity;
				if ( oldHolder.proxy != null && oldHolder.entity == null ) {
					// When there was a proxy before, we have to set the implementation of the proxy to the new entity
					final LazyInitializer lazyInitializer = extractLazyInitializer( oldHolder.proxy );
					assert lazyInitializer != null;
					lazyInitializer.setImplementation( entity );
				}
				oldHolder.entity = entity;
			}
			holder = oldHolder;
		}
		else {
			newEntityHolder = null;
		}
		if ( holder.processingState != processingState ) {
			holder.entityInitializer = initializer;
			holder.processingState = processingState;
		}
		return holder;
	}

	@Override
	public @Nullable EntityHolder getEntityHolder(@Nonnull EntityKey key) {
		return entitiesByKey == null ? null : entitiesByKey.get( key );
	}

	@Override
	public boolean containsEntityHolder(@Nonnull EntityKey key) {
		return entitiesByKey != null && entitiesByKey.get( key ) != null;
	}

	@Override
	public void postLoad(
			@Nonnull JdbcValuesSourceProcessingState processingState,
			@Nullable Consumer<EntityHolder> holderConsumer) {
		final var callback = processingState.getExecutionContext().getCallback();
		final var loadingEntityHolders = processingState.getLoadingEntityHolders();
		if ( loadingEntityHolders != null ) {
			final var listenerGroup = getSession().getFactory().getEventListenerGroups().eventListenerGroup_POST_LOAD;
			final var postLoadEvent = processingState.getPostLoadEvent();
			for ( final var holder : loadingEntityHolders ) {
				processLoadedEntityHolder( holder, listenerGroup, postLoadEvent, callback, holderConsumer );
			}
			loadingEntityHolders.clear();
		}
		final var reloadedEntityHolders = processingState.getReloadedEntityHolders();
		if ( reloadedEntityHolders != null ) {
			for ( final var holder : reloadedEntityHolders ) {
				processLoadedEntityHolder( holder, null, null, callback, holderConsumer );
			}
			reloadedEntityHolders.clear();
		}
	}

	private void processLoadedEntityHolder(
			EntityHolder holder,
			EventListenerGroup<PostLoadEventListener> listenerGroup,
			PostLoadEvent postLoadEvent,
			Callback callback,
			Consumer<EntityHolder> holderConsumer) {
		if ( holderConsumer != null ) {
			holderConsumer.accept( holder );
		}
		final Object entity = holder.getEntity();
		if ( entity == null ) {
			// It's possible that we tried to load an entity and found out it doesn't exist,
			// in which case we added an entry with a null proxy and entity.
			// Remove that empty entry on post load to avoid unwanted side effects
			entitiesByKey.remove( holder.getEntityKey() );
		}
		else {
			if ( postLoadEvent != null ) {
				postLoadEvent.reset();
				postLoadEvent.setEntity( entity )
						.setId( holder.getEntityKey().getIdentifier() )
						.setPersister( holder.getDescriptor() );
				listenerGroup.fireEventOnEachListener( postLoadEvent, PostLoadEventListener::onPostLoad );
			}
			else if ( listenerGroup != null && getSession().isStateless() ) {
				final var entry = holder.getEntityEntry();
				getSession().runEntityLifecycleCallback( () -> entry.getPersister().getEntityCallbacks().postLoad( entity ) );
				if ( entry.getLockMode().requiresVersion() ) {
					holder.getDescriptor().lock( entry.getId(), entry.getVersion(), entity, entry.getLockMode(), getSession() );
				}
			}
			if ( callback != null ) {
				callback.invokeAfterLoadActions( entity, holder.getDescriptor(), getSession() );
			}
			holder.resetEntityInitialier();
		}
	}

	@Override
	public void addEntity(@Nonnull EntityKey key, @Nonnull Object entity) {
		addEntityHolder( key, entity );
	}

	@Override
	@Nonnull
	public EntityHolder addEntityHolder(@Nonnull EntityKey key, @Nonnull Object entity) {
		final var entityHolderMap = getOrInitializeEntitiesByKey();
		var holder = getOrInitializeNewHolder().withEntity( key, key.getPersister(), entity );
		final var oldHolder = entityHolderMap.putIfAbsent( key, holder );
		if ( oldHolder != null ) {
			if ( oldHolder.proxy != null && oldHolder.entity == null ) {
				// When there was a proxy before, we have to set the implementation of the proxy to the new entity
				final LazyInitializer lazyInitializer = extractLazyInitializer( oldHolder.proxy );
				assert lazyInitializer != null;
				lazyInitializer.setImplementation( entity );
			}
			oldHolder.entity = entity;
			holder = oldHolder;
		}
		else {
			newEntityHolder = null;
		}
		holder.state = EntityHolderState.INITIALIZED;
		final var fetchQueue = this.batchFetchQueue;
		if ( fetchQueue != null ) {
			fetchQueue.removeBatchLoadableEntityKey( key );
		}
		return holder;
	}

	@Override
	@Nullable
	public Object getEntity(@Nonnull EntityKey key) {
		final var holder = entitiesByKey == null ? null : entitiesByKey.get( key );
		return holder == null || holder.state == EntityHolderState.UNINITIALIZED ? null : holder.entity;
	}

	@Override
	public boolean containsEntity(@Nonnull EntityKey key) {
		final var holder = entitiesByKey == null ? null : entitiesByKey.get( key );
		return holder != null && holder.entity != null && holder.state != EntityHolderState.UNINITIALIZED;
	}

	@Override
	@Nullable
	public Object removeEntity(@Nonnull EntityKey key) {
		final var holder = removeHolder( key );
		if ( holder != null ) {
			final Object entity = holder.entity;
			if ( holder.proxy != null ) {
				holder.entity = null;
				holder.state = EntityHolderState.UNINITIALIZED;
				entitiesByKey.put( key, holder );
			}
			return entity;
		}
		return null;
	}

	@Override
	public @Nullable EntityHolder removeEntityHolder(@Nonnull EntityKey key) {
		return removeHolder( key );
	}

	private EntityHolderImpl removeHolder(EntityKey key) {
		final var holder = findHolder( key );
		// Clear all parent cache
		parentsByChild = null;
		if ( entitySnapshotsByKey != null ) {
			entitySnapshotsByKey.remove( key );
		}
		if ( nullifiableEntityKeys != null ) {
			nullifiableEntityKeys.remove( key );
		}
		final var fetchQueue = this.batchFetchQueue;
		if ( fetchQueue != null ) {
			fetchQueue.removeBatchLoadableEntityKey( key );
			fetchQueue.removeSubselect( key );
		}
		return holder;
	}

	private EntityHolderImpl findHolder(EntityKey key) {
		if ( entitiesByKey != null ) {
			final var holder = entitiesByKey.remove( key );
			if ( entitiesByUniqueKey != null ) {
				final Object entity = holder == null ? null : holder.entity;
				final var proxy = holder == null ? null : holder.proxy;
				final var itr = entitiesByUniqueKey.values().iterator();
				while ( itr.hasNext() ) {
					final var value = itr.next();
					if ( value == entity || proxy != null && value == proxy ) {
						itr.remove();
					}
				}
			}
			return holder;
		}
		else {
			return null;
		}
	}

	@Override
	@Nullable
	public Object getEntity(@Nonnull EntityUniqueKey euk) {
		return entitiesByUniqueKey == null ? null : entitiesByUniqueKey.get( euk );
	}

	@Override
	public void addEntity(@Nonnull EntityUniqueKey euk, @Nonnull Object entity) {
		if ( entitiesByUniqueKey == null ) {
			entitiesByUniqueKey = mapOfSize( INIT_COLL_SIZE );
		}
		entitiesByUniqueKey.put( euk, entity );
	}

	@Override
	@Nullable
	public EntityEntry getEntry(@Nonnull Object entity) {
		return entityEntryContext.getEntityEntry( entity );
	}

	@Override
	@Nullable
	public EntityEntry removeEntry(@Nonnull Object entity) {
		return entityEntryContext.removeEntityEntry( entity );
	}

	@Override
	public boolean isEntryFor(@Nonnull Object entity) {
		return entityEntryContext.hasEntityEntry( entity );
	}

	@Override
	@Nullable
	public CollectionEntry getCollectionEntry(@Nonnull PersistentCollection<?> coll) {
		return collectionEntries == null ? null : collectionEntries.get( coll.$$_hibernate_getInstanceId(), coll );
	}

	@Override
	@Nonnull
	public EntityEntry addEntity(
			@Nonnull final Object entity,
			@Nonnull final Status status,
			@Nullable final Object[] loadedState,
			@Nonnull final EntityKey entityKey,
			@Nullable final Object version,
			@Nonnull final LockMode lockMode,
			final boolean existsInDatabase,
			@Nonnull final EntityPersister persister) {
		final var entityHolder = addEntityHolder( entityKey, entity );
		final var entityEntry = addEntry(
				entity,
				status,
				loadedState,
				null,
				entityKey.getIdentifier(),
				version,
				lockMode,
				existsInDatabase,
				persister
		);
		entityHolder.setEntityEntry( entityEntry );
		return entityEntry;
	}

	@Override
	@Nonnull
	public EntityEntry addEntry(
			@Nonnull final Object entity,
			@Nonnull final Status status,
			@Nullable final Object[] loadedState,
			@Nullable final Object rowId,
			@Nullable final Object id,
			@Nullable final Object version,
			@Nonnull final LockMode lockMode,
			final boolean existsInDatabase,
			@Nonnull final EntityPersister persister) {
		assert lockMode != null;
		final var entityEntry =	new EntityEntryImpl(
				status,
				loadedState,
				rowId,
				id,
				version,
				lockMode,
				existsInDatabase,
				persister,
				this
		);
		entityEntryContext.addEntityEntry( entity, entityEntry );
		setHasNonReadOnlyEntities( status );
		return entityEntry;
	}

	@Override
	@Nonnull
	public EntityEntry addReferenceEntry(
			@Nonnull final Object entity,
			@Nonnull final Status status) {
		final var entityEntry = asManagedEntity( entity ).$$_hibernate_getEntityEntry();
		entityEntry.setStatus( status );
		entityEntryContext.addEntityEntry( entity, entityEntry );
		setHasNonReadOnlyEntities( status );
		return entityEntry;
	}

	@Override
	public boolean containsCollection(@Nonnull PersistentCollection<?> collection) {
		return collectionEntries != null
			&& collectionEntries.containsKey( collection.$$_hibernate_getInstanceId(), collection );
	}

	@Override
	public boolean containsProxy(@Nonnull Object entity) {
		if ( entitiesByKey != null ) {
			for ( var holder : entitiesByKey.values() ) {
				if ( holder.proxy == entity ) {
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean reassociateIfUninitializedProxy(@Nullable Object value) throws MappingException {
		if ( Hibernate.isInitialized( value ) ) {
			return false;
		}
		// could be a proxy
		final var lazyInitializer = extractLazyInitializer( value );
		if ( lazyInitializer != null ) {
			final boolean uninitialized = lazyInitializer.isUninitialized();
			if ( uninitialized ) {
				reassociateProxy( lazyInitializer, asHibernateProxy( value ) );
			}
			return uninitialized;
		}
		// or an uninitialized enhanced entity ("bytecode proxy")
		else if ( isPersistentAttributeInterceptable( value ) ) {
			final var interceptor =
					(BytecodeLazyAttributeInterceptor)
							asPersistentAttributeInterceptable( value )
									.$$_hibernate_getInterceptor();
			final boolean uninitialized =
					interceptor instanceof EnhancementAsProxyLazinessInterceptor enhancementInterceptor
							&& !enhancementInterceptor.isInitialized();
			if ( uninitialized ) {
				interceptor.setSession( getSession() );
			}
			return uninitialized;
		}
		else {
			return false;
		}
	}

	@Override
	public void reassociateProxy(@Nonnull Object value, @Nonnull Object id) throws MappingException {
		final var lazyInitializer = extractLazyInitializer( value );
		if ( lazyInitializer != null ) {
			PERSISTENCE_CONTEXT_LOGGER.settingProxyIdentifier( id );
			lazyInitializer.setIdentifier( id );
			reassociateProxy( lazyInitializer, asHibernateProxy( value ) );
		}
	}

	/**
	 * Associate a proxy that was instantiated by another session with this session
	 *
	 * @param li The proxy initializer.
	 * @param proxy The proxy to reassociate.
	 */
	private void reassociateProxy(LazyInitializer li, HibernateProxy proxy) {
		if ( li.getSession() != session ) {
			final var persister =
					session.getFactory().getMappingMetamodel()
							.getEntityDescriptor( li.getEntityName() );
			final var key = session.generateEntityKey( li.getInternalIdentifier(), persister );
			final var holder = getOrInitializeNewHolder().withProxy( key, persister, proxy );
			// any earlier proxy takes precedence
			final var oldHolder = getOrInitializeEntitiesByKey().putIfAbsent( key, holder );
			if ( oldHolder != null ) {
				if ( oldHolder.proxy == null ) {
					oldHolder.proxy = proxy;
				}
			}
			else {
				newEntityHolder = null;
			}
			proxy.getHibernateLazyInitializer().setSession( session );
		}
	}

	@Override
	@Nullable
	public Object unproxyAndReassociate(@Nullable final Object maybeProxy) throws HibernateException {
		final var lazyInitializer = extractLazyInitializer( maybeProxy );
		if ( lazyInitializer != null ) {
			reassociateProxy( lazyInitializer, asHibernateProxy( maybeProxy ) );
			//initialize + unwrap the object and return it
			return lazyInitializer.getImplementation();
		}
		else if ( isPersistentAttributeInterceptable( maybeProxy ) ) {
			final var interceptor =
					asPersistentAttributeInterceptable( maybeProxy )
							.$$_hibernate_getInterceptor();
			if ( interceptor instanceof EnhancementAsProxyLazinessInterceptor lazinessInterceptor ) {
				lazinessInterceptor.forceInitialize( maybeProxy, null );
			}
			return maybeProxy;
		}
		else {
			return maybeProxy;
		}
	}

	@Override
	public void checkUniqueness(@Nonnull EntityKey key, @Nonnull Object object) throws HibernateException {
		final Object entity = getEntity( key );
		if ( entity == object ) {
			throw new AssertionFailure( "object already associated, but no entry was found" );
		}
		if ( entity != null ) {
			throw new NonUniqueObjectException( key.getIdentifier(), key.getEntityName() );
		}
	}

	@Override
	@Nonnull
	public Object narrowProxy(
			@Nonnull Object proxy,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey key,
			@Nullable Object object)
			throws HibernateException {

		final var concreteProxyClass = persister.getConcreteProxyClass();
		final boolean alreadyNarrow = concreteProxyClass.isInstance( proxy );

		if ( !alreadyNarrow ) {
			PERSISTENCE_CONTEXT_LOGGER.narrowingProxy( concreteProxyClass );

			// If an impl is passed, there is really no point in creating a proxy.
			// It would just be extra processing.  Just return the impl
			if ( object != null ) {
				removeProxyByKey( key );
				return object;
			}

			// Similarly, if the original HibernateProxy is initialized, there
			// is again no point in creating a proxy.  Just return the impl
			final var lazyInitializer = extractLazyInitializer( proxy );
			if ( !lazyInitializer.isUninitialized() ) {
				final Object impl = lazyInitializer.getImplementation();
				// can we return it?
				if ( concreteProxyClass.isInstance( impl ) ) {
					removeProxyByKey( key );
					return impl;
				}
			}


			// Otherwise, create the narrowed proxy
			final var narrowedProxy = asHibernateProxy( persister.createProxy( key.getIdentifier(), session ) );
			// set the read-only/modifiable mode in the new proxy to what it was in the original proxy
			narrowedProxy.getHibernateLazyInitializer().setReadOnly( lazyInitializer.isReadOnly() );
			return narrowedProxy;
		}
		else {
			if ( object != null ) {
				extractLazyInitializer( proxy ).setImplementation( object );
			}
			return proxy;
		}
	}

	private Object removeProxyByKey(final EntityKey key) {
		if ( entitiesByKey != null ) {
			final var entityHolder = entitiesByKey.get( key );
			if ( entityHolder != null ) {
				final Object proxy = entityHolder.proxy;
				entityHolder.proxy = null;
				final var entity = entityHolder.entity;
				if ( proxy != null && entity != null && entitiesByUniqueKey != null ) {
					// After narrowing, lookups by unique key must also return the managed entity.
					entitiesByUniqueKey.replaceAll( (uniqueKey, value) -> value == proxy ? entity : value );
				}
				return proxy;
			}
		}
		return null;
	}

	@Override
	@Nullable
	public Object proxyFor(
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey key,
			@Nullable Object impl) throws HibernateException {
		if ( !persister.hasProxy() ) {
			return impl;
		}
		else {
			final Object proxy = getProxy( key );
			return proxy != null ? narrowProxy( proxy, persister, key, impl ) : impl;
		}
	}

	@Override
	@Nonnull
	public Object proxyFor(@Nonnull Object impl) throws HibernateException {
		final var entry = getEntry( impl );
		return entry == null ? impl : proxyFor( entry.getPersister(), entry.getEntityKey(), impl );
	}

	@Override
	@Nullable
	public Object proxyFor(@Nonnull EntityHolder holder, @Nonnull EntityPersister persister) {
		final Object proxy = holder.getProxy();
		return proxy != null && persister.hasProxy()
				? narrowProxy( proxy, persister, holder.getEntityKey(), holder.getEntity() )
				: holder.getEntity();
	}

	@Override
	public void addEnhancedProxy(@Nonnull EntityKey key, @Nonnull PersistentAttributeInterceptable entity) {
		final var entityHolderMap = getOrInitializeEntitiesByKey();
		final var holder = getOrInitializeNewHolder().withEntity( key, key.getPersister(), entity );
		final var oldHolder = entityHolderMap.putIfAbsent( key, holder );
		if ( oldHolder != null ) {
			oldHolder.entity = entity;
			oldHolder.state = EntityHolderState.ENHANCED_PROXY;
		}
		else {
			newEntityHolder = null;
			holder.state = EntityHolderState.ENHANCED_PROXY;
		}
	}

	@Override
	@Nullable
	public Object getCollectionOwner(
			@Nonnull Object key,
			@Nonnull CollectionPersister collectionPersister) throws MappingException {
		return getCollectionOwner( key, collectionPersister, null );
	}

	@Override
	@Nullable
	public Object getCollectionOwner(
			@Nonnull Object key,
			@Nonnull CollectionPersister collectionPersister,
			@Nullable PersistentCollection<?> collection) {
		final var ownerPersister = collectionPersister.getOwnerEntityPersister();
		final String property = collectionPersister.getCollectionType().getLHSPropertyName();
		if ( property == null ) {
			return getEntity( session.generateEntityKey( key, ownerPersister ) );
		}
		if ( ownerPersister.isInstance( key ) ) {
			final Object id = ownerPersister.getIdentifier( key, session );
			return id == null ? null : getEntity( session.generateEntityKey( id, ownerPersister ) );
		}
		final Object owner = getEntity( new EntityUniqueKey(
				ownerPersister.getRootEntityName(), property, key, collectionPersister.getKeyType(),
				keyChangesetId( session, ownerPersister ), session.getFactory() ) );
		if ( owner != null ) {
			return owner;
		}
		final var wrapper = collection != null ? collection
				: getCollection( session.generateCollectionKey( collectionPersister, key ) );
		final var linkedOwner = getOwnerFromCollection( wrapper, collectionPersister, property, key );
		if ( linkedOwner != null ) {
			return linkedOwner;
		}
		final Object id = ownerPersister.getIdByUniqueKey( key, property, session );
		return id == null ? null : getEntity( session.generateEntityKey( id, ownerPersister ) );
	}

	private @Nullable Object getOwnerFromCollection(
			@Nullable PersistentCollection<?> collection, CollectionPersister persister, String property, Object key) {
		if ( collection == null ) {
			return null;
		}
		final Object owner = collection.getOwner();
		final var entry = owner == null ? null : getEntry( owner );
		if ( entry == null ) {
			return null;
		}
		final var keyType = persister.getKeyType();
		final Object loadedKey = entry.getLoadedValue( property );
		if ( loadedKey != null && loadedKey != UNFETCHED_PROPERTY && keyType.isEqual( key, loadedKey ) ) {
			return owner;
		}
		// The original wrapper can identify its owner even when the key property is unfetched.
		if ( persister.getRole().equals( collection.getRole() )
				&& entry.getLoadedValue( persister.getAttributeMapping().getAttributeName() ) == collection
				&& keyType.isEqual( key, collection.getKey() ) ) {
			return owner;
		}
		return null;
	}

	@Override
	@Nullable
	public Object getLoadedCollectionOwnerOrNull(@Nonnull PersistentCollection<?> collection) {
		final var collectionEntry = getCollectionEntry( collection );
		if ( collectionEntry == null || collectionEntry.getLoadedPersister() == null ) {
			return null;
		}
		else {
			// TODO: an alternative is to check if the owner has changed; if it hasn't then
			// return collection.getOwner()
			final Object entityId = getLoadedCollectionOwnerIdOrNull( collectionEntry );
			return entityId == null ? null : getEntity( session.generateEntityKey(
					entityId, collectionEntry.getLoadedPersister().getOwnerEntityPersister() ) );
		}
	}

	@Override
	@Nullable
	public Object getLoadedCollectionOwnerIdOrNull(@Nonnull PersistentCollection<?> collection) {
		return getLoadedCollectionOwnerIdOrNull( getCollectionEntry( collection ) );
	}

	/**
	 * Get the ID for the entity that owned this persistent collection when it was loaded
	 *
	 * @param collectionEntry The collection entry
	 * @return the owner ID if available from the collection's loaded key; otherwise, returns null
	 */
	private Object getLoadedCollectionOwnerIdOrNull(CollectionEntry collectionEntry) {
		if ( collectionEntry == null
				|| collectionEntry.getLoadedKey() == null
				|| collectionEntry.getLoadedPersister() == null ) {
			return null;
		}
		else {
			// TODO: an alternative is to check if the owner has changed; if it hasn't then
			// get the ID from collection.getOwner()
			return collectionEntry.getLoadedPersister().getCollectionType()
					.getIdOfOwnerOrNull( collectionEntry.getLoadedKey(), session );
		}
	}

	@Override
	public void addUninitializedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id,
			boolean readOnly) {
		final var collectionEntry = new CollectionEntry( collection, persister, id, flushing, readOnly );
		addCollection( collection, collectionEntry, id );
		if ( session.getLoadQueryInfluencers().effectivelyBatchLoadable( persister ) ) {
			getBatchFetchQueue().addBatchLoadableCollection( collection, collectionEntry );
		}
	}

	@Override
	public void addUninitializedDetachedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection) {
		final Object key = collection.getKey();
		assert key != null;
		final var collectionEntry = new CollectionEntry( persister, key );
		addCollection( collection, collectionEntry, key );
		if ( session.getLoadQueryInfluencers().effectivelyBatchLoadable( persister ) ) {
			getBatchFetchQueue().addBatchLoadableCollection( collection, collectionEntry );
		}
	}

	@Override
	public void addNewCollection(@Nonnull CollectionPersister persister, @Nonnull PersistentCollection<?> collection)
			throws HibernateException {
		addCollection( collection, persister );
	}

	@Override
	public void replaceCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> oldCollection,
			@Nonnull PersistentCollection<?> collection) {
		if ( !oldCollection.isDirectlyAccessible() ) {
			throw new HibernateException( "Replacement of not directly accessible collection found: "
											+ oldCollection.getRole() );
		}
		assert !collection.isDirectlyAccessible();
		// This is the same collection with a different wrapper, not a new collection.
		// Retain its snapshot, loaded key, read-only status, and merge/flush bookkeeping.
		final var entry = collectionEntries.remove( oldCollection.$$_hibernate_getInstanceId(), oldCollection );
		putCollectionEntry( collection, entry );
		final Object key = collection.getKey();
		if ( key != null ) {
			final var collectionKey = session.generateCollectionKey( entry.getLoadedPersister(), key );
			final var old = addCollectionByKey( collectionKey, collection );
			if ( old == null ) {
				throw new HibernateException( "No collection for replacement found: " + collectionKey.getRole() );
			}
		}
	}

	/**
	 * Add a collection to the cache, with a given collection entry.
	 *
	 * @param coll The collection for which we are adding an entry.
	 * @param entry The entry representing the collection.
	 * @param key The key of the collection's entry.
	 */
	private void addCollection(PersistentCollection<?> coll, CollectionEntry entry, Object key) {
		putCollectionEntry( coll, entry );
		final var collectionKey = session.generateCollectionKey( entry.getLoadedPersister(), key );
		entry.setLoadedChangesetId( collectionKey.getChangesetId() );
		final var old = addCollectionByKey( collectionKey, coll );
		if ( old != null ) {
			if ( old == coll ) {
				throw new AssertionFailure( "bug adding collection twice" );
			}
			throw new HibernateException(
					"Found shared references to a collection: " + collectionKey.getRole()
			);
		}
	}

	private void putCollectionEntry(PersistentCollection<?> collection, CollectionEntry entry) {
		if ( collectionEntries == null ) {
			collectionEntries = new InstanceIdentityMap<>();
		}
		assert collection.$$_hibernate_getInstanceId() == 0;
		collection.$$_hibernate_setInstanceId( nextCollectionInstanceId() );
		collectionEntries.put( collection, entry );
	}

	/**
	 * Add a collection to the cache, creating a new collection entry for it
	 *
	 * @param collection The collection for which we are adding an entry.
	 * @param persister The collection persister
	 */
	private void addCollection(PersistentCollection<?> collection, CollectionPersister persister) {
		putCollectionEntry( collection, new CollectionEntry( persister, collection ) );
	}

	@Override
	public void addInitializedDetachedCollection(
			@Nonnull CollectionPersister collectionPersister,
			@Nonnull PersistentCollection<?> collection)
			throws HibernateException {
		if ( collection.isUnreferenced() || collection.getKey() == null ) {
			//treat it just like a new collection
			addCollection( collection, collectionPersister );
		}
		else {
			addCollection( collection, new CollectionEntry( collection, session.getFactory() ), collection.getKey() );
		}
	}

	@Override
	@Nonnull
	public CollectionEntry addInitializedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id,
			boolean readOnly)
			throws HibernateException {
		final var collectionEntry = new CollectionEntry( collection, persister, id, flushing, readOnly );
		collectionEntry.postInitialize( collection, session );
		addCollection( collection, collectionEntry, id );
		return collectionEntry;
	}

	@Override
	@Nullable
	public PersistentCollection<?> getCollection(@Nonnull CollectionKey collectionKey) {
		return collectionsByKey == null ? null : collectionsByKey.get( collectionKey );
	}

	@Override
	public void addNonLazyCollection(@Nonnull PersistentCollection<?> collection) {
		if ( nonlazyCollections == null ) {
			nonlazyCollections = new ArrayList<>( INIT_COLL_SIZE );
		}
		nonlazyCollections.add( collection );
	}

	@Override
	public void initializeNonLazyCollections() throws HibernateException {
		initializeNonLazyCollections( PersistentCollection::forceInitialization );
	}

	@Override
	public void initializeNonLazyCollections(@Nonnull Consumer<PersistentCollection<?>> initializeAction ) {
		if ( loadCounter == 0 ) {
//			LOG.trace( "Initializing non-lazy collections" );
			// do this work only at the very highest level of the load
			// don't let this method be called recursively
			loadCounter++;
			try {
				while ( nonlazyCollections != null && !nonlazyCollections.isEmpty() ) {
					final int size = nonlazyCollections.size();
					// note that each iteration of the loop may add new elements
					initializeAction.accept( nonlazyCollections.remove( size - 1 ) );
				}
			}
			finally {
				loadCounter--;
				clearNullProperties();
			}
		}
	}

	@Override
	@Nullable
	public PersistentCollection<?> getCollectionHolder(@Nonnull Object array) {
		return arrayHolders == null ? null : arrayHolders.get( array );
	}

	@Override
	public void addCollectionHolder(@Nonnull PersistentCollection<?> holder) {
		//TODO:refactor + make this method private
		if ( arrayHolders == null ) {
			arrayHolders = new IdentityHashMap<>( INIT_COLL_SIZE );
		}
		arrayHolders.put( holder.getValue(), holder );
	}

	@Override
	@Nullable
	public PersistentCollection<?> removeCollectionHolder(@Nonnull Object array) {
		return arrayHolders != null ? arrayHolders.remove( array ) : null;
	}

	@Override
	@Nullable
	public Serializable getSnapshot(@Nonnull PersistentCollection<?> coll) {
		return getCollectionEntry( coll ).getSnapshot();
	}

//	@Override
//	public CollectionEntry getCollectionEntryOrNull(Object collection) {
//		PersistentCollection<?> coll;
//		if ( collection instanceof PersistentCollection ) {
//			coll = (PersistentCollection<?>) collection;
//			//if (collection==null) throw new TransientObjectException("Collection was not yet persistent");
//		}
//		else {
//			coll = getCollectionHolder( collection );
//			if ( coll == null && collectionEntries != null ) {
//				//it might be an unwrapped collection reference!
//				//try to find a wrapper (slowish)
//				final Iterator<PersistentCollection<?>> wrappers = collectionEntries.keyIterator();
//				while ( wrappers.hasNext() ) {
//					final PersistentCollection<?> pc = wrappers.next();
//					if ( pc.isWrapper( collection ) ) {
//						coll = pc;
//						break;
//					}
//				}
//			}
//		}
//
//		return (coll == null) ? null : getCollectionEntry( coll );
//	}

	@Override
	@Nullable
	public Object getProxy(@Nonnull EntityKey key) {
		final var holder = entitiesByKey == null ? null : entitiesByKey.get( key );
		return holder == null ? null : holder.proxy;
	}

	@Override
	public void addProxy(@Nonnull EntityKey key, @Nonnull Object proxy) {
		final var entityHolderMap = getOrInitializeEntitiesByKey();
		final var holder = getOrInitializeNewHolder().withProxy( key, key.getPersister(), proxy );
		final var oldHolder = entityHolderMap.putIfAbsent( key, holder );
		if ( oldHolder != null ) {
			oldHolder.proxy = proxy;
		}
		else {
			newEntityHolder = null;
		}
	}

	@Override
	@Nullable
	public Object removeProxy(@Nonnull EntityKey key) {
		final var fetchQueue = this.batchFetchQueue;
		if ( fetchQueue != null ) {
			fetchQueue.removeBatchLoadableEntityKey( key );
			fetchQueue.removeSubselect( key );
		}
		return removeProxyByKey( key );
	}

	/**
	 * @deprecated this will be removed: it provides too wide access, making it hard to optimise the internals
	 * for specific access needs. Consider using #iterateEntities instead.
	 */
	@Deprecated
	@Override
	@Nonnull
	public Map<EntityKey,Object> getEntitiesByKey() {
		if ( entitiesByKey == null ) {
			return emptyMap();
		}
		else {
			final HashMap<EntityKey, Object> result = mapOfSize( entitiesByKey.size() );
			for ( var entry : entitiesByKey.entrySet() ) {
				if ( entry.getValue().entity != null ) {
					result.put( entry.getKey(), entry.getValue().entity );
				}
			}
			return result;
		}
	}

	// Used by Hibernate Reactive
	@Override
	@Nullable
	public Map<EntityKey, Object> getEntitySnapshotsByKey() {
		return entitySnapshotsByKey;
	}

	// Used by Hibernate Reactive
	@Override
	@Nonnull
	public Map<EntityKey, Object> getOrInitializeEntitySnapshotsByKey() {
		if ( entitySnapshotsByKey == null ) {
			entitySnapshotsByKey = mapOfSize( INIT_COLL_SIZE );
		}
		return entitySnapshotsByKey;
	}

	@Override
	@Nonnull
	public Map<EntityKey, EntityHolder> getEntityHoldersByKey() {
		//noinspection unchecked,rawtypes
		return entitiesByKey == null ? emptyMap() : (Map) entitiesByKey;
	}

	@Override
	@Nonnull
	public Iterator<Object> managedEntitiesIterator() {
		if ( entitiesByKey == null ) {
			return emptyIterator();
		}
		final var iterator = entitiesByKey.values().iterator();
		final var iter = new Iterator<Object>() {
			Object next;
			void prepareNext() {
				next = null;
				while ( iterator.hasNext() ) {
					final var next = iterator.next();
					if ( next.entity != null ) {
						this.next = next.entity;
						break;
					}
				}
			}

			@Override
			public boolean hasNext() {
				return next != null;
			}

			@Override
			public Object next() {
				final Object next = this.next;
				if ( next == null ) {
					throw new NoSuchElementException();
				}
				prepareNext();
				return next;
			}
		};
		iter.prepareNext();
		return iter;
	}

	@Override
	public int getNumberOfManagedEntities() {
		return entityEntryContext.getNumberOfManagedEntities();
	}

	/**
	 * @deprecated We should not expose this directly: the other accessors that have been created as a replacement
	 * have better chances of skipping initializing this map, which is a good performance improvement.
	 * @return the map of managed collection entries.
	 */
	@Override
	@Deprecated
	public @Nullable Map<PersistentCollection<?>,CollectionEntry> getCollectionEntries() {
		return collectionEntries;
	}

	private int nextCollectionInstanceId() {
		return currentCollectionInstanceId++;
	}

	@Override
	public void forEachCollectionEntry(@Nonnull BiConsumer<PersistentCollection<?>, CollectionEntry> action, boolean concurrent) {
		if ( collectionEntries != null ) {
			if ( concurrent ) {
				for ( var entry : collectionEntries.toArray() ) {
					action.accept( entry.getKey(), entry.getValue() );
				}
			}
			else {
				collectionEntries.forEach( action );
			}
		}
	}

	@Override
	@Nonnull
	public Map<CollectionKey,PersistentCollection<?>> getCollectionsByKey() {
		return collectionsByKey == null ? emptyMap() : collectionsByKey;
	}

	@Override
	public int getCascadeLevel() {
		return cascading;
	}

	@Override
	public int incrementCascadeLevel() {
		return ++cascading;
	}

	@Override
	public int decrementCascadeLevel() {
		return --cascading;
	}

	@Override
	public boolean isFlushing() {
		return flushing;
	}

	@Override
	public void setFlushing(boolean flushing) {
		final boolean afterFlush = this.flushing && ! flushing;
		this.flushing = flushing;
		if ( afterFlush ) {
			getNaturalIdResolutions().cleanupFromSynchronizations();
		}
	}

	@Override
	public @Nullable CollectionFlushActionTracker getCollectionFlushActionTracker() {
		return collectionFlushActionTracker;
	}

	@Override
	public void setCollectionFlushActionTracker(@Nullable CollectionFlushActionTracker collectionFlushActionTracker) {
		this.collectionFlushActionTracker = collectionFlushActionTracker;
	}

	@Override
	public boolean isRemovingOrphanBeforeUpdates() {
		return removeOrphanBeforeUpdatesCounter > 0;
	}

	@Override
	public void beginRemoveOrphanBeforeUpdates() {
		if ( getCascadeLevel() < 1 ) {
			throw new IllegalStateException( "Attempt to remove orphan when not cascading." );
		}
		if ( removeOrphanBeforeUpdatesCounter >= getCascadeLevel() ) {
			throw new IllegalStateException(
					String.format(
							"Cascade level [%d] is out of sync with removeOrphanBeforeUpdatesCounter [%d] before incrementing removeOrphanBeforeUpdatesCounter",
							getCascadeLevel(),
							removeOrphanBeforeUpdatesCounter
					)
			);
		}
		removeOrphanBeforeUpdatesCounter++;
	}

	@Override
	public void endRemoveOrphanBeforeUpdates() {
		if ( getCascadeLevel() < 1 ) {
			throw new IllegalStateException( "Finished removing orphan when not cascading." );
		}
		if ( removeOrphanBeforeUpdatesCounter > getCascadeLevel() ) {
			throw new IllegalStateException(
					String.format(
							"Cascade level [%d] is out of sync with removeOrphanBeforeUpdatesCounter [%d] before decrementing removeOrphanBeforeUpdatesCounter",
							getCascadeLevel(),
							removeOrphanBeforeUpdatesCounter
					)
			);
		}
		removeOrphanBeforeUpdatesCounter--;
	}

	/**
	 * Call this before beginning a two-phase load
	 */
	@Override
	public void beforeLoad() {
		loadCounter++;
	}

	/**
	 * Call this after finishing a two-phase load
	 */
	@Override
	public void afterLoad() {
		loadCounter--;
	}

	@Override
	public boolean isLoadFinished() {
		return loadCounter == 0;
	}

	@Override
	@Nonnull
	public String toString() {
		final String entityKeySet = entitiesByKey == null ? "[]" :  entitiesByKey.keySet().toString();
		final String collectionsKeySet = collectionsByKey == null ? "[]" : collectionsByKey.keySet().toString();
		return "PersistenceContext[entityKeys=" + entityKeySet + ", collectionKeys=" + collectionsKeySet + "]";
	}

	@Override
	@Nonnull
	public ManagedEntity[] reentrantSafeManagedEntities() {
		return entityEntryContext.reentrantSafeManagedEntities();
	}

	@Override
	@Nullable
	public Object getOwnerId(
			@Nonnull String entityName,
			@Nonnull String propertyName,
			@Nonnull Object childEntity,
			@Nullable Map<?, ?> mergeMap) {
		final String collectionRole = entityName + '.' + propertyName;

		final var mappingMetamodel = session.getFactory().getMappingMetamodel();
		final var persister = mappingMetamodel.getEntityDescriptor( entityName );
		final var collectionPersister = mappingMetamodel.getCollectionDescriptor( collectionRole );

		// try cache lookup first
		final Object parent = getParentsByChild( childEntity );
		if ( parent != null ) {
			final var entityEntry = entityEntryContext.getEntityEntry( parent );
			//there maybe more than one parent, filter by type
			if ( persister.isSubclassEntityName( entityEntry.getEntityName() )
					&& isFoundInParent( propertyName, childEntity, persister, collectionPersister, parent ) ) {
				return getEntry( parent ).getId();
			}
			else {
				// remove wrong entry
				removeChildParent( childEntity );
			}
		}

		//not found in case, proceed
		// iterate all the entities currently associated with the persistence context.
		for ( var me : reentrantSafeManagedEntities() ) {
			final var entityEntry = me.$$_hibernate_getEntityEntry();
			// does this entity entry pertain to the entity persister in which we are interested (owner)?
			if ( persister.isSubclassEntityName( entityEntry.getEntityName() ) ) {
				final Object entityEntryInstance = me.$$_hibernate_getEntityInstance();

				//check if the managed object is the parent
				boolean found = isFoundInParent(
						propertyName,
						childEntity,
						persister,
						collectionPersister,
						entityEntryInstance
				);

				if ( !found && mergeMap != null ) {
					//check if the detached object being merged is the parent
					final Object unmergedInstance = mergeMap.get( entityEntryInstance );
					final Object unmergedChild = mergeMap.get( childEntity );
					if ( unmergedInstance != null && unmergedChild != null ) {
						found = isFoundInParent(
								propertyName,
								unmergedChild,
								persister,
								collectionPersister,
								unmergedInstance
						);
						PERSISTENCE_CONTEXT_LOGGER.detachedManagedContainsChild(
								found ? "contains" : "does not contain" );
					}
				}

				if ( found ) {
					return entityEntry.getId();
				}
			}
		}

		// if we get here, it is possible that we have a proxy 'in the way' of the merge map resolution...
		// 		NOTE: decided to put this here rather than in the above loop as I was nervous about the performance
		//		of the loop-in-loop especially considering this is far more likely the 'edge case'
		if ( mergeMap != null ) {
			for ( var entry : mergeMap.entrySet() ) {
				final Object object = entry.getKey();
				final var lazyInitializer = extractLazyInitializer( object );
				if ( lazyInitializer != null ) {
					if ( persister.isSubclassEntityName( lazyInitializer.getEntityName() ) ) {
						final var proxy = asHibernateProxy( object );
						boolean found = isFoundInParent(
								propertyName,
								childEntity,
								persister,
								collectionPersister,
								mergeMap.get( proxy )
						);
						PERSISTENCE_CONTEXT_LOGGER.detachedProxyContainsManagedChild(
								found ? "contains" : "does not contain" );
						if ( !found ) {
							final Object unmergedChild = mergeMap.get( childEntity );
							found = unmergedChild != null && isFoundInParent(
									propertyName,
									unmergedChild,
									persister,
									collectionPersister,
									mergeMap.get( proxy )
							);
							PERSISTENCE_CONTEXT_LOGGER.detachedProxyContainsDetachedChild(
									found ? "contains" : "does not contain" );
						}
						if ( found ) {
							return proxy.getHibernateLazyInitializer().getInternalIdentifier();
						}
					}
				}
			}
		}

		return null;
	}

	private Object getParentsByChild(Object childEntity) {
		return parentsByChild != null ? parentsByChild.get( childEntity ) : null;
	}

	private boolean isFoundInParent(
			String property,
			Object childEntity,
			EntityPersister persister,
			CollectionPersister collectionPersister,
			Object potentialParent) {
		final Object collection = persister.getPropertyValue( potentialParent, property );
		return collection != null
			&& Hibernate.isInitialized( collection )
			&& collectionPersister.getCollectionType().contains( collection, childEntity, session );
	}

	@Override
	@Nullable
	public Object getIndexInOwner(
			@Nonnull String entity,
			@Nonnull String property,
			@Nonnull Object childEntity,
			@Nullable Map<?, ?> mergeMap) {
		final var metamodel = session.getFactory().getMappingMetamodel();
		final var persister = metamodel.getEntityDescriptor( entity );
		final var collectionPersister = metamodel.getCollectionDescriptor( entity + '.' + property );

		//Extracted as we're logging within two hot loops
		final boolean debugEnabled = PERSISTENCE_CONTEXT_LOGGER.isDebugEnabled();

		// try cache lookup first
		final Object parent = getParentsByChild( childEntity );
		if ( parent != null ) {
			final var entityEntry = entityEntryContext.getEntityEntry( parent );
			//there maybe more than one parent, filter by type
			if ( persister.isSubclassEntityName( entityEntry.getEntityName() ) ) {
				Object index = getIndexInParent( property, childEntity, persister, collectionPersister, parent );
				if ( index == null && mergeMap != null ) {
					final Object unMergedInstance = mergeMap.get( parent );
					final Object unMergedChild = mergeMap.get( childEntity );
					if ( unMergedInstance != null && unMergedChild != null ) {
						index = getIndexInParent( property, unMergedChild, persister, collectionPersister, unMergedInstance );
						if ( debugEnabled ) {
							PERSISTENCE_CONTEXT_LOGGER.detachedParentIndexedContainsDetachedChild(
									index == null ? "does not contain" : "contains" );
						}
					}
				}
				if ( index != null ) {
					return index;
				}
			}
			else {
				// remove wrong entry
				removeChildParent( childEntity );
			}
		}

		//Not found in cache, proceed
		for ( var entry : reentrantSafeManagedEntities() ) {
			final var entityEntry = entry.$$_hibernate_getEntityEntry();
			if ( persister.isSubclassEntityName( entityEntry.getEntityName() ) ) {
				final Object instance = entry.$$_hibernate_getEntityInstance();
				Object index = getIndexInParent( property, childEntity, persister, collectionPersister, instance );
				if ( index==null && mergeMap!=null ) {
					final Object unMergedInstance = mergeMap.get( instance );
					final Object unMergedChild = mergeMap.get( childEntity );
					if ( unMergedInstance != null && unMergedChild!=null ) {
						index = getIndexInParent( property, unMergedChild, persister, collectionPersister, unMergedInstance );
						if ( debugEnabled ) {
							PERSISTENCE_CONTEXT_LOGGER.detachedManagedIndexedContainsDetachedChild(
									index == null ? "does not contain" : "contains" );
						}
					}
				}

				if ( index != null ) {
					return index;
				}
			}
		}
		return null;
	}

	private Object getIndexInParent(
			String property,
			Object childEntity,
			EntityPersister persister,
			CollectionPersister collectionPersister,
			Object potentialParent){
		final Object collection = persister.getPropertyValue( potentialParent, property );
		return collection != null && Hibernate.isInitialized( collection )
				? collectionPersister.getCollectionType().indexOf( collection, childEntity )
				: null;
	}

	@Override
	public void addNullProperty(@Nonnull EntityKey ownerKey, @Nonnull String propertyName) {
		if ( nullAssociations == null ) {
			nullAssociations = setOfSize( INIT_COLL_SIZE );
		}
		nullAssociations.add( new AssociationKey( ownerKey, propertyName ) );
	}

	@Override
	public boolean isPropertyNull(@Nonnull EntityKey ownerKey, @Nonnull String propertyName) {
		return nullAssociations != null
			&& nullAssociations.contains( new AssociationKey( ownerKey, propertyName ) );
	}

	private void clearNullProperties() {
		nullAssociations = null;
	}

	@Override
	public boolean isReadOnly(@Nonnull Object entityOrProxy) {
		if ( entityOrProxy == null ) {
			throw new IllegalArgumentException( "Entity may not be null" );
		}

		final var lazyInitializer = extractLazyInitializer( entityOrProxy );
		if ( lazyInitializer != null ) {
			return lazyInitializer.isReadOnly();
		}
		else {
			final var ee = getEntry( entityOrProxy );
			if ( ee == null ) {
				throw new UnmanagedObjectException( "Given entity is not associated with the persistence context" );
			}
			return ee.isReadOnly();
		}
	}

	@Override
	public void setReadOnly(@Nonnull Object object, boolean readOnly) {
		if ( object == null ) {
			throw new IllegalArgumentException( "Entity may not be null" );
		}
		if ( isReadOnly( object ) != readOnly ) {
			final var lazyInitializer = extractLazyInitializer( object );
			if ( lazyInitializer != null ) {
				setProxyReadOnly( lazyInitializer, readOnly );
				if ( !lazyInitializer.isUninitialized() ) {
					setEntityReadOnly( lazyInitializer.getImplementation(), readOnly );
				}
			}
			else {
				setEntityReadOnly( object, readOnly );
				// PersistenceContext.proxyFor( entity ) returns entity if there is no proxy for that entity
				// so need to check the return value to be sure it is really a proxy
				final Object maybeProxy = getSession().getPersistenceContextInternal().proxyFor( object );
				final var initializer = extractLazyInitializer( maybeProxy );
				if ( initializer != null ) {
					setProxyReadOnly( initializer, readOnly );
				}
			}
		}
	}

	private void setProxyReadOnly(LazyInitializer hibernateLazyInitializer, boolean readOnly) {
		if ( hibernateLazyInitializer.getSession() != getSession() ) {
			throw new AssertionFailure(
					"Attempt to set a proxy to read-only that is associated with a different session" );
		}
		hibernateLazyInitializer.setReadOnly( readOnly );
	}

	private void setEntityReadOnly(Object entity, boolean readOnly) {
		final var entry = getEntry( entity );
		if ( entry == null ) {
			throw new IllegalArgumentException( "Given entity is not associated with the persistence context" );
		}
		if ( entry.setReadOnly( readOnly, entity ) ) {
			hasNonReadOnlyEntities = hasNonReadOnlyEntities || !readOnly;
			final var persister = entry.getPersister();
			if ( collectionEntries != null && persister.hasCollections()
					&& !setLoadedCollectionsReadOnly( entity, entry.getId(), persister.getPropertyTypes(), readOnly ) ) {
				forEachCollectionEntry(
						(collection, collectionEntry) -> {
							if ( collection.getOwner() == entity ) {
								collectionEntry.setReadOnly( readOnly, collection );
							}
						},
						false
				);
			}
		}
	}

	// Switches the loaded collections of the entity, which are looked up by key to
	// avoid a scan of all collection entries. Returns false if one is not found this
	// way: it is new, not fetched yet or moved to another entity, or its key is not
	// the id of the entity.
	private boolean setLoadedCollectionsReadOnly(Object owner, Object ownerId, Type[] types, boolean readOnly) {
		for ( var type : types ) {
			if ( type instanceof CollectionType collectionType ) {
				if ( !collectionType.useLHSPrimaryKey() ) {
					return false;
				}
				final var persister = collectionType.getPersister( session.getFactory() );
				final var collection = getCollection( session.generateCollectionKey( persister, ownerId ) );
				final var collectionEntry = collection == null ? null : getCollectionEntry( collection );
				if ( collectionEntry == null
						|| collectionEntry.getLoadedPersister() != persister
						|| collection.getOwner() != owner ) {
					return false;
				}
				collectionEntry.setReadOnly( readOnly, collection );
			}
			else if ( type instanceof CompositeType compositeType
					&& !setLoadedCollectionsReadOnly( owner, ownerId, compositeType.getSubtypes(), readOnly ) ) {
				return false;
			}
		}
		return true;
	}

	@Override
	public void replaceDelayedEntityIdentityInsertKeys(@Nonnull EntityKey oldKey, @Nonnull Object generatedId) {
		final var holder = entitiesByKey == null ? null : entitiesByKey.remove( oldKey );
		final Object entity = holder == null ? null : holder.entity;
		final var oldEntry = entityEntryContext.removeEntityEntry( entity );
		parentsByChild = null;

		final var newKey = session.generateEntityKey( generatedId, oldEntry.getPersister() );
		final var entityHolder = addEntityHolder( newKey, entity );
		final var entityEntry = addEntry(
				entity,
				oldEntry.getStatus(),
				oldEntry.getLoadedState(),
				oldEntry.getRowId(),
				generatedId,
				oldEntry.getVersion(),
				oldEntry.getLockMode(),
				oldEntry.isExistsInDatabase(),
				oldEntry.getPersister()
		);
		entityHolder.setEntityEntry( entityEntry );
	}

	@Override
	public void replaceEntityEntryRowId(@Nonnull Object entity, @Nullable Object rowId) {
		final var entry = (EntityEntryImpl) getEntry( entity );
		entry.setRowId( rowId );
	}

	/**
	 * Used by the owning session to explicitly control serialization of the
	 * persistence context.
	 *
	 * @param oos The stream to which the persistence context should get written
	 * @throws IOException serialization errors.
	 */
	public void serialize(ObjectOutputStream oos) throws IOException {
		PERSISTENCE_CONTEXT_LOGGER.serializingPersistenceContext();

		oos.writeBoolean( defaultReadOnly );
		oos.writeBoolean( hasNonReadOnlyEntities );
		writeMapToStream( entitiesByUniqueKey, oos, "entitiesByUniqueKey", (entry, stream) -> {
			entry.getKey().serialize( stream );
			stream.writeObject( entry.getValue() );
		} );
		writeMapToStream( entitySnapshotsByKey, oos, "entitySnapshotsByKey", (entry, stream) -> {
			entry.getKey().serialize( stream );
			stream.writeObject( entry.getValue() );
		} );

		entityEntryContext.serialize( oos );

		writeMapToStream( entitiesByKey, oos, "entitiesByKey", (entry, stream) -> {
			entry.getKey().serialize( stream );
			final var holder = entry.getValue();
			stream.writeObject( holder.descriptor.getEntityName() );
			stream.writeObject( holder.entity );
			stream.writeObject( holder.proxy );
			stream.writeObject( holder.state );
			writeLazyAttributeInterceptorState( holder, stream );
		} );
		writeMapToStream(
				collectionsByKey,
				oos,
				"collectionsByKey",
				(entry, stream) -> {
					entry.getKey().serialize( stream );
					stream.writeObject( entry.getValue() );
				}
		);
		writeMapToStream(
				collectionEntries,
				oos,
				"collectionEntries",
				(entry, stream) -> {
					stream.writeObject( entry.getKey() );
					entry.getValue().serialize( stream );
				}
		);
		writeMapToStream(
				arrayHolders,
				oos,
				"arrayHolders",
				(entry, stream) -> {
					stream.writeObject( entry.getKey() );
					stream.writeObject( entry.getValue() );
				}
		);
		writeCollectionToStream( nullifiableEntityKeys, oos, "nullifiableEntityKey", EntityKey::serialize );
		writeCollectionToStream( deletedUnloadedEntityKeys, oos, "deletedUnloadedEntityKeys", EntityKey::serialize );
	}

	private interface Serializer<E> {
		void serialize(E element, ObjectOutputStream oos) throws IOException;
	}

	private <K, V> void writeMapToStream(
			Map<K, V> map,
			ObjectOutputStream oos,
			String keysName,
			Serializer<Entry<K, V>> serializer) throws IOException {
		if ( map == null ) {
			oos.writeInt( 0 );
		}
		else {
			writeCollectionToStream( map.entrySet(), oos, keysName, serializer );
		}
	}

	private <E> void writeCollectionToStream(
			Collection<E> collection,
			ObjectOutputStream oos,
			String keysName,
			Serializer<E> serializer) throws IOException {
		if ( collection == null ) {
			oos.writeInt( 0 );
		}
		else {
			final int size = collection.size();
			oos.writeInt( size );
			PERSISTENCE_CONTEXT_LOGGER.startingSerializationOfEntries( size, keysName );
			for ( E entry : collection ) {
				serializer.serialize( entry, oos );
			}
		}
	}

	private static void writeLazyAttributeInterceptorState(EntityHolderImpl holder, ObjectOutputStream stream)
			throws IOException {
		final var enhancementMetadata = holder.descriptor.getBytecodeEnhancementMetadata();
		if ( enhancementMetadata.isEnhancedForLazyLoading() ) {
			if ( holder.state != EntityHolderState.ENHANCED_PROXY ) {
				if ( isPersistentAttributeInterceptable( holder.entity )
						&& asPersistentAttributeInterceptable( holder.entity ).$$_hibernate_getInterceptor()
								instanceof LazyAttributeLoadingInterceptor interceptor ) {
					stream.writeBoolean( true );
					interceptor.serialize( stream );
				}
				else {
					stream.writeBoolean( false );
				}
			}
		}
	}

	/**
	 * Used by the owning session to explicitly control deserialization of the persistence context.
	 *
	 * @param ois The stream from which the persistence context should be read
	 * @param session The owning session
	 *
	 * @return The deserialized StatefulPersistenceContext
	 *
	 * @throws IOException deserialization errors.
	 * @throws ClassNotFoundException deserialization errors.
	 */
	public static StatefulPersistenceContext deserialize(ObjectInputStream ois, SessionImplementor session)
				throws IOException, ClassNotFoundException {
		PERSISTENCE_CONTEXT_LOGGER.deserializingPersistenceContext();
		final var context = new StatefulPersistenceContext( session );
		final var factory = session.getFactory();

		// during deserialization, we need to reconnect all proxies and
		// collections to this session, as well as the EntityEntry and
		// CollectionEntry instances; these associations are transient
		// because serialization is used for different things.

		try {
			context.defaultReadOnly = ois.readBoolean();
			// todo : we can actually just determine this from the incoming EntityEntry-s
			context.hasNonReadOnlyEntities = ois.readBoolean();

			final boolean traceEnabled = PERSISTENCE_CONTEXT_LOGGER.isTraceEnabled();

			{
				int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "entitiesByUniqueKey" );
				}
				if ( count != 0 ) {
					context.entitiesByUniqueKey = mapOfSize( Math.max( count, INIT_COLL_SIZE ) );
					for ( int i = 0; i < count; i++ ) {
						context.entitiesByUniqueKey.put( EntityUniqueKey.deserialize( ois, session ), ois.readObject() );
					}
				}
			}

			{
				final int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "entitySnapshotsByKey" );
				}
				context.entitySnapshotsByKey = mapOfSize( Math.max( count, INIT_COLL_SIZE ) );
				for ( int i = 0; i < count; i++ ) {
					context.entitySnapshotsByKey.put( EntityKey.deserialize( ois, factory ), ois.readObject() );
				}
			}

			context.entityEntryContext = EntityEntryContext.deserialize( ois, context );

			{
				final int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "entitiesByKey" );
				}
				context.entitiesByKey = mapOfSize( Math.max( count, INIT_COLL_SIZE ) );
				final var metamodel = factory.getMappingMetamodel();
				for ( int i = 0; i < count; i++ ) {
					final var entityKey = EntityKey.deserialize( ois, factory );
					final var persister = metamodel.getEntityDescriptor( (String) ois.readObject() );
					final Object entity = ois.readObject();
					final Object proxy = ois.readObject();
					final var state = (EntityHolderState) ois.readObject();
					final var holder = new EntityHolderImpl().withEntity( entityKey, persister, entity );
					holder.state = state;
					if ( proxy != null ) {
						final var lazyInitializer = extractLazyInitializer( proxy );
						if ( lazyInitializer != null ) {
							lazyInitializer.setSession( session );
							holder.proxy = proxy;
						}
						else {
							// otherwise, the proxy was pruned during the serialization process
							if ( traceEnabled ) {
								PERSISTENCE_CONTEXT_LOGGER.encounteredPrunedProxy();
							}
						}
					}
					final var enhancementMetadata = persister.getBytecodeEnhancementMetadata();
					if ( enhancementMetadata.isEnhancedForLazyLoading() ) {
						if ( state == EntityHolderState.ENHANCED_PROXY ) {
							if ( isPersistentAttributeInterceptable( entity ) ) {
								enhancementMetadata.injectEnhancedEntityAsProxyInterceptor( entity, entityKey,
										session );
							}
						}
						else {
							final var interceptor = ois.readBoolean()
									? LazyAttributeLoadingInterceptor.deserialize( ois, holder, session )
									: null;
							if ( isPersistentAttributeInterceptable( entity ) ) {
								if ( interceptor != null ) {
									enhancementMetadata.injectInterceptor( entity, interceptor, session );
								}
								else {
									enhancementMetadata.injectInterceptor( entity, entityKey.getIdentifier(), session );
								}
							}
						}
					}
					holder.setEntityEntry( context.entityEntryContext.getEntityEntry( entity ) );
					context.entitiesByKey.put( entityKey, holder );
				}
			}

			{
				final int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "collectionsByKey" );
				}
				context.collectionsByKey = mapOfSize( Math.max( count, INIT_COLL_SIZE ) );
				for ( int i = 0; i < count; i++ ) {
					context.collectionsByKey.put( CollectionKey.deserialize( ois, session ),
							(PersistentCollection<?>) ois.readObject() );
				}
			}

			{
				final int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "collectionEntries" );
				}
				for ( int i = 0; i < count; i++ ) {
					final var collection = (PersistentCollection<?>) ois.readObject();
					collection.setCurrentSession( session );
					context.putCollectionEntry( collection,
							CollectionEntry.deserialize( ois, session ) );
				}
				context.collectionsByKey.forEach( (key, collection) -> {
					if ( key.isTemporal() ) {
						context.getCollectionEntry( collection ).setLoadedChangesetId( key.getChangesetId() );
					}
				} );
			}

			{
				final int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "arrayHolders" );
				}
				if ( count != 0 ) {
					context.arrayHolders = new IdentityHashMap<>( Math.max( count, INIT_COLL_SIZE ) );
					for ( int i = 0; i < count; i++ ) {
						context.arrayHolders.put( ois.readObject(),
								(PersistentCollection<?>) ois.readObject() );
					}
				}
			}

			{
				final int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "nullifiableEntityKey" );
				}
				context.nullifiableEntityKeys = new HashSet<>();
				for ( int i = 0; i < count; i++ ) {
					context.nullifiableEntityKeys.add( EntityKey.deserialize( ois, factory ) );
				}
			}

			{
				final int count = ois.readInt();
				if ( traceEnabled ) {
					PERSISTENCE_CONTEXT_LOGGER.startingDeserializationOfEntries( count, "deletedUnloadedEntityKeys" );
				}
				context.deletedUnloadedEntityKeys = new HashSet<>();
				for ( int i = 0; i < count; i++ ) {
					context.deletedUnloadedEntityKeys.add( EntityKey.deserialize( ois, factory ) );
				}
			}

		}
		catch ( HibernateException he ) {
			throw new InvalidObjectException( he.getMessage() );
		}

		return context;
	}

	@Override
	public void addChildParent(@Nonnull Object child, @Nonnull Object parent) {
		if ( parentsByChild == null ) {
			parentsByChild = new IdentityHashMap<>( INIT_COLL_SIZE );
		}
		parentsByChild.put( child, parent );
	}

	@Override
	public void removeChildParent(@Nonnull Object child) {
		if ( parentsByChild != null ) {
			parentsByChild.remove( child );
		}
	}

	// INSERTED KEYS HANDLING ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	private HashMap<String,HashSet<Object>> insertedKeysMap;
	private HashSet<EntityKey> updatedTemporalRevisions;

	@Override
	public void registerUpdatedTemporalRevision(EntityKey key) {
		if ( updatedTemporalRevisions == null ) {
			updatedTemporalRevisions = new HashSet<>();
		}
		updatedTemporalRevisions.add( key );
	}

	@Override
	public boolean wasTemporalRevisionUpdated(EntityKey key) {
		return updatedTemporalRevisions != null && updatedTemporalRevisions.contains( key );
	}

	@Override
	public void registerInsertedKey(@Nonnull EntityPersister persister, @Nonnull Object id) {
		// Temporal updates in the same transaction complete the initial revision in place.
		if ( persister.canWriteToCache() || persister.getTemporalMapping() != null ) {
			if ( insertedKeysMap == null ) {
				insertedKeysMap = new HashMap<>();
			}
			final var insertedEntityIds =
					insertedKeysMap.computeIfAbsent( persister.getRootEntityName(),
							k -> new HashSet<>() );
			insertedEntityIds.add( id );
		}
	}

	@Override
	public boolean wasInsertedDuringTransaction(@Nonnull EntityPersister persister, @Nonnull Object id) {
		final var insertedEntityIds = insertedKeysMap == null ? null
				: insertedKeysMap.get( persister.getRootEntityName() );
		return insertedEntityIds != null && insertedEntityIds.contains( id );
	}

	@Override
	public boolean containsNullifiableEntityKey(@Nonnull Supplier<EntityKey> sek) {
		return nullifiableEntityKeys != null
			&& !nullifiableEntityKeys.isEmpty()
			&& nullifiableEntityKeys.contains( sek.get() );
	}

	@Override
	public void registerNullifiableEntityKey(@Nonnull EntityKey key) {
		if ( nullifiableEntityKeys == null ) {
			nullifiableEntityKeys = new HashSet<>();
		}
		nullifiableEntityKeys.add( key );
	}

	@Override
	public boolean isNullifiableEntityKeysEmpty() {
		return nullifiableEntityKeys == null
			|| nullifiableEntityKeys.isEmpty();
	}

	@Override
	public boolean containsDeletedUnloadedEntityKey(@Nonnull EntityKey ek) {
		return deletedUnloadedEntityKeys != null
			&& deletedUnloadedEntityKeys.contains( ek );
	}

	@Override
	public void registerDeletedUnloadedEntityKey(@Nonnull EntityKey key) {
		if ( deletedUnloadedEntityKeys == null ) {
			deletedUnloadedEntityKeys = new HashSet<>();
		}
		deletedUnloadedEntityKeys.add( key );
	}

	@Override
	public void removeDeletedUnloadedEntityKey(@Nonnull EntityKey key) {
		assert deletedUnloadedEntityKeys != null;
		deletedUnloadedEntityKeys.remove( key );
	}

	@Override
	public boolean containsDeletedUnloadedEntityKeys() {
		return deletedUnloadedEntityKeys != null && !deletedUnloadedEntityKeys.isEmpty();
	}

	@Override
	public int getCollectionEntriesSize() {
		return collectionEntries == null ? 0 : collectionEntries.size();
	}

	@Override
	@Nullable
	public CollectionEntry removeCollectionEntry(@Nonnull PersistentCollection<?> collection) {
		if ( collectionEntries != null ) {
			final int instanceId = collection.$$_hibernate_getInstanceId();
			collection.$$_hibernate_setInstanceId( 0 );
			return collectionEntries.remove( instanceId, collection );
		}
		else {
			return null;
		}
	}

	@Override
	public void clearCollectionsByKey() {
		if ( collectionsByKey != null ) {
			// A valid alternative would be to set this to null, like we do on close.
			// The difference being that in this case we expect the collection will be
			// used again, so we bet that clear() might allow us to skip having to
			// re-allocate the collection.
			collectionsByKey.clear();
		}
	}

	@Override
	@Nullable
	public PersistentCollection<?> addCollectionByKey(
			@Nonnull CollectionKey collectionKey,
			@Nonnull PersistentCollection<?> collection) {
		if ( collectionsByKey == null ) {
			collectionsByKey = mapOfSize( INIT_COLL_SIZE );
		}
		return collectionsByKey.put( collectionKey, collection );
	}

	@Override
	public void removeCollectionByKey(@Nonnull CollectionKey collectionKey) {
		if ( collectionsByKey != null ) {
			collectionsByKey.remove( collectionKey );
		}
	}

	private void cleanUpInsertedKeysAfterTransaction() {
		if ( insertedKeysMap != null ) {
			insertedKeysMap.clear();
		}
	}

	private static class EntityHolderImpl implements EntityHolder, Serializable {
		private EntityKey entityKey;
		private EntityPersister descriptor;
		private Object entity;
		private Object proxy;
		private @Nullable EntityEntry entityEntry;
		private @Nullable EntityInitializer<?> entityInitializer;
		private @Nullable JdbcValuesSourceProcessingState processingState;
		private EntityHolderState state;

		private EntityHolderImpl() {
			this.state = EntityHolderState.UNINITIALIZED;
		}

		@Override
		public @Nullable EntityEntry getEntityEntry() {
			return entityEntry;
		}

		@Override
		public void setEntityEntry(@Nullable EntityEntry entityEntry) {
			this.entityEntry = entityEntry;
			// The entry must report the key it is actually registered under
			if ( entityEntry instanceof EntityEntryImpl entry ) {
				entry.setEntityKey( entityKey );
			}
		}

		@Override
		public EntityKey getEntityKey() {
			return entityKey;
		}

		@Override
		public EntityPersister getDescriptor() {
			return descriptor;
		}

		@Override
		public Object getEntity() {
			return entity;
		}

		@Override
		public Object getProxy() {
			return proxy;
		}

		@Override
		public @Nullable EntityInitializer<?> getEntityInitializer() {
			return entityInitializer;
		}

		@Override
		public @Nullable JdbcValuesSourceProcessingState getJdbcValuesProcessingState() {
			return processingState;
		}

		@Override
		public void markAsReloaded(JdbcValuesSourceProcessingState processingState) {
			processingState.registerReloadedEntityHolder( this );
		}

		@Override
		public boolean isInitialized() {
			return state == EntityHolderState.INITIALIZED;
		}

		@Override
		public boolean isEventuallyInitialized() {
			return state == EntityHolderState.INITIALIZED || entityInitializer != null;
		}

		@Override
		public boolean isDetached() {
			return state == EntityHolderState.DETACHED;
		}

		@Override
		public void resetEntityInitialier() {
			entityInitializer = null;
			processingState = null;
		}

		public EntityHolderImpl withEntity(EntityKey entityKey, EntityPersister descriptor, Object entity) {
			return withData( entityKey, descriptor, entity, null );
		}

		public EntityHolderImpl withProxy(EntityKey entityKey, EntityPersister descriptor, Object proxy) {
			return withData( entityKey, descriptor, null, proxy );
		}

		public EntityHolderImpl withData(EntityKey entityKey, EntityPersister descriptor, Object entity, Object proxy) {
			assert entityKey != null
				&& descriptor != null
				&& entityInitializer == null
				&& processingState == null
				&& state == EntityHolderState.UNINITIALIZED;
			this.entityKey = entityKey;
			this.descriptor = descriptor;
			this.entity = entity;
			this.proxy = proxy;
			return this;
		}
	}

	enum EntityHolderState {
		UNINITIALIZED,
		ENHANCED_PROXY,
		INITIALIZED,
		DETACHED
	}

	// NATURAL ID RESOLUTION HANDLING ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	private NaturalIdResolutionsImpl naturalIdResolutions;


	@Override
	@Nonnull
	public NaturalIdResolutions getNaturalIdResolutions() {
		if ( naturalIdResolutions == null ) {
			naturalIdResolutions = new NaturalIdResolutionsImpl( this );
		}
		return naturalIdResolutions;
	}

	@Override
	@Nullable
	public EntityHolder detachEntity(@Nonnull EntityKey key) {
		final var entityHolder = removeHolder( key );
		if ( entityHolder != null ) {
			entityHolder.state = EntityHolderState.DETACHED;
		}
		return entityHolder;
	}

}
