package org.hibernate.service.internal;

import java.io.File;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Map;

import jakarta.annotation.Nonnull;

import org.hibernate.MappingException;
import org.hibernate.boot.registry.StandardServiceInitiator;
import org.hibernate.boot.registry.selector.spi.StrategySelector;
import org.hibernate.encryption.internal.KeyStoreKeyManagementService;
import org.hibernate.encryption.internal.StandardKeyManagementService;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.service.spi.ServiceRegistryImplementor;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_MANAGEMENT_SERVICE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_VERSION;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_TENANT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;
import static org.hibernate.internal.util.config.ConfigurationHelper.getInt;
import static org.hibernate.internal.util.config.ConfigurationHelper.getString;

/// Initiates the [KeyManagementService] specified by
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_MANAGEMENT_SERVICE},
/// or a built-in implementation for a key store or Base64-encoded key.
public final class KeyManagementServiceInitiator implements StandardServiceInitiator<KeyManagementService> {
	/// Singleton access
	public static final KeyManagementServiceInitiator INSTANCE = new KeyManagementServiceInitiator();

	@Override
	public @Nonnull Class<KeyManagementService> getServiceInitiated() {
		return KeyManagementService.class;
	}

	@Override
	public @Nonnull KeyManagementService initiateService(
			@Nonnull Map<String, Object> configurationValues,
			@Nonnull ServiceRegistryImplementor registry
	) {
		final var kms = configurationValues.get( ENCRYPTION_KEY_MANAGEMENT_SERVICE );
		if ( kms != null ) {
			return registry.requireService( StrategySelector.class )
					.resolveStrategy( KeyManagementService.class, kms );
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
			return keyStoreService( configurationValues, version );
		}
		return new StandardKeyManagementService(
				configurationValues.get( ENCRYPTION_KEY ),
				getString( ENCRYPTION_NEXT_KEY, configurationValues ),
				version
		);
	}

	private static KeyStoreKeyManagementService keyStoreService(Map<String, Object> settings, int version) {
		final var alias = getString( ENCRYPTION_KEY_ALIAS, settings );
		final var tenantAlias = getString( ENCRYPTION_TENANT_KEY_ALIAS, ENCRYPTION_KEY_ALIAS, settings );
		if ( tenantAlias == null ) {
			throw new MappingException( "@Encrypted requires '" + ENCRYPTION_KEY_ALIAS
					+ "' or '" + ENCRYPTION_TENANT_KEY_ALIAS + "' with a key store" );
		}
		return new KeyStoreKeyManagementService(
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
