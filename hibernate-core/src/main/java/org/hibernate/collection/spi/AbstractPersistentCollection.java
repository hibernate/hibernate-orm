package org.hibernate.collection.spi;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.hibernate.AssertionFailure;
import org.hibernate.audit.AuditLog;
import org.hibernate.HibernateException;
import org.hibernate.Internal;
import org.hibernate.LazyInitializationException;
import org.hibernate.engine.spi.CollectionEntry;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.Status;
import org.hibernate.engine.spi.TypedValue;
import org.hibernate.internal.SessionFactoryRegistry;
import org.hibernate.internal.util.Optional;
import org.hibernate.internal.util.collections.IdentitySet;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.internal.EntityCollectionPart;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.type.BasicType;
import org.hibernate.type.CompositeType;
import org.hibernate.type.Type;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import static java.util.Collections.emptyIterator;
import static java.util.Collections.emptyList;
import static org.hibernate.engine.internal.ForeignKeys.getEntityIdentifier;
import static org.hibernate.engine.internal.ForeignKeys.getEntityIdentifierIfNotUnsaved;
import static org.hibernate.engine.internal.ForeignKeys.isNotTransient;
import static org.hibernate.metamodel.mapping.internal.CurrentState.hasHistory;
import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;
import static org.hibernate.pretty.MessageHelper.collectionInfoString;
import static org.hibernate.resource.transaction.spi.TransactionStatus.FAILED_COMMIT;
import static org.hibernate.resource.transaction.spi.TransactionStatus.FAILED_ROLLBACK;
import static org.hibernate.resource.transaction.spi.TransactionStatus.MARKED_ROLLBACK;
import static org.hibernate.resource.transaction.spi.TransactionStatus.ROLLED_BACK;
import static org.hibernate.resource.transaction.spi.TransactionStatus.ROLLING_BACK;
import static org.hibernate.collection.internal.CollectionSessionLogging.COLLECTION_SESSION_LOGGER;
import static org.hibernate.collection.internal.QueuedOperationLogging.QUEUED_OPERATION_LOGGER;
import static org.hibernate.loader.internal.CollectionLoadLogging.COLLECTION_LOAD_LOGGER;

/**
 * Base class implementing {@link PersistentCollection}
 *
 * @author Gavin King
 */
public abstract class AbstractPersistentCollection<E> implements Serializable, PersistentCollection<E> {

	@Serial
	private static final long serialVersionUID = 1L;
	private transient SharedSessionContractImplementor session;
	private boolean isTempSession = false;

	private boolean initialized;
	private transient boolean initializing;

	private transient List<DelayedOperation<E>> operationQueue;
	private transient boolean directlyAccessible;
	private @Nullable Object owner;
	private int cachedSize = -1;

	protected @Nullable String role;
	private @Nullable Object key;
	// collections detect changes made via their public interface and mark
	// themselves as dirty as a performance optimization
	private boolean dirty;
	private long mutationGeneration;
	protected boolean elementRemoved;
	private @Nullable Serializable storedSnapshot;

	private String sessionFactoryUuid;
	private String sessionFactoryName;
	private boolean allowLoadOutsideTransaction;
	private @Nullable Object temporalIdentifier;

	private transient int instanceId;

	/**
	 * Not called by Hibernate, but used by non-JDK serialization,
	 * eg. SOAP libraries.
	 */
	public AbstractPersistentCollection() {
	}

	protected AbstractPersistentCollection(SharedSessionContractImplementor session) {
		this.session = session;
		final Object tempId = session.getLoadQueryInfluencers().getTemporalIdentifier();
		this.temporalIdentifier = tempId != AuditLog.ALL_CHANGESETS ? tempId : null;
	}

	@Override
	public final @Nullable String getRole() {
		return role;
	}

	@Override
	public final @Nullable Object getKey() {
		return key;
	}

	public @Nullable Object getTemporalIdentifier() {
		return temporalIdentifier;
	}

	@Override
	public final boolean isUnreferenced() {
		return role == null;
	}

	@Override
	public final boolean isDirty() {
		return dirty;
	}

	@Override
	public boolean isElementRemoved() {
		return elementRemoved;
	}

	@Override
	public final void clearDirty() {
		dirty = false;
		elementRemoved = false;
	}

	@Override
	public final void dirty() {
		dirty = true;
		mutationGeneration++;
	}

	@Override
	public final long getMutationGeneration() {
		return mutationGeneration;
	}

	@Override
	public final @Nullable Serializable getStoredSnapshot() {
		return storedSnapshot;
	}

	//Careful: these methods do not initialize the collection.

	@Override
	public abstract boolean empty();

	/**
	 * Called by any read-only method of the collection interface
	 */
	protected final void read() {
		initialize( false );
	}

	private CollectionEntry getCollectionEntry() {
		return session.getPersistenceContextInternal()
				.getCollectionEntry( this );
	}

