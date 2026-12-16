package org.hibernate.encryption.internal;

import java.util.Base64;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.KeyRequest;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;

/// Supplies the Base64-encoded key given by
/// [hibernate.encryption.key][org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY].
public final class StandardKeyManagementService extends AbstractKeyManagementService {
	private final @Nullable Object key;
	private final @Nullable String next;

	public StandardKeyManagementService(@Nullable Object key, @Nullable String next, int version) {
		super( version, next != null );
		this.key = key;
		this.next = next;
	}

	@Override
	public void supplyKey(KeyRequest<?> request) {
		final var value = isNextVersion( request.version() ) ? next : key;
		supply( request, decode( value instanceof String text ? text : "" ) );
	}

	private static byte[] decode(String text) {
		if ( text.length() == 44 ) {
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
		return "StandardKeyManagementService[****]";
	}
}
