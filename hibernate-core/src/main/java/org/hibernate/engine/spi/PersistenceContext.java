package org.hibernate.engine.spi;

import java.io.Serializable;
import java.util.Iterator;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.HibernateException;
import org.hibernate.Incubating;
import org.hibernate.Internal;
import org.hibernate.LockMode;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.internal.ProxyUtil;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.results.graph.entity.EntityInitializer;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;
import org.hibernate.sql.results.spi.LoadContexts;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;


/**
 * Represents the state of "stuff" Hibernate is tracking, including (not exhaustive):
 * <ul>
 *     <li>entities</li>
 *     <li>collections</li>
 *     <li>snapshots</li>
 *     <li>proxies</li>
 * </ul>
 * <p>
 * Often referred to as the "first level cache".
 *
 * @author Gavin King
 * @author Steve Ebersole
 */
public interface PersistenceContext {

	boolean isStateless();

	/**
	 * Get the session to which this persistence context is bound.
	 *
	 * @return The session.
	 */
	@Nonnull
	SharedSessionContractImplementor getSession();

	/**
	 * Retrieve this persistence context's managed load context.
	 *
	 * @return The load context
	 */
	@Nonnull
	LoadContexts getLoadContexts();

	default boolean hasLoadContext() {
		getLoadContexts();
		return true;
	}

	/**
	 * Take ownership of a previously unowned collection, if one.  This method returns {@code null} if no such
	 * collection was previously added () or was previously removed.
	 * <p>
	 * This should indicate the owner is being loaded and we are ready to "link" them.
	 *
	 * @param key The collection key for which to locate a collection collection
	 *
	 * @return The unowned collection, or {@code null}
	 */
	@Nullable
	PersistentCollection<?> useUnownedCollection(@Nonnull CollectionKey key);

	/**
	 * Get the {@link BatchFetchQueue}, instantiating one if necessary.
	 *
	 * @return The batch fetch queue in effect for this persistence context
	 */
	@Nonnull
	BatchFetchQueue getBatchFetchQueue();

	/**
	 * Clear the state of the persistence context
	 */
	void clear();

	/**
	 * Set the status of an entry
	 *
	 * @param entry The entry for which to set the status
	 * @param status The new status
	 */
	void setEntryStatus(@Nonnull EntityEntry entry, @Nonnull Status status);

	/**
	 * Called after transactions end
	 */
	void afterTransactionCompletion();

	/**
	 * Get the current state of the entity as known to the underlying database,
	 * or {@code null} if there is no corresponding row. This operation might
	 * result in a {@code select} query being executed against the database.
	 *
	 * @param id The identifier of the entity for which to grab a snapshot
	 * @param persister The persister of the entity.
	 *
	 * @return The entity's (non-cached) snapshot
	 *
	 * @see #getCachedDatabaseSnapshot
	 */
	@Nullable
	Object[] getDatabaseSnapshot(@Nonnull Object id, @Nonnull EntityPersister persister);

	/**
	 * Retrieve the cached database snapshot for the requested entity key.
	 * <p>
	 * This differs from {@link #getDatabaseSnapshot} in two important ways:
	 * <ol>
	 * <li>no snapshot is obtained from the database if not already cached,
	 *     and
	 * <li>an entry of {@code NO_ROW} here results in an exception.
	 * </ol>
	 *
	 * @param key The entity key for which to retrieve the cached snapshot
	 * @return The cached snapshot
	 * @throws IllegalStateException if the cached snapshot was {@code NO_ROW}.
	 */
	@Nullable
	Object[] getCachedDatabaseSnapshot(@Nonnull EntityKey key);

	/**
	 * Get the values of the natural id fields as known to the underlying database, or null if the entity has no
	 * natural id or there is no corresponding row.
	 *
	 * @param id The identifier of the entity for which to grab a snapshot
	 * @param persister The persister of the entity.
	 *
	 * @return The current (non-cached) snapshot of the entity's natural id state.
	 */
	@Nullable
	Object getNaturalIdSnapshot(@Nonnull Object id, @Nonnull EntityPersister persister);

