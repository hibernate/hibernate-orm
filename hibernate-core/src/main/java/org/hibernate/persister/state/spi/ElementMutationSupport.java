package org.hibernate.persister.state.spi;

import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

/// Maintains the state of an entity when a one-to-many collection writes
/// a foreign key or index to its row. The element's [StateManagement]
/// supplies one instance per collection role. Work for a particular flush
/// belongs to the returned callback.
///
/// @since 8.1
@Incubating(since = "8.1")
public interface ElementMutationSupport {
	/// The collection writes no element state requiring additional work.
	ElementMutationSupport NONE = (collection, key, session) -> null;

	/// Capture the state needed when planning a write and return the work
	/// to perform after execution, or null if there is none.
	@Nullable
	Consumer<SharedSessionContractImplementor> prepareDeferredWrite(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull SharedSessionContractImplementor session
	);

	/// Work to perform immediately before the first remove-all statement.
	/// Only then can the affected rows be reliably identified.
	@Nullable
	default Consumer<SharedSessionContractImplementor> prepareDeferredRemoval(@Nonnull Object key) {
		return null;
	}

	/// Prepare the work to perform after an immediate write. The collection
	/// snapshot is still available at that point.
	@Nullable
	default Consumer<SharedSessionContractImplementor> prepareImmediateWrite(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull SharedSessionContractImplementor session
	) {
		return prepareDeferredWrite( collection, key, session );
	}

	/// Capture the affected elements before an immediate removal and
	/// return the work to perform after the removal.
	@Nullable
	default Consumer<SharedSessionContractImplementor> prepareImmediateRemoval(
			@Nonnull Object key,
			@Nonnull SharedSessionContractImplementor session
	) {
		return null;
	}
}
