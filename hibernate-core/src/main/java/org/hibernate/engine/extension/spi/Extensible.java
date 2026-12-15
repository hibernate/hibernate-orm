package org.hibernate.engine.extension.spi;

import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;

/// A bootstrap context, session factory, or session with its own extensions.
/// Each extension type has at most one instance per scope.
///
/// @since 8.1
@Incubating(since = "8.1")
public interface Extensible {
	/// Return the extension of the given type, or null if it is absent.
	@Nullable
	<E extends Extension> E getExtension(@Nonnull Class<E> extension);

	/// Return the extension of the given type, creating it if absent.
	/// Session factory extensions must be installed during integration,
	/// before the factory is shared between threads.
	///
	/// @throws IllegalStateException if the extension is absent and
	///         session factory integration is complete
	@Nonnull
	<E extends Extension> E getOrCreateExtension(@Nonnull Class<E> extension, @Nonnull Supplier<? extends E> creator);
}
