package org.hibernate.encryption.internal;

import java.util.Base64;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;

/// Supplies the Base64-encoded key given by
/// [hibernate.encryption.key][org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY].
public final class StandardEncryptionKeyProvider implements EncryptionKeyProvider {
	private final @Nullable Object key;

	public StandardEncryptionKeyProvider(@Nullable Object key) {
		this.key = key;
	}

	@Override
	public @Nonnull byte[] getKey(@Nullable String tenantIdentifier) {
		if ( key instanceof String text && text.length() == 44 ) {
			try {
				final byte[] bytes = Base64.getDecoder().decode( text );
				if ( bytes.length == 32 ) {
					return bytes;
				}
			}
			catch (IllegalArgumentException ignored) {
				// Do not include the key or the decoder exception in diagnostics.
			}
		}
		throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY
				+ "' to contain a Base64-encoded random 32-byte key" );
	}

	@Override
	public @Nonnull String toString() {
		return "StandardEncryptionKeyProvider[****]";
	}
}
