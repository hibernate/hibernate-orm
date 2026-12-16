package org.hibernate.engine.extension.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.extension.spi.Extensible;
import org.hibernate.engine.extension.spi.Extension;

/// Extensions are local to the owning instance and are never serialized.
public abstract class AbstractExtensible implements Extensible, ExtensionSnapshotSource {
	private @Nullable Map<Class<? extends Extension>, Extension> extensions;
	private boolean frozen;

	@Override
	@Nullable
	public final <E extends Extension> E getExtension(@Nonnull Class<E> extension) {
		return extensions == null ? null : extension.cast( extensions.get( extension ) );
	}

	@Override
	@Nonnull
	public final <E extends Extension> E getOrCreateExtension(@Nonnull Class<E> extension, @Nonnull Supplier<? extends E> creator) {
		final var existing = getExtension( extension );
		return existing == null ? createExtension( extension, creator ) : existing;
	}

	protected final <E extends Extension> E createExtension(@Nonnull Class<E> extension, @Nonnull Supplier<? extends E> creator) {
		if ( frozen ) {
			throw new IllegalStateException( "Too late to install extension " + extension.getName() );
		}
		final var created = Objects.requireNonNull( creator.get() );
		if ( extensions == null ) {
			extensions = new HashMap<>();
		}
		extensions.put( extension, created );
		return created;
	}

	/// Immutable registration snapshot for the integration handoff.
	@Override
	public final Map<Class<? extends Extension>, Extension> snapshotExtensions() {
		return extensions == null ? Map.of() : Map.copyOf( extensions );
	}

	/// Prevent further additions before the owner is shared between threads.
	protected final void freezeExtensions() {
		frozen = true;
	}
}