	/**
	 * Called by the {@link Collection#size} method
	 */
	protected boolean readSize() {
		if ( !initialized ) {
			if ( cachedSize != -1 && !hasQueuedOperations() ) {
				return true;
			}
			else {
				return withTemporarySessionIfNeeded(
						() -> {
							final var entry = getCollectionEntry();
							if ( entry != null ) {
								final var persister = entry.getLoadedPersister();
								checkPersister( this, persister );
								if ( persister.isExtraLazy() ) {
									// TODO: support for extra-lazy collections was
									//       dropped so this code should be obsolete
									if ( hasQueuedOperations() ) {
										session.flush();
									}
									cachedSize = atOwnChangeset( () -> persister.getSize( entry.getLoadedKey(), session ) );
									return true;
								}
								else {
									read();
								}
							}
							return false;
						}
				);
			}
		}
		return false;
	}

	public int getSize() {
		// A queued operation may change the size, so flush it and count again
		if ( cachedSize >= 0 && !hasQueuedOperations() ) {
			return cachedSize;
		}
		else {
			throwLazyInitializationExceptionIfNotConnected();
			final var entry = getCollectionEntry();
			if ( entry == null ) {
				throwLazyInitializationException( "collection not associated with session" );
				throw new AssertionFailure( "impossible" );
			}
			else {
				if ( hasQueuedOperations() ) {
					session.flush();
				}
				cachedSize = atOwnChangeset( () -> entry.getLoadedPersister().getSize( entry.getLoadedKey(), session ) );
				return cachedSize;
			}
		}
	}

	/**
	 * TBH not sure why this is public
	 *
	 * @param <T> The java type of the return for this LazyInitializationWork
	 */
	public interface LazyInitializationWork<T> {
		/**
		 * Do the represented work and return the result.
		 *
		 * @return The result
		 */
		T doWork();
	}

	/**
	 * Support for {@link org.hibernate.cfg.AvailableSettings#ENABLE_LAZY_LOAD_NO_TRANS}.
	 */
	private <T> T withTemporarySessionIfNeeded(LazyInitializationWork<T> lazyInitializationWork) {
		SharedSessionContractImplementor tempSession = null;

		if ( session == null ) {
			if ( allowLoadOutsideTransaction ) {
				tempSession = openTemporarySessionForLoading();
			}
			else {
				throwLazyInitializationException( "no session" );
			}
		}
		else if ( !session.isOpenOrWaitingForAutoClose() ) {
			if ( allowLoadOutsideTransaction ) {
				tempSession = openTemporarySessionForLoading();
			}
			else {
				throwLazyInitializationException( "the owning session was closed" );
			}
		}
		else if ( !session.isConnected() ) {
			if ( allowLoadOutsideTransaction ) {
				tempSession = openTemporarySessionForLoading();
			}
			else {
				throwLazyInitializationException( "the owning session is disconnected" );
			}
		}

		SharedSessionContractImplementor originalSession = null;
		boolean isJTA = false;
		try {
			if ( tempSession != null ) {
				isTempSession = true;
				originalSession = session;
				session = tempSession;

				isJTA = session.getTransactionCoordinator().getTransactionCoordinatorBuilder().isJta();

				if ( !isJTA ) {
					// Explicitly handle the transactions only if we're not in
					// a JTA environment.  A lazy loading temporary session can
					// be created even if a current session and transaction are
					// open (ex: session.clear() was used).  We must prevent
					// multiple transactions.
					session.beginTransaction();
				}

				final var collectionDescriptor =
						session.getFactory().getMappingMetamodel()
								.getCollectionDescriptor( getRole() );
				session.getPersistenceContextInternal()
						.addUninitializedDetachedCollection( collectionDescriptor, this );
			}
			return lazyInitializationWork.doWork();
		}
		finally {
			if ( tempSession != null ) {

				// make sure the just opened temp session gets closed!
				isTempSession = false;
				session = originalSession;

				try {
					if ( !isJTA ) {
						tempSession.getTransaction().commit();
					}
					tempSession.close();
				}
				catch (Exception e) {
					COLLECTION_LOAD_LOGGER.unableToCleanUpTemporarySession();
				}
			}
			else {
				// Whenever the collection lazy loading is triggered during the loading process,
				// closing the connection will cause an error when RowProcessingStateStandardImpl#next() will be called.
				if ( !session.isTransactionInProgress() && !unfinishedLoading() ) {
					session.getJdbcCoordinator().afterTransaction();
				}
			}
		}
	}

	private boolean unfinishedLoading() {
		final var persistenceContext = session.getPersistenceContext();
		return persistenceContext.hasLoadContext()
			&& !persistenceContext.getLoadContexts().isLoadingFinished();
	}

	private SharedSessionContractImplementor openTemporarySessionForLoading() {
		if ( sessionFactoryUuid == null ) {
			throwLazyInitializationException( "SessionFactory UUID not known; cannot create temporary session for loading" );
		}

		final var factory =
				SessionFactoryRegistry.INSTANCE.findSessionFactory( sessionFactoryUuid, sessionFactoryName );
		if ( factory == null ) {
			throwLazyInitializationException( "originating SessionFactory not found; cannot create temporary session for loading" );
		}
		return (SharedSessionContractImplementor) factory.openStatelessSession();
	}

