package org.hibernate.sql.results.graph.collection;

import java.util.function.Consumer;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import jakarta.annotation.Nullable;

/**
 * Initializer implementation for initializing collections (plural attributes)
 *
 * @author Steve Ebersole
 */
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT })
public interface CollectionInitializer<Data extends InitializerData> extends InitializerParent<Data> {
	@Override
	PluralAttributeMapping getInitializedPart();

	default CollectionPersister getInitializingCollectionDescriptor() {
		return getInitializedPart().getCollectionDescriptor();
	}

	@Nullable PersistentCollection<?> getCollectionInstance(Data data);

	default @Nullable PersistentCollection<?> getCollectionInstance(RowProcessingState rowProcessingState) {
		return getCollectionInstance( getData( rowProcessingState ) );
	}

	default FetchOptions getFetchOptions() {
		return FetchOptions.NONE;
	}

	/**
	 * Defer assignment of a collection being fetched until its contents are
	 * available. Return {@code false} when the value may be assigned now.
	 */
	default boolean deferAssignment(RowProcessingState rowProcessingState, Consumer<Object> assignment) {
		return false;
	}

	@Override
	default boolean isCollectionInitializer() {
		return true;
	}

	@Override
	default CollectionInitializer<?> asCollectionInitializer() {
		return this;
	}
}
