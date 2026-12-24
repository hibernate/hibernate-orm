package org.hibernate.event.internal;

import org.hibernate.AssertionFailure;
import org.hibernate.CustomEntityDirtinessStrategy;
import org.hibernate.HibernateException;
import org.hibernate.StaleObjectStateException;
import org.hibernate.action.internal.DelayedPostInsertIdentifier;
import org.hibernate.action.internal.EntityUpdateAction;
import org.hibernate.bytecode.enhance.spi.interceptor.EnhancementAsProxyLazinessInterceptor;
import org.hibernate.engine.internal.FilteredAssociationState;
import org.hibernate.engine.internal.FlushProcessingContext;
import org.hibernate.engine.internal.Nullability;
import org.hibernate.engine.internal.Nullability.NullabilityCheckType;
import org.hibernate.engine.internal.Versioning;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.ManagedEntity;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.Status;
import org.hibernate.event.spi.EventSource;
import org.hibernate.event.spi.FlushEntityEvent;
import org.hibernate.event.spi.FlushEntityEventListener;
import org.hibernate.jpa.event.spi.CallbackType;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.Type;

import java.util.Arrays;
import java.util.stream.IntStream;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;
import static org.hibernate.engine.internal.ManagedTypeHelper.asManagedEntity;
import static org.hibernate.engine.internal.ManagedTypeHelper.asPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.ManagedTypeHelper.asSelfDirtinessTracker;
import static org.hibernate.engine.internal.ManagedTypeHelper.isPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.ManagedTypeHelper.isSelfDirtinessTracker;
import static org.hibernate.engine.internal.ManagedTypeHelper.processIfManagedEntity;
import static org.hibernate.engine.internal.ManagedTypeHelper.processIfSelfDirtinessTracker;
import static org.hibernate.engine.internal.Versioning.incrementVersion;
import static org.hibernate.engine.internal.Versioning.setVersion;
import static org.hibernate.event.internal.EventListenerLogging.EVENT_LISTENER_LOGGER;
import static org.hibernate.internal.util.collections.ArrayHelper.EMPTY_INT_ARRAY;
import static org.hibernate.pretty.MessageHelper.infoString;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * An event that occurs for each entity instance at flush time
 *
 * @author Gavin King
 */
public class DefaultFlushEntityEventListener implements FlushEntityEventListener {

	/**
	 * Make sure user didn't mangle the id.
	 */
	public void checkId(
			@Nonnull Object object,
			@Nonnull EntityPersister persister,
			@Nonnull EntityEntry entry,
			@Nonnull SessionImplementor session) {
		final Object entryId = entry.getId();
		if ( entryId == null ) {
			throw new AssertionFailure( "Entry for instance of '" + persister.getEntityName()
										+ "' has a null identifier (this can happen if the session is flushed after an exception occurs)" );
		}
		if ( !(entryId instanceof DelayedPostInsertIdentifier) ) {
			final Object currentId = persister.getIdentifier( object, session );
			// Small optimization: always try to avoid getIdentifierType().isEqual(..) when possible.
			// (However, it's not safe to invoke the equals() method as it might trigger side effects.)
			if ( entryId != currentId
						&& !entry.getStatus().isDeletedOrGone()
						&& !persister.getIdentifierType().isEqual( entryId, currentId, session.getFactory() ) ) {
				throwIdentifiedAlteredException( persister, entryId, currentId );
			}
		}
		// else this is a situation where the entity id is assigned by a post-insert
		// generator and was saved outside the transaction, forcing it to be delayed
	}

	// Used by Hibernate Reactive
	protected void throwIdentifiedAlteredException(
			@Nonnull EntityPersister persister,
			@Nonnull Object entryId,
			@Nonnull Object currentId) {
		throw new HibernateException( "Identifier of an instance of '" + persister.getEntityName()
									+ "' was altered from " + entryId + " to " + currentId );
	}

