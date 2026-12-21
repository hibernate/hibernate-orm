package org.hibernate.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FindOption;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.LockOption;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.RefreshOption;
import jakarta.persistence.Timeout;
import jakarta.persistence.metamodel.EntityType;
import org.hibernate.CacheMode;
import org.hibernate.DetachedObjectException;
import org.hibernate.FlushMode;
import org.hibernate.Hibernate;
import org.hibernate.HibernateException;
import org.hibernate.KeyType;
import org.hibernate.LobHelper;
import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.Locking;
import org.hibernate.MappingException;
import org.hibernate.MultiIdentifierLoadAccess;
import org.hibernate.NaturalIdLoadAccess;
import org.hibernate.NaturalIdMultiLoadAccess;
import org.hibernate.ObjectDeletedException;
import org.hibernate.ReadOnlyMode;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.hibernate.SessionException;
import org.hibernate.SimpleNaturalIdLoadAccess;
import org.hibernate.Timeouts;
import org.hibernate.TypeMismatchException;
import org.hibernate.UnknownEntityTypeException;
import org.hibernate.UnknownProfileException;
import org.hibernate.UnmanagedObjectException;
import org.hibernate.UnresolvableObjectException;
import org.hibernate.action.queue.spi.ActionQueue;
import org.hibernate.bytecode.enhance.spi.interceptor.EnhancementAsProxyLazinessInterceptor;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.creation.internal.SessionCreationOptions;
import org.hibernate.engine.creation.internal.SharedSessionCreationOptions;
import org.hibernate.engine.creation.internal.options.StatefulOptions;
import org.hibernate.engine.internal.PersistenceContexts;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.event.service.spi.EventListenerGroups;
import org.hibernate.event.spi.AutoFlushEvent;
import org.hibernate.event.spi.AutoFlushEventListener;
import org.hibernate.event.spi.ClearEvent;
import org.hibernate.event.spi.ClearEventListener;
import org.hibernate.event.spi.DeleteContext;
import org.hibernate.event.spi.DeleteEvent;
import org.hibernate.event.spi.DeleteEventListener;
import org.hibernate.event.spi.DirtyCheckEvent;
import org.hibernate.event.spi.DirtyCheckEventListener;
import org.hibernate.event.spi.EventSource;
import org.hibernate.event.spi.EvictEvent;
import org.hibernate.event.spi.EvictEventListener;
import org.hibernate.event.spi.FlushEvent;
import org.hibernate.event.spi.FlushEventListener;
import org.hibernate.event.spi.InitializeCollectionEvent;
import org.hibernate.event.spi.InitializeCollectionEventListener;
import org.hibernate.event.spi.LoadEvent;
import org.hibernate.event.spi.LoadEventListener;
import org.hibernate.event.spi.LoadEventListener.LoadType;
import org.hibernate.event.spi.LockEvent;
import org.hibernate.event.spi.LockEventListener;
import org.hibernate.event.spi.MergeContext;
import org.hibernate.event.spi.MergeEvent;
import org.hibernate.event.spi.MergeEventListener;
import org.hibernate.event.spi.PersistContext;
import org.hibernate.event.spi.PersistEvent;
import org.hibernate.event.spi.PersistEventListener;
import org.hibernate.event.spi.PostLoadEvent;
import org.hibernate.event.spi.PostLoadEventListener;
import org.hibernate.event.spi.PreFlushEvent;
import org.hibernate.event.spi.PreFlushEventListener;
import org.hibernate.event.spi.RefreshContext;
import org.hibernate.event.spi.RefreshEvent;
import org.hibernate.event.spi.RefreshEventListener;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.graph.spi.RootGraphImplementor;
import org.hibernate.internal.find.FindByKeyOperation;
import org.hibernate.internal.find.Helper;
import org.hibernate.internal.find.StatefulFindByKeyOperation;
import org.hibernate.internal.find.StatefulFindMultipleByKeyOperation;
import org.hibernate.internal.find.StatefulGetReferenceOperation;
import org.hibernate.internal.find.StatefulLoadAccessContext;
import org.hibernate.internal.util.ExceptionHelper;
import org.hibernate.internal.util.OptionsHelper;
import org.hibernate.internal.util.collections.CollectionHelper;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.jpa.SpecHints;
import org.hibernate.jpa.internal.util.ConfigurationHelper;
import org.hibernate.jpa.internal.util.FlushModeTypeHelper;
import org.hibernate.jpa.internal.util.LockModeTypeHelper;
import org.hibernate.loader.internal.CacheLoadHelper;
import org.hibernate.loader.internal.IdentifierLoadAccessImpl;
import org.hibernate.loader.internal.NaturalIdLoadAccessImpl;
import org.hibernate.loader.internal.SimpleNaturalIdLoadAccessImpl;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.procedure.ProcedureCall;
import org.hibernate.proxy.LazyInitializer;
import org.hibernate.query.UnknownSqlResultSetMappingException;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.sql.spi.NativeQueryImplementor;
import org.hibernate.resource.jdbc.spi.JdbcSessionOwner;
import org.hibernate.resource.transaction.spi.TransactionCoordinator;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorBuilder;
import org.hibernate.resource.transaction.spi.TransactionObserver;
import org.hibernate.resource.transaction.spi.TransactionStatus;
import org.hibernate.stat.SessionStatistics;
import org.hibernate.stat.internal.SessionStatisticsImpl;
import org.hibernate.type.descriptor.WrapperOptions;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.io.Serializable;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static java.lang.Boolean.parseBoolean;
import static java.lang.Integer.parseInt;
import static java.lang.System.currentTimeMillis;
import static org.hibernate.CacheMode.fromJpaModes;
import static org.hibernate.cfg.AvailableSettings.CRITERIA_COPY_TREE;
import static org.hibernate.cfg.AvailableSettings.DEFAULT_BATCH_FETCH_SIZE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_LOCK_SCOPE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_LOCK_TIMEOUT;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_SHARED_CACHE_RETRIEVE_MODE;
import static org.hibernate.cfg.AvailableSettings.JAKARTA_SHARED_CACHE_STORE_MODE;
import static org.hibernate.cfg.AvailableSettings.JPA_LOCK_SCOPE;
import static org.hibernate.cfg.AvailableSettings.JPA_LOCK_TIMEOUT;
import static org.hibernate.cfg.AvailableSettings.JPA_SHARED_CACHE_RETRIEVE_MODE;
import static org.hibernate.cfg.AvailableSettings.JPA_SHARED_CACHE_STORE_MODE;
import static org.hibernate.cfg.AvailableSettings.STATEMENT_BATCH_SIZE;
import static org.hibernate.cfg.AvailableSettings.USE_SUBSELECT_FETCH;
import static org.hibernate.engine.internal.ManagedTypeHelper.asPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.ManagedTypeHelper.isPersistentAttributeInterceptable;
import static org.hibernate.event.spi.LoadEventListener.IMMEDIATE_LOAD;
import static org.hibernate.event.spi.LoadEventListener.INTERNAL_LOAD_EAGER;
import static org.hibernate.event.spi.LoadEventListener.INTERNAL_LOAD_LAZY;
import static org.hibernate.event.spi.LoadEventListener.INTERNAL_LOAD_NULLABLE;
import static org.hibernate.internal.LockOptionsHelper.applyPropertiesToLockOptions;
import static org.hibernate.internal.LegacySessionLogging.LEGACY_SESSION_LOGGER;
import static org.hibernate.jpa.HibernateHints.HINT_BATCH_FETCH_SIZE;
import static org.hibernate.jpa.HibernateHints.HINT_ENABLE_SUBSELECT_FETCH;
import static org.hibernate.jpa.HibernateHints.HINT_FETCH_PROFILE;
import static org.hibernate.jpa.HibernateHints.HINT_FLUSH_MODE;
import static org.hibernate.jpa.HibernateHints.HINT_JDBC_BATCH_SIZE;
import static org.hibernate.jpa.HibernateHints.HINT_READ_ONLY;
import static org.hibernate.jpa.LegacySpecHints.HINT_JAVAEE_FETCH_GRAPH;
import static org.hibernate.jpa.LegacySpecHints.HINT_JAVAEE_LOAD_GRAPH;
import static org.hibernate.jpa.SpecHints.HINT_SPEC_FETCH_GRAPH;
import static org.hibernate.jpa.SpecHints.HINT_SPEC_LOAD_GRAPH;
import static org.hibernate.jpa.internal.util.CacheModeHelper.interpretCacheMode;
import static org.hibernate.jpa.internal.util.ConfigurationHelper.getBoolean;
import static org.hibernate.jpa.internal.util.FlushModeTypeHelper.getFlushModeType;
import static org.hibernate.pretty.MessageHelper.infoString;
import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;
import static org.hibernate.event.internal.RemoveLogging.REMOVE_LOGGER;
import static org.hibernate.internal.SessionLogging.SESSION_LOGGER;
import static org.hibernate.internal.SessionSerializationLogging.SESSION_SERIALIZATION_LOGGER;
import static org.hibernate.internal.SessionTransactionLogging.SESSION_TRANSACTION_LOGGER;
import static org.hibernate.proxy.ProxyLogging.PROXY_LOGGER;

/**
 * Concrete implementation of the {@link Session} API.
 * <p>
 * Exposes two interfaces:
 * <ul>
 * <li>{@link Session} to the application, and
 * <li>{@link SessionImplementor} and {@link EventSource} (both SPI interfaces) to other subsystems.
 * </ul>
 * <p>
 * This class is not thread-safe.
 *
 * @implNote The {@code SessionImpl} does not directly perform operations against the database or second-level cache.
 * Instead, it is an {@link org.hibernate.event.spi.EventSource}, raising events which are processed by various
 * implementations of the listener interfaces defined by {@link org.hibernate.event.spi}. These listeners typically
 * place {@link org.hibernate.action.internal.EntityAction} instances on the {@link ActionQueue} associated with the
 * session, and such actions are executed asynchronously when the session is {@linkplain #flush flushed}. The
 * motivation behind this architecture is two-fold: first, it enables customization by sophisticated extensions to
 * Hibernate ORM, and, second, it enables the transactional write-behind semantics of a stateful session. The stateful
 * session holds its state in an instance of {@code StatefulPersistenceContext}, which we may view as the first-level
 * cache associated with the session.
 *
 * @author Gavin King
 * @author Steve Ebersole
 * @author Brett Meyer
 * @author Chris Cranford
 * @author Sanne Grinovero
 */