	protected Boolean readIndexExistence(final Object index) {
		if ( !initialized ) {
			return withTemporarySessionIfNeeded(
					() -> {
						final var entry = getCollectionEntry();
						final var persister = entry.getLoadedPersister();
						checkPersister( this, persister );
						if ( persister.isExtraLazy() ) {
							if ( readAtOtherChangeset( persister.getAttributeMapping().getIndexDescriptor(), index ) ) {
								return false;
							}
							if ( hasQueuedOperations() ) {
								session.flush();
							}
							return atOwnChangeset( () -> persister.indexExists( entry.getLoadedKey(), index, session ) );
						}
						else {
							read();
						}
						return null;
					}
			);
		}
		return null;
	}

	protected Boolean readElementExistence(final Object element) {
		if ( !initialized ) {
			return withTemporarySessionIfNeeded(
					() -> {
						final var entry = getCollectionEntry();
						final var persister = entry.getLoadedPersister();
						checkPersister( this, persister );
						if ( persister.isExtraLazy() ) {
							if ( readAtOtherChangeset( persister.getAttributeMapping().getElementDescriptor(), element ) ) {
								return false;
							}
							if ( hasQueuedOperations() ) {
								session.flush();
							}
							return atOwnChangeset( () -> persister.elementExists( entry.getLoadedKey(), element, session ) );
						}
						else {
							read();
						}
						return null;
					}
			);
		}
		return null;
	}

	@Override
	public boolean elementExists(Object element) {
		throwLazyInitializationExceptionIfNotConnected();
		final var entry = getCollectionEntry();
		if ( entry == null ) {
			throwLazyInitializationException( "collection not associated with session" );
			throw new AssertionFailure( "impossible" );
		}
		else if ( readAtOtherChangeset( entry.getLoadedPersister().getAttributeMapping().getElementDescriptor(), element ) ) {
			return false;
		}
		else {
			if ( hasQueuedOperations() ) {
				session.flush();
			}
			return atOwnChangeset( () -> entry.getLoadedPersister()
					.elementExists( entry.getLoadedKey(), element, session ) );
		}
	}

	protected Optional<E> readElementByIndex(final Object index) {
		if ( !initialized ) {
			return withTemporarySessionIfNeeded( () -> {
				final var entry = getCollectionEntry();
				final var persister = entry.getLoadedPersister();
				checkPersister( AbstractPersistentCollection.this, persister );
				if ( persister.isExtraLazy() ) {
					if ( readAtOtherChangeset( persister.getAttributeMapping().getIndexDescriptor(), index ) ) {
						return Optional.of( null );
					}
					if ( hasQueuedOperations() ) {
						session.flush();
					}
					final Object element = atOwnChangeset(
							() -> persister.getElementByIndex( entry.getLoadedKey(), index, session, owner ) );
					return Optional.of( (E) element );
				}
				else {
					read();
					return Optional.undefined();
				}
			} );
		}
		return Optional.undefined();
	}

	@Override
	public Object elementByIndex(Object index) {
		throwLazyInitializationExceptionIfNotConnected();
		final var entry = getCollectionEntry();
		if ( entry == null ) {
			throwLazyInitializationException( "collection not associated with session" );
			throw new AssertionFailure( "impossible" );
		}
		else if ( readAtOtherChangeset( entry.getLoadedPersister().getAttributeMapping().getIndexDescriptor(), index ) ) {
			return null;
		}
		else {
			if ( hasQueuedOperations() ) {
				session.flush();
			}
			return atOwnChangeset( () -> entry.getLoadedPersister()
					.getElementByIndex( entry.getLoadedKey(), index, session, owner ) );
		}
	}

	/**
	 * Whether the given element or key of this collection is an entity with history
	 * which the session holds at another changeset than this collection: a snapshot of
	 * another revision, or current state where this collection holds a snapshot, or
	 * a snapshot where it holds current state. Such an entity is never an element or
	 * key of this collection, which holds the entities at its own changeset, just as
	 * a lookup of the initialized collection would find.
	 */
	private boolean readAtOtherChangeset(@Nullable CollectionPart part, @Nullable Object value) {
		if ( value != null
				&& part instanceof EntityCollectionPart entityPart
				&& hasHistory( entityPart.getAssociatedEntityMappingType() ) ) {
			final var lazyInitializer = extractLazyInitializer( value );
			if ( lazyInitializer != null && lazyInitializer.isUninitialized() ) {
				return lazyInitializer.getSession() == session
						&& !Objects.equals( lazyInitializer.getTemporalIdentifier(), temporalIdentifier );
			}
			else {
				final var entry = session.getPersistenceContextInternal()
						.getEntry( lazyInitializer == null ? value : lazyInitializer.getImplementation() );
				return entry != null && !Objects.equals( entry.getEntityKey().getChangesetId(), temporalIdentifier );
			}
		}
		return false;
	}

	/**
	 * Perform a lookup of the rows of the collection, without initializing it,
	 * at the changeset the collection was created at.
	 */
	private <T> T atOwnChangeset(Supplier<T> lookup) {
		return session.getLoadQueryInfluencers().withCapturedTemporalIdentifier( temporalIdentifier, lookup );
	}

	protected int getCachedSize() {
		return cachedSize;
	}

	protected boolean isConnectedToSession() {
		return session != null
			&& session.isOpen()
			&& session.getPersistenceContextInternal().containsCollection( this );
	}

	protected boolean isInitialized() {
		return initialized;
	}

