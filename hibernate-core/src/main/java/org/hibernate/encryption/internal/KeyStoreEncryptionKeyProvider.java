package org.hibernate.encryption.internal;

import java.security.GeneralSecurityException;
import java.security.KeyStore;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;

/// Supplies master keys from [KeyStore.SecretKeyEntry] instances using
/// the protection parameter supplied by the builder for each alias.
/// The key store is opened when Hibernate first needs a key.
public final class KeyStoreEncryptionKeyProvider implements EncryptionKeyProvider {
	private static final String TENANT = "{tenant}";

	private final KeyStore.Builder builder;
	private final @Nullable String alias;
	private final String tenantAlias;

	public KeyStoreEncryptionKeyProvider(
			KeyStore.Builder builder,
			@Nullable String alias,
			String tenantAlias
	) {
		this.builder = builder;
		if ( alias != null && alias.isBlank() ) {
			throw new MappingException( "@Encrypted requires a nonempty '" + ENCRYPTION_KEY_ALIAS + "'" );
		}
		if ( tenantAlias == null || tenantAlias.isBlank() ) {
			throw new MappingException( "@Encrypted requires a nonempty '" + ENCRYPTION_TENANT_KEY_ALIAS + "'" );
		}
		this.alias = alias;
		this.tenantAlias = tenantAlias;
	}

	@Override
	public @Nonnull byte[] getKey(@Nullable String tenantIdentifier) {
		if ( tenantIdentifier != null ) {
			return readKey( tenantAlias.replace( TENANT, tenantIdentifier ) );
		}
		if ( alias == null ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_ALIAS + "' for shared data" );
		}
		if ( alias.contains( TENANT ) ) {
			throw new MappingException( "A key store alias containing {tenant} cannot supply a key for shared data" );
		}
		return readKey( alias );
	}

	private byte[] readKey(String alias) {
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