	private void checkNaturalId(
			@Nonnull EntityPersister persister,
			@Nonnull Object entity,
			@Nonnull EntityEntry entry,
			@Nonnull Object[] current,
			@Nullable Object[] loaded,
			@Nonnull SessionImplementor session) {
		if ( !isUninitializedEnhanced( entity ) ) {
			final var naturalIdMapping = persister.getNaturalIdMapping();
			if ( naturalIdMapping != null && entry.getStatus() != Status.READ_ONLY ) {
				naturalIdMapping.verifyFlushState( entry.getId(), current, loaded, session );
			}
		}
	}

	private static boolean isUninitializedEnhanced(@Nonnull Object entity) {
		if ( isPersistentAttributeInterceptable( entity ) ) {
			final var interceptor =
					asPersistentAttributeInterceptable( entity ).$$_hibernate_getInterceptor();
			// the entity is an un-initialized enhancement-as-proxy reference
			return interceptor instanceof EnhancementAsProxyLazinessInterceptor;
		}
		else {
			return false;
		}
	}

	/**
	 * Flushes a single entity's state to the database, by scheduling
	 * an update action, if necessary
	 */
	@Override
	public void onFlushEntity(@Nonnull FlushEntityEvent event) {
		final Object entity = event.getEntity();
		final var entry = event.getEntityEntry();
		final var session = event.getSession();

		// short-circuit for immutable entities
		if ( !entry.getPersister().isMutable() && !entry.getPersister().hasCollections() ) {
			// nothing to do
			return;
		}

		final boolean mightBeDirty = entry.requiresDirtyCheck( entity );

		final Object[] values = getValues( entity, entry, mightBeDirty, session );

		event.setPropertyValues( values );

		//TODO: avoid this for non-new instances where mightBeDirty==false

		boolean substitute = wrapCollections( event, values );

		// Entities with Status.SAVING are being inserted and haven't been made managed yet
		// because they have unresolved transient dependencies. They shouldn't have UPDATEs scheduled.
		if ( entry.getStatus() != Status.SAVING && isUpdateNecessary( event, mightBeDirty ) ) {
			substitute = scheduleUpdate( event ) || substitute;
		}

		if ( entry.getStatus() != Status.DELETED ) {
			final var persister = entry.getPersister();
			// now update the object
			// has to be outside the main if block above (because of collections)
			if ( substitute ) {
				persister.setValues( entity, values );
			}
			// Search for collections by reachability, updating their role.
			// We don't want to touch collections reachable from a deleted object
			if ( persister.hasCollections() ) {
				new FlushVisitor(
						session,
						entity,
						(FlushProcessingContext)
								session.getPersistenceContextInternal()
										.getCollectionFlushActionTracker()
				)
						.processEntityPropertyValues( values, persister.getPropertyTypes() );
			}
		}

	}

	@Nonnull
	private Object[] getValues(
			@Nonnull Object entity,
			@Nonnull EntityEntry entry,
			boolean mightBeDirty,
			@Nonnull SessionImplementor session) {
		if ( entry.getStatus() == Status.DELETED ) {
			//grab its state saved at deletion
			return entry.getDeletedState();
		}
		else {
			final Object[] loadedState = entry.getLoadedState();
			if ( !mightBeDirty && loadedState != null ) {
				return loadedState;
			}
			else {
				final var persister = entry.getPersister();
				checkId( entity, persister, entry, session );
				// grab its current state
				final Object[] values = persister.getValues( entity );
				checkNaturalId( persister, entity, entry, values, loadedState, session );
				return values;
			}
		}
	}

	/**
	 * Wrap up any new collections directly referenced by the object
	 * or its components.
	 */
	private boolean wrapCollections(
			@Nonnull FlushEntityEvent event,
			@Nonnull Object[] values) {
		final var entry = event.getEntityEntry();
		final var persister = entry.getPersister();
		if ( persister.hasCollections() ) {
			// NOTE: we need to do the wrap here even if it's not "dirty",
			// because collections need wrapping but changes to _them_
			// don't dirty the container. Also, for versioned data, we
			// need to wrap before calling searchForDirtyCollections
			final var visitor = new WrapVisitor( event.getEntity(), entry.getId(), event.getSession() );
			// substitutes into values by side effect
			visitor.processEntityPropertyValues( values, persister.getPropertyTypes() );
			return visitor.isSubstitutionRequired();
		}
		else {
			return false;
		}
	}