	/**
	 * Called by any writer method of the collection interface
	 */
	protected final void write() {
		initialize( true );
		dirty();
	}

	/**
	 * Is this collection in a state that would allow us to
	 * "queue" operations?
	 */
	protected boolean isOperationQueueEnabled() {
		return !initialized
			&& isConnectedToSession()
			&& isInverseCollection();
	}

	/**
	 * Is this collection in a state that would allow us to
	 * "queue" puts? This is a special case, because of orphan
	 * delete.
	 */
	protected boolean isPutQueueEnabled() {
		return !initialized
			&& isConnectedToSession()
			&& isInverseOneToManyOrNoOrphanDelete();
	}

	/**
	 * Is this collection in a state that would allow us to
	 * "queue" clear? This is a special case, because of orphan
	 * delete.
	 */
	protected boolean isClearQueueEnabled() {
		return !initialized
			&& isConnectedToSession()
			&& isInverseCollectionNoOrphanDelete();
	}

	/**
	 * Is this the "inverse" end of a bidirectional association?
	 */
	protected boolean isInverseCollection() {
		final var entry = getCollectionEntry();
		return entry != null && entry.getLoadedPersister().isInverse();
	}

	/**
	 * Is this the "inverse" end of a bidirectional association with
	 * no orphan delete enabled?
	 */
	protected boolean isInverseCollectionNoOrphanDelete() {
		final var entry = getCollectionEntry();
		if ( entry == null ) {
			return false;
		}
		else {
			final var loadedPersister = entry.getLoadedPersister();
			return loadedPersister.isInverse()
				&& !loadedPersister.hasOrphanDelete();
		}
	}

	/**
	 * Is this the "inverse" end of a bidirectional one-to-many, or
	 * of a collection with no orphan delete?
	 */
	protected boolean isInverseOneToManyOrNoOrphanDelete() {
		final var entry = getCollectionEntry();
		if ( entry == null ) {
			return false;
		}
		else {
			final var loadedPersister = entry.getLoadedPersister();
			return loadedPersister.isInverse()
				&& ( loadedPersister.isOneToMany() || !loadedPersister.hasOrphanDelete() );
		}
	}

	/**
	 * Queue an addition
	 */
	protected final void queueOperation(DelayedOperation<E> operation) {
		if ( operationQueue == null ) {
			operationQueue = new ArrayList<>( 10 );
		}
		operationQueue.add( operation );
		//needed so that we remove this collection from the second-level cache
		dirty();
	}

	/**
	 * Replace entity instances with copy in {@code copyCache}.
	 *
	 * @param copyCache - mapping from entity in the process of being
	 *					merged to managed copy.
	 */
	public final void replaceQueuedOperationValues(CollectionPersister persister, Map<Object,Object> copyCache) {
		for ( var operation : operationQueue ) {
			if ( operation instanceof ValueDelayedOperation<?> valueDelayedOperation ) {
				valueDelayedOperation.replace( persister, copyCache );
			}
		}
	}

	/**
	 * After reading all existing elements from the database,
	 * add the queued elements to the underlying collection.
	 */
	protected final void performQueuedOperations() {
		for ( DelayedOperation<?> operation : operationQueue ) {
			operation.operate();
		}
		clearOperationQueue();
	}

	@Override
	public void setSnapshot(Object key, String role, Serializable snapshot) {
		this.key = key;
		this.role = role;
		this.storedSnapshot = snapshot;
	}

	@Override
	public void postAction() {
		clearOperationQueue();
		cachedSize = -1;
		clearDirty();
	}

	public final void clearOperationQueue() {
		operationQueue = null;
	}

	@Override
	public Object getValue() {
		return this;
	}

	@Override
	public void beginRead() {
		// override on some subclasses
		initializing = true;
	}

	@Override
	public boolean endRead() {
		//override on some subclasses
		return afterInitialize();
	}

	@Override
	public void beforeInitialize(CollectionPersister persister, int anticipatedSize) {
	}

	/**
	 * Called when this collection is read while it is being loaded.
	 * Exposes an empty collection until {@link #injectLoadedState}
	 * replaces it with the loaded state.
	 *
	 * @return {@code false} if this collection does not support being
	 *         read while it is being loaded, and must instead be loaded
	 *         by a nested load
	 */
	protected boolean initializeEmptyWhileLoading(@Nonnull CollectionPersister persister) {
		return false;
	}

	@Override
	public boolean afterInitialize() {
		setInitialized();
		return !hasQueuedOperations();
	}

	@Override
	public final void afterInitializationSnapshot() {
		// Apply only after CollectionEntry captured the database-loaded state.
		// Setting initialized first prevents a queued operation from recursively
		// triggering collection initialization.
		if ( hasQueuedOperations() ) {
			performQueuedOperations();
		}
	}

	/**
	 * Initialize the collection, if possible, wrapping any exceptions
	 * in a runtime exception
	 *
	 * @param writing currently obsolete
	 *
	 * @throws LazyInitializationException if we cannot initialize
	 */
	protected final void initialize(final boolean writing) {
		if ( !initialized ) {
			if ( initializing && initializeEmptyWhileLoading( getCollectionEntry().getLoadedPersister() ) ) {
				// The collection is being loaded by an enclosing query, for example,
				// a property setter is iterating it. A nested load would initialize
				// it as empty, and complete the enclosing load early.
				return;
			}
			withTemporarySessionIfNeeded(
					() -> {
						// A collection loads at the changeset it was created at
						session.getLoadQueryInfluencers().withCapturedTemporalIdentifier( temporalIdentifier,
								() -> session.initializeCollection( this, writing ) );
						return null;
					}
			);
		}
	}