	/**
	 * Add a canonical mapping from entity key to entity instance
	 *
	 * @param key The key under which to add an entity
	 * @param entity The entity instance to add
	 */
	void addEntity(@Nonnull EntityKey key, @Nonnull Object entity);

	/**
	 * Get the entity instance associated with the given key
	 *
	 * @param key The key under which to look for an entity
	 *
	 * @return The matching entity, or {@code null}
	 */
	@Nullable
	Object getEntity(@Nonnull EntityKey key);

	/**
	 * Is there an entity with the given key in the persistence context
	 *
	 * @param key The key under which to look for an entity
	 *
	 * @return {@code true} indicates an entity was found; otherwise {@code false}
	 */
	boolean containsEntity(@Nonnull EntityKey key);

	/**
	 * Remove an entity.  Also clears up all other state associated with the entity aside from the {@link EntityEntry}
	 *
	 * @param key The key whose matching entity should be removed
	 *
	 * @return The matching entity
	 */
	@Nullable
	Object removeEntity(@Nonnull EntityKey key);

	/**
	 * Add an entity to the cache by unique key
	 *
	 * @param euk The unique (non-primary) key under which to add an entity
	 * @param entity The entity instance
	 */
	void addEntity(@Nonnull EntityUniqueKey euk, @Nonnull Object entity);

	/**
	 * Get an entity cached by unique key
	 *
	 * @param euk The unique (non-primary) key under which to look for an entity
	 *
	 * @return The located entity
	 */
	@Nullable
	Object getEntity(@Nonnull EntityUniqueKey euk);

	/**
	 * Retrieve the {@link EntityEntry} representation of the given entity.
	 *
	 * @param entity The entity instance for which to locate the corresponding entry
	 * @return The entry
	 */
	@Nullable
	EntityEntry getEntry(@Nonnull Object entity);

	/**
	 * Remove an entity entry from the session cache
	 *
	 * @param entity The entity instance for which to remove the corresponding entry
	 * @return The matching entry
	 */
	@Nullable
	EntityEntry removeEntry(@Nonnull Object entity);

	/**
	 * Is there an {@link EntityEntry} registration for this entity instance?
	 *
	 * @param entity The entity instance for which to check for an entry
	 *
	 * @return {@code true} indicates a matching entry was found.
	 */
	boolean isEntryFor(@Nonnull Object entity);

	/**
	 * Get the collection entry for a persistent collection
	 *
	 * @param coll The persistent collection instance for which to locate the collection entry
	 *
	 * @return The matching collection entry
	 */
	@Nullable
	CollectionEntry getCollectionEntry(@Nonnull PersistentCollection<?> coll);

	/**
	 * Adds an entity to the internal caches.
	 */
	@Nonnull
	EntityEntry addEntity(
			@Nonnull final Object entity,
			@Nonnull final Status status,
			@Nullable final Object[] loadedState,
			@Nonnull final EntityKey entityKey,
			@Nullable final Object version,
			@Nonnull final LockMode lockMode,
			final boolean existsInDatabase,
			@Nonnull final EntityPersister persister);

	/**
	 * Generates an appropriate EntityEntry instance and adds it
	 * to the event source's internal caches.
	 */
	@Nonnull
	EntityEntry addEntry(
			@Nonnull final Object entity,
			@Nonnull final Status status,
			@Nullable final Object[] loadedState,
			@Nullable final Object rowId,
			@Nullable final Object id,
			@Nullable final Object version,
			@Nonnull final LockMode lockMode,
			final boolean existsInDatabase,
			@Nonnull final EntityPersister persister);

	@Nonnull
	EntityEntry addReferenceEntry(
			@Nonnull final Object entity,
			@Nonnull final Status status);

	/**
	 * Is the given collection associated with this persistence context?
	 */
	boolean containsCollection(@Nonnull PersistentCollection<?> collection);

	/**
	 * Is the given proxy associated with this persistence context?
	 */
	boolean containsProxy(@Nonnull Object proxy);