	private boolean isUpdateNecessary(@Nonnull final FlushEntityEvent event, final boolean mightBeDirty) {
		final var entry = event.getEntityEntry();
		if ( mightBeDirty || entry.getStatus() == Status.DELETED ) {
			// compare to cached state (ignoring collections unless versioned)
			dirtyCheck( event );
			if ( isUpdateNecessary( event ) ) {
				return true;
			}
			else {
				final Object entity = event.getEntity();
				processIfSelfDirtinessTracker( entity, SelfDirtinessTracker::$$_hibernate_clearDirtyAttributes );
				processIfManagedEntity( entity, DefaultFlushEntityEventListener::useTracker );
				event.getFactory().getCustomEntityDirtinessStrategy()
						.resetDirty( entity, entry.getPersister(), event.getSession() );
				return false;
			}
		}
		else {
			return hasDirtyCollections( event );
		}
	}

	private static void useTracker(@Nonnull final ManagedEntity entity) {
		entity.$$_hibernate_setUseTracker( true );
	}

	private boolean scheduleUpdate(@Nonnull final FlushEntityEvent event) {
		final var entry = event.getEntityEntry();
		final var session = event.getSession();
		final Object entity = event.getEntity();
		final Status status = entry.getStatus();
		final var persister = entry.getPersister();
		final Object[] values = event.getPropertyValues();
		assert values != null;

		logScheduleUpdate( entry, event.getFactory(), status, persister );

		final boolean intercepted = handleInterception( event );

		// increment the version number (if necessary)
		final Object nextVersion = getNextVersion( event );

		final int[] dirtyProperties = getDirtyProperties( event, intercepted );

		// check nullability but do not doAfterTransactionCompletion command execute
		// we'll use scheduled updates for that.
		final var filteredState = entry.getExtraState( FilteredAssociationState.class );
		new Nullability( session, NullabilityCheckType.UPDATE ).checkNullability(
				values, persister, filteredState );

		addEntityUpdateActionToActionQueue(
				event,
				session,
				entry,
				values,
				dirtyProperties,
				status,
				persister,
				entity,
				nextVersion
		);

		return intercepted;
	}

	// Used by Hibernate Reactive
	protected void addEntityUpdateActionToActionQueue(
			@Nonnull FlushEntityEvent event,
			@Nonnull EventSource session,
			@Nonnull EntityEntry entry,
			@Nonnull Object[] values,
			@Nullable int[] dirtyProperties,
			@Nonnull Status status,
			@Nonnull EntityPersister persister,
			@Nonnull Object entity,
			@Nullable Object nextVersion) {
		// schedule the update
		// note that we intentionally do _not_ pass in currentPersistentState!
		final var action = new EntityUpdateAction(
						entry.getId(),
						values,
						dirtyProperties,
						event.hasDirtyCollection(),
						status == Status.DELETED && !entry.isModifiableEntity()
								? persister.getValues( entity )
								: entry.getLoadedState(),
						entry.getVersion(),
						nextVersion,
						entity,
						entry.getRowId(),
						persister,
						session
				);
		final var tracker = session.getPersistenceContextInternal().getCollectionFlushActionTracker();
		if ( tracker instanceof FlushProcessingContext flushProcessingContext
				&& flushProcessingContext.isSpeculative() ) {
			action.deferOwnerPreUpdate();
		}
		session.getActionQueue().addAction( action );
	}