	private void throwLazyInitializationExceptionIfNotConnected() {
		if ( !isConnectedToSession() ) {
			throwLazyInitializationException( "no session or session was closed" );
		}
		if ( !session.isConnected() ) {
			throwLazyInitializationException( "session is disconnected" );
		}
	}

	private void throwLazyInitializationException(String message) {
		final var error = new StringBuilder( "Cannot lazily initialize collection" );
		if ( role != null ) {
			error.append( " of role '" ).append( role ).append( "'" );
		}
		if ( key != null ) {
			error.append( " with key '" ).append( key ).append( "'" );
		}
		error.append( " (" ).append( message ).append( ")" );
		throw new LazyInitializationException( error.toString() );
	}

	public static void checkPersister(PersistentCollection<?> collection, CollectionPersister persister) {
		if ( !collection.wasInitialized() && persister == null ) {
			throw new LazyInitializationException( "Cannot lazily initialize collection"
													+ " (collection is being removed)" );
		}
	}

	protected final void setInitialized() {
		this.initializing = false;
		this.initialized = true;
		// A size counted before initialization doesn't track later changes in memory
		cachedSize = -1;
	}

	@Override
	public boolean isInitializing() {
		return initializing;
	}

	protected final void setDirectlyAccessible(boolean directlyAccessible) {
		this.directlyAccessible = directlyAccessible;
	}

	@Override
	public boolean isDirectlyAccessible() {
		return directlyAccessible;
	}

	@Override
	public final boolean unsetSession(SharedSessionContractImplementor currentSession) {
		prepareForPossibleLoadingOutsideTransaction();
		if ( currentSession == session ) {
			if ( !isTempSession ) {
				if ( hasQueuedOperations() ) {
					logDiscardedQueuedOperations();
				}
				if ( allowLoadOutsideTransaction
						&& !initialized
						&& session.getLoadQueryInfluencers().hasEnabledFilters() ) {
					COLLECTION_SESSION_LOGGER.enabledFiltersOnSessionDetachment(
							collectionInfoString( getRole(), getKey() ) );
				}
				session = null;
			}
			return true;
		}
		else {
			if ( session != null ) {
				COLLECTION_SESSION_LOGGER.cannotUnsetUnexpectedSessionInCollection(
						unexpectedSessionStateMessage( currentSession ) );
			}
			return false;
		}
	}

	private void logDiscardedQueuedOperations() {
		try {
			if ( wasTransactionRolledBack() ) {
				// It was due to a rollback.
				if ( QUEUED_OPERATION_LOGGER.isDebugEnabled() ) {
					QUEUED_OPERATION_LOGGER.queuedOperationOnSessionDetachmentAfterRollback(
							collectionInfoString( getRole(), getKey() ) );
				}
			}
			else {
				// We don't know why the collection is being detached.
				// Just log the info.
				QUEUED_OPERATION_LOGGER.queuedOperationOnSessionDetachment(
						collectionInfoString( getRole(), getKey() ) );
			}
		}
		catch (Exception e) {
			// We don't know why the collection is being detached.
			// Just log the info.
			QUEUED_OPERATION_LOGGER.queuedOperationOnSessionDetachment(
					collectionInfoString( getRole(), getKey() ) );
		}
	}

	private boolean wasTransactionRolledBack() {
		return session.getTransactionCoordinator().getTransactionDriverControl().getStatus()
				.isOneOf( ROLLED_BACK, MARKED_ROLLBACK, FAILED_COMMIT, FAILED_ROLLBACK, ROLLING_BACK );
	}

	protected void prepareForPossibleLoadingOutsideTransaction() {
		if ( session != null ) {
			final var factory = session.getFactory();
			allowLoadOutsideTransaction =
					factory.getSessionFactoryOptions()
							.isInitializeLazyStateOutsideTransactionsEnabled();

			if ( allowLoadOutsideTransaction && sessionFactoryUuid == null ) {
				sessionFactoryUuid = factory.getUuid();
				sessionFactoryName = factory.getName();
			}
		}
	}

	@Override
	public final boolean setCurrentSession(SharedSessionContractImplementor session) throws HibernateException {
		if ( session == this.session ) {
			return false;
		}
		else if ( this.session != null ) {
			final String message = unexpectedSessionStateMessage( session );
			if ( isConnectedToSession() ) {
				throw new HibernateException(
						"Illegal attempt to associate a collection with two open sessions: " + message
				);
			}
			else {
				COLLECTION_SESSION_LOGGER.unexpectedDisconnectedSessionInCollection( message );
			}
		}
		if ( hasQueuedOperations() ) {
			QUEUED_OPERATION_LOGGER.queuedOperationOnSessionAttachment(
					collectionInfoString( getRole(), getKey() ) );
		}
		this.session = session;
		return true;
	}

