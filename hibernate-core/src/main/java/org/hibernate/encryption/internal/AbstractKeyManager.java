package org.hibernate.encryption.internal;

import java.util.Arrays;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.encryption.spi.KeyRequest;

/// The built-in implementations number successive keys from 1 to 255.
abstract class AbstractKeyManager implements KeyManager {
	private final int current;
	private final @Nullable Integer next;

	AbstractKeyManager(int version, boolean rotating) {
		current = version;
		next = rotating ? version % 255 + 1 : null;
	}

	@Override
	public int getCurrentVersion() {
		return current;
	}

	@Override
	public @Nullable Integer getNextVersion() {
		return next;
	}

	static void supply(@Nonnull KeyRequest request, @Nonnull byte[] key) {
		try {
			request.supply( key );
		}
		finally {
			Arrays.fill( key, (byte) 0 );
		}
	}

	boolean isNextVersion(int version) {
		if ( version == current ) {
			return false;
		}
		if ( next != null && version == next ) {
			return true;
		}
		throw new MappingException( "Unknown encryption key version " + version );
	}
}
