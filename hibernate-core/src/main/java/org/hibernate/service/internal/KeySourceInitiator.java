package org.hibernate.service.internal;

import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.boot.registry.BootstrapServiceRegistry;
import org.hibernate.boot.registry.StandardServiceInitiator;
import org.hibernate.boot.registry.selector.spi.StrategySelector;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeyStoreKeyManagementService;
import org.hibernate.encryption.internal.StandardKeyManagementService;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.service.spi.ServiceRegistryImplementor;

import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_EXECUTION;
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

/// Resolve the key management strategy only when encrypted mappings need it.
public final class KeySourceInitiator implements StandardServiceInitiator<KeySource> {
	public static final KeySourceInitiator INSTANCE = new KeySourceInitiator( null );

	private final @Nullable MethodHandle create;

	private KeySourceInitiator(@Nullable MethodHandle create) {
		this.create = create;
	}

	// Capture credentials before settings are published. Only this registry's
	// initiator may use them, and only to create a source of JVM operations.
	public static List<StandardServiceInitiator<?>> prepare(
			List<StandardServiceInitiator<?>> initiators,
			Map<String, Object> settings,
			BootstrapServiceRegistry registry
	) {
		if ( !"jvm".equalsIgnoreCase( String.valueOf( settings.get( ENCRYPTION_EXECUTION ) ) ) ) {
			return initiators;
		}
		final var options = new HashMap<String, Object>();
		settings.replaceAll( (name, value) -> {
			if ( name.startsWith( "hibernate.encryption." ) ) {
				options.put( name, value );
			}
			return switch ( name ) {
				case ENCRYPTION_KEY, ENCRYPTION_NEXT_KEY, ENCRYPTION_KEY_STORE,
						ENCRYPTION_KEY_STORE_PASSWORD, ENCRYPTION_KEY_MANAGEMENT_SERVICE -> "****";
				default -> value;
			};
		} );
		final var factory = new Factory( options, registry.requireService( StrategySelector.class ) );
		try {
			final var create = MethodHandles.lookup().bind( factory, "create", MethodType.methodType( KeySource.class ) );
			final var copy = new ArrayList<>( initiators );
			copy.replaceAll( initiator -> initiator == INSTANCE ? new KeySourceInitiator( create ) : initiator );
			return copy;
		}
		catch (ReflectiveOperationException e) {
			throw new HibernateException( "Could not protect encryption settings", e );
		}
	}

	private record Factory(Map<String, Object> settings, StrategySelector selector) {
		KeySource create() {
			return new KeySource( resolve( settings, selector ), true );
		}
	}

	@Override
	public @Nonnull Class<KeySource> getServiceInitiated() {
		return KeySource.class;
	}

	@Override
	public @Nonnull KeySource initiateService(
			@Nonnull Map<String, Object> configurationValues,
			@Nonnull ServiceRegistryImplementor registry
	) {
		if ( create != null ) {
			try {
				return (KeySource) create.invokeExact();
			}
			catch (RuntimeException | Error e) {
				throw e;
			}
			catch (Throwable e) {
				throw new HibernateException( "Could not initialize JVM encryption", e );
			}
		}
		return new KeySource( resolve( configurationValues, registry.requireService( StrategySelector.class ) ), false );
	}

	private static KeyManagementService resolve(Map<String, Object> configurationValues, StrategySelector selector) {
		final var kms = configurationValues.get( ENCRYPTION_KEY_MANAGEMENT_SERVICE );
		if ( kms != null ) {
			return selector.resolveStrategy( KeyManagementService.class, kms );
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