	@Nullable
	private static int[] getDirtyProperties(@Nonnull FlushEntityEvent event, boolean intercepted) {
		final int[] dirtyProperties = event.getDirtyProperties();
		if ( event.isDirtyCheckPossible() && dirtyProperties == null ) {
			if ( !intercepted && !event.hasDirtyCollection() ) {
				throw new AssertionFailure( "dirty, but no dirty properties" );
			}
			else {
				// it was dirtied by a collection only
				return EMPTY_INT_ARRAY;
			}
		}
		else {
			return dirtyProperties;
		}
	}

	private static void logScheduleUpdate(
			@Nonnull EntityEntry entry,
			@Nonnull SessionFactoryImplementor factory,
			@Nonnull Status status,
			@Nonnull EntityPersister persister) {
		if ( EVENT_LISTENER_LOGGER.isTraceEnabled() ) {
			final String info = infoString( persister, entry.getId(), factory );
			if ( status == Status.DELETED ) {
				if ( !persister.isMutable() ) {
					EVENT_LISTENER_LOGGER.updatingImmutableDeletedEntity( info );
				}
				else if ( !entry.isModifiableEntity() ) {
					EVENT_LISTENER_LOGGER.updatingNonModifiableDeletedEntity( info );
				}
				else {
					EVENT_LISTENER_LOGGER.updatingDeletedEntity( info );
				}
			}
			else {
				EVENT_LISTENER_LOGGER.updatingEntity( info );
			}
		}
	}

	protected boolean handleInterception(@Nonnull FlushEntityEvent event) {
		//give the Interceptor a chance to modify property values
		final boolean intercepted = invokeInterceptor( event );
		//now we might need to recalculate the dirtyProperties array
		if ( event.isDirtyCheckPossible() ) {
			if ( intercepted ) {
				dirtyCheck( event );
			}
			else if ( hasPreUpdateCallbacks( event ) ) {
				dirtyCheckAfterPreUpdateCallbacks( event );
			}
		}
		return intercepted;
	}

	/**
	 * A {@link jakarta.persistence.PreUpdate @PreUpdate} callback may change a value in place,
	 * for example a field of an embedded value. Comparing the values before and after the
	 * callback can't detect that, since they're the same instance, so the dirty check is
	 * repeated after the callback. Otherwise an update which only writes the dirty columns
	 * (lazy attributes, {@link org.hibernate.annotations.DynamicUpdate @DynamicUpdate})
	 * would miss the change.
	 * <p>
	 * The properties which were dirty before the callbacks stay dirty: the update was already
	 * decided, and a callback may also undo a change in place.
	 */
	private void dirtyCheckAfterPreUpdateCallbacks(@Nonnull FlushEntityEvent event) {
		final int[] dirtyBeforeCallbacks = event.getDirtyProperties();
		dirtyCheck( event );
		event.setDirtyProperties( union( dirtyBeforeCallbacks, event.getDirtyProperties() ) );
	}

	@Nullable
	private static int[] union(@Nullable int[] first, @Nullable int[] second) {
		if ( first == null ) {
			return second;
		}
		else if ( second == null ) {
			return first;
		}
		else {
			return IntStream.concat( Arrays.stream( first ), Arrays.stream( second ) ).distinct().sorted().toArray();
		}
	}

	private static boolean hasPreUpdateCallbacks(@Nonnull FlushEntityEvent event) {
		final var entry = event.getEntityEntry();
		return entry.getStatus() != Status.DELETED
			&& entry.getPersister().getEntityCallbacks().hasRegisteredCallbacks( CallbackType.PRE_UPDATE );
	}