	private String unexpectedSessionStateMessage(SharedSessionContractImplementor session) {
		// NOTE: If this.session != null, this.session may be operating on this collection
		// (e.g., by changing this.role, this.key, or even this.session) in a different thread.

		// Grab the current role and key (it can still get changed by this.session...)
		// If this collection is connected to this.session, then this.role and this.key should
		// be consistent with the CollectionEntry in this.session (as long as this.session doesn't
		// change it). Don't access the CollectionEntry in this.session because that could result
		// in multithreaded access to this.session.
		final String roleCurrent = role;
		final Object keyCurrent = key;

		final var message = new StringBuilder( "Collection: " );
		if ( roleCurrent != null ) {
			message.append( collectionInfoString( roleCurrent, keyCurrent ) );
		}
		else {
			final var entry = session.getPersistenceContextInternal().getCollectionEntry( this );
			if ( entry != null ) {
				message.append( collectionInfoString( entry.getLoadedPersister(), this, entry.getLoadedKey(), session ) );
			}
			else {
				message.append( "<unknown>" );
			}
		}
		// only include the collection contents if debug logging
		if ( COLLECTION_SESSION_LOGGER.isDebugEnabled() ) {
			final String collectionContents = wasInitialized() ? toString() : "<uninitialized>";
			message.append( "\nCollection contents: [" ).append( collectionContents ).append( "]" );
		}
		return message.toString();
	}

	@Override
	public boolean needsRecreate(CollectionPersister persister) {
		// Workaround for situations like HHH-7072.  If the collection element is a component that consists
		// nullable properties, we currently have to forcefully recreate the entire collection.  See the use
		// of hasNotNullableColumns in the AbstractCollectionPersister constructor for more info.  In order to delete
		// row-by-row, that would require SQL like "WHERE ( COL = ? OR ( COL is null AND ? is null ) )", rather than
		// the current "WHERE COL = ?" (fails for null for most DBs).  Note that
		// the param would have to be bound twice.  Until we eventually add "parameter bind points" concepts to the
		// AST in ORM 5+, handling this type of condition is either extremely difficult or impossible.  Forcing
		// recreation isn't ideal, but not really any other option in ORM 4.
		// Selecting a type used in where part of update statement
		// (must match condition in org.hibernate.persister.collection.BasicCollectionPersister#doUpdateRows).
		// See HHH-9474
		final Type whereType =
				persister.hasIndex()
						? persister.getIndexType()
						: persister.getElementType();
		return whereType instanceof CompositeType compositeType
			&& compositeType.hasNullProperty();
	}

	@Override
	public final void forceInitialization() throws HibernateException {
		if ( !initialized ) {
			if ( initializing ) {
				throw new AssertionFailure( "force initializing collection loading" );
			}
			initialize( false );
		}
	}


	/**
	 * Get the current snapshot from the session
	 */
	protected final Serializable getSnapshot() {
		return session.getPersistenceContext().getSnapshot( this );
	}

	@Override
	public final boolean wasInitialized() {
		return initialized;
	}

	@Override
	public boolean isRowUpdatePossible() {
		return true;
	}

	@Override
	public final boolean hasQueuedOperations() {
		return operationQueue != null;
	}

	@Override
	public final List<QueuedCollectionOperation> getQueuedOperations() {
		if ( operationQueue == null ) {
			return emptyList();
		}
		final var operations = new ArrayList<QueuedCollectionOperation>( operationQueue.size() );
		for ( int i = 0; i < operationQueue.size(); i++ ) {
			operations.add( operationQueue.get( i ).toQueuedOperation( i ) );
		}
		return List.copyOf( operations );
	}

	@Override
	public final Iterator<?> queuedAdditionIterator() {
		if ( hasQueuedOperations() ) {
			return new Iterator<>() {
				private int index;

				@Override
				public Object next() {
					return operationQueue.get( index++ ).getAddedEntry();
				}

				@Override
				public boolean hasNext() {
					return index < operationQueue.size();
				}

				@Override
				public void remove() {
					throw new UnsupportedOperationException();
				}
			};
		}
		else {
			return emptyIterator();
		}
	}

	@Override
	public final Collection<E> getQueuedOrphans(String entityName) {
		if ( hasQueuedOperations() ) {
			final Collection<E> additions = new ArrayList<>( operationQueue.size() );
			final Collection<E> removals = new ArrayList<>( operationQueue.size() );
			for ( var operation : operationQueue ) {
				additions.add( operation.getAddedInstance() );
				removals.add( operation.getOrphan() );
			}
			return getOrphans( removals, additions, entityName, session );
		}
		else {
			return emptyList();
		}
	}

	@Override
	public void preInsert(CollectionPersister persister) throws HibernateException {
	}

	@Override
	public void afterRowInsert(CollectionPersister persister, Object entry, int i) throws HibernateException {
	}

	@Override
	public abstract Collection<E> getOrphans(Serializable snapshot, String entityName) throws HibernateException;

	@Override
	public final SharedSessionContractImplementor getSession() {
		return session;
	}

	protected final class IteratorProxy<E> implements Iterator<E> {
		private final Iterator<E> itr;

		public IteratorProxy(Iterator<E> itr) {
			this.itr = itr;
		}

