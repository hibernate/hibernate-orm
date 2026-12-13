package org.hibernate.encryption.internal;

import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

/// The built-in providers number successive keys from 1 to 255.
abstract class AbstractEncryptionKeyProvider implements EncryptionKeyProvider {
	private final int current;
	private final @Nullable Integer next;

	AbstractEncryptionKeyProvider(int version, boolean rotating) {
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