	protected boolean invokeInterceptor(@Nonnull FlushEntityEvent event) {
		final var entry = event.getEntityEntry();
		final Object entity = event.getEntity();
		final Object id = entry.getId();
		final Object[] values = event.getPropertyValues();
		final var persister = entry.getPersister();

		final var tracker = event.getSession().getPersistenceContextInternal().getCollectionFlushActionTracker();
		final boolean deferOwnerPreUpdate = tracker instanceof FlushProcessingContext flushProcessingContext
				&& flushProcessingContext.isSpeculative();
		final boolean isDirty = entry.getStatus() != Status.DELETED
				&& !deferOwnerPreUpdate
				&& event.getSession().callEntityLifecycleCallback(
						() -> persister.getEntityCallbacks().preUpdate( entity ) )
				&& copyState( entity, persister.getPropertyTypes(), values, event.getFactory() );

		final boolean stateModified = event.getSession().callInterceptorCallback(
				() -> event.getSession()
						.getInterceptor()
						.onFlushDirty(
								entity,
								id,
								values,
								entry.getLoadedState(),
								persister.getPropertyNames(),
								persister.getPropertyTypes()
						) );

		return stateModified || isDirty;
	}

	private boolean copyState(
			@Nonnull Object entity,
			@Nonnull Type[] types,
			@Nullable Object[] state,
			@Nonnull SessionFactoryImplementor factory) {
		// copy the entity state into the state array and return true if the state has changed
		final Object[] newState = currentState( entity, factory );
		boolean isDirty = false;
		for ( int index = 0, size = newState.length; index < size; index++ ) {
			if ( isDirty( types[index], state[index], newState[index] ) ) {
				isDirty = true;
				state[index] = newState[index];
			}
		}
		return isDirty;
	}

	@Nonnull
	private static Object[] currentState(@Nonnull Object entity, @Nonnull SessionFactoryImplementor factory) {
		return factory.getMappingMetamodel()
				.getEntityDescriptor( entity.getClass() )
				.getEntityPersister()
				.getValues( entity );
	}

	private static boolean isDirty(@Nonnull Type types, @Nullable Object state, @Nullable Object newState) {
		return state == UNFETCHED_PROPERTY && newState != UNFETCHED_PROPERTY
			|| state != newState && !types.isEqual( state, newState );
	}

	/**
	 * Convenience method to retrieve an entities next version value
	 */
	private @Nullable Object getNextVersion(@Nonnull FlushEntityEvent event) {
		final var entry = event.getEntityEntry();
		final var persister = entry.getPersister();
		if ( persister.isVersioned() ) {
			final Object[] values = event.getPropertyValues();
			final Object nextVersion =
					isVersionIncrementRequired( event, entry )
							? incrementVersion( event.getEntity(), entry.getVersion(), persister, event.getSession() )
							: entry.getVersion(); //use the current version
			setVersion( values, nextVersion, persister );
			return nextVersion;
		}
		else {
			return null;
		}
	}

	private static boolean isVersionIncrementRequired(@Nonnull FlushEntityEvent event, @Nonnull EntityEntry entry) {
		if ( entry.getStatus() == Status.DELETED ) {
			return false;
		}
		else {
			final int[] dirtyProperties = event.getDirtyProperties();
			return dirtyProperties == null
				|| Versioning.isVersionIncrementRequired(
					dirtyProperties,
					event.hasDirtyCollection(),
					event.getEntityEntry().getPersister().getPropertyVersionability()
				);
		}
	}

	/**
	 * Performs all necessary checking to determine if an entity needs an SQL update
	 * to synchronize its state to the database. Modifies the event by side effect!
	 * Note: this method is quite slow, avoid calling if possible!
	 */
	protected final boolean isUpdateNecessary(@Nonnull FlushEntityEvent event) {
		return !event.isDirtyCheckPossible()
			|| event.hasDirtyProperties()
			|| hasDirtyCollections( event );
	}

	private boolean hasDirtyCollections(@Nonnull FlushEntityEvent event) {
		final var entityEntry = event.getEntityEntry();
		final var persister = entityEntry.getPersister();
		if ( isCollectionDirtyCheckNecessary( persister, entityEntry.getStatus() ) ) {
			final boolean hasDirtyCollections = hasDirtyCollections( event, persister );
			event.setHasDirtyCollection( hasDirtyCollections );
			return hasDirtyCollections;
		}
		else {
			return false;
		}
	}

