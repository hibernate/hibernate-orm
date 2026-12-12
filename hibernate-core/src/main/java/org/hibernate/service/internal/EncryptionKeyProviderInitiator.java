package org.hibernate.service.internal;

import java.util.Map;

import jakarta.annotation.Nonnull;

import org.hibernate.MappingException;
import org.hibernate.boot.registry.StandardServiceInitiator;
import org.hibernate.boot.registry.selector.spi.StrategySelector;
import org.hibernate.encryption.internal.KeyStoreEncryptionKeyProvider;
import org.hibernate.encryption.internal.StandardEncryptionKeyProvider;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.service.spi.ServiceRegistryImplementor;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_PROVIDER;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;

/// Initiates the [EncryptionKeyProvider] specified by
/// [hibernate.encryption.key_provider][org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_PROVIDER],
/// or a built-in provider for a key store or Base64-encoded key.
public final class EncryptionKeyProviderInitiator implements StandardServiceInitiator<EncryptionKeyProvider> {
	/// Singleton access
	public static final EncryptionKeyProviderInitiator INSTANCE = new EncryptionKeyProviderInitiator();

	@Override
	public @Nonnull Class<EncryptionKeyProvider> getServiceInitiated() {
		return EncryptionKeyProvider.class;
	}

	@Override
	public @Nonnull EncryptionKeyProvider initiateService(
			@Nonnull Map<String, Object> configurationValues,
			@Nonnull ServiceRegistryImplementor registry
	) {
		final var provider = configurationValues.get( ENCRYPTION_KEY_PROVIDER );
		if ( provider != null ) {
			return registry.requireService( StrategySelector.class )
					.resolveStrategy( EncryptionKeyProvider.class, provider );
		}
		if ( configurationValues.containsKey( ENCRYPTION_KEY_STORE )
				|| configurationValues.containsKey( ENCRYPTION_KEY_ALIAS )
				|| configurationValues.containsKey( ENCRYPTION_TENANT_KEY_ALIAS )
				|| configurationValues.containsKey( ENCRYPTION_KEY_STORE_PASSWORD ) ) {
			if ( configurationValues.containsKey( ENCRYPTION_KEY ) ) {
				throw new MappingException( "@Encrypted cannot combine '" + ENCRYPTION_KEY
						+ "' with '" + ENCRYPTION_KEY_STORE + "'" );
			}
			return KeyStoreEncryptionKeyProvider.fromSettings( configurationValues );
		}
		return new StandardEncryptionKeyProvider( configurationValues.get( ENCRYPTION_KEY ) );
	}
}
