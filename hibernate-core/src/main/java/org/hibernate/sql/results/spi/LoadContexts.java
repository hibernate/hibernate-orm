package org.hibernate.sql.results.spi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.Hibernate;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.spi.StandardStack;
import org.hibernate.sql.results.graph.collection.LoadingCollectionEntry;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingState;

import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;

/**
 * Maintains a Stack of processing state related to performing load operations.
 * The state is defined by {@link JdbcValuesSourceProcessingState} which
 * encapsulates the data to be processed by the load whether the data comes from
 * a ResultSet or second-level cache hit.
 *
 * @author Steve Ebersole
 */
public class LoadContexts {

	private final PersistenceContext persistenceContext;
	private final StandardStack<JdbcValuesSourceProcessingState> jdbcValuesSourceProcessingStateStack = new StandardStack<>();

	private IdentityHashMap<Object, Object[]> loadingEmbeddables;
	private HashMap<String, IdentityHashMap<Object, Object>> identifierForeignKeys;
	private List<Runnable> collectionSnapshots;
	private List<JdbcValuesSourceProcessingState> deferredPostLoads;
	private List<Runnable> cachedPostLoads;
	private boolean hasDeferredCollectionAssignments;

	public LoadContexts(PersistenceContext persistenceContext) {
		this.persistenceContext = persistenceContext;
	}

	public void register(JdbcValuesSourceProcessingState state) {
		jdbcValuesSourceProcessingStateStack.push( state );
	}

	public void deregister(JdbcValuesSourceProcessingState state) {
		final var previous = jdbcValuesSourceProcessingStateStack.pop();
		if ( previous != state ) {
			throw new IllegalStateException( "Illegal pop() with non-matching JdbcValuesSourceProcessingState" );
		}
		if ( jdbcValuesSourceProcessingStateStack.isEmpty() ) {
			clearDeferredState();
		}
	}

	public @Nullable JdbcValuesSourceProcessingState getRootProcessingState() {
		return jdbcValuesSourceProcessingStateStack.getRoot();
	}

	public void collectionAssignmentRegistered() {
		hasDeferredCollectionAssignments = true;
	}

	public boolean hasDeferredCollectionAssignments() {
		return hasDeferredCollectionAssignments;
	}

	public void registerCachedPostLoad(Runnable action) {
		if ( cachedPostLoads == null ) {
			cachedPostLoads = new ArrayList<>();
		}
		cachedPostLoads.add( action );
	}

	public boolean deferPostLoad(JdbcValuesSourceProcessingState state) {
		if ( hasDeferredCollectionAssignments && getRootProcessingState() != null && getRootProcessingState() != state ) {
			if ( deferredPostLoads == null ) {
				deferredPostLoads = new ArrayList<>();
			}
			// Loading is complete even though callbacks must wait for outer collection assignments.
			final var loaded = state.getLoadingEntityHolders();
			if ( loaded != null ) {
				for ( var holder : loaded ) {
					holder.resetEntityInitialier();
				}
			}
			final var reloaded = state.getReloadedEntityHolders();
			if ( reloaded != null ) {
				for ( var holder : reloaded ) {
					holder.resetEntityInitialier();
				}
			}
			deferredPostLoads.add( state );
			return true;
		}
		return false;
	}

	/**
	 * Record the foreign key of an association in a composite identifier.
	 * Nested loads can use the value from the row before the target's
	 * properties have been assigned. The registration lasts until the
	 * outermost load finishes.
	 *
	 * @param property the name of the referenced unique key property
	 * @param target the target entity instance, unproxied
	 * @param value the foreign key assembled from the row
	 * @since 8.1
	 */
	public void registerIdentifierForeignKey(String property, @Nullable Object target, Object value) {
		if ( target == null || isLoadingFinished() ) {
			return;
		}
		if ( identifierForeignKeys == null ) {
			identifierForeignKeys = new HashMap<>();
		}
		identifierForeignKeys.computeIfAbsent( property, key -> new IdentityHashMap<>() ).put( target, value );
	}