	private static boolean hasDirtyCollections(@Nonnull FlushEntityEvent event, @Nonnull EntityPersister persister) {
		final boolean includeNonVersionedCollections = hasUpdateCallbacks( persister );
		final var visitor = new DirtyCollectionSearchVisitor(
				event.getEntity(),
				event.getSession(),
				persister.getPropertyVersionability(),
				includeNonVersionedCollections
		);
		final Object[] values = event.getPropertyValues();
		assert values != null;
		visitor.processEntityPropertyValues( values, persister.getPropertyTypes() );
		return visitor.wasDirtyCollectionFound();
	}

	private boolean isCollectionDirtyCheckNecessary(@Nonnull EntityPersister persister, @Nonnull Status status) {
		return ( status == Status.MANAGED || status == Status.READ_ONLY )
			&& persister.hasCollections()
			&& ( persister.isVersioned() || persister.getAuditMapping() != null || hasUpdateCallbacks( persister ) );
	}

	private static boolean hasUpdateCallbacks(@Nonnull EntityPersister persister) {
		final var entityCallbacks = persister.getEntityCallbacks();
		return entityCallbacks.hasRegisteredCallbacks( CallbackType.PRE_UPDATE )
			|| entityCallbacks.hasRegisteredCallbacks( CallbackType.POST_UPDATE );
	}

	/**
	 * Perform a dirty check, and attach the results to the event
	 */
	protected void dirtyCheck(@Nonnull final FlushEntityEvent event) {
		int[] dirtyProperties = getDirtyProperties( event );
		event.setDatabaseSnapshot( null );
		if ( dirtyProperties == null ) {
			// do the dirty check the hard way
			dirtyProperties = performDirtyCheck( event );
		}
		else {
			// the Interceptor, SelfDirtinessTracker, or CustomEntityDirtinessStrategy
			// already handled the dirty check for us
			event.setDirtyProperties( dirtyProperties );
			event.setDirtyCheckHandledByInterceptor( true );
			event.setDirtyCheckPossible( true );
		}
		logDirtyProperties( event.getEntityEntry(), dirtyProperties );
	}

	@Nullable
	private static int[] performDirtyCheck(@Nonnull FlushEntityEvent event) {
		final var session = event.getSession();
		final boolean dirtyCheckPossible;
		int[] dirtyProperties = null;
		final var eventMonitor = session.getEventMonitor();
		final var dirtyCalculationEvent = eventMonitor.beginDirtyCalculationEvent();
		final var entry = event.getEntityEntry();
		final var persister = entry.getPersister();
		try {
			session.getEventListenerManager().dirtyCalculationStart();
			// object loaded by update()
			final Object[] values = event.getPropertyValues();
			final Object[] loadedState = entry.getLoadedState();
			final Object entity = event.getEntity();
			if ( loadedState != null ) {
				// dirty check against the usual snapshot of the entity
				dirtyProperties = persister.findDirty( values, loadedState, entity, session );
				dirtyCheckPossible = true;
			}
			else if ( entry.getStatus() == Status.DELETED && !entry.isModifiableEntity() ) {
				// A non-modifiable (e.g., read-only or immutable) entity needs to have
				// references to transient entities set to null before being deleted.
				// No other fields should be updated.
				if ( values != entry.getDeletedState() ) {
					throw new IllegalStateException( "Entity has status DELETED but values != entry.getDeletedState" );
				}
				// Even if loadedState == null, we can dirty-check by comparing currentState and
				// entry.getDeletedState() because the only fields to be updated are those that
				// refer to transient entities that are being set to null.
				// - currentState contains the entity's current property values.
				// - entry.getDeletedState() contains the entity's current property values with
				//   references to transient entities set to null.
				// - dirtyProperties will only contain properties that refer to transient entities
				final Object[] currentState = persister.getValues( event.getEntity() );
				dirtyProperties = persister.findDirty( entry.getDeletedState(), currentState, entity, session );
				dirtyCheckPossible = true;
			}
			else {
				// dirty check against the database snapshot, if possible/necessary
				final Object[] databaseSnapshot = getDatabaseSnapshot( persister, entry.getId(), session );
				if ( databaseSnapshot != null ) {
					dirtyProperties = persister.findModified( databaseSnapshot, values, entity, session );
					dirtyCheckPossible = true;
					event.setDatabaseSnapshot( databaseSnapshot );
				}
				else {
					dirtyCheckPossible = false;
				}
			}
			event.setDirtyProperties( dirtyProperties );
			event.setDirtyCheckHandledByInterceptor( false );
			event.setDirtyCheckPossible( dirtyCheckPossible );
		}
		finally {
			eventMonitor.completeDirtyCalculationEvent( dirtyCalculationEvent, session, persister, entry, dirtyProperties );
			session.getEventListenerManager().dirtyCalculationEnd( dirtyProperties != null );
		}
		return dirtyProperties;
	}

