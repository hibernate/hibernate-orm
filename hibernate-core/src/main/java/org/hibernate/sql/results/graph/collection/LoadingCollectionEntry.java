package org.hibernate.sql.results.graph.collection;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.sql.exec.spi.ExecutionContext;

/**
 * Represents a collection currently being loaded.
 *
 * @author Steve Ebersole
 */
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT })
public interface LoadingCollectionEntry {
	/**
	 * The descriptor for the collection being loaded
	 */
	CollectionPersister getCollectionDescriptor();

	/**
	 * The initializer responsible for the loading
	 */
	CollectionInitializer<?> getInitializer();

	/**
	 * The collection key.
	 */
	Object getKey();

	/**
	 * The collection instance being loaded
	 */
	PersistentCollection<?> getCollectionInstance();

	/**
	 * Callback for row loading.  Allows delayed List creation
	 */
	void load(Consumer<List<Object>> loadingEntryConsumer);

	/**
	 * Callback for row loading.  Allows delayed List creation
	 */
	default <T> void load(T arg1, BiConsumer<T, List<Object>> loadingEntryConsumer) {
		load( list -> loadingEntryConsumer.accept( arg1, list ) );
	}

	/// Load collection rows for one original query row per owner. Other original
	/// rows may repeat that owner and must not multiply the elements of a bag.
	default <T> void load(Object resultRowIdentifier, T argument, BiConsumer<T, List<Object>> consumer) {
		load( argument, consumer );
	}

	/**
	 * Complete the load
	 */
	void finishLoading(ExecutionContext executionContext);

	/**
	 * Run an assignment after the collection has been initialized and its
	 * database snapshot and cache entry have been established.
	 */
	void registerCompletionAction(Runnable action);
}