	/**
	 * Takes the given object and, if it represents a proxy, reassociates it with this event source.
	 *
	 * @param value The possible proxy to be reassociated.
	 * @return Whether the passed value represented an actual proxy which got initialized.
	 */
	boolean reassociateIfUninitializedProxy(@Nullable Object value) ;

	/**
	 * If a deleted entity instance is re-saved, and it has a proxy, we need to
	 * reset the identifier of the proxy
	 */
	void reassociateProxy(@Nonnull Object value, @Nonnull Object id);

	/**
	 * Get the entity instance underlying the given proxy, throwing
	 * an exception if the proxy is uninitialized. If the given object
	 * is not a proxy, simply return the argument.
	 * @deprecated No longer used
	 */
	@Deprecated(since = "7.2", forRemoval = true)
	@Nullable
	default Object unproxy(@Nullable Object maybeProxy) {
		return ProxyUtil.assertInitialized( maybeProxy );
	}

	/**
	 * Possibly unproxy the given reference and reassociate it with the current session.
	 *
	 * @param maybeProxy The reference to be unproxied if it currently represents a proxy.
	 * @return The unproxied instance.
	 */
	@Nullable
	Object unproxyAndReassociate(@Nullable Object maybeProxy);

	/**
	 * Attempts to check whether the given key represents an entity already loaded within the
	 * current session.
	 *
	 * @param object The entity reference against which to perform the uniqueness check.
	 */
	void checkUniqueness(@Nonnull EntityKey key, @Nonnull Object object);

	/**
	 * If the existing proxy is insufficiently "narrow" (derived), instantiate a new proxy
	 * and overwrite the registration of the old one. This breaks == and occurs only for
	 * "class" proxies rather than "interface" proxies. Also init the proxy to point to
	 * the given target implementation if necessary.
	 *
	 * @param proxy The proxy instance to be narrowed.
	 * @param persister The persister for the proxied entity.
	 * @param key The internal cache key for the proxied entity.
	 * @param object (optional) the actual proxied entity instance.
	 * @return An appropriately narrowed instance.
	 */
	@Nonnull
	Object narrowProxy(
			@Nonnull Object proxy,
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey key,
			@Nullable Object object);

	/**
	 * Return the existing proxy associated with the given {@code EntityKey}, or the
	 * third argument (the entity associated with the key) if no proxy exists. Init
	 * the proxy to the target implementation, if necessary.
	 */
	@Nullable
	Object proxyFor(@Nonnull EntityPersister persister, @Nonnull EntityKey key, @Nullable Object impl);

	/**
	 * Return the existing proxy associated with the given {@code EntityKey}, or the
	 * argument (the entity associated with the key) if no proxy exists.
	 * (slower than the form above)
	 */
	@Nonnull
	Object proxyFor(@Nonnull Object impl);

	/**
	 * Return the existing {@linkplain EntityHolder#getProxy() proxy} associated with
	 * the given {@link EntityHolder}, or the {@linkplain EntityHolder#getEntity() entity}
	 * if no proxy exists.
	 */
	@Nullable
	Object proxyFor(@Nonnull EntityHolder holder, @Nonnull EntityPersister persister);

	/**
	 * Cross between {@link #addEntity(EntityKey, Object)} and {@link #addProxy(EntityKey, Object)}
	 * for use with enhancement-as-proxy
	 */
	void addEnhancedProxy(@Nonnull EntityKey key, @Nonnull PersistentAttributeInterceptable entity);

	/**
	 * Get the entity that owns this persistent collection
	 */
	@Nullable
	Object getCollectionOwner(@Nonnull Object key, @Nonnull CollectionPersister collectionPersister);

	/// Resolve the owner by the collection key when the caller already has its wrapper.
	@Nullable
	default Object getCollectionOwner(
			@Nonnull Object key, @Nonnull CollectionPersister persister, @Nullable PersistentCollection<?> collection) {
		return getCollectionOwner( key, persister );
	}