// Extended by Hibernate Reactive
public class SessionImpl
		extends AbstractSharedSessionContract
		implements Serializable, SharedSessionContractImplementor, JdbcSessionOwner, SessionImplementor, EventSource,
				TransactionCoordinatorBuilder.Options, WrapperOptions, StatefulLoadAccessContext {

	@Nonnull
	private transient ActionQueue actionQueue;
	@Nonnull
	private transient EventListenerGroups eventListenerGroups;
	@Nonnull
	private transient PersistenceContext persistenceContext;

	@Nonnull
	private transient LoadQueryInfluencers loadQueryInfluencers;

	@SuppressWarnings("removal")
	@Nullable
	private LockOptions lockOptions;

	@Nonnull
	private FlushMode flushMode;

	private final boolean autoClear;
	private final boolean autoClose;

	private final boolean identifierRollbackEnabled;

	@Nullable
	private transient LoadEvent loadEvent; //cached LoadEvent instance
	@Nullable
	private transient PostLoadEvent postLoadEvent; //cached PostLoadEvent instance

	private transient TransactionObserver transactionObserver;

	public SessionImpl(SessionFactoryImpl factory, StatefulOptions options) {
		super( factory, options );

		final var sessionOpenEvent = getEventMonitor().beginSessionOpenEvent();
		try {
			persistenceContext = createPersistenceContext( options );
			actionQueue = createActionQueue();
			eventListenerGroups = factory.getEventListenerGroups();

			autoClear = options.shouldAutoClear();
			autoClose = options.shouldAutoClose();

			identifierRollbackEnabled = options.isIdentifierRollbackEnabled();

			setUpTransactionCompletionProcesses( options, actionQueue, this );

			loadQueryInfluencers = new LoadQueryInfluencers( factory, options );

			// NOTE: pulse() already handles auto-join-ability correctly
			getTransactionCoordinator().pulse();

			flushMode = getInitialFlushMode( options );

			setUpMultitenancy( factory, loadQueryInfluencers );

			final var statistics = factory.getStatistics();
			if ( statistics.isStatisticsEnabled() ) {
				statistics.openSession();
			}

			if ( SESSION_LOGGER.isTraceEnabled() ) {
				SESSION_LOGGER.sessionOpened( getSessionIdentifier(), currentTimeMillis() );
			}
		}
		finally {
			getEventMonitor().completeSessionOpenEvent( sessionOpenEvent, this );
		}
	}

	@SuppressWarnings("removal")
	private static void setUpTransactionCompletionProcesses(
			SessionCreationOptions options,
			ActionQueue actionQueue,
			SessionImpl childSession) {
		if ( options instanceof SharedSessionCreationOptions sharedOptions
				&& sharedOptions.isTransactionCoordinatorShared() ) {
			final var callbacks = sharedOptions.getTransactionCompletionCallbacks();
			if ( callbacks != null ) {
				actionQueue.setTransactionCompletionCallbacks( callbacks, true );
//				// register a callback with the child session to propagate auto flushing
//				callbacks.registerCallback( session -> {
//					// NOTE: `session` here is the parent
//					assert session != childSession;
//					if ( !childSession.isClosed() && childSession.getHibernateFlushMode() != FlushMode.MANUAL ) {
//						childSession.triggerChildAutoFlush();
//					}
//				} );
			}
		}
	}

	@Nonnull
	private FlushMode getInitialFlushMode(SessionCreationOptions options) {
		final var initialSessionFlushMode = options.getInitialSessionFlushMode();
		if ( initialSessionFlushMode != null ) {
			return initialSessionFlushMode;
		}
		else {
			return properties() == null
					? getSessionFactoryOptions().getInitialSessionFlushMode()
					: ConfigurationHelper.getFlushMode( properties().get( HINT_FLUSH_MODE ), FlushMode.AUTO );
		}
	}

	protected PersistenceContext createPersistenceContext(SessionCreationOptions options) {
		final var persistenceContext = PersistenceContexts.createPersistenceContext( this );
		persistenceContext.setDefaultReadOnly( options.isReadOnly() );
		return persistenceContext;
	}

	protected ActionQueue createActionQueue() {
		return getFactory().getActionQueueFactory().buildActionQueue( this );
	}

	@Override
	@SuppressWarnings("removal")
	public LockOptions getDefaultLockOptions() {
		return getLockOptionsForRead();
	}

	@SuppressWarnings("removal")
	private LockOptions getLockOptionsForRead() {
		return lockOptions == null
				? getSessionFactoryOptions().getDefaultLockOptions()
				: lockOptions;
	}

	@SuppressWarnings("removal")
	private LockOptions getLockOptionsForWrite() {
		if ( lockOptions == null ) {
			lockOptions = new LockOptions();
		}
		return lockOptions;
	}

//	protected void applyQuerySettingsAndHints(Query query) {
//		final Object queryTimeout = getHintedQueryTimeout();
//		if ( queryTimeout != null ) {
//			query.setTimeout( Timeouts.fromHintTimeout( queryTimeout ) );
//		}
//
//		if ( query instanceof SelectionQuery<?> selectionQuery ) {
//			final var lockOptionsForRead = getLockOptionsForRead();
//			if ( lockOptionsForRead.getLockMode() != LockMode.NONE ) {
//				selectionQuery.setLockMode( getLockMode( lockOptionsForRead.getLockMode() ) );
//			}
//
//			final Object lockTimeout = getHintedLockTimeout();
//			if ( lockTimeout != null ) {
//				selectionQuery.setLockTimeout( Timeouts.fromHintTimeout( lockTimeout ) );
//
//			}
//		}
//	}

	@Override
	public void clear() {
		checkOpen();

		// Do not call checkTransactionSynchStatus() here -- if a delayed
		// afterCompletion exists, it can cause an infinite loop.
		pulseTransactionCoordinator();

		try {
			internalClear();
		}
		catch (RuntimeException e) {
			throw getExceptionConverter().convert( e );
		}
	}

	private void internalClear() {
		persistenceContext.clear();
		actionQueue.clear();
		eventListenerGroups.eventListenerGroup_CLEAR
				.fireLazyEventOnEachListener( this::createClearEvent, ClearEventListener::onClear );
	}

	private ClearEvent createClearEvent() {
		return new ClearEvent( this );
	}

	@Override
	public void close() {
		checkSessionReentrancy();
		if ( isClosed() ) {
			if ( getSessionFactoryOptions().getJpaCompliance().isJpaClosedComplianceEnabled() ) {
				throw new IllegalStateException( "EntityManager was already closed" );
			}
			SESSION_LOGGER.sessionAlreadyClosed();
		}
		else {
			final var preCloseException = getFactory().preClose( this );
			try {
				closeWithoutOpenChecks();
			}
			catch (RuntimeException e) {
				if ( preCloseException != null ) {
					e.addSuppressed( preCloseException );
				}
				throw e;
			}
			if ( preCloseException != null ) {
				throw preCloseException;
			}
		}
	}

	public void closeWithoutOpenChecks() {
		if ( SESSION_LOGGER.isTraceEnabled() ) {
			SESSION_LOGGER.closingSession( getSessionIdentifier() );
		}

		final var eventMonitor = getEventMonitor();
		final var sessionClosedEvent = eventMonitor.beginSessionClosedEvent();
		try {
			if ( isJpaBootstrap() ) {
				// Original HEM close behavior
				checkSessionFactoryOpen();
				checkOpenOrWaitingForAutoClose();
				// Abandon batches at logical close, even when physical close is deferred.
				abandonOpenBatches();
				if ( !isTransactionInProgressAndNotMarkedForRollback() ) {
					super.close();
				}
				else {
					// In the JPA bootstrap, if the session is closed
					// before the transaction commits, we just mark the
					// session as closed and set waitingForAutoClose.
					// This method will be called a second time from
					// afterTransactionCompletion when the transaction
					// commits, and the session will be closed for real.
					prepareForAutoClose();
				}
			}
			else {
				// Regular Hibernate behavior
				super.close();
			}
		}
		finally {
			// E.g. When we are in the JTA context, the session can get closed while the
			// transaction is still active and JTA will call the AfterCompletion itself.
			// Also, some JTA environments close the Session through a Synchronization that is executed before ours.
			// Hence, we don't want to clear out the action queue callbacks at this point:
			if ( !isJtaTransactionCompletionProcessing()
					&& actionQueue.hasAfterTransactionActions() ) {
				SESSION_LOGGER.checkingForBulkCleanupAtSessionClose();
				actionQueue.executePendingBulkOperationCleanUpActions();
			}
			final var statistics = getSessionFactory().getStatistics();
			if ( statistics.isStatisticsEnabled() ) {
				statistics.closeSession();
			}
			eventMonitor.completeSessionClosedEvent( sessionClosedEvent, this );
		}
	}

	private boolean isJpaBootstrap() {
		return getSessionFactoryOptions().isJpaBootstrap();
	}

	private boolean isTransactionInProgressAndNotMarkedForRollback() {
		return isOpenOrWaitingForAutoClose()
			&& isTransactionActiveAndNotMarkedForRollback();
	}

	private boolean isTransactionActiveAndNotMarkedForRollback() {
		final var transactionCoordinator = getTransactionCoordinator();
		return transactionCoordinator.isJoined()
			&& transactionCoordinator.getTransactionDriverControl().isActiveAndNoMarkedForRollback();
	}

	private boolean isJtaTransactionCompletionProcessing() {
		final var transactionCoordinator = getTransactionCoordinator();
		return transactionCoordinator.getTransactionCoordinatorBuilder().isJta()
			// Our Synchronization has been registered
				&& transactionCoordinator.isJoined()
			// Any transaction status other than NOT_ACTIVE indicates that the synchronizations are still running
				&& transactionCoordinator.getTransactionDriverControl().getStatus() != TransactionStatus.NOT_ACTIVE;
	}

	@Override
	protected void checkBeforeClosingJdbcCoordinator() {
		// In a JTA environment the Session is usually closed through a Synchronization, that is invoked before ours,
		// so only check for pending actions if we're not in a JTA transaction completion processing state
		if ( !isJtaTransactionCompletionProcessing() ) {
			final var actionQueue = getActionQueue();
			if ( actionQueue.hasBeforeTransactionActions() || actionQueue.hasAfterTransactionActions() ) {
				SESSION_LOGGER.closingJdbcCoordinatorWithPendingTransactionActions();
			}
		}
	}

	@Override
	public boolean isAutoCloseSessionEnabled() {
		return autoClose;
	}

	@Override
	public boolean isIdentifierRollbackEnabled() {
		return identifierRollbackEnabled;
	}

	@Override
	public boolean isOpen() {
		checkSessionReentrancy();
		checkSessionFactoryOpen();
		checkTransactionSyncStatus();
		try {
			return !isClosed();
		}
		catch (HibernateException he) {
			throw getExceptionConverter().convert( he );
		}
	}

	protected void checkSessionFactoryOpen() {
		if ( !getFactory().isOpen() ) {
			SESSION_LOGGER.forcingSessionCloseAfterSessionFactoryClosure();
			setClosed();
		}
	}

	private void managedFlush() {
		if ( !isOpenOrWaitingForAutoClose() ) {
			validateBeforeCompletion();
			LEGACY_SESSION_LOGGER.skippingAutoFlushSessionClosed();
		}
		else {
			LEGACY_SESSION_LOGGER.automaticallyFlushingSession();
			fireFlush();
		}
	}

	public boolean shouldAutoClose() {
		if ( waitingForAutoClose ) {
			return true;
		}
		else if ( isClosed() ) {
			return false;
		}
		else {
			// JPA requires PersistentUnitTransactionType.JTA,
			// for this, but we do not assert that here:
			return isAutoCloseSessionEnabled();
			//  && getTransactionCoordinator().getTransactionCoordinatorBuilder().isJta();
		}
	}

	private void managedClose() {
		SESSION_LOGGER.automaticallyClosingSession();
		closeWithoutOpenChecks();
	}

	@Override
	public void afterOperation(boolean success) {
		if ( !isTransactionInProgress() && !isDelayAfterTransaction() ) {
			getJdbcCoordinator().afterTransaction();
		}
	}

	@Override
	public void addEventListeners(@Nonnull SessionEventListener... listeners) {
		checkSessionReentrancy();
		getEventListenerManager().addListener( listeners );
	}

	/**
	 * clear all the internal collections, just
	 * to help the garbage collector, does not
	 * clear anything that is needed during the
	 * afterTransactionCompletion() phase
	 */
	@Override
	protected void cleanupOnClose() {
		persistenceContext.clear();
	}

	@Override
	public LockMode getCurrentLockMode(Object object) {
		checkOpen();
		checkTransactionSyncStatus();
		if ( object == null ) {
			throw new NullPointerException( "null object passed to getCurrentLockMode()" );
		}

		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			object = lazyInitializer.getImplementation( this );
			if ( object == null ) {
				return LockMode.NONE;
			}
		}

		final var entry = getEntityEntry( object );
		if ( entry.getStatus().isDeletedOrGone() ) {
			throw new ObjectDeletedException( "Given entity was removed", entry.getId(),
					entry.getPersister().getEntityName() );
		}
		else {
			return entry.getLockMode();
		}
	}

	@Override
	public Object getEntityUsingInterceptor(@Nonnull EntityKey key) {
		checkOpenOrWaitingForAutoClose();
		// todo : should this get moved to PersistentContext?
		// logically, is PersistentContext the "thing" to which an interceptor gets attached?
		final Object result = persistenceContext.getEntity( key );
		if ( result == null ) {
			final Object newObject = callInterceptorCallback(
					() -> getInterceptor().getEntity( key.getEntityName(), key.getIdentifier() ) );
			if ( newObject != null ) {
				lock( newObject, LockMode.NONE );
			}
			return newObject;
		}
		else {
			return result;
		}
	}

	protected void checkNoUnresolvedActionsBeforeOperation() {
		if ( persistenceContext.getCascadeLevel() == 0 && actionQueue.hasUnresolvedEntityInsertActions() ) {
			throw new IllegalStateException( "There are delayed insert actions before operation as cascade level 0." );
		}
	}

	protected void checkNoUnresolvedActionsAfterOperation() {
		if ( persistenceContext.getCascadeLevel() == 0 ) {
			actionQueue.checkNoUnresolvedActionsAfterOperation();
		}
		delayedAfterCompletion();
	}

	@Override
	public void delayedAfterCompletion() {
		super.delayedAfterCompletion();
	}

	@Override
	public void pulseTransactionCoordinator() {
		super.pulseTransactionCoordinator();
	}

	@Override
	public void checkOpenOrWaitingForAutoClose() {
		checkSessionReentrancy();
		if ( !waitingForAutoClose ) {
			checkOpen();
		}
	}

	// lock() operations ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	@SuppressWarnings("removal")
	public void lock(@Nonnull String entityName, @Nonnull Object object, @Nonnull LockOptions lockOptions) {
		fireLock( new LockEvent( entityName, object, lockOptions, this ) );
	}

	@Override
	@SuppressWarnings("removal")
	public void lock(@Nonnull Object object, @Nonnull LockMode lockMode) {
		final var lockOptions = copySessionLockOptions();
		lockOptions.setLockMode( lockMode );
		fireLock( new LockEvent( object, lockOptions, this ) );
	}

	@Override
	public void lock(@Nonnull Object object, @Nonnull LockMode lockMode, @Nullable LockOption... lockOptions) {
		lock( object, buildLockOptions( lockMode, lockOptions ) );
	}

	private void lock(@Nonnull Object object, @Nonnull LockOptions lockOptions) {
		fireLock( new LockEvent( object, lockOptions, this ) );
	}

	private void fireLock(final LockEvent lockEvent) {
		checkOpen();
		try {
			pulseTransactionCoordinator();
			if ( isJpaBootstrap() ) {
				checkTransactionNeededForUpdateOperation();
			}
			else {
				checkTransactionNeededForLock( lockEvent.getLockMode() );
			}
			eventListenerGroups.eventListenerGroup_LOCK
					.fireEventOnEachListener( lockEvent,
							LockEventListener::onLock );
		}
		catch ( RuntimeException e ) {
			convertIfJpaBootstrap( e, lockEvent.getLockOptions() );
		}
		finally {
			delayedAfterCompletion();
		}
	}

	private void convertIfJpaBootstrap(
			RuntimeException exception,
			@SuppressWarnings("removal")
			LockOptions lockOptions) {
		if ( !isJpaBootstrap() && exception instanceof HibernateException ) {
			throw exception;
		}
		else if ( exception instanceof MappingException ) {
			// I believe this is now obsolete everywhere we do it,
			// but we do it everywhere else, so let's do it here
			throw getExceptionConverter()
					.convert( new IllegalArgumentException( exception.getMessage(), exception ) );
		}
		else {
			throw getExceptionConverter().convert( exception, lockOptions );
		}
	}

	// persist() operations ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public void persist(String entityName, Object object) {
		checkOpen();
		firePersist( new PersistEvent( entityName, object, this ) );
	}

	@Override
	public void persist(@Nonnull Object object) {
		checkOpen();
		firePersist( new PersistEvent( null, object, this ) );
	}

	@Override
	public void persist(@Nonnull String entityName, @Nonnull Object object, @Nonnull PersistContext copiedAlready) {
		checkOpenOrWaitingForAutoClose();
		firePersist( copiedAlready, new PersistEvent( entityName, object, this ) );
	}

	private void firePersist(final PersistEvent persistEvent) {
		Throwable originalException = null;
		try {
			checkNotReadOnly();
			checkTransactionSyncStatus();
			checkNoUnresolvedActionsBeforeOperation();

			eventListenerGroups.eventListenerGroup_PERSIST
					.fireEventOnEachListener( persistEvent,
							PersistEventListener::onPersist );
		}
		catch (MappingException e) {
			originalException = getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch (RuntimeException e) {
			originalException = getExceptionConverter().convert( e );
		}
		catch (Throwable t1) {
			originalException = t1;
		}
		finally {
			Throwable suppressed = null;
			try {
				checkNoUnresolvedActionsAfterOperation();
			}
			catch (RuntimeException e) {
				suppressed = getExceptionConverter().convert( e );
			}
			catch (Throwable t2) {
				suppressed = t2;
			}
			if ( suppressed != null ) {
				if ( originalException == null ) {
					originalException = suppressed;
				}
				else {
					originalException.addSuppressed( suppressed );
				}
			}
		}
		if ( originalException != null ) {
			ExceptionHelper.rethrow( originalException );
		}
	}

	private void firePersist(final PersistContext copiedAlready, final PersistEvent persistEvent) {
		try {
			pulseTransactionCoordinator();
			//Uses a capturing lambda in this case as we need to carry the additional Map parameter:
			eventListenerGroups.eventListenerGroup_PERSIST
					.fireEventOnEachListener( persistEvent, copiedAlready,
							PersistEventListener::onPersist );
		}
		catch ( MappingException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage() ) ) ;
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
		finally {
			delayedAfterCompletion();
		}
	}


	// persistOnFlush() operations ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public void persistOnFlush(@Nonnull String entityName, @Nonnull Object object, @Nonnull PersistContext copiedAlready) {
		checkOpenOrWaitingForAutoClose();
		pulseTransactionCoordinator();
		final var persistEvent = new PersistEvent( entityName, object, this );
		eventListenerGroups.eventListenerGroup_PERSIST_ONFLUSH
				.fireEventOnEachListener( persistEvent, copiedAlready,
						PersistEventListener::onPersist );
		delayedAfterCompletion();
	}

	// merge() operations ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override @SuppressWarnings("unchecked")
	@Nonnull
	public <T> T merge(@Nonnull String entityName, @Nonnull T object) {
		checkOpen();
		return (T) fireMerge( new MergeEvent( entityName, object, this ) );
	}

	@Override
	@Nonnull
	public <T> T merge(@Nonnull T object, @Nonnull EntityGraph<? super T> loadGraph) {
		final var effectiveEntityGraph = loadQueryInfluencers.getEffectiveEntityGraph();
		try {
			effectiveEntityGraph.applyGraph( (RootGraphImplementor<?>) loadGraph, GraphSemantic.LOAD );
			return merge( object );
		}
		finally {
			effectiveEntityGraph.clear();
		}
	}

	@Override @SuppressWarnings("unchecked")
	@Nonnull
	public <T> T merge(@Nonnull T object) {
		checkOpen();
		return (T) fireMerge( new MergeEvent( null, object, this ));
	}

	@Override
	public void merge(@Nonnull String entityName, @Nonnull Object object, @Nonnull MergeContext copiedAlready) {
		checkOpenOrWaitingForAutoClose();
		fireMerge( copiedAlready, new MergeEvent( entityName, object, this ) );
	}

	private Object fireMerge(final MergeEvent mergeEvent) {
		try {
			checkNotReadOnly();
			checkTransactionSyncStatus();
			checkNoUnresolvedActionsBeforeOperation();
			eventListenerGroups.eventListenerGroup_MERGE
					.fireEventOnEachListener( mergeEvent,
							MergeEventListener::onMerge );
			checkNoUnresolvedActionsAfterOperation();
		}
		catch ( ObjectDeletedException sse ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( sse ) );
		}
		catch ( MappingException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			//including HibernateException
			throw getExceptionConverter().convert( e );
		}

		return mergeEvent.getResult();
	}

	private void fireMerge(final MergeContext mergeContext, final MergeEvent mergeEvent) {
		try {
			pulseTransactionCoordinator();
			eventListenerGroups.eventListenerGroup_MERGE
					.fireEventOnEachListener( mergeEvent, mergeContext,
							MergeEventListener::onMerge );
		}
		catch ( ObjectDeletedException sse ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( sse ) );
		}
		catch ( MappingException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			//including HibernateException
			throw getExceptionConverter().convert( e );
		}
		finally {
			delayedAfterCompletion();
		}
	}


	// delete() operations ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public void delete(@Nonnull String entityName, @Nonnull Object object, boolean isCascadeDeleteEnabled, @Nonnull DeleteContext transientEntities) {
		checkOpenOrWaitingForAutoClose();
		final boolean removingOrphanBeforeUpdates = persistenceContext.isRemovingOrphanBeforeUpdates();
		final boolean traceEnabled = REMOVE_LOGGER.isTraceEnabled();
		if ( traceEnabled && removingOrphanBeforeUpdates ) {
			logRemoveOrphanBeforeUpdates( "before continuing", entityName, object );
		}
		fireDelete(
				new DeleteEvent( entityName, object, isCascadeDeleteEnabled, removingOrphanBeforeUpdates, this ),
				transientEntities
		);
		if ( traceEnabled && removingOrphanBeforeUpdates ) {
			logRemoveOrphanBeforeUpdates( "after continuing", entityName, object );
		}
	}

	@Override
	public void removeOrphanBeforeUpdates(@Nonnull String entityName, @Nonnull Object child) {
		// TODO: The removeOrphan concept is a temporary "hack" for HHH-6484.
		//       This should be removed once action/task ordering is improved.
		logRemoveOrphanBeforeUpdates( "begin", entityName, child );
		persistenceContext.beginRemoveOrphanBeforeUpdates();
		try {
			checkOpenOrWaitingForAutoClose();
			fireDelete( new DeleteEvent( entityName, child, false, true, this ) );
		}
		finally {
			persistenceContext.endRemoveOrphanBeforeUpdates();
			logRemoveOrphanBeforeUpdates( "end", entityName, child );
		}
	}

	private void logRemoveOrphanBeforeUpdates(String timing, String entityName, Object entity) {
		if ( REMOVE_LOGGER.isTraceEnabled() ) {
			final var entityEntry = persistenceContext.getEntry( entity );
			REMOVE_LOGGER.orphanRemovalBeforeUpdates( timing,
					entityEntry == null ? entityName : infoString( entityName, entityEntry.getId() ) );
		}
	}

	private void fireDelete(final DeleteEvent deleteEvent) {
		try {
			checkNotReadOnly();
			pulseTransactionCoordinator();
			eventListenerGroups.eventListenerGroup_DELETE
					.fireEventOnEachListener( deleteEvent,
							DeleteEventListener::onDelete );
		}
		catch ( ObjectDeletedException sse ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( sse ) );
		}
		catch ( MappingException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			//including HibernateException
			throw getExceptionConverter().convert( e );
		}
		finally {
			delayedAfterCompletion();
		}
	}

	private void fireDelete(final DeleteEvent deleteEvent, final DeleteContext transientEntities) {
		try {
			pulseTransactionCoordinator();
			eventListenerGroups.eventListenerGroup_DELETE
					.fireEventOnEachListener( deleteEvent, transientEntities,
							DeleteEventListener::onDelete );
		}
		catch ( ObjectDeletedException sse ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( sse ) );
		}
		catch ( MappingException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			//including HibernateException
			throw getExceptionConverter().convert( e );
		}
		finally {
			delayedAfterCompletion();
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// find()/get()/load() operations

	<E> List<E> findMultiple(
			@Nonnull EntityPersister entityDescriptor,
			@Nullable GraphSemantic graphSemantic,
			@Nullable RootGraphImplementor<E> rootGraph,
			@Nonnull List<?> keys,
			@Nullable FindOption... options) {
		try {
			final var operation = new StatefulFindMultipleByKeyOperation<E>(
					entityDescriptor,
					this,
					lockOptions,
					getCacheMode(),
					isDefaultReadOnly(),
					getFactory(),
					options
			);
			return operation.performFind( keys, graphSemantic, rootGraph );
		}
		finally {
			afterOperation( true ); // success value doesn't matter
		}
	}

	@Override
	public void load(@Nonnull Object object, @Nonnull Object id) {
		fireLoad( new LoadEvent( id, object, this, getReadOnlyFromLoadQueryInfluencers() ), LoadEventListener.RELOAD );
	}

	/**
	 * Load the data for the object with the specified id into a newly created object.
	 * This is only called when lazily initializing a proxy.
	 * Do NOT return a proxy.
	 */
	@Override
	public Object immediateLoad(@Nonnull String entityName, @Nonnull Object id) {
		if ( PROXY_LOGGER.isDebugEnabled() ) {
			final var persister = requireEntityPersister( entityName );
			PROXY_LOGGER.initializingProxy( infoString( persister, id, getFactory() ) );
		}
		final var event = makeLoadEvent( entityName, id, getReadOnlyFromLoadQueryInfluencers(), true );
		fireLoadNoChecks( event, IMMEDIATE_LOAD );
		final Object result = event.getResult();
		releaseLoadEvent( event );
		final var lazyInitializer = extractLazyInitializer( result );
		return lazyInitializer != null ? lazyInitializer.getImplementation() : result;
	}

	@Override
	public Object internalLoad(@Nonnull String entityName, @Nonnull Object id, boolean eager, boolean nullable) {
		final var type = internalLoadType( eager, nullable );
		final var effectiveEntityGraph = loadQueryInfluencers.getEffectiveEntityGraph();
		final var semantic = effectiveEntityGraph.getSemantic();
		final var graph = effectiveEntityGraph.getGraph();
		boolean clearedEffectiveGraph;
		if ( semantic == null
				|| graph != null && graph.appliesTo( getFactory().getJpaMetamodel().entity( entityName ) ) ) {
			clearedEffectiveGraph = false;
		}
		else {
			SESSION_LOGGER.clearingEffectiveEntityGraph();
			clearedEffectiveGraph = true;
			effectiveEntityGraph.clear();
		}
		try {
			final var event = makeLoadEvent( entityName, id, getReadOnlyFromLoadQueryInfluencers(), true );
			fireLoadNoChecks( event, type );
			final Object result = event.getResult();
			if ( !nullable ) {
				UnresolvableObjectException.throwIfNull( result, id, entityName );
			}
			releaseLoadEvent( event );
			return result;
		}
		finally {
			if ( clearedEffectiveGraph ) {
				effectiveEntityGraph.applyGraph( graph, semantic );
			}
		}
	}

	protected static LoadType internalLoadType(boolean eager, boolean nullable) {
		if ( nullable ) {
			return INTERNAL_LOAD_NULLABLE;
		}
		else {
			return eager ? INTERNAL_LOAD_EAGER : INTERNAL_LOAD_LAZY;
		}
	}

	@Override
	public Object loadFromSecondLevelCache(
			@Nonnull EntityPersister persister,
			@Nonnull EntityKey entityKey,
			@Nullable Object instanceToLoad,
			@Nonnull LockMode lockMode) {
		final Object entity =
				CacheLoadHelper.loadFromSecondLevelCache( this, instanceToLoad, lockMode, persister, entityKey );
		if ( entity != null ) {
			final Object id = entityKey.getIdentifierValue();
			final var loadContexts = persistenceContext.hasLoadContext() ? persistenceContext.getLoadContexts() : null;
			if ( loadContexts != null && loadContexts.hasDeferredCollectionAssignments() && !loadContexts.isLoadingFinished() ) {
				loadContexts.registerCachedPostLoad( () -> postLoadCachedEntity( persister, id, entity ) );
			}
			else {
				postLoadCachedEntity( persister, id, entity );
			}
		}
		return entity;
	}

	private void postLoadCachedEntity(EntityPersister persister, Object id, Object entity) {
		final var postLoadEvent = makePostLoadEvent( persister, id, entity );
		eventListenerGroups.eventListenerGroup_POST_LOAD
				.fireEventOnEachListener( postLoadEvent, PostLoadEventListener::onPostLoad );
		releasePostLoadEvent( postLoadEvent );
	}

	/**
	 * Helper to avoid creating many new instances of {@link PostLoadEvent}.
	 * It's an allocation hot spot.
	 */
	// Hibernate Reactive may need to use this
	protected PostLoadEvent makePostLoadEvent(EntityPersister persister, Object id, Object entity) {
		final var event = postLoadEvent;
		if ( event == null ) {
			return new PostLoadEvent( id, persister, entity, this );
		}
		else {
			postLoadEvent = null;
			event.setId( id );
			event.setPersister( persister );
			event.setEntity( entity );
			return event;
		}
	}

	/**
	 * Helper to avoid creating many new instances of {@link LoadEvent}.
	 * It's an allocation hot spot.
	 */
	// Hibernate Reactive may need to use this
	protected LoadEvent makeLoadEvent(
			String entityName,
			Object id,
			Boolean readOnly,
			@SuppressWarnings("removal")
			LockOptions lockOptions) {
		final var event = loadEvent;
		if ( event == null ) {
			return new LoadEvent( id, entityName, lockOptions, this, readOnly );
		}
		else {
			loadEvent = null;
			event.setEntityClassName( entityName );
			event.setEntityId( id );
			event.setInstanceToLoad( null );
			event.setReadOnly( readOnly );
			event.setLockOptions( lockOptions );
			event.setAssociationFetch( false );
			event.validate();
			return event;
		}
	}

	/**
	 * Helper to avoid creating many new instances of {@link LoadEvent}.
	 * It's an allocation hot spot.
	 */
	// Hibernate Reactive may need to use this
	protected LoadEvent makeLoadEvent(String entityName, Object id, Boolean readOnly, boolean isAssociationFetch) {
		final var event = loadEvent;
		if ( event == null ) {
			return new LoadEvent( id, entityName, isAssociationFetch, this, readOnly );
		}
		else {
			loadEvent = null;
			event.setEntityClassName( entityName );
			event.setEntityId( id );
			event.setInstanceToLoad( null );
			event.setReadOnly( readOnly );
			event.setLockOptions( LockMode.NONE.toLockOptions() );
			event.setAssociationFetch( isAssociationFetch );
			return event;
		}
	}

	// Hibernate Reactive may need to use this
	protected void releasePostLoadEvent(PostLoadEvent event) {
		if ( postLoadEvent == null ) {
			event.setEntity( null );
			event.setId( null );
			event.setPersister( null );
			postLoadEvent = event;
		}
	}

	// Hibernate Reactive may need to use this
	protected void releaseLoadEvent(LoadEvent event) {
		if ( loadEvent == null ) {
			event.setEntityClassName( null );
			event.setEntityId( null );
			event.setInstanceToLoad( null );
			event.setResult( null );
			event.setLockOptions( LockOptions.NONE );
			event.setReadOnly( null );
			loadEvent = event;
		}
	}

	@Override
	@SuppressWarnings("removal")
	@Nonnull
	public <T> IdentifierLoadAccessImpl<T> byId(@Nonnull String entityName) {
		return new IdentifierLoadAccessImpl<>( this, requireEntityPersister( entityName ) );
	}

	@Override
	@SuppressWarnings("removal")
	@Nonnull
	public <T> IdentifierLoadAccessImpl<T> byId(@Nonnull Class<T> entityClass) {
		return new IdentifierLoadAccessImpl<>( this, requireEntityPersisterForLoad( entityClass ) );
	}

	@Override
	@SuppressWarnings("removal")
	@Nonnull
	public <T> MultiIdentifierLoadAccess<T> byMultipleIds(@Nonnull Class<T> entityClass) {
		//noinspection deprecation
		return new MultiIdentifierLoadAccessImpl<>( this, requireEntityPersister( entityClass ) );
	}

	@Override
	@SuppressWarnings("removal")
	@Nonnull
	public <T> MultiIdentifierLoadAccess<T> byMultipleIds(@Nonnull String entityName) {
		//noinspection deprecation
		return new MultiIdentifierLoadAccessImpl<>( this, requireEntityPersister( entityName ) );
	}

	@Override
	@SuppressWarnings("deprecation")
	@Nonnull
	public <T> NaturalIdLoadAccess<T> byNaturalId(@Nonnull String entityName) {
		return new NaturalIdLoadAccessImpl<>( this, requireEntityPersister( entityName ) );
	}

	@Override
	@SuppressWarnings("deprecation")
	@Nonnull
	public <T> NaturalIdLoadAccess<T> byNaturalId(@Nonnull Class<T> entityClass) {
		return new NaturalIdLoadAccessImpl<>( this, requireEntityPersister( entityClass ) );
	}

	@Override
	@SuppressWarnings("deprecation")
	@Nonnull
	public <T> SimpleNaturalIdLoadAccess<T> bySimpleNaturalId(@Nonnull String entityName) {
		return new SimpleNaturalIdLoadAccessImpl<>( this, requireEntityPersister( entityName ) );
	}

	@Override
	@SuppressWarnings("deprecation")
	@Nonnull
	public <T> SimpleNaturalIdLoadAccess<T> bySimpleNaturalId(@Nonnull Class<T> entityClass) {
		return new SimpleNaturalIdLoadAccessImpl<>( this, requireEntityPersister( entityClass ) );
	}

	@Override
	@SuppressWarnings("deprecation")
	@Nonnull
	public <T> NaturalIdMultiLoadAccess<T> byMultipleNaturalId(@Nonnull Class<T> entityClass) {
		return new NaturalIdMultiLoadAccessStandard<>( requireEntityPersister( entityClass ), this );
	}

	@Override
	@SuppressWarnings("deprecation")
	@Nonnull
	public <T> NaturalIdMultiLoadAccess<T> byMultipleNaturalId(@Nonnull String entityName) {
		return new NaturalIdMultiLoadAccessStandard<>( requireEntityPersister( entityName ), this );
	}

	@Override
	public Object load(
			LoadType loadType,
			Object id, String entityName,
			@SuppressWarnings("removal")
			LockOptions lockOptions,
			Boolean readOnly) {
		boolean success = false;
		try {
			@SuppressWarnings("removal")
			final var event =
					makeLoadEvent( entityName, id, readOnly,
							lockOptions == null ? LockOptions.NONE : lockOptions );
			fireLoad( event, loadType );
			final Object result = event.getResult();
			releaseLoadEvent( event );
			if ( !loadType.isAllowNulls() && result == null ) {
				getSession().getFactory().getEntityNotFoundDelegate().handleEntityNotFound( entityName, id );
			}
			success = true;
			return result;
		}
		finally {
			// we might be called from outside transaction
			afterOperation( success );
		}
	}

	private void fireLoad(LoadEvent event, LoadType loadType) {
		checkOpenOrWaitingForAutoClose();
		fireLoadNoChecks( event, loadType );
		delayedAfterCompletion();
	}

	/**
	 * This version of {@link #load} is for use by internal methods only.
	 * It skips the session open check, transaction sync checks, and so on,
	 * which have been shown to be expensive (apparently they prevent these
	 * hot methods from being inlined).
	 */
	private void fireLoadNoChecks(final LoadEvent loadEvent, final LoadType loadType) {
		pulseTransactionCoordinator();
		eventListenerGroups.eventListenerGroup_LOAD
				.fireEventOnEachListener( loadEvent, loadType,
						LoadEventListener::onLoad );
	}


	// refresh() operations ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public void refresh(@Nonnull Object object) {
		fireRefresh( new RefreshEvent( object, this ) );
	}

	@Override
	public void refresh(@Nonnull String entityName, @Nonnull Object object, @Nonnull RefreshContext refreshedAlready) {
		fireRefresh( refreshedAlready, new RefreshEvent( entityName, object, this ) );
	}

	private void fireRefresh(final RefreshEvent refreshEvent) {
		checkOpen();
		try {
			pulseTransactionCoordinator();
			checkTransactionNeededForLock( refreshEvent.getLockMode() );
			eventListenerGroups.eventListenerGroup_REFRESH
					.fireEventOnEachListener( refreshEvent,
							RefreshEventListener::onRefresh );
		}
		catch ( RuntimeException e ) {
			convertIfJpaBootstrap( e, refreshEvent.getLockOptions() );
		}
		finally {
			delayedAfterCompletion();
		}
	}

	private void fireRefresh(final RefreshContext refreshedAlready, final RefreshEvent refreshEvent) {
		// called from cascades
		checkOpenOrWaitingForAutoClose();
		try {
			pulseTransactionCoordinator();
			eventListenerGroups.eventListenerGroup_REFRESH
					.fireEventOnEachListener( refreshEvent, refreshedAlready,
							RefreshEventListener::onRefresh );
		}
		finally {
			delayedAfterCompletion();
		}
	}

	@Override
	public boolean isManaged(Object entity) {
		try {
			final var lazyInitializer = extractLazyInitializer( entity );
			if ( lazyInitializer != null ) {
				//do not use proxiesByKey, since not all
				//proxies that point to this session's
				//instances are in that collection!
				if ( lazyInitializer.isUninitialized() ) {
					//if it is an uninitialized proxy, pointing
					//with this session, then when it is accessed,
					//the underlying instance will be "contained"
					return lazyInitializer.getSession() == this;
				}
				else {
					//if it is initialized, see if the underlying
					//instance is contained, since we need to
					//account for the fact that it might have been
					//evicted
					entity = lazyInitializer.getImplementation();
				}
			}
			// A session is considered to contain an entity only if the entity has
			// an entry in the session's persistence context and the entry reports
			// that the entity has not been removed
			final var entry = persistenceContext.getEntry( entity );
			return entry != null && !entry.getStatus().isDeletedOrGone();
		}
		catch ( MappingException e ) {
			throw new IllegalArgumentException( e.getMessage(), e );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	// evict() operations ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	/**
	 * remove any hard references to the entity that are held by the infrastructure
	 * (references held by application or other persistent instances are okay)
	 */
	@Override
	public void evict(@Nonnull Object object) {
		checkOpen();
		pulseTransactionCoordinator();
		eventListenerGroups.eventListenerGroup_EVICT
				.fireEventOnEachListener( new EvictEvent( object, this ),
						EvictEventListener::onEvict );
		delayedAfterCompletion();
	}

	@Override
	public boolean autoFlushIfRequired(Set<String> querySpaces) {
		return autoFlushIfRequired( querySpaces, false );
	}

	@Override
	public boolean autoFlushIfRequired(Set<String> querySpaces, boolean skipPreFlush) {
		checkOpen();
		if ( !isTransactionInProgress() ) {
			// do not auto-flush while outside a transaction
			return false;
		}
		final var autoFlushEvent = new AutoFlushEvent( querySpaces, skipPreFlush, this );
		eventListenerGroups.eventListenerGroup_AUTO_FLUSH
				.fireEventOnEachListener( autoFlushEvent,
						AutoFlushEventListener::onAutoFlush );
		return autoFlushEvent.isFlushRequired();
	}

	@Override
	public boolean autoPreFlushIfRequired(QueryParameterBindings parameterBindings) {
		checkOpen();
		if ( !isTransactionInProgress() ) {
			// do not auto-flush while outside a transaction
			return false;
		}
		final var preFlushEvent = new PreFlushEvent( parameterBindings, this );
		eventListenerGroups.eventListenerGroup_PRE_FLUSH
				.fireEventOnEachListener( preFlushEvent,
						PreFlushEventListener::onAutoPreFlush );
		return preFlushEvent.isPreFlushRequired();
	}

	@Override
	public boolean isDirty() {
		checkOpen();
		if ( actionQueue.hasAnyQueuedActions() ) {
			return true;
		}
		else {
			final var dirtyCheckEvent = new DirtyCheckEvent( this );
			eventListenerGroups.eventListenerGroup_DIRTY_CHECK
					.fireEventOnEachListener( dirtyCheckEvent,
							DirtyCheckEventListener::onDirtyCheck );
			return dirtyCheckEvent.isDirty();
		}
	}

	@Override
	public void flush() {
		checkOpen();
		fireFlush();
	}

	private void fireFlush() {
		if ( !isReadOnly() ) {
			try {
				pulseTransactionCoordinator();
				checkTransactionNeededForUpdateOperation();
				if ( persistenceContext.getCascadeLevel() > 0 ) {
					throw new HibernateException( "Cannot flush the Session while a cascade operation is in progress" );
				}
				eventListenerGroups.eventListenerGroup_FLUSH
						.fireEventOnEachListener( new FlushEvent( this ),
								FlushEventListener::onFlush );
				delayedAfterCompletion();
			}
			catch (RuntimeException e) {
				throw getExceptionConverter().convert( e );
			}
		}
	}

	/**
	 * Used for auto flushing shared/child session as part of the parent session's auto flush.
	 */
	@Override
	public void propagateFlush() {
		if ( isClosed() ) {
			return;
		}
		if ( !isReadOnly() ) {
			try {
				LEGACY_SESSION_LOGGER.automaticallyFlushingChildSession();
				eventListenerGroups.eventListenerGroup_FLUSH
						.fireEventOnEachListener( new FlushEvent( this ),
								FlushEventListener::onFlush );
			}
			catch (RuntimeException e) {
				throw getExceptionConverter().convert( e );
			}
		}
	}

	@Override
	public void propagateClose() {
		if ( isClosed() ) {
			return;
		}
		SESSION_LOGGER.automaticallyClosingChildSession();
		closeWithoutOpenChecks();
	}

	@Override
	public void setHibernateFlushMode(FlushMode flushMode) {
		checkSessionReentrancy();
		this.flushMode = flushMode;
	}

	@Override
	@Nonnull
	public FlushMode getHibernateFlushMode() {
		return flushMode;
	}

	@Override
	@Nonnull
	public FlushModeType getFlushMode() {
		checkOpen();
		return getFlushModeType( getHibernateFlushMode() );
	}

	@Override
	public void setFlushMode(@Nonnull FlushModeType flushModeType) {
		checkOpen();
		setHibernateFlushMode( FlushModeTypeHelper.getFlushMode( flushModeType ) );
	}

	@Override
	public void addOption(@Nonnull EntityManager.Option option) {
		OptionsHelper.applyOption( this, option );
	}

	@Override
	@Nonnull
	public Set<EntityManager.Option> getOptions() {
		return OptionsHelper.getOptions( this );
	}

	@Override
	public void forceFlush(@Nonnull EntityEntry entityEntry) {
		forceFlush( entityEntry.getEntityKey() );
	}

	@Override
	public void forceFlush(@Nonnull EntityKey key) {
		if ( LEGACY_SESSION_LOGGER.isTraceEnabled() ) {
			LEGACY_SESSION_LOGGER.flushingToForceDeletion(
					infoString( key.getPersister(), key.getIdentifier(), getFactory() ) );
		}

		if ( persistenceContext.getCascadeLevel() > 0 ) {
			throw new ObjectDeletedException(
					"deleted object would be re-saved by cascade (remove deleted object from associations)",
					key.getIdentifier(),
					key.getPersister().getEntityName()
			);
		}
		checkOpenOrWaitingForAutoClose();
		fireFlush();
	}

	/**
	 * give the interceptor an opportunity to override the default instantiation
	 */
	@Override
	@Nonnull
	public Object instantiate(@Nonnull EntityPersister persister, @Nullable Object id) {
		checkOpenOrWaitingForAutoClose();
		pulseTransactionCoordinator();
		Object result = callInterceptorCallback(
				() -> getInterceptor().instantiate( persister.getEntityName(), persister.getRepresentationStrategy(), id ) );
		if ( result == null ) {
			result = persister.instantiate( id, this );
		}
		delayedAfterCompletion();
		return result;
	}

	@Override
	@Nonnull
	public EntityPersister getEntityPersister(final @Nullable String entityName, final @Nonnull Object entity) {
		checkOpenOrWaitingForAutoClose();
		if ( entityName == null ) {
			return requireEntityPersister( guessEntityName( entity ) );
		}
		else {
			// try block is a hack around fact that currently tuplizers are
			// not given the opportunity to resolve a subclass entity name.
			// This allows the (we assume custom) interceptor the ability to
			// influence this decision if we were not able to based on the
			// given entityName
			try {
				return requireEntityPersister( entityName )
						.getSubclassEntityPersister( entity, getFactory() );
			}
			catch ( UnknownEntityTypeException uee ) {
				try {
					return getEntityPersister( null, entity );
				}
				catch ( HibernateException e ) {
					final var entityClass = entity.getClass();
					final String problem =
							entityClass.isAnnotationPresent( Entity.class )
									? "does not belong to this persistence unit"
									: "is not annotated '@Entity'";
					throw new UnknownEntityTypeException(
							uee.getMessage()
								+ " ('" + entityClass.getSimpleName() + "' " + problem + ")",
							e
					);
				}
			}
		}
	}

	// not for internal use:

	@Override
	@Nullable
	public Object getIdentifier(@Nonnull Object object) {
		checkOpen();
		checkTransactionSyncStatus();
		//noinspection ConstantValue
		if ( object == null ) {
			throw new IllegalArgumentException( "Entity may not be null" );
		}
		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			checkOwnsProxy( lazyInitializer );
			return lazyInitializer.getInternalIdentifier();
		}
		else {
			return getEntityEntry( object ).getId();
		}
	}

	/**
	 * Get the id value for an object that is actually associated with the session.
	 * This is a bit stricter than
	 * {@link org.hibernate.engine.internal.ForeignKeys#getEntityIdentifierIfNotUnsaved}.
	 */
	@Override
	public Object getContextEntityIdentifier(@Nonnull Object object) {
		checkOpenOrWaitingForAutoClose();
		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			return lazyInitializer.getInternalIdentifier();
		}
		else if ( isPersistentAttributeInterceptable( object ) ) {
			if ( asPersistentAttributeInterceptable( object ).$$_hibernate_getInterceptor()
					instanceof EnhancementAsProxyLazinessInterceptor lazinessInterceptor ) {
				return lazinessInterceptor.getIdentifier();
			}
		}

		final var entry = persistenceContext.getEntry( object );
		return entry != null ? entry.getId() : null;
	}

	@Override
	public boolean contains(@Nonnull Object object) {
		checkOpen();
		pulseTransactionCoordinator();
		delayedAfterCompletion();

		//noinspection ConstantValue
		if ( object == null ) {
			throw new IllegalArgumentException( "Entity may not be null" );
		}

		try {
			final var lazyInitializer = extractLazyInitializer( object );
			if ( lazyInitializer != null ) {
				// don't use proxiesByKey, since not all
				// proxies that point to this session's
				// instances are in that collection!
				if ( lazyInitializer.isUninitialized() ) {
					// if it's an uninitialized proxy associated
					// with this session, then when it is accessed,
					// the underlying instance will be "contained"
					return lazyInitializer.getSession() == this;
				}
				else {
					// if it's initialized, see if the underlying
					// instance is contained, since we need to
					// account for the fact that it might have been
					// evicted
					object = lazyInitializer.getImplementation();
				}
			}

			// A session is considered to contain an entity only if the entity has
			// an entry in the session's persistence context and the entry reports
			// that the entity has not been removed
			final var entry = persistenceContext.getEntry( object );
			if ( entry == null ) {
				if ( lazyInitializer == null ) {
					// if not an entity, throw an exception, as required by spec
					assertInstanceOfEntityType( object );
				}
				return false;
			}
			else {
				return !entry.getStatus().isDeletedOrGone();
			}
		}
		catch ( MappingException e ) {
			throw new IllegalArgumentException( e.getMessage(), e );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	private void assertInstanceOfEntityType(Object object) {
		try {
			final String entityName = getEntityNameResolver().resolveEntityName( object );
			if ( entityName == null ) {
				throw new IllegalArgumentException( "Could not resolve entity name for class '"
													+ object.getClass() + "'" );
			}
			else {
				requireEntityPersister( entityName );
			}
		}
		catch ( HibernateException e ) {
			throw new IllegalArgumentException( "Class '" + object.getClass()
												+ "' is not an entity class", e );
		}
	}

	@Override
	@Deprecated(forRemoval = true)
	@SuppressWarnings("removal")
	public boolean contains(@Nonnull String entityName, @Nonnull Object object) {
		return contains( object );
	}

	@Override
	@Nonnull
	public ProcedureCall createStoredProcedureCall(@Nonnull String procedureName) {
		checkOpen();
//		checkTransactionSynchStatus();
		return super.createStoredProcedureCall( procedureName );
	}

	@Override
	@Nonnull
	public ProcedureCall createStoredProcedureCall(@Nonnull String procedureName, @Nonnull String... resultSetMappings) {
		checkOpen();
//		checkTransactionSynchStatus();
		return super.createStoredProcedureCall( procedureName, resultSetMappings );
	}

	@Override
	@Nonnull
	public ProcedureCall createStoredProcedureCall(@Nonnull String procedureName, @Nonnull Class<?>... resultClasses) {
		checkOpen();
//		checkTransactionSynchStatus();
		return super.createStoredProcedureCall( procedureName, resultClasses );
	}

	@Override
	public void initializeCollection(@Nonnull PersistentCollection<?> collection, boolean writing) {
		checkOpenOrWaitingForAutoClose();
		pulseTransactionCoordinator();
		eventListenerGroups.eventListenerGroup_INIT_COLLECTION
				.fireEventOnEachListener( new InitializeCollectionEvent( collection, this ),
						InitializeCollectionEventListener::onInitializeCollection );
		delayedAfterCompletion();
	}

	@Override
	public String bestGuessEntityName(@Nonnull Object object) {
		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			// it is possible for this method to be called during flush processing,
			// so make certain that we do not accidentally initialize an uninitialized proxy
			if ( lazyInitializer.isUninitialized() ) {
				return lazyInitializer.getEntityName();
			}
			object = lazyInitializer.getImplementation();
		}
		final var entry = persistenceContext.getEntry( object );
		return entry == null
				? guessEntityName( object )
				: entry.getPersister().getEntityName();
	}

	@Override
	@Nonnull
	public String bestGuessEntityName(@Nonnull Object object, @Nullable EntityEntry entry) {
		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			// it is possible for this method to be called during flush processing,
			// so make certain that we do not accidentally initialize an uninitialized proxy
			if ( lazyInitializer.isUninitialized() ) {
				return lazyInitializer.getEntityName();
			}
			object = lazyInitializer.getImplementation();
		}
		return entry == null
				? guessEntityName( object )
				: entry.getPersister().getEntityName();
	}

	@Override
	@Nonnull
	public String getEntityName(@Nonnull Object object) {
		checkOpen();
//		checkTransactionSynchStatus();

		//noinspection ConstantValue
		if ( object == null ) {
			throw new IllegalArgumentException( "Entity may not be null" );
		}

		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			checkOwnsProxy( lazyInitializer );
			object = lazyInitializer.getImplementation();
		}

		return getEntityEntry( object ).getPersister().getEntityName();
	}

	private void checkOwnsProxy(@Nonnull LazyInitializer lazyInitializer) {
		if ( lazyInitializer.getSession() != this ) {
			throw new DetachedObjectException( "Given proxy is not associated with the persistence context" );
		}
	}

	@Nonnull
	private EntityEntry getEntityEntry(@Nonnull Object object) {
		final var entry = persistenceContext.getEntry( object );
		if ( entry == null ) {
			throw new UnmanagedObjectException( "Given entity is not associated with the persistence context" );
		}
		return entry;
	}

	@Override
	public String guessEntityName(@Nonnull Object object) {
		checkOpenOrWaitingForAutoClose();
		return getEntityNameResolver().resolveEntityName( object );
	}

	@Override
	public void cancelQuery() {
		checkOpen();
		getJdbcCoordinator().cancelLastQuery();
	}

	@Override
	public String toString() {
		final var string =
				new StringBuilder( 500 )
						.append( "SessionImpl(" )
						.append( System.identityHashCode( this ) );
		if ( !isClosed() ) {
			if ( SESSION_TRANSACTION_LOGGER.isTraceEnabled() ) {
				string.append( persistenceContext )
					.append( ";" )
					.append( actionQueue );
			}
			else {
				string.append( "<open>" );
			}
		}
		else {
			string.append( "<closed>" );
		}
		return string.append( ')' ).toString();
	}

	@Override
	@SuppressWarnings("removal")
	@Nonnull
	public ActionQueue getActionQueue() {
		checkOpenOrWaitingForAutoClose();
//		checkTransactionSynchStatus();
		return actionQueue;
	}

	@Override
	@Nonnull
	public PersistenceContext getPersistenceContext() {
		checkOpenOrWaitingForAutoClose();
//		checkTransactionSynchStatus();
		return persistenceContext;
	}

	@Override
	@Nonnull
	public PersistenceContext getPersistenceContextInternal() {
		return persistenceContext;
	}

	@Override
	@Nonnull
	public SessionStatistics getStatistics() {
		checkSessionReentrancy();
		pulseTransactionCoordinator();
		return new SessionStatisticsImpl( this );
	}

	@Override
	public boolean isEventSource() {
		pulseTransactionCoordinator();
		return true;
	}

	@Override
	@Nonnull
	public EventSource asEventSource() {
		return this;
	}

	@Override
	public boolean isDefaultReadOnly() {
		return persistenceContext.isDefaultReadOnly();
	}

	@Override
	public void setDefaultReadOnly(boolean defaultReadOnly) {
		checkSessionReentrancy();
		if ( !defaultReadOnly && isReadOnly() ) {
			throw new SessionException( "Session was created in read-only mode" );
		}
		persistenceContext.setDefaultReadOnly( defaultReadOnly );
	}

	@Override
	public boolean isReadOnly(@Nonnull Object entityOrProxy) {
		checkOpen();
//		checkTransactionSynchStatus();
		return persistenceContext.isReadOnly( entityOrProxy );
	}

	@Override
	public void setReadOnly(@Nonnull Object entity,  boolean readOnly) {
		checkOpen();
//		checkTransactionSynchStatus();
		persistenceContext.setReadOnly( entity, readOnly );
	}

	@Override
	@Nonnull
	public CacheStoreMode getCacheStoreMode() {
		return getCacheMode().getJpaStoreMode();
	}

	@Override
	@Nonnull
	public CacheRetrieveMode getCacheRetrieveMode() {
		return getCacheMode().getJpaRetrieveMode();
	}

	@Override
	public void setCacheStoreMode(@Nonnull CacheStoreMode cacheStoreMode) {
		setCacheMode( fromJpaModes( getCacheMode().getJpaRetrieveMode(), cacheStoreMode ) );
	}

	@Override
	public void setCacheRetrieveMode(@Nonnull CacheRetrieveMode cacheRetrieveMode) {
		setCacheMode( fromJpaModes( cacheRetrieveMode, getCacheMode().getJpaStoreMode() ) );
	}

	@Override
	public void afterScrollOperation() {
		// nothing to do in a stateful session
	}

	@Override
	@Nonnull
	public LoadQueryInfluencers getLoadQueryInfluencers() {
		return loadQueryInfluencers;
	}

	// fetch profile support ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	public boolean isFetchProfileEnabled(@Nonnull String name) throws UnknownProfileException {
		return loadQueryInfluencers.isFetchProfileEnabled( name );
	}

	@Override
	public void enableFetchProfile(@Nonnull String name) throws UnknownProfileException {
		checkSessionReentrancy();
		loadQueryInfluencers.enableFetchProfile( name );
	}

	@Override
	public void disableFetchProfile(@Nonnull String name) throws UnknownProfileException {
		checkSessionReentrancy();
		loadQueryInfluencers.disableFetchProfile( name );
	}

	@Override
	public void setSubselectFetchingEnabled(boolean enabled) {
		checkSessionReentrancy();
		loadQueryInfluencers.setSubselectFetchEnabled( enabled );
	}

	@Override
	public boolean isSubselectFetchingEnabled() {
		return loadQueryInfluencers.getSubselectFetchEnabled();
	}

	@Override
	public void setFetchBatchSize(int batchSize) {
		checkSessionReentrancy();
		loadQueryInfluencers.setBatchSize( batchSize );
	}

	@Override
	public int getFetchBatchSize() {
		return loadQueryInfluencers.getBatchSize();
	}

	@Override
	@Deprecated(forRemoval = true)
	@SuppressWarnings("removal")
	@Nonnull
	public LobHelper getLobHelper() {
		return Hibernate.getLobHelper();
	}

	@Override
	public void beforeTransactionCompletion() {
		SESSION_TRANSACTION_LOGGER.beforeTransactionCompletion();
		flushBeforeTransactionCompletion();
		actionQueue.beforeTransactionCompletion();
		beforeTransactionCompletionEvents();
		super.beforeTransactionCompletion();
	}

	@Override
	public void afterTransactionCompletion(boolean successful, boolean delayed) {
		if ( SESSION_TRANSACTION_LOGGER.isTraceEnabled() ) {
			SESSION_TRANSACTION_LOGGER.afterTransactionCompletion( successful, delayed );
		}

		try {
			final boolean notClosed = isOpenOrWaitingForAutoClose();

			if ( notClosed && (!successful || autoClear) ) {
				internalClear();
			}

			if ( !successful ) {
				actionQueue.getTransactionCompletionCallbacks().clearBeforeTransactionCallbacks();
			}

			persistenceContext.afterTransactionCompletion();
			actionQueue.afterTransactionCompletion( successful );

			afterTransactionCompletionEvents( successful );

			if ( !delayed && notClosed && shouldAutoClose() ) {
				managedClose();
			}
		}
		finally {
			super.afterTransactionCompletion( successful, delayed );
		}
	}

	@Override
	protected void addSharedSessionTransactionObserver(@Nonnull TransactionCoordinator transactionCoordinator) {
		transactionObserver = new TransactionObserver() {
			@Override
			public void afterBegin() {
			}

			@Override
			public void validateBeforeCompletion() {
				SessionImpl.this.validateBeforeCompletion( !closed );
			}

			@Override
			public void beforeCompletion() {
				validateBeforeCompletion();
				if ( isOpen() && getHibernateFlushMode() !=  FlushMode.MANUAL ) {
					managedFlush();
				}
				actionQueue.beforeTransactionCompletion();
				beforeTransactionCompletionEvents();
			}

			@Override
			public void afterCompletion(boolean successful, boolean delayed) {
				afterTransactionCompletion( successful, delayed );
				if ( !isClosed() && autoClose ) {
					managedClose();
				}
			}
		};
		transactionCoordinator.addObserver( transactionObserver );
	}

	@Override
	protected void removeSharedSessionTransactionObserver(@Nonnull TransactionCoordinator transactionCoordinator) {
		super.removeSharedSessionTransactionObserver( transactionCoordinator );
		transactionCoordinator.removeObserver( transactionObserver );
	}

	@Override
	public void startTransactionBoundary() {
		checkOpenOrWaitingForAutoClose();
		super.startTransactionBoundary();
	}

	@Override
	public void afterTransactionBegin() {
		checkOpenOrWaitingForAutoClose();
		super.afterTransactionBegin();
		afterTransactionBeginEvents();
	}

	@Override
	public void flushBeforeTransactionCompletion() {
		if ( mustFlushBeforeCompletion() ) {
			managedFlush();
		}
	}

	@Override
	public void validateBeforeCompletion() {
		validateBeforeCompletion( !closed || waitingForAutoClose );
	}

	private void validateBeforeCompletion(boolean eligible) {
		if ( getFactory().isClosed()
				&& eligible
				&& !isReadOnly()
				&& mustFlushBeforeCompletion()
				&& mayHaveUnflushedChanges() ) {
			throw new IllegalStateException(
					"SessionFactory was closed before transaction completion; the session may contain unflushed changes" );
		}
	}

	private boolean mayHaveUnflushedChanges() {
		return actionQueue.hasAnyQueuedActions()
				|| persistenceContext.getNumberOfManagedEntities() > 0
				|| persistenceContext.getCollectionEntriesSize() > 0;
	}

	private boolean mustFlushBeforeCompletion() {
		return isTransactionFlushable() && getHibernateFlushMode() != FlushMode.MANUAL;
	}

	private boolean isTransactionFlushable() {
		final var currentTransaction = getCurrentTransaction();
		if ( currentTransaction == null ) {
			// assume it is flushable - CMT, auto-commit, etc
			return true;
		}
		else {
			final var status = currentTransaction.getStatus();
			return status == TransactionStatus.ACTIVE
				|| status == TransactionStatus.COMMITTING;
		}
	}

	@Override
	@Nonnull
	public SessionImplementor getSession() {
		return this;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// EntityManager impl

	@Override
	public void remove(@Nonnull Object entity) {
		checkOpen();
		try {
			fireDelete( new DeleteEvent( entity, this ) );
		}
		catch (MappingException e) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			//including HibernateException
			throw getExceptionConverter().convert( e );
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// loading

	@Override
	protected <T> StatefulFindByKeyOperation<T> byKey(Class<T> entityClass, EntityPersister entityDescriptor, FindOption... options) {
		return byKey( entityClass, entityDescriptor, null, null, options );
	}

	@Override
	protected <T> StatefulFindByKeyOperation<T> byKey(
			Class<T> entityClass,
			EntityPersister entityDescriptor,
			GraphSemantic graphSemantic,
			RootGraphImplementor<T> rootGraph,
			FindOption... options) {
		return new StatefulFindByKeyOperation<>(
				entityDescriptor,
				this,
				graphSemantic,
				rootGraph,
				lockOptions,
				getCacheMode(),
				isDefaultReadOnly(),
				getFactory(),
				options
		);
	}

	@Override
	@Nullable
	public <T> T find(
			@Nonnull Class<T> entityClass,
			@Nonnull Object primaryKey,
			@Nullable Map<String, Object> properties) {
		return doFind( entityClass, primaryKey, LockMode.NONE, properties );
	}

	@Override
	@Nullable
	public <T> T find(
			@Nonnull Class<T> entityClass,
			@Nonnull Object primaryKey,
			@Nonnull LockModeType lockModeType,
			@Nullable Map<String, Object> properties) {
		//noinspection ConstantValue
		if ( lockModeType == null ) {
			throw new IllegalArgumentException("Given LockModeType was null");
		}
		return doFind( entityClass, primaryKey, LockMode.fromJpaLockMode( lockModeType ), properties );
	}

	private <T> T doFind(Class<T> entityClass, Object primaryKey, LockMode lockMode, Map<String, Object> properties) {
		checkOpen();
		if ( entityClass == null ) {
			throw new IllegalArgumentException( "Entity class may not be null" );
		}
		final var options = determineFindOptions( lockMode, properties );
		final var entityDescriptor = requireEntityPersisterForLoad( entityClass );
		return byKeyWithGraph( entityClass, entityDescriptor, properties, options )
				.performFind( primaryKey );
	}

	private <T> FindByKeyOperation<T> byKeyWithGraph(
			Class<T> entityClass,
			EntityPersister entityDescriptor,
			Map<String, Object> properties,
			FindOption[] options) {
		final var fetchHint = fetchGraphFromHints( properties );
		final var loadHint = loadGraphFromHints( properties );
		final GraphSemantic graphSemantic;
		final RootGraphImplementor<?> graph;
		if ( fetchHint != null ) {
			if ( loadHint != null ) {
				// can't have both
				throw new IllegalArgumentException(
						"Passed properties contained both a LOAD and a FETCH graph which is illegal - " +
						"only one should be passed"
				);
			}
			graphSemantic = GraphSemantic.FETCH;
			graph = fetchHint;
		}
		else if ( loadHint != null ) {
			graphSemantic = GraphSemantic.LOAD;
			graph = loadHint;
		}
		else {
			graphSemantic = null;
			graph = null;
		}
		if ( graph != null && graph.getGraphedType().getJavaType() != entityClass ) {
			throw new IllegalArgumentException( "Fetch graph has wrong root type" );
		}
		@SuppressWarnings( "unchecked" ) // safe, we just checked
		final var castGraph = (RootGraphImplementor<T>) graph;
		return byKey( entityClass, entityDescriptor, graphSemantic, castGraph, options );
	}

	@Nullable
	private static RootGraphImplementor<?> loadGraphFromHints(Map<String, Object> properties) {
		if ( properties != null ) {
			final var loadHint = (RootGraphImplementor<?>) properties.get( HINT_JAVAEE_LOAD_GRAPH );
			if ( loadHint == null ) {
				return (RootGraphImplementor<?>) properties.get( HINT_SPEC_LOAD_GRAPH );
			}
			else {
				return loadHint;
			}
		}
		else {
			return null;
		}
	}

	@Nullable
	private static RootGraphImplementor<?> fetchGraphFromHints(Map<String, Object> properties) {
		if ( properties != null ) {
			final var fetchHint = (RootGraphImplementor<?>) properties.get( HINT_JAVAEE_FETCH_GRAPH );
			if ( fetchHint == null ) {
				return  (RootGraphImplementor<?>) properties.get( HINT_SPEC_FETCH_GRAPH );
			}
			else {
				return fetchHint;
			}
		}
		else {
			return null;
		}
	}

	private FindOption[] determineFindOptions(LockMode lockMode, Map<String, Object> properties) {
		if ( !lockMode.greaterThan( LockMode.READ ) && CollectionHelper.isEmpty( properties ) ) {
			return Helper.NO_OPTIONS;
		}

		var options = new ArrayList<FindOption>();

		if ( lockMode.greaterThan( LockMode.READ ) ) {
			options.add( lockMode );
		}

		applyPropertiesAndHints( options, properties );

		return options.toArray( new FindOption[0] );
	}

	private void applyPropertiesAndHints(ArrayList<FindOption> options, Map<String, Object> properties) {
		if ( CollectionHelper.isEmpty( properties ) ) {
			return;
		}

		applyFollowOnLocking( options, properties );
		applyTimeout( options, properties );
		applyLockScope( options, properties );

		if ( readOnlyHint( properties ) == Boolean.TRUE ) {
			options.add( ReadOnlyMode.READ_ONLY );
		}

		options.add( determineAppropriateLocalCacheMode( properties ) );
	}

	private void applyLockScope(List<FindOption> options, Map<String, Object> properties) {
		final Object scopeRef = properties.get( SpecHints.HINT_SPEC_LOCK_SCOPE );
		if ( scopeRef != null ) {
			options.add( Locking.scopeFromHint( scopeRef ) );
		}
	}

	private void applyTimeout(List<FindOption> options, Map<String, Object> properties) {
		var lockTimeout = Timeouts.lockTimeoutFromHints( properties );
		if ( lockTimeout != null ) {
			options.add( lockTimeout );
		}
//		else {
//			var timeout = Timeouts.statementTimeoutFromHints( properties );
//			if ( timeout != null ) {
//				options.add( timeout );
//			}
//		}
	}

	private void applyFollowOnLocking(List<FindOption> options, Map<String, Object> properties) {
		Locking.FollowOn followOn = null;

		final Object followOnStrategyRef = properties.get( HibernateHints.HINT_FOLLOW_ON_STRATEGY );
		if ( followOnStrategyRef != null ) {
			if ( followOnStrategyRef instanceof Locking.FollowOn value ) {
				followOn = value;
			}
			else {
				followOn = Locking.FollowOn.interpret( followOnStrategyRef.toString() );
			}
		}
		else {
			@SuppressWarnings("deprecation")
			final Object followOnLockingRef = properties.get( HibernateHints.HINT_FOLLOW_ON_LOCKING );
			if ( followOnLockingRef != null ) {
				followOn = Locking.FollowOn.fromLegacyValue( getBoolean( followOnLockingRef ) );
			}
		}

		if ( followOn != null ) {
			options.add( followOn );
		}
	}

	// Hibernate Reactive may need to use this
	protected void checkTransactionNeededForLock(LockMode lockMode) {
		// OPTIMISTIC and OPTIMISTIC_FORCE_INCREMENT require a transaction
		// because they involve a version check at the end of the transaction
		// All flavors of PESSIMISTIC lock also clearly require a transaction
		if ( lockMode.greaterThan( LockMode.READ ) ) {
			checkTransactionNeededForUpdateOperation();
		}
	}

	// Hibernate Reactive may need to use this
	protected static Boolean readOnlyHint(Map<String, Object> properties) {
		if ( properties == null ) {
			return null;
		}
		else {
			final Object value = properties.get( HINT_READ_ONLY );
			return value == null ? null : getBoolean( value );
		}
	}

	protected CacheMode determineAppropriateLocalCacheMode(Map<String, Object> localProperties) {
		CacheRetrieveMode retrieveMode = null;
		CacheStoreMode storeMode = null;
		if ( localProperties != null ) {
			retrieveMode = determineCacheRetrieveMode( localProperties );
			storeMode = determineCacheStoreMode( localProperties );
		}
		if ( retrieveMode == null ) {
			// use the EM setting
			retrieveMode = getSessionFactoryOptions().getCacheRetrieveMode( properties() );
		}
		if ( storeMode == null ) {
			// use the EM setting
			storeMode = getSessionFactoryOptions().getCacheStoreMode( properties() );
		}
		return interpretCacheMode( storeMode, retrieveMode );
	}

	private void checkTransactionNeededForUpdateOperation() {
		checkTransactionNeededForUpdateOperation( "No active transaction" );
	}

	@Override
	@Nonnull
	public <T> T getReference(@Nonnull Class<T> entityClass, @Nonnull Object id) {
		checkOpen();

		try {
			var operation = new StatefulGetReferenceOperation<T>( requireEntityPersister( entityClass ), this, KeyType.IDENTIFIER );
			return operation.performGetReference( id );
		}
		catch ( MappingException | TypeMismatchException | ClassCastException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override
	@Nonnull
	public Object getReference(@Nonnull String entityName, @Nonnull Object id) {
		checkOpen();

		try {
			var operation = new StatefulGetReferenceOperation<>( requireEntityPersister( entityName ), this, KeyType.IDENTIFIER );
			return operation.performGetReference( id );
		}
		catch ( MappingException | TypeMismatchException | ClassCastException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override @SuppressWarnings("unchecked")
	@Nonnull
	public <T> T getReference(@Nonnull T object) {
		checkOpen();
		final var lazyInitializer = extractLazyInitializer( object );
		if ( lazyInitializer != null ) {
			return (T) getReference( lazyInitializer.getPersistentClass(),
					lazyInitializer.getInternalIdentifier() );
		}
		else {
			final var persister = getEntityPersister( null, object );
			return (T) getReference( persister.getMappedClass(),
					persister.getIdentifier(object, this) );
		}
	}

	@Override
	@Nonnull
	public <T> T getReference(@Nonnull Class<T> entityType, @Nonnull Object key, @Nonnull KeyType keyType) {
		checkOpen();

		try {
			var operation = new StatefulGetReferenceOperation<T>( requireEntityPersister( entityType ), this, keyType );
			return operation.performGetReference( key );
		}
		catch ( MappingException | TypeMismatchException | ClassCastException e ) {
			throw getExceptionConverter().convert( new IllegalArgumentException( e.getMessage(), e ) );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override
	public void lock(@Nonnull Object entity, @Nonnull LockModeType lockModeType) {
		lock( entity, LockModeTypeHelper.getLockMode( lockModeType ) );
	}

	@Override
	public void lock(@Nonnull Object entity, @Nonnull LockModeType lockModeType, @Nullable Map<String, Object> properties) {
		lock( entity, buildLockOptions( LockModeTypeHelper.getLockMode( lockModeType ), properties ) );
	}

	@Override
	public void lock(@Nonnull Object entity, @Nonnull LockModeType lockModeType, @Nullable LockOption... options) {
		lock( entity, buildLockOptions( LockModeTypeHelper.getLockMode( lockModeType ), options ) );
	}

	@SuppressWarnings("removal")
	private LockOptions buildLockOptions(LockMode lockMode, LockOption[] options) {
		final var lockOptions = copySessionLockOptions();
		lockOptions.setLockMode( lockMode );
		if ( options != null ) {
			for ( var option : options ) {
				if ( option instanceof PessimisticLockScope lockScope ) {
					lockOptions.setLockScope( lockScope );
				}
				else if ( option instanceof Timeout timeout ) {
					lockOptions.setTimeOut( timeout.milliseconds() );
				}
				else if ( option instanceof Locking.FollowOn followOn ) {
					lockOptions.setFollowOnStrategy( followOn );
				}
			}
		}
		return lockOptions;
	}

	@SuppressWarnings("removal")
	private LockOptions buildLockOptions(LockMode lockMode, Map<String, Object> properties) {
		final var lockOptions = copySessionLockOptions();
		lockOptions.setLockMode( lockMode );
		if ( properties != null ) {
			applyPropertiesToLockOptions( properties, () -> lockOptions );
		}
		return lockOptions;
	}

	@SuppressWarnings("removal")
	private LockOptions copySessionLockOptions() {
		final var copiedLockOptions = new LockOptions();
		if ( lockOptions != null ) {
			LockOptions.copy( lockOptions, copiedLockOptions );
		}
		return copiedLockOptions;
	}

	@Override
	public void refresh(@Nonnull Object entity, @Nullable Map<String, Object> properties) {
		refresh( entity, null, properties );
	}

	@Override
	public void refresh(@Nonnull Object entity, @Nullable LockModeType lockModeType, @Nullable Map<String, Object> properties) {
		checkOpen();
		final CacheMode previousCacheMode = getCacheMode();
		final CacheMode refreshCacheMode = determineAppropriateLocalCacheMode( properties );
		try {
			setCacheMode( refreshCacheMode );
			if ( lockModeType == null ) {
				refresh( entity );
			}
			else {
				refresh( entity, buildLockOptions( LockModeTypeHelper.getLockMode( lockModeType ), properties ) );
			}
		}
		finally {
			setCacheMode( previousCacheMode );
		}
	}

	private void refresh(@Nonnull Object object, @Nonnull LockOptions lockOptions) {
		fireRefresh( new RefreshEvent( object, lockOptions, this ) );
	}

	@Override
	@SuppressWarnings("removal")
	public void refresh(@Nonnull Object entity, @Nullable RefreshOption... options) {
		CacheStoreMode storeMode = getCacheStoreMode();
		LockOptions lockOptions = copySessionLockOptions();
		if ( options != null ) {
			for ( var option : options ) {
				if ( option instanceof CacheStoreMode cacheStoreMode ) {
					storeMode = cacheStoreMode;
				}
				else if ( option instanceof LockModeType lockModeType ) {
					lockOptions.setLockMode( LockModeTypeHelper.getLockMode( lockModeType ) );
				}
				else if ( option instanceof LockMode lockMode ) {
					lockOptions.setLockMode( lockMode );
				}
				else if ( option instanceof LockOptions lockOpts ) {
					lockOptions = lockOpts;
				}
				else if ( option instanceof PessimisticLockScope pessimisticLockScope ) {
					lockOptions.setLockScope( pessimisticLockScope );
				}
				else if ( option instanceof Timeout timeout ) {
					lockOptions.setTimeOut( timeout.milliseconds() );
				}
				else if ( option instanceof Locking.FollowOn followOn ) {
					lockOptions.setFollowOnStrategy( followOn );
				}
			}
		}

		final var previousCacheMode = getCacheMode();
		setCacheStoreMode( storeMode );
		try {
			refresh( entity, lockOptions );
		}
		finally {
			setCacheMode( previousCacheMode );
		}
	}

	@Override
	public void detach(@Nonnull Object entity) {
		checkOpen();
		try {
			evict( entity );
		}
		catch (RuntimeException e) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override
	@Nonnull
	public LockModeType getLockMode(@Nonnull Object entity) {
		checkOpen();

		//noinspection ConstantValue
		if ( entity == null ) {
			throw new IllegalArgumentException( "Entity may not be null" );
		}
		if ( !contains( entity ) ) {
			// convert() calls markForRollbackOnly()
			convertIfJpaBootstrap(
					new UnmanagedObjectException( "Given entity is not associated with the persistence context" ),
					null
			);
		}

		return LockModeTypeHelper.getLockModeType( getCurrentLockMode( entity ) );

	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// After the "un seal" PR is applied, this should all be consolidated
	// with the Session forms on SharedSessionContract

	@Nonnull
	protected Map<String, Object> getInitialProperties() {
		final var map = new HashMap<>( getDefaultProperties() );
		//The FLUSH_MODE is always set at Session creation time,
		//so it needs special treatment to not eagerly initialize this Map:
		map.put( HINT_FLUSH_MODE, getHibernateFlushMode() );
		return map;
	}

	@Override
	@SuppressWarnings("deprecation")
	protected void interpretProperty(
			@Nonnull String propertyName,
			@Nullable Object value,
			@Nonnull Map<String, Object> properties) {
		switch ( propertyName ) {
			case HINT_FLUSH_MODE:
				setHibernateFlushMode( ConfigurationHelper.getFlushMode( value, FlushMode.AUTO ) );
				break;
			case JPA_LOCK_SCOPE:
			case JAKARTA_LOCK_SCOPE:
				properties.put( JPA_LOCK_SCOPE, value);
				properties.put( JAKARTA_LOCK_SCOPE, value);
				applyPropertiesToLockOptions( properties, this::getLockOptionsForWrite );
				break;
			case JPA_LOCK_TIMEOUT:
			case JAKARTA_LOCK_TIMEOUT:
				properties.put( JPA_LOCK_TIMEOUT, value );
				properties.put( JAKARTA_LOCK_TIMEOUT, value );
				applyPropertiesToLockOptions( properties, this::getLockOptionsForWrite );
				break;
			case JPA_SHARED_CACHE_RETRIEVE_MODE:
			case JAKARTA_SHARED_CACHE_RETRIEVE_MODE:
				properties.put( JPA_SHARED_CACHE_RETRIEVE_MODE, value );
				properties.put( JAKARTA_SHARED_CACHE_RETRIEVE_MODE, value );
				setCacheMode(
						interpretCacheMode(
								determineCacheStoreMode( properties ),
								(CacheRetrieveMode) value
						)
				);
				break;
			case JPA_SHARED_CACHE_STORE_MODE:
			case JAKARTA_SHARED_CACHE_STORE_MODE:
				properties.put( JPA_SHARED_CACHE_STORE_MODE, value );
				properties.put( JAKARTA_SHARED_CACHE_STORE_MODE, value );
				setCacheMode(
						interpretCacheMode(
								(CacheStoreMode) value,
								determineCacheRetrieveMode( properties )
						)
				);
				break;
			case CRITERIA_COPY_TREE:
				if ( value == null ) {
					throw new IllegalArgumentException( CRITERIA_COPY_TREE + " cannot be null" );
				}
				setCriteriaCopyTreeEnabled( parseBoolean( value.toString() ) );
				break;
			case HINT_FETCH_PROFILE:
				if ( value == null ) {
					throw new IllegalArgumentException( HINT_FETCH_PROFILE + " cannot be null" );
				}
				enableFetchProfile( value.toString() );
				break;
			case USE_SUBSELECT_FETCH:
			case HINT_ENABLE_SUBSELECT_FETCH:
				setSubselectFetchingEnabled( value != null && parseBoolean( value.toString() ) );
				break;
			case DEFAULT_BATCH_FETCH_SIZE:
			case HINT_BATCH_FETCH_SIZE:
				setFetchBatchSize( value == null ? -1 : parseInt( value.toString() ) );
				break;
			case STATEMENT_BATCH_SIZE:
			case HINT_JDBC_BATCH_SIZE:
				setJdbcBatchSize( value == null ? null : parseInt( value.toString() ) );
				break;
			default:
				SESSION_LOGGER.tracef( "Unsupported property : %s", propertyName  );
				break;
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	@Override
	@Nonnull
	public ProcedureCall createNamedStoredProcedureQuery(@Nonnull String name) {
		checkOpen();
		try {
			final var memento =
					getFactory().getQueryEngine().getNamedObjectRepository()
							.getCallableQueryMemento( name );
			if ( memento == null ) {
				throw new IllegalArgumentException( "No @NamedStoredProcedureQuery was found with that name : " + name );
			}
			return memento.makeProcedureCall( this );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override
	@Nonnull
	public ProcedureCall createStoredProcedureQuery(@Nonnull String procedureName) {
		try {
			return createStoredProcedureCall( procedureName );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override
	@Nonnull
	public ProcedureCall createStoredProcedureQuery(@Nonnull String procedureName, @Nonnull Class... resultClasses) {
		try {
			return createStoredProcedureCall( procedureName, resultClasses );
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override
	@Nonnull
	public ProcedureCall createStoredProcedureQuery(@Nonnull String procedureName, @Nonnull String... resultSetMappings) {
		checkOpen();
		try {
			try {
				return createStoredProcedureCall( procedureName, resultSetMappings );
			}
			catch ( UnknownSqlResultSetMappingException e ) {
				throw new IllegalArgumentException( e.getMessage(), e );
			}
		}
		catch ( RuntimeException e ) {
			throw getExceptionConverter().convert( e );
		}
	}

	@Override
	@Nonnull
	public <T> T unwrap(@Nonnull Class<T> type) {
		checkOpen();

		if ( type.isInstance( this ) ) {
			return type.cast( this );
		}

		if ( type.isInstance( persistenceContext ) ) {
			return type.cast( persistenceContext );
		}

		throw new PersistenceException(
				"Hibernate cannot unwrap '" + getClass().getName() + "' as '" + type.getName() + "'" );
	}

	@Override
	@Nonnull
	public Object getDelegate() {
		checkOpen();
		return this;
	}

	@Override
	@Nonnull
	public Collection<?> getManagedEntities() {
		checkSessionReentrancy();
		return persistenceContext.getEntityHoldersByKey()
				.values().stream().map( EntityHolder::getManagedObject )
				.toList();
	}

	@Override
	@Nonnull
	public Collection<?> getManagedEntities(@Nonnull String entityName) {
		checkSessionReentrancy();
		return persistenceContext.getEntityHoldersByKey().entrySet().stream()
				.filter( entry -> entry.getKey().getEntityName().equals( entityName ) )
				.map( entry -> entry.getValue().getManagedObject() )
				.toList();
	}

	@Override
	@Nonnull
	public <E> Collection<E> getManagedEntities(@Nonnull Class<E> entityType) {
		checkSessionReentrancy();
		return persistenceContext.getEntityHoldersByKey().entrySet().stream()
				.filter( entry -> entry.getKey().getPersister().getMappedClass().equals( entityType ) )
				.map( entry -> entityType.cast( entry.getValue().getManagedObject() ) )
				.toList();
	}

	@Override
	@Nonnull
	public <E> Collection<E> getManagedEntities(@Nonnull EntityType<E> entityType) {
		checkSessionReentrancy();
		final var entityDomainType = (EntityDomainType<E>) entityType;
		final String entityName = entityDomainType.getHibernateEntityName();
		return persistenceContext.getEntityHoldersByKey().entrySet().stream()
				.filter( entry -> entry.getKey().getEntityName().equals( entityName ) )
				.map( entry -> entityType.getJavaType().cast( entry.getValue().getManagedObject() ) )
				.toList();
	}

	/**
	 * Used by JDK serialization
	 *
	 * @param oos The output stream to which we are being written
	 *
	 * @throws IOException Indicates a general IO stream exception
	 */
	@Serial
	private void writeObject(ObjectOutputStream oos) throws IOException {
		if ( SESSION_SERIALIZATION_LOGGER.isTraceEnabled() ) {
			SESSION_SERIALIZATION_LOGGER.serializingSession( getSessionIdentifier() );
		}

		oos.defaultWriteObject();

		PersistenceContexts.serialize( persistenceContext, oos );
		oos.writeObject( loadQueryInfluencers );
		actionQueue.serialize( oos );
	}

	/**
	 * Used by JDK serialization
	 *
	 * @param ois The input stream from which we are being read
	 *
	 * @throws IOException Indicates a general IO stream exception
	 * @throws ClassNotFoundException Indicates a class resolution issue
	 */
	@Serial
	private void readObject(ObjectInputStream ois) throws IOException, ClassNotFoundException, SQLException {
		if ( SESSION_SERIALIZATION_LOGGER.isTraceEnabled() ) {
			SESSION_SERIALIZATION_LOGGER.deserializingSession( getSessionIdentifier() );
		}

		ois.defaultReadObject();

		persistenceContext = PersistenceContexts.deserialize( ois, this );
		loadQueryInfluencers = (LoadQueryInfluencers) ois.readObject();
		actionQueue = getFactory().getActionQueueFactory().deserialize(  ois, this );

		// LoadQueryInfluencers#getEnabledFilters() tries to validate each enabled
		// filter, which will fail when called before FilterImpl#afterDeserialize( factory );
		// Instead, look up the filter by name and then call FilterImpl#afterDeserialize( factory ).
		for ( String filterName : loadQueryInfluencers.getEnabledFilterNames() ) {
			( (FilterImpl) loadQueryInfluencers.getEnabledFilter( filterName ) )
					.afterDeserialize( getFactory() );
		}

		eventListenerGroups = getFactory().getEventListenerGroups();
	}

	// Used by Hibernate reactive
	protected Boolean getReadOnlyFromLoadQueryInfluencers() {
		return loadQueryInfluencers.getReadOnly();
	}

	@Override @Deprecated
	@SuppressWarnings({"rawtypes", "removal"})
	@Nonnull
	public NativeQueryImplementor getNamedNativeQuery(@Nonnull String name) {
		final var query = createNamedQuery( name );
		if ( query instanceof NativeQueryImplementor nativeQueryImplementor ) {
			return nativeQueryImplementor;
		}
		else {
			throw new IllegalStateException( String.format( Locale.ROOT,
					"Named query (%s) was not a native-query",
					name
			) );
		}
	}
}