	/**
	 * Attempt to get the dirty properties from either the Interceptor,
	 * the bytecode enhancement, or a custom dirtiness strategy.
	 */
	@Nullable
	private static int[] getDirtyProperties(@Nonnull FlushEntityEvent event) {
		final int[] dirtyProperties = getDirtyPropertiesFromInterceptor( event );
		if ( dirtyProperties != null ) {
			return dirtyProperties;
		}
		else {
			final Object entity = event.getEntity();
			return isSelfDirtinessTracker( entity ) && asManagedEntity( entity ).$$_hibernate_useTracker()
					? getDirtyPropertiesFromSelfDirtinessTracker( asSelfDirtinessTracker( entity ), event )
					: getDirtyPropertiesFromCustomEntityDirtinessStrategy( event );
		}
	}

	@Nullable
	private static int[] getDirtyPropertiesFromInterceptor(@Nonnull FlushEntityEvent event) {
		final var entry = event.getEntityEntry();
		final var persister = entry.getPersister();
		return event.getSession().callInterceptorCallback(
				() -> event.getSession().getInterceptor().findDirty(
						event.getEntity(),
						entry.getId(),
						event.getPropertyValues(),
						entry.getLoadedState(),
						persister.getPropertyNames(),
						persister.getPropertyTypes()
				) );
	}

	@Nullable
	private static int[] getDirtyPropertiesFromCustomEntityDirtinessStrategy(@Nonnull FlushEntityEvent event) {
		final var strategy = event.getFactory().getCustomEntityDirtinessStrategy();
		final var entity = event.getEntity();
		final var persister = event.getEntityEntry().getPersister();
		final var session = event.getSession();
		if ( !strategy.canDirtyCheck( entity, persister, session ) ) {
			return null;
		}
		// see if the custom dirtiness strategy can tell us...
		class DirtyCheckContextImpl implements CustomEntityDirtinessStrategy.DirtyCheckContext {
			private int[] found;
			@Override
			public void doDirtyChecking(@Nonnull CustomEntityDirtinessStrategy.AttributeChecker attributeChecker) {
				found = new DirtyCheckAttributeInfoImpl( event ).visitAttributes( attributeChecker );
				if ( found.length == 0 ) {
					found = null;
				}
			}
		}
		final var context = new DirtyCheckContextImpl();
		strategy.findDirty( entity, persister, session, context );
		return context.found;
	}

	@Nonnull
	private static int[] getDirtyPropertiesFromSelfDirtinessTracker(@Nonnull SelfDirtinessTracker tracker, @Nonnull FlushEntityEvent event) {
		final var entry = event.getEntityEntry();
		final var persister = entry.getPersister();
		return tracker.$$_hibernate_hasDirtyAttributes() || persister.hasMutableProperties()
				? resolveDirtyAttributeIndex( tracker, event, persister, entry )
				: EMPTY_INT_ARRAY;
	}