	/**
	 * Get the entity that owned this persistent collection when it was loaded
	 *
	 * @param collection The persistent collection
	 * @return the owner if its entity ID is available from the collection's loaded key
	 * and the owner entity is in the persistence context; otherwise, returns null
	 */
	@Nullable
	Object getLoadedCollectionOwnerOrNull(@Nonnull PersistentCollection<?> collection);

	/**
	 * Get the ID for the entity that owned this persistent collection when it was loaded
	 *
	 * @param collection The persistent collection
	 * @return the owner ID if available from the collection's loaded key; otherwise, returns null
	 */
	@Nullable
	Object getLoadedCollectionOwnerIdOrNull(@Nonnull PersistentCollection<?> collection);

	/**
	 * add a collection we just loaded up (still needs initializing)
	 */
	void addUninitializedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id,
			boolean readOnly);

	default void addUninitializedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id) {
		addUninitializedCollection( persister, collection, id, false );
	}

	/**
	 * add a detached uninitialized collection
	 */
	void addUninitializedDetachedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection);

	/**
	 * Add a new collection (ie. a newly created one, just instantiated by the
	 * application, with no database state or snapshot)
	 * @param collection The collection to be associated with the persistence context
	 */
	void addNewCollection(@Nonnull CollectionPersister persister, @Nonnull PersistentCollection<?> collection);

	/**
	 * add an (initialized) collection that was created by another session and passed
	 * into update() (ie. one with a snapshot and existing state on the database)
	 */
	void addInitializedDetachedCollection(
			@Nonnull CollectionPersister collectionPersister,
			@Nonnull PersistentCollection<?> collection);

	/**
	 * Replaces a directly accessible collection with the given one
	 *
	 * @param oldCollection
	 * @param collection The collection to be associated with the persistence context
	 * @since 7.0
	 */
	void replaceCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> oldCollection,
			@Nonnull PersistentCollection<?> collection);

	/**
	 * add a collection we just pulled out of the cache (does not need initializing)
	 */
	@Nonnull
	CollectionEntry addInitializedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id,
			boolean readOnly);

	@Nonnull
	default CollectionEntry addInitializedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id) {
		return addInitializedCollection( persister, collection, id, false );
	}

	/**
	 * Get the collection instance associated with the {@code CollectionKey}
	 */
	@Nullable
	PersistentCollection<?> getCollection(@Nonnull CollectionKey collectionKey);

	/**
	 * Register a collection for non-lazy loading at the end of the
	 * two-phase load
	 */
	void addNonLazyCollection(@Nonnull PersistentCollection<?> collection);

	/**
	 * Force initialization of all non-lazy collections encountered during
	 * the current two-phase load (actually, this is a no-op, unless this
	 * is the "outermost" load)
	 */
	void initializeNonLazyCollections() throws HibernateException;

	/**
	 * Force initialization of all non-lazy collections encountered during
	 * the current two-phase load (actually, this is a no-op, unless this
	 * is the "outermost" load) allowing to customize how the initialization
	 *  should occur
	 *
	 * @see #initializeNonLazyCollections()
	 * @param initializeAction the function that initialize the collection
	 */
	// Used by Hibernate Reactive
	void initializeNonLazyCollections(@Nonnull Consumer<PersistentCollection<?>> initializeAction);

	/**
	 * Get the {@code PersistentCollection} object for an array
	 */
	@Nullable
	PersistentCollection<?> getCollectionHolder(@Nonnull Object array);

	/**
	 * Register a {@code PersistentCollection} object for an array.
	 * Associates a holder with an array - MUST be called after loading
	 * array, since the array instance is not created until endLoad().
	 */
	void addCollectionHolder(@Nonnull PersistentCollection<?> holder);

	/**
	 * Remove the mapping of collection to holder during eviction
	 * of the owning entity
	 */
	@Nullable
	PersistentCollection<?> removeCollectionHolder(@Nonnull Object array);

	/**
	 * Get the snapshot of the pre-flush collection state
	 */
	@Nullable
	Serializable getSnapshot(@Nonnull PersistentCollection<?> coll);