		@Override
		public boolean hasNext() {
			return itr.hasNext();
		}

		@Override
		public E next() {
			return itr.next();
		}

		@Override
		public void remove() {
			write();
			itr.remove();
		}
	}

	protected final class ListIteratorProxy implements ListIterator<E> {
		private final ListIterator<E> itr;

		public ListIteratorProxy(ListIterator<E> itr) {
			this.itr = itr;
		}

		@Override
		public void add(E o) {
			write();
			itr.add( o );
		}

		@Override
		public boolean hasNext() {
			return itr.hasNext();
		}

		@Override
		public boolean hasPrevious() {
			return itr.hasPrevious();
		}

		@Override
		public E next() {
			return itr.next();
		}

		@Override
		public int nextIndex() {
			return itr.nextIndex();
		}

		@Override
		public E previous() {
			return itr.previous();
		}

		@Override
		public int previousIndex() {
			return itr.previousIndex();
		}

		@Override
		public void remove() {
			write();
			itr.remove();
		}

		@Override
		public void set(E o) {
			write();
			itr.set( o );
		}
	}

	protected class SetProxy<E> implements java.util.Set<E> {
		protected final Collection<E> set;

		public SetProxy(Collection<E> set) {
			this.set = set;
		}

		@Override
		public boolean add(E o) {
			write();
			return set.add( o );
		}

		@Override
		public boolean addAll(Collection<? extends E> c) {
			write();
			return set.addAll( c );
		}

		@Override
		public void clear() {
			write();
			set.clear();
		}

		@Override
		public boolean contains(Object o) {
			return set.contains( o );
		}

		@Override
		public boolean containsAll(Collection<?> c) {
			return set.containsAll( c );
		}

		@Override
		public boolean isEmpty() {
			return set.isEmpty();
		}

		@Override
		public Iterator<E> iterator() {
			return new IteratorProxy<>( set.iterator() );
		}

		@Override
		public boolean remove(Object o) {
			write();
			return set.remove( o );
		}

		@Override
		public boolean removeAll(Collection<?> c) {
			write();
			return set.removeAll( c );
		}

		@Override
		public boolean retainAll(Collection<?> c) {
			write();
			return set.retainAll( c );
		}

		@Override
		public int size() {
			return set.size();
		}

		@Override
		public Object[] toArray() {
			return set.toArray();
		}

		@Override
		public <A> A[] toArray(A[] array) {
			return set.toArray( array );
		}

		@Override
		public final boolean equals(Object object) {
			return object == this
				|| object instanceof Set<?> that
					&& that.size() == this.size()
					&& containsAll( that );
		}

		@Override
		public int hashCode() {
			return Objects.hashCode( set );
		}
	}

	protected final class ListProxy implements List<E> {
		private final List<E> list;

		public ListProxy(List<E> list) {
			this.list = list;
		}

		@Override
		public void add(int index, E value) {
			write();
			list.add( index, value );
		}

		@Override
		public boolean add(E o) {
			write();
			return list.add( o );
		}

		@Override
		public boolean addAll(Collection<? extends E> c) {
			write();
			return list.addAll( c );
		}

		@Override
		public boolean addAll(int i, Collection<? extends E> c) {
			write();
			return list.addAll( i, c );
		}

		@Override
		public void clear() {
			write();
			list.clear();
		}

		@Override
		public boolean contains(Object o) {
			return list.contains( o );
		}

		@Override
		public boolean containsAll(Collection<?> c) {
			return list.containsAll( c );
		}

		@Override
		public E get(int i) {
			return list.get( i );
		}

		@Override
		public int indexOf(Object o) {
			return list.indexOf( o );
		}

		@Override
		public boolean isEmpty() {
			return list.isEmpty();
		}

		@Override
		public Iterator<E> iterator() {
			return new IteratorProxy<>( list.iterator() );
		}

		@Override
		public int lastIndexOf(Object o) {
			return list.lastIndexOf( o );
		}

		@Override
		public ListIterator<E> listIterator() {
			return new ListIteratorProxy( list.listIterator() );
		}

		@Override
		public ListIterator<E> listIterator(int i) {
			return new ListIteratorProxy( list.listIterator( i ) );
		}

		@Override
		public E remove(int i) {
			write();
			return list.remove( i );
		}

		@Override
		public boolean remove(Object o) {
			write();
			return list.remove( o );
		}

		@Override
		public boolean removeAll(Collection<?> c) {
			write();
			return list.removeAll( c );
		}

		@Override
		public boolean retainAll(Collection<?> c) {
			write();
			return list.retainAll( c );
		}

		@Override
		public E set(int i, E o) {
			write();
			return list.set( i, o );
		}

		@Override
		public int size() {
			return list.size();
		}

		@Override
		public List<E> subList(int i, int j) {
			return list.subList( i, j );
		}

		@Override
		public Object[] toArray() {
			return list.toArray();
		}

		@Override
		public <A> A[] toArray(A[] array) {
			return list.toArray( array );
		}

		@Override
		public final boolean equals(Object o) {
			return o == this || list.equals( o );
		}

		@Override
		public int hashCode() {
			return Objects.hashCode( list );
		}

	}

	/**
	 * Contract for operations which are part of a collection's operation queue.
	 */
	protected interface DelayedOperation<E> {
		void operate();

