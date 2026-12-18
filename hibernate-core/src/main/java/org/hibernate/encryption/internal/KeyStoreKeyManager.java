package org.hibernate.encryption.internal;

import java.security.GeneralSecurityException;
import java.security.KeyStore;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.encryption.spi.KeyRequest;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_TENANT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;

/// Supplies master keys from [KeyStore.SecretKeyEntry] instances using
/// the protection parameter supplied by the builder for each alias.
/// The key store is opened when Hibernate first needs a key.
public final class KeyStoreKeyManager extends AbstractKeyManager {
	private static final @Nonnull String TENANT = "{tenant}";

	private final @Nonnull KeyStore.Builder builder;
	private final @Nullable String alias;
	private final @Nonnull String tenantAlias;
	private final @Nullable String nextAlias;
	private final @Nullable String nextTenantAlias;

	public KeyStoreKeyManager(
			@Nonnull KeyStore.Builder builder,
			@Nullable String alias,
			@Nonnull String tenantAlias,
			@Nullable String nextAlias,
			@Nullable String nextTenantAlias,
			int version
	) {
		super( version, nextAlias != null || nextTenantAlias != null );
		this.builder = builder;
		if ( alias != null && alias.isBlank() ) {
			throw new MappingException( "@Encrypted requires a nonempty '" + ENCRYPTION_KEY_ALIAS + "'" );
		}
		if ( tenantAlias == null || tenantAlias.isBlank() ) {
			throw new MappingException( "@Encrypted requires a nonempty '" + ENCRYPTION_TENANT_KEY_ALIAS + "'" );
		}
		checkFixedAlias( alias, ENCRYPTION_KEY_ALIAS, ENCRYPTION_TENANT_KEY_ALIAS );
		checkFixedAlias( nextAlias, ENCRYPTION_NEXT_KEY_ALIAS, ENCRYPTION_NEXT_TENANT_KEY_ALIAS );
		this.alias = alias;
		this.tenantAlias = tenantAlias;
		this.nextAlias = nextAlias;
		this.nextTenantAlias = nextTenantAlias;
	}

	private static void checkFixedAlias(
			@Nullable String alias,
			@Nonnull String setting,
			@Nonnull String tenantSetting
	) {
		if ( alias != null && alias.contains( TENANT ) ) {
			throw new MappingException( "'" + setting + "' may not contain " + TENANT
					+ ". Use '" + tenantSetting + "' instead" );
		}
	}

	@Override
	public void supplyKey(@Nonnull KeyRequest request) {
		final boolean next = isNextVersion( request.version() );
		final var tenantIdentifier = request.tenantIdentifier();
		if ( tenantIdentifier != null ) {
			final var name = next ? nextTenantAlias : tenantAlias;
			if ( name == null ) {
				throw new MappingException( "Missing key store alias for tenant data" );
			}
			supplyKey( request, name.replace( TENANT, tenantIdentifier ) );
			return;
		}
		final var name = next ? nextAlias : alias;
		if ( name == null ) {
			throw new MappingException( "@Encrypted requires '" + ( next ? ENCRYPTION_NEXT_KEY_ALIAS : ENCRYPTION_KEY_ALIAS )
					+ "' for shared data" );
		}
		supplyKey( request, name );
	}

	private void supplyKey(@Nonnull KeyRequest request, @Nonnull String alias) {
		try {
			final var store = builder.getKeyStore();
			final var entry = store.getEntry( alias, builder.getProtectionParameter( alias ) );
			if ( !(entry instanceof KeyStore.SecretKeyEntry secret) ) {
				throw new MappingException( "@Encrypted requires a secret key entry for alias '" + alias + "'" );
			}
			final var key = secret.getSecretKey();
			final var format = key.getFormat();
			if ( format == null ) {
				// Only the token's provider can use a non-extractable key.
				request.supply( key, store.getProvider() );
			}
			else {
				final var bytes = "RAW".equalsIgnoreCase( format ) ? key.getEncoded() : null;
				if ( bytes == null ) {
					throw new MappingException( "@Encrypted requires a 32-byte secret key for alias '" + alias + "'" );
				}
				supply( request, bytes );
			}
		}
		catch (GeneralSecurityException e) {
			throw new MappingException( "Could not recover the @Encrypted master key for alias '" + alias + "'", e );
		}
	}
}