//	/**
//	 * Get the collection entry for a collection passed to filter,
//	 * which might be a collection wrapper, an array, or an unwrapped
//	 * collection. Return null if there is no entry.
//	 *
//	 * @deprecated Intended use was in handling Hibernate's legacy
//	 * "collection filter via Query" feature which has been removed
//	 */
//	@Deprecated
//	CollectionEntry getCollectionEntryOrNull(Object collection);

	/**
	 * Get an existing proxy by key
	 */
	@Nullable
	Object getProxy(@Nonnull EntityKey key);

	/**
	 * Add a proxy to the session cache
	 */
	void addProxy(@Nonnull EntityKey key, @Nonnull Object proxy);

	/**
	 * Remove a proxy from the session cache.
	 * <p>
	 * Additionally, ensure that any load optimization references
	 * such as batch or subselect loading get cleaned up as well.
	 *
	 * @param key The key of the entity proxy to be removed
	 * @return The proxy reference.
	 */
	@Nullable
	Object removeProxy(@Nonnull EntityKey key);

	/**
	 * Return an existing entity holder for the entity key, possibly creating one if necessary.
	 * Will claim the entity holder by registering the given entity initializer, if it isn't claimed yet.
	 *
	 * @param key The key under which to add an entity
	 * @param entity The entity instance to add
	 * @param processingState The processing state which initializes the entity if successfully claimed
	 * @param initializer The initializer to claim the entity instance
	 */
	@Incubating(since = "6.4")
	@Nonnull
	EntityHolder claimEntityHolderIfPossible(
			@Nonnull EntityKey key,
			@Nullable Object entity,
			@Nonnull JdbcValuesSourceProcessingState processingState,
			@Nonnull EntityInitializer<?> initializer);

	@Incubating(since = "6.6")
	@Nonnull
	EntityHolder addEntityHolder(@Nonnull EntityKey key, @Nonnull Object entity);

	@Nullable EntityHolder getEntityHolder(@Nonnull EntityKey key);

	boolean containsEntityHolder(@Nonnull EntityKey key);

	@Nullable EntityHolder removeEntityHolder(@Nonnull EntityKey key);

	@Incubating(since = "6.4")
	void postLoad(
			@Nonnull JdbcValuesSourceProcessingState processingState,
			@Nullable Consumer<EntityHolder> loadedConsumer);

	/**
	 * Doubly internal
	 */
	@Internal
	@Nonnull
	Map<EntityKey,Object> getEntitiesByKey();

	// Used by Hibernate Reactive
	@Internal
	@Nullable
	Map<EntityKey,Object> getEntitySnapshotsByKey();

	// Used by Hibernate Reactive
	@Internal
	@Nonnull
	Map<EntityKey,Object> getOrInitializeEntitySnapshotsByKey();

	/**
	 * Doubly internal
	 */
	@Internal
	@Nonnull
	Map<EntityKey,EntityHolder> getEntityHoldersByKey();

	/**
	 * Provides access to the managed entities associated with the persistence context in a manner that
	 * is safe from reentrant access.  Specifically, it is safe from additions/removals while iterating.
	 */
	@Nonnull
	ManagedEntity[] reentrantSafeManagedEntities();

