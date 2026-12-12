package org.hibernate.encryption.internal;

import java.security.GeneralSecurityException;
import java.security.KeyStore;

import jakarta.annotation.Nonnull;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

/// Supplies the master key from a [KeyStore.SecretKeyEntry].
public final class KeyStoreEncryptionKeyProvider implements EncryptionKeyProvider {
	private final KeyStore.Builder builder;
	private final String alias;

	public KeyStoreEncryptionKeyProvider(KeyStore.Builder builder, String alias) {
		this.builder = builder;
		this.alias = alias;
	}

	@Override
	public @Nonnull byte[] getKey() {
		try {
			final var store = builder.getKeyStore();
			final var entry = store.getEntry( alias, builder.getProtectionParameter( alias ) );
			if ( !(entry instanceof KeyStore.SecretKeyEntry secret) ) {
				throw new MappingException( "@Encrypted requires a secret key entry for alias '" + alias + "'" );
			}
			final var key = secret.getSecretKey();
			final var bytes = key.getEncoded();
			if ( bytes == null || !"RAW".equalsIgnoreCase( key.getFormat() ) || bytes.length != 32 ) {
				throw new MappingException( "@Encrypted requires an extractable 32-byte secret key for alias '" + alias + "'" );
			}
			return bytes;
		}
		catch (GeneralSecurityException e) {
			throw new MappingException( "Could not recover the @Encrypted master key for alias '" + alias + "'", e );
		}
	}
}