	@Nonnull
	private static int[] resolveDirtyAttributeIndex(
			@Nonnull SelfDirtinessTracker tracker,
			@Nonnull FlushEntityEvent event,
			@Nonnull EntityPersister persister,
			@Nonnull EntityEntry entry) {
		return persister.resolveDirtyAttributeIndexes(
				event.getPropertyValues(),
				entry.getLoadedState(),
				tracker.$$_hibernate_getDirtyAttributes(),
				event.getSession()
		);
	}

	private static class DirtyCheckAttributeInfoImpl implements CustomEntityDirtinessStrategy.AttributeInformation {
		private final FlushEntityEvent event;
		private final EntityPersister persister;
		private final int numberOfAttributes;
		private int index;

		private DirtyCheckAttributeInfoImpl(@Nonnull FlushEntityEvent event) {
			this.event = event;
			this.persister = event.getEntityEntry().getPersister();
			this.numberOfAttributes = persister.getPropertyNames().length;
		}

		@Override
		public @Nonnull EntityPersister getContainingPersister() {
			return persister;
		}

		@Override
		public int getAttributeIndex() {
			return index;
		}

		@Override
		public @Nonnull String getName() {
			return persister.getPropertyNames()[index];
		}

		@Override
		public @Nonnull Type getType() {
			return persister.getPropertyTypes()[index];
		}

		@Override
		public @Nonnull Object getCurrentValue() {
			return event.getPropertyValues()[index];
		}

		Object[] databaseSnapshot;

		@Override
		public @Nullable Object getLoadedValue() {
			if ( databaseSnapshot == null ) {
				databaseSnapshot = getDatabaseSnapshot( persister, event.getEntityEntry().getId(), event.getSession() );
			}
			return databaseSnapshot[index];
		}

		@Nonnull
		public int[] visitAttributes(@Nonnull CustomEntityDirtinessStrategy.AttributeChecker attributeChecker) {
			databaseSnapshot = null;
			final int[] indexes = new int[numberOfAttributes];
			int count = 0;
			for ( index = 0; index < numberOfAttributes; index++ ) {
				if ( attributeChecker.isDirty( this ) ) {
					indexes[count++] = index;
				}
			}
			return Arrays.copyOf( indexes, count );
		}
	}

	private void logDirtyProperties(@Nonnull EntityEntry entry, @Nullable int[] dirtyProperties) {
		if ( dirtyProperties != null && dirtyProperties.length > 0 && EVENT_LISTENER_LOGGER.isTraceEnabled() ) {
			final var persister = entry.getPersister();
			final String[] allPropertyNames = persister.getPropertyNames();
			final String[] dirtyPropertyNames = new String[dirtyProperties.length];
			for ( int i = 0; i < dirtyProperties.length; i++ ) {
				dirtyPropertyNames[i] = allPropertyNames[dirtyProperties[i]];
			}
			EVENT_LISTENER_LOGGER.foundDirtyProperties(
					infoString( persister.getEntityName(), entry.getId() ),
					Arrays.toString( dirtyPropertyNames )
			);
		}
	}

	@Nullable
	private static Object[] getDatabaseSnapshot(
			@Nonnull EntityPersister persister,
			@Nonnull Object id,
			@Nonnull SessionImplementor session) {
		final var persistenceContext = session.getPersistenceContextInternal();
		if ( persister.isSelectBeforeUpdateRequired() ) {
			final Object[] snapshot = persistenceContext.getDatabaseSnapshot( id, persister );
			if ( snapshot == null ) {
				//do we even really need this? the update will fail anyway
				final var statistics = session.getFactory().getStatistics();
				if ( statistics.isStatisticsEnabled() ) {
					statistics.optimisticFailure( persister.getEntityName() );
				}
				throw new StaleObjectStateException( persister.getEntityName(), id );
			}
			return snapshot;
		}
		// TODO: optimize away this lookup for entities w/o unsaved-value="undefined"
		return persistenceContext.getCachedDatabaseSnapshot( session.generateEntityKey( id, persister ) );
	}
}