//	/**
//	 * Get the mapping from entity instance to entity entry
//	 *
//	 * @deprecated Due to the introduction of EntityEntryContext and bytecode enhancement; only valid really for
//	 * sizing, see {@link #getNumberOfManagedEntities}.  For iterating the entity/EntityEntry combos, see
//	 * {@link #reentrantSafeManagedEntities}
//	 */
//	@Deprecated
//	Map getEntityEntries();

	int getNumberOfManagedEntities();

	/**
	 * Doubly internal
	 */
	@Internal
	@Nullable Map<PersistentCollection<?>,CollectionEntry> getCollectionEntries();

	/**
	 * Execute some action on each entry of the collectionEntries map, optionally iterating on a defensive copy.
	 * @param action the lambda to apply on each PersistentCollection,CollectionEntry map entry of the PersistenceContext.
	 * @param concurrent set this to false for improved efficiency, but that would make it illegal to make changes to the underlying collectionEntries map.
	 */
	void forEachCollectionEntry(@Nonnull BiConsumer<PersistentCollection<?>,CollectionEntry> action, boolean concurrent);

	/**
	 * Get the mapping from collection key to collection instance
	 * @deprecated this method should be removed; alternative methods are available that better express the intent, allowing
	 * for better optimisations. Not aggressively removing this as it's an SPI, but also useful for testing and other
	 * contexts which are not performance sensitive.
	 * N.B. This might return an immutable map: do not use for mutations!
	 */
	@Deprecated
	@Nonnull
	Map<CollectionKey,PersistentCollection<?>> getCollectionsByKey();

	/**
	 * How deep are we cascaded?
	 */
	int getCascadeLevel();

	/**
	 * Called before cascading
	 */
	int incrementCascadeLevel();

	/**
	 * Called after cascading
	 */
	int decrementCascadeLevel();

	/**
	 * Is a flush cycle currently in process?
	 */
	boolean isFlushing();

	/**
	 * Called before and after the flush cycle
	 */
	void setFlushing(boolean flushing);

	/**
	 * Access to collection action state for the current flush.
	 */
	@Nullable
	CollectionFlushActionTracker getCollectionFlushActionTracker();

	/**
	 * Set the collection action state for the current flush.
	 */
	void setCollectionFlushActionTracker(@Nullable CollectionFlushActionTracker collectionFlushActionTracker);

	/**
	 * Call this before beginning a two-phase load
	 */
	void beforeLoad();

	/**
	 * Call this after finishing a two-phase load
	 */
	void afterLoad();

	/**
	 * Is in a two-phase load?
	 */
	boolean isLoadFinished();
	/**
	 * Returns a string representation of the object.
	 *
	 * @return a string representation of the object.
	 */
	@Nonnull
	String toString();

	/**
	 * Search {@code this} persistence context for an associated entity instance which is considered the "owner" of
	 * the given {@code childEntity}, and return that owner's id value.  This is performed in the scenario of a
	 * uni-directional, non-inverse one-to-many collection (which means that the collection elements do not maintain
	 * a direct reference to the owner).
	 * <p>
	 * As such, the processing here is basically to loop over every entity currently associated with this persistence
	 * context and for those of the correct entity (sub) type to extract its collection role property value and see
	 * if the child is contained within that collection.  If so, we have found the owner; if not, we go on.
	 * <p>
	 * Also need to account for {@code mergeMap} which acts as a local copy cache managed for the duration of a merge
	 * operation. It represents a map of the detached entity instances pointing to the corresponding managed instance.
	 *
	 * @param entityName The entity name for the entity type which would own the child
	 * @param propertyName The name of the property on the owning entity type which would name this child association.
	 * @param childEntity The child entity instance for which to locate the owner instance id.
	 * @param mergeMap A map of non-persistent instances from an on-going merge operation (possibly null).
	 *
	 * @return The id of the entityName instance which is said to own the child; null if an appropriate owner not
	 * located.
	 */
	@Nullable
	Object getOwnerId(
			@Nonnull String entityName,
			@Nonnull String propertyName,
			@Nonnull Object childEntity,
			@Nullable Map<?, ?> mergeMap);

	/**
	 * Search the persistence context for an index of the child object,
	 * given a collection role
	 */
	@Nullable
	Object getIndexInOwner(
			@Nonnull String entity,
			@Nonnull String property,
			@Nonnull Object childObject,
			@Nullable Map<?, ?> mergeMap);

	/**
	 * Record the fact that the association belonging to the keyed
	 * entity is null.
	 */
	void addNullProperty(@Nonnull EntityKey ownerKey, @Nonnull String propertyName);

	/**
	 * Is the association property belonging to the keyed entity null?
	 */
	boolean isPropertyNull(@Nonnull EntityKey ownerKey, @Nonnull String propertyName);

	/**
	 * Will entities and proxies that are loaded into this persistence
	 * context be made read-only by default?
	 * <p>
	 * To determine the read-only/modifiable setting for a particular
	 * entity or proxy, call {@link #isReadOnly(Object)}.
	 *
	 * @return true, loaded entities/proxies will be made read-only by default;
	 *         false, loaded entities/proxies will be made modifiable by default.
	 *
	 * @see org.hibernate.Session#isDefaultReadOnly()
	 * @see org.hibernate.Session#isReadOnly(Object)
	 */
	boolean isDefaultReadOnly();

	/**
	 * Change the default for entities and proxies loaded into this persistence
	 * context from modifiable to read-only mode, or from read-only mode to
	 * modifiable.
	 * <p>
	 * Read-only entities are not dirty-checked and snapshots of persistent
	 * state are not maintained. Read-only entities can be modified, but
	 * changes are not persisted.
	 * <p>
	 * When a proxy is initialized, the loaded entity will have the same
	 * read-only/modifiable setting as the uninitialized
	 * proxy has, regardless of the persistence context's current setting.
	 * <p>
	 * To change the read-only/modifiable setting for a particular entity
	 * or proxy that is already in this session, call
	 * {@link #setReadOnly(Object,boolean)}.
	 *
	 * @param readOnly true, the default for loaded entities/proxies is read-only;
	 *                 false, the default for loaded entities/proxies is modifiable
	 *
	 * @see org.hibernate.Session#setDefaultReadOnly(boolean)
	 * @see org.hibernate.query.Query#setReadOnly(boolean)
	 * @see org.hibernate.Session#isReadOnly(Object)
	 */
	void setDefaultReadOnly(boolean readOnly);

	/**
	 * Is the entity or proxy read-only?
	 * <p>
	 * To determine the default read-only/modifiable setting used for entities and proxies that are loaded into the
	 * session use {@link org.hibernate.Session#isDefaultReadOnly}
	 *
	 * @param entityOrProxy an entity or proxy
	 *
	 * @return {@code true} if the object is read-only; otherwise {@code false} to indicate that the object is
	 * modifiable.
	 */
	boolean isReadOnly(@Nonnull Object entityOrProxy);

	/**
	 * Set an unmodified persistent object to read-only mode, or a read-only
	 * object to modifiable mode.
	 * <p>
	 * Read-only entities are not dirty-checked and snapshots of persistent
	 * state are not maintained. Read-only entities can be modified, but
	 * changes are not persisted.
	 * <p>
	 * When a proxy is initialized, the loaded entity will have the same
	 * read-only/modifiable setting as the uninitialized
	 * proxy has, regardless of the session's current setting.
	 * <p>
	 * If the entity or proxy already has the specified read-only/modifiable
	 * setting, then this method does nothing.
	 *
	 * @param entityOrProxy an entity or proxy
	 * @param readOnly if {@code true}, the entity or proxy is made read-only;
	 *                 otherwise, the entity or proxy is made modifiable.
	 *
	 * @see org.hibernate.Session#setDefaultReadOnly
	 * @see org.hibernate.Session#setReadOnly
	 * @see org.hibernate.query.Query#setReadOnly
	 */
	void setReadOnly(@Nonnull Object entityOrProxy, boolean readOnly);

	boolean isRemovingOrphanBeforeUpdates();

	void beginRemoveOrphanBeforeUpdates();

	void endRemoveOrphanBeforeUpdates();

	void replaceDelayedEntityIdentityInsertKeys(@Nonnull EntityKey oldKey, @Nonnull Object generatedId);

	@Internal
	void replaceEntityEntryRowId(@Nonnull Object entity, @Nullable Object rowId);

	/**
	 * Add a child/parent relation to cache for cascading op
	 *
	 * @param child The child of the relationship
	 * @param parent The parent of the relationship
	 */
	void addChildParent(@Nonnull Object child, @Nonnull Object parent);

	/**
	 * Remove child/parent relation from cache
	 *
	 * @param child The child to be removed.
	 */
	void removeChildParent(@Nonnull Object child);

	/**
	 * Register keys inserted during the current transaction
	 *  @param persister The entity persister
	 * @param id The id
	 */
	void registerInsertedKey(@Nonnull EntityPersister persister, @Nonnull Object id);

	/**
	 * Allows callers to check to see if the identified entity was inserted during the current transaction.
	 *
	 * @param persister The entity persister
	 * @param id The id
	 *
	 * @return True if inserted during this transaction, false otherwise.
	 */
	boolean wasInsertedDuringTransaction(@Nonnull EntityPersister persister, @Nonnull Object id);

	/// Remember that an update created a temporal revision in this transaction.
	void registerUpdatedTemporalRevision(EntityKey key);

	boolean wasTemporalRevisionUpdated(EntityKey key);

	/// Remember that a mutation query created temporal revisions of entities
	/// of the hierarchy with the given root entity in this transaction.
	void registerTemporalRevisionsCreatedByQuery(@Nonnull String rootEntityName);

	/// Whether a mutation query created temporal revisions of entities of the
	/// hierarchy with the given root entity in this transaction.
	boolean wereTemporalRevisionsCreatedByQuery(@Nonnull String rootEntityName);

	/**
	 * Checks if a certain {@link EntityKey} was registered as nullifiable on this {@link PersistenceContext}.
	 *
	 * @param sek a supplier for the EntityKey; this allows to not always needing to create the key;
	 * for example if the map is known to be empty there is no need to create one to check.
	 * @return true if the EntityKey had been registered before using {@link #registerNullifiableEntityKey(EntityKey)}
	 * @see #registerNullifiableEntityKey(EntityKey)
	 */
	boolean containsNullifiableEntityKey(@Nonnull Supplier<EntityKey> sek);

	/**
	 * Registers an {@link EntityKey} as nullifiable on this {@link PersistenceContext}.
	 */
	void registerNullifiableEntityKey(@Nonnull EntityKey key);

	/**
	 * @return true if no {@link EntityKey} was registered as nullifiable on this {@link PersistenceContext}.
	 * @see #registerNullifiableEntityKey(EntityKey)
	 */
	boolean isNullifiableEntityKeysEmpty();

	boolean containsDeletedUnloadedEntityKey(@Nonnull EntityKey ek);

	void registerDeletedUnloadedEntityKey(@Nonnull EntityKey key);

	void removeDeletedUnloadedEntityKey(@Nonnull EntityKey key);

	boolean containsDeletedUnloadedEntityKeys();

	/**
	 * The size of the internal map storing all collection entries.
	 * (The map is not exposed directly, but the size is often useful)
	 * @return the size
	 */
	int getCollectionEntriesSize();

	/**
	 * Remove a {@link PersistentCollection} from the {@link PersistenceContext}.
	 * @param collection the collection to remove
	 * @return the matching {@link CollectionEntry}, if any was removed.
	 */
	@Nullable
	CollectionEntry removeCollectionEntry(@Nonnull PersistentCollection<?> collection);

	/**
	 * Remove all state of the collections-by-key map.
	 */
	void clearCollectionsByKey();

	/**
	 * Adds a collection in the collections-by-key map.
	 *
	 * @return the previous collection, it the key was already mapped.
	 */
	@Nullable
	PersistentCollection<?> addCollectionByKey(
			@Nonnull CollectionKey collectionKey,
			@Nonnull PersistentCollection<?> persistentCollection);

	/**
	 * Remove a collection-by-key mapping.
	 * @param collectionKey the key to clear
	 */
	void removeCollectionByKey(@Nonnull CollectionKey collectionKey);

	/**
	 * A read-only iterator on all entities managed by this persistence context
	 */
	@Nonnull
	Iterator<Object> managedEntitiesIterator();

	/**
	 * Access to the natural-id helper for this persistence context
	 *
	 * @return This persistence context's natural-id helper
	 */
	@Nonnull
	NaturalIdResolutions getNaturalIdResolutions();

	/**
		Remove the {@link EntityHolder} and set its state to {@code DETACHED}.
	 */
	default @Nullable EntityHolder detachEntity(@Nonnull EntityKey key) {
		return removeEntityHolder( key );
	}
}
