package org.hibernate.persister.state.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;

/// The context in which a [StateManagement] creates the
/// [auxiliary mapping][org.hibernate.metamodel.mapping.AuxiliaryMapping]
/// of an entity or collection.
///
/// Auxiliary mappings are created while the mapping model is itself being
/// created, so the attribute mappings of an entity might not yet exist. A
/// state management strategy which depends on them should resolve them in
/// an [initialization callback][#registerInitializationCallback].
///
/// @author Gavin King
/// @since 8.0
@Incubating(since = "8.0")
public interface AuxiliaryMappingCreationContext {
	/// The context in which the runtime model is created, which provides
	/// the dialect, the type configuration, the boot model, and settings.
	@Nonnull
	RuntimeModelCreationContext getCreationContext();

	/// The persister for the entity with the given name, whose mapping model
	/// might not yet be fully created, or `null` if there is no such entity.
	@Nullable
	EntityPersister getEntityPersister(@Nonnull String entityName);

	/// Registers a callback to be invoked once the persisters of all entities
	/// and collections have created their mapping models.
	///
	/// @param description a description of the callback, used in errors
	/// @param callback the callback
	void registerInitializationCallback(@Nonnull String description, @Nonnull InitializationCallback callback);

	/// A callback invoked once the mapping model has been created.
	@FunctionalInterface
	interface InitializationCallback {
		/// Completes the initialization of an auxiliary mapping.
		///
		/// @return `true` if initialization is complete, or `false` if the
		///         callback must be invoked again, after the other callbacks
		boolean process();
	}
}