	/**
	 * Look up the foreign key registered for the given property and target
	 * by entity instance identity, without initializing a proxy.
	 *
	 * @return the value from the row, or {@code null} if no value is
	 *         registered or the target is an uninitialized proxy
	 * @see #registerIdentifierForeignKey(String, Object, Object)
	 * @since 8.1
	 */
	public @Nullable Object getIdentifierForeignKey(String property, @Nullable Object target) {
		final var values = identifierForeignKeys == null ? null : identifierForeignKeys.get( property );
		return values != null && target != null && Hibernate.isInitialized( target )
				? values.get( Hibernate.unproxy( target ) )
				: null;
	}

	/**
	 * Retain hydrated values while an embeddable's collection properties are unset.
	 * Snapshots and cache entries must use these values instead of constructor defaults.
	 */
	public void registerLoadingEmbeddable(Object instance, Object[] values) {
		if ( loadingEmbeddables == null ) {
			loadingEmbeddables = new IdentityHashMap<>();
		}
		loadingEmbeddables.putIfAbsent( instance, values.clone() );
	}

	public boolean hasLoadingEmbeddables() {
		return loadingEmbeddables != null;
	}

	public @Nullable Object[] getLoadingEmbeddableValues(Object instance) {
		return loadingEmbeddables == null ? null : loadingEmbeddables.get( instance );
	}

	public void registerCollectionSnapshot(Runnable action) {
		if ( collectionSnapshots == null ) {
			collectionSnapshots = new ArrayList<>();
		}
		collectionSnapshots.add( action );
	}

	public boolean hasCollectionSnapshots() {
		return collectionSnapshots != null;
	}

	public void finishCollectionSnapshots() {
		final var snapshots = collectionSnapshots;
		collectionSnapshots = null;
		if ( snapshots != null ) {
			for ( var snapshot : snapshots ) {
				snapshot.run();
			}
		}
	}

	public void finishCollectionAssignments() {
		loadingEmbeddables = null;
		hasDeferredCollectionAssignments = false;
		final var postLoads = deferredPostLoads;
		deferredPostLoads = null;
		if ( postLoads != null ) {
			for ( var postLoad : postLoads ) {
				postLoad.finishUp();
			}
		}
		final var cachedActions = cachedPostLoads;
		cachedPostLoads = null;
		if ( cachedActions != null ) {
			for ( var action : cachedActions ) {
				action.run();
			}
		}
	}

	private void clearDeferredState() {
		identifierForeignKeys = null;
		loadingEmbeddables = null;
		collectionSnapshots = null;
		deferredPostLoads = null;
		cachedPostLoads = null;
		hasDeferredCollectionAssignments = false;
	}

	public boolean isLoadingFinished() {
		return jdbcValuesSourceProcessingStateStack.getRoot() == null;
	}

	public LoadingCollectionEntry findLoadingCollectionEntry(final CollectionKey collectionKey) {
		return jdbcValuesSourceProcessingStateStack.findCurrentFirstWithParameter( collectionKey, JdbcValuesSourceProcessingState::findLoadingCollectionLocally );
	}

	/**
	 * Retrieves the persistence context to which this is bound.
	 *
	 * @return The persistence context to which this is bound.
	 */
	public PersistenceContext getPersistenceContext() {
		return persistenceContext;
	}

	/**
	 * Release internal state associated with *all* result sets.
	 * <p>
	 * This is intended as a "failsafe" process to make sure we get everything
	 * cleaned up and released.
	 */
	public void cleanup() {
		if ( ! jdbcValuesSourceProcessingStateStack.isEmpty() ) {
			CORE_LOGGER.debug( "LoadContexts still contained JdbcValuesSourceProcessingState registrations on cleanup" );
		}
		jdbcValuesSourceProcessingStateStack.clear();
		clearDeferredState();
	}

}