		QueuedCollectionOperation toQueuedOperation(int order);

		E getAddedInstance();

		default Object getAddedEntry() {
			return getAddedInstance();
		}

		E getOrphan();
	}

	@Internal
	protected interface ValueDelayedOperation<E> extends DelayedOperation<E> {
		void replace(CollectionPersister collectionPersister, Map<Object,Object> copyCache);
	}

	@Internal
	protected abstract class AbstractValueDelayedOperation implements ValueDelayedOperation<E> {
		private E addedValue;
		private final E orphan;

		protected AbstractValueDelayedOperation(E addedValue, E orphan) {
			this.addedValue = addedValue;
			this.orphan = orphan;
		}

		public void replace(CollectionPersister persister, Map<Object,Object> copyCache) {
			if ( addedValue != null ) {
				addedValue = getReplacement( persister.getElementType(), addedValue, copyCache );
			}
		}

		protected final E getReplacement(Type type, Object current, Map<Object,Object> copyCache) {
			return (E) type.replace( current, null, session, owner, copyCache );
		}

		@Override
		public final E getAddedInstance() {
			return addedValue;
		}

		@Override
		public final E getOrphan() {
			return orphan;
		}
	}

	/**
	 * Given a collection of entity instances that used to
	 * belong to the collection, and a collection of instances
	 * that currently belong, return a collection of orphans
	 */
	protected static <E> Collection<E> getOrphans(
			Collection<E> oldElements,
			Collection<E> currentElements,
			String entityName,
			SharedSessionContractImplementor session) throws HibernateException {

		// short-circuit(s)
		if ( currentElements.isEmpty() ) {
			// no new elements, the old list contains only Orphans
			return oldElements;
		}
		if ( oldElements.isEmpty() ) {
			// no old elements, so no Orphans neither
			return oldElements;
		}

		final Type idType =
				session.getFactory().getMappingMetamodel()
						.getEntityDescriptor( entityName )
						.getIdentifierType();
		final boolean useIdDirect = mayUseIdDirect( idType );

		// create the collection holding the Orphans
		final Collection<E> res = new ArrayList<>();

		// collect EntityIdentifier(s) of the *current* elements - add them into a HashSet for fast access
		final java.util.Set<Object> currentIds = new HashSet<>();
		final java.util.Set<Object> currentSaving = new IdentitySet<>();
		final var persistenceContext = session.getPersistenceContextInternal();
		for ( Object current : currentElements ) {
			if ( current != null && isNotTransient( entityName, current, null, session ) ) {
				final var entityEntry = persistenceContext.getEntry( current );
				if ( entityEntry != null && entityEntry.getStatus() == Status.SAVING ) {
					currentSaving.add( current );
				}
				else {
					final Object currentId = getEntityIdentifierIfNotUnsaved( entityName, current, session );
					currentIds.add( useIdDirect ? currentId : new TypedValue( idType, currentId ) );
				}
			}
		}

		// iterate over the *old* list
		for ( E old : oldElements ) {
			if ( !currentSaving.contains( old ) ) {
				final Object oldId = getEntityIdentifier( entityName, old, session );
				if ( oldId != null && !currentIds.contains( useIdDirect ? oldId : new TypedValue( idType, oldId ) ) ) {
					res.add( old );
				}
			}
		}

		return res;
	}

	private static boolean mayUseIdDirect(Type idType) {
		if ( idType instanceof BasicType<?> basicType ) {
			final var javaType = basicType.getJavaType();
			return javaType == String.class
				|| javaType == Integer.class
				|| javaType == Long.class
				|| javaType == UUID.class;
		}
		return false;
	}

	/**
	 * Removes entity entries that have an equal identifier with the incoming entity instance
	 *
	 * @param list The list containing the entity instances
	 * @param entityInstance The entity instance to match elements.
	 * @param entityName The entity name
	 * @param session The session
	 */
	public static void identityRemove(
			Collection<?> list,
			Object entityInstance,
			String entityName,
			SharedSessionContractImplementor session) {
		if ( entityInstance != null
				&& isNotTransient( entityName, entityInstance, null, session ) ) {
			final var identifierMapping =
					session.getFactory().getMappingMetamodel()
							.getEntityDescriptor( entityName )
							.getIdentifierMapping();
			final Object idOfCurrent = getEntityIdentifierIfNotUnsaved( entityName, entityInstance, session );
			final var iterator = list.iterator();
			while ( iterator.hasNext() ) {
				final Object idOfOld = getEntityIdentifierIfNotUnsaved( entityName, iterator.next(), session );
				if ( identifierMapping.areEqual( idOfCurrent, idOfOld, session ) ) {
					iterator.remove();
					break;
				}
			}

		}
	}

	@Override
	public Object getIdentifier(Object entry, int i) {
		throw new UnsupportedOperationException();
	}

	@Override
	public @Nullable Object getOwner() {
		return owner;
	}

	@Override
	public void setOwner(Object owner) {
		this.owner = owner;
	}

	@Override
	public int $$_hibernate_getInstanceId() {
		return instanceId;
	}

	@Override
	public void $$_hibernate_setInstanceId(int instanceId) {
		this.instanceId = instanceId;
	}
}
