package org.hibernate.encryption.internal;

import java.io.File;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Map;

import jakarta.annotation.Nonnull;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

import static java.util.Objects.requireNonNull;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD;
import static org.hibernate.internal.util.config.ConfigurationHelper.getString;

/// Supplies the master key from a [KeyStore.SecretKeyEntry].
public final class KeyStoreEncryptionKeyProvider implements EncryptionKeyProvider {
	private final KeyStore.Builder builder;
	private final String alias;

	public KeyStoreEncryptionKeyProvider(KeyStore.Builder builder, String alias) {
		this.builder = requireNonNull( builder, "Key store builder" );
		if ( alias == null || alias.isBlank() ) {
			throw new MappingException( "@Encrypted requires a key store alias" );
		}
		this.alias = alias;
	}

	public static KeyStoreEncryptionKeyProvider fromSettings(Map<String, Object> settings) {
		final var path = getString( ENCRYPTION_KEY_STORE, settings );
		if ( path == null || path.isBlank() ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_STORE + "' to specify a file" );
		}
		final var alias = getString( ENCRYPTION_KEY_ALIAS, settings );
		if ( alias == null || alias.isBlank() ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_ALIAS + "' with a key store" );
		}
		final var password = settings.get( ENCRYPTION_KEY_STORE_PASSWORD );
		final var chars = password instanceof char[] array ? array.clone()
				: password instanceof String text ? text.toCharArray() : null;
		if ( chars == null || chars.length == 0 ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_STORE_PASSWORD + "' with a key store" );
		}
		try {
			final var protection = new KeyStore.PasswordProtection( chars );
			return new KeyStoreEncryptionKeyProvider( KeyStore.Builder.newInstance( new File( path ), protection ), alias );
		}
		catch (IllegalArgumentException e) {
			throw new MappingException( "Invalid file specified by '" + ENCRYPTION_KEY_STORE + "'", e );
		}
		finally {
			Arrays.fill( chars, '\0' );
		}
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
