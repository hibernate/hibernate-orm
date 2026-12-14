package org.hibernate.sql.results.internal;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import jakarta.annotation.Nullable;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.results.graph.collection.CollectionInitializer;
import org.hibernate.sql.results.graph.collection.LoadingCollectionEntry;

/**
 * Represents a collection currently being loaded.
 *
 * @author Steve Ebersole
 */
public class LoadingCollectionEntryImpl implements LoadingCollectionEntry {
	private final CollectionPersister collectionDescriptor;
	private final CollectionInitializer<?> initializer;
	private final Object key;
	private final PersistentCollection<?> collectionInstance;
	private final List<Object> loadingState = new ArrayList<>();
	private Object firstResultRowIdentifier;
	private Object[] firstParallelRow;
	private Map<PersistentCollection<?>, Object[]> firstNestedRows;
	private List<Runnable> completionActions;

	public LoadingCollectionEntryImpl(
			CollectionPersister collectionDescriptor,
			CollectionInitializer<?> initializer,
			Object key,
			PersistentCollection<?> collectionInstance) {
		this.collectionDescriptor = collectionDescriptor;
		this.initializer = initializer;
		this.key = key;
		this.collectionInstance = collectionInstance;

		collectionInstance.beforeInitialize( collectionDescriptor, -1 );
		collectionInstance.beginRead();
	}

	@Override public CollectionPersister getCollectionDescriptor() {
		return collectionDescriptor;
	}

	/**
	 * Access to the initializer that is responsible for initializing this collection
	 */
	@Override public CollectionInitializer<?> getInitializer() {
		return initializer;
	}

	@Override public Object getKey() {
		return key;
	}

	@Override public PersistentCollection<?> getCollectionInstance() {
		return collectionInstance;
	}

	@Override
	public void load(Consumer<List<Object>> loadingEntryConsumer) {
		loadingEntryConsumer.accept( loadingState );
	}

	@Override
	public <T> void load(T arg1, BiConsumer<T, List<Object>> loadingEntryConsumer) {
		loadingEntryConsumer.accept( arg1, loadingState );
	}

	@Override
	public <T> void load(Object resultRowIdentifier, T argument, BiConsumer<T, List<Object>> consumer) {
		if ( firstResultRowIdentifier == null ) {
			firstResultRowIdentifier = resultRowIdentifier;
		}
		if ( resultRowIdentifier == null || resultRowIdentifier.equals( firstResultRowIdentifier ) ) {
			consumer.accept( argument, loadingState );
		}
	}

	/// A parallel fetch repeats the bag once for each row. A nested fetch
	/// repeats a bag element once for each row of its own collection.
	/// Remember the first key for each fetch, separately for each nested
	/// collection instance, and keep every occurrence of that key.
	public boolean acceptCollectionRow(
			int fetchIndex,
			int fetchCount,
			@Nullable PersistentCollection<?> nestedCollection,
			Object key
	) {
		final Object[] first;
		if ( nestedCollection == null ) {
			if ( firstParallelRow == null ) {
				firstParallelRow = new Object[fetchCount];
			}
			first = firstParallelRow;
		}
		else {
			if ( firstNestedRows == null ) {
				firstNestedRows = new IdentityHashMap<>();
			}
			var row = firstNestedRows.get( nestedCollection );
			if ( row == null ) {
				row = new Object[fetchCount];
				firstNestedRows.put( nestedCollection, row );
			}
			first = row;
		}
		if ( first[fetchIndex] == null ) {
			first[fetchIndex] = key;
			return true;
		}
		return Objects.deepEquals( first[fetchIndex], key );
	}

	@Override
	public void registerCompletionAction(Runnable action) {
		if ( completionActions == null ) {
			completionActions = new ArrayList<>();
		}
		completionActions.add( action );
	}

	@Override public void finishLoading(ExecutionContext executionContext) {
		collectionInstance.injectLoadedState(
				getCollectionDescriptor().getAttributeMapping(),
				loadingState
		);

		final boolean hasNoQueuedAdds = collectionInstance.endRead();
		final SharedSessionContractImplementor session = executionContext.getSession();
		final PersistenceContext persistenceContext = session.getPersistenceContextInternal();
		final CollectionPersister collectionDescriptor = getCollectionDescriptor();

		ResultsHelper.finalizeCollectionLoading(
				persistenceContext,
				collectionDescriptor,
				collectionInstance,
				getKey(),
				hasNoQueuedAdds,
				initializer.getFetchOptions().cacheStoreMode()
		);
		final var actions = completionActions;
		completionActions = null;
		if ( actions != null ) {
			for ( var action : actions ) {
				action.run();
			}
		}
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + "(" + getCollectionDescriptor().getNavigableRole().getFullPath() + "#" + getKey() + ")";
	}
}
