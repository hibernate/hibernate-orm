package org.hibernate.service.internal;

import java.io.File;
import java.security.KeyStore;
import java.util.Arrays;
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
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_VERSION;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_TENANT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;
import static org.hibernate.internal.util.config.ConfigurationHelper.getInt;
import static org.hibernate.internal.util.config.ConfigurationHelper.getString;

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
		final int version = getInt( ENCRYPTION_KEY_VERSION, configurationValues, 1 );
		if ( configurationValues.containsKey( ENCRYPTION_NEXT_KEY_ALIAS )
				|| configurationValues.containsKey( ENCRYPTION_NEXT_TENANT_KEY_ALIAS )
				|| configurationValues.containsKey( ENCRYPTION_KEY_STORE )
				|| configurationValues.containsKey( ENCRYPTION_KEY_ALIAS )
				|| configurationValues.containsKey( ENCRYPTION_TENANT_KEY_ALIAS )
				|| configurationValues.containsKey( ENCRYPTION_KEY_STORE_PASSWORD ) ) {
			if ( configurationValues.containsKey( ENCRYPTION_KEY ) || configurationValues.containsKey( ENCRYPTION_NEXT_KEY ) ) {
				throw new MappingException( "@Encrypted cannot combine '" + ENCRYPTION_KEY
						+ "' with '" + ENCRYPTION_KEY_STORE + "'" );
			}
			return keyStoreProvider( configurationValues, version );
		}
		return new StandardEncryptionKeyProvider(
				configurationValues.get( ENCRYPTION_KEY ),
				getString( ENCRYPTION_NEXT_KEY, configurationValues ),
				version
		);
	}

	private static KeyStoreEncryptionKeyProvider keyStoreProvider(Map<String, Object> settings, int version) {
		final var alias = getString( ENCRYPTION_KEY_ALIAS, settings );
		final var tenantAlias = getString( ENCRYPTION_TENANT_KEY_ALIAS, ENCRYPTION_KEY_ALIAS, settings );
		if ( tenantAlias == null ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_ALIAS
					+ "' or '" + ENCRYPTION_TENANT_KEY_ALIAS + "' with a key store" );
		}
		return new KeyStoreEncryptionKeyProvider(
				keyStoreBuilder( settings ),
				alias,
				tenantAlias,
				getString( ENCRYPTION_NEXT_KEY_ALIAS, settings ),
				getString( ENCRYPTION_NEXT_TENANT_KEY_ALIAS, ENCRYPTION_NEXT_KEY_ALIAS, settings ),
				version
		);
	}

	private static KeyStore.Builder keyStoreBuilder(Map<String, Object> settings) {
		if ( settings.get( ENCRYPTION_KEY_STORE ) instanceof KeyStore.Builder builder ) {
			return builder;
		}
		final var path = getString( ENCRYPTION_KEY_STORE, settings );
		if ( path == null || path.isBlank() ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_STORE
					+ "' to specify a file or a KeyStore.Builder" );
		}
		final var password = settings.get( ENCRYPTION_KEY_STORE_PASSWORD );
		final var chars = password instanceof char[] array ? array.clone()
				: password instanceof String text ? text.toCharArray() : null;
		if ( chars == null || chars.length == 0 ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_STORE_PASSWORD + "' with a key store" );
		}
		try {
			final var protection = new KeyStore.PasswordProtection( chars );
			return KeyStore.Builder.newInstance( new File( path ), protection );
		}
		catch (IllegalArgumentException e) {
			throw new MappingException( "Invalid file specified by '" + ENCRYPTION_KEY_STORE + "'", e );
		}
		finally {
			Arrays.fill( chars, '\0' );
		}
	}
}
