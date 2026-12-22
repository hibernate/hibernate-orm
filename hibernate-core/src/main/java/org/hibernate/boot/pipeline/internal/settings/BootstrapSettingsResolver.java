package org.hibernate.boot.pipeline.internal.settings;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import javax.sql.DataSource;

import org.hibernate.cfg.Environment;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.hibernate.jpa.boot.spi.PersistenceUnitDescriptor;

import jakarta.persistence.PersistenceUnitTransactionType;

import static org.hibernate.cfg.TransactionSettings.TRANSACTION_COORDINATOR_STRATEGY;
import static org.hibernate.cfg.CacheSettings.JAKARTA_SHARED_CACHE_MODE;
import static org.hibernate.cfg.CacheSettings.JPA_SHARED_CACHE_MODE;
import static org.hibernate.cfg.JdbcSettings.DATASOURCE;
import static org.hibernate.cfg.JdbcSettings.DRIVER;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_DATASOURCE;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_JDBC_DRIVER;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_JDBC_PASSWORD;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_JDBC_URL;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_JDBC_USER;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_JTA_DATASOURCE;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_NON_JTA_DATASOURCE;
import static org.hibernate.cfg.JdbcSettings.JPA_JDBC_DRIVER;
import static org.hibernate.cfg.JdbcSettings.JPA_JDBC_PASSWORD;
import static org.hibernate.cfg.JdbcSettings.JPA_JDBC_URL;
import static org.hibernate.cfg.JdbcSettings.JPA_JDBC_USER;
import static org.hibernate.cfg.JdbcSettings.JPA_JTA_DATASOURCE;
import static org.hibernate.cfg.JdbcSettings.JPA_NON_JTA_DATASOURCE;
import static org.hibernate.cfg.JdbcSettings.PASS;
import static org.hibernate.cfg.JdbcSettings.URL;
import static org.hibernate.cfg.JdbcSettings.USER;
import static org.hibernate.cfg.PersistenceSettings.JPA_TRANSACTION_TYPE;
import static org.hibernate.cfg.PersistenceSettings.JAKARTA_TRANSACTION_TYPE;
import static org.hibernate.cfg.PersistenceSettings.PERSISTENCE_UNIT_NAME;
import static org.hibernate.cfg.ValidationSettings.JPA_VALIDATION_MODE;
import static org.hibernate.cfg.ValidationSettings.JAKARTA_VALIDATION_MODE;
import static org.hibernate.jpa.internal.util.PersistenceUnitTransactionTypeHelper.interpretTransactionType;
import static org.hibernate.internal.util.StringHelper.isEmpty;
import static org.hibernate.internal.util.StringHelper.isNotEmpty;
import static org.hibernate.internal.log.DeprecationLogging.DEPRECATION_LOGGER;

/// Resolves the subset of bootstrap settings used while collecting,
/// categorizing, and binding boot-model sources.
///
/// The resolver is intentionally a normalization boundary.  Callers may arrive
/// with a plain configuration map, a Hibernate-specific
/// [HibernatePersistenceConfiguration], or a parsed [PersistenceUnitDescriptor]
/// plus integration settings.  Each form is collapsed into the same
/// [ResolvedBootstrapSettings] contract before source collection continues.
/// ORM's [Environment#getProperties()] supplies the baseline values, including
/// legacy `/hibernate.properties` handling and system properties; explicit
/// settings then override that baseline.
///
/// This class should own precedence and interpretation rules for the named
/// settings in [ResolvedBootstrapSettings].  Settings that are merely carried to
/// later bootstrap stages should remain in the raw configuration map and should
/// not grow a named accessor here unless they affect early boot-model behavior.
///
/// @since 9.0
/// @author Steve Ebersole
public class BootstrapSettingsResolver {
	/// Resolves settings from a raw configuration map.
	///
	/// This overload represents the native/default path.  It does not mark the
	/// result as JPA bootstrap, uses `FetchType.EAGER` as the default to-one fetch
	/// type, and resolves model-shaping settings from ORM's environment baseline
	/// overlaid with the supplied map.
	///
	/// @param configurationValues Raw configuration values
	///
	/// @return The resolved bootstrap settings
	public static ResolvedBootstrapSettings resolve(Map<?, ?> configurationValues) {
		return resolve( configurationValues, false );
	}

	/// Resolves settings from a raw configuration map with explicit entry-point
	/// defaults.
	///
	/// @param configurationValues Raw configuration values
	/// @param jpaBootstrap Whether this bootstrap originated from a Jakarta
	/// Persistence entry point
	///
	/// @return The resolved bootstrap settings
	public static ResolvedBootstrapSettings resolve(
			Map<?, ?> configurationValues,
			boolean jpaBootstrap) {
		final var resolvedConfigurationValues = copyEnvironmentProperties();
		overlay( configurationValues, resolvedConfigurationValues );
		if ( jpaBootstrap ) {
			normalizeJpaJdbcAliases( resolvedConfigurationValues, configurationValues );
		}
		normalizeConfiguredTransactionType( resolvedConfigurationValues );
		if ( jpaBootstrap ) {
			resolvedConfigurationValues.putIfAbsent( TRANSACTION_COORDINATOR_STRATEGY, "jdbc" );
		}
		return createResolvedSettings(
				resolvedConfigurationValues,
				jpaBootstrap
		);
	}

	/// Resolves settings from Hibernate's programmatic JPA bootstrap
	/// configuration.
	///
	/// ORM's environment baseline is overlaid with the configuration object's raw
	/// properties.  Values exposed directly by the configuration object, such as
	/// default to-one fetch type, are used as the named setting sources.  The raw
	/// properties map is still carried forward in
	/// [ResolvedBootstrapSettings#configurationValues()].
	///
	/// @param persistenceConfiguration The programmatic persistence-unit
	/// configuration
	///
	/// @return The resolved bootstrap settings
	public static ResolvedBootstrapSettings resolve(HibernatePersistenceConfiguration persistenceConfiguration) {
		final var resolvedConfigurationValues = copyEnvironmentProperties();
		overlay( persistenceConfiguration.properties(), resolvedConfigurationValues );
		overlayPersistenceConfiguration( persistenceConfiguration, resolvedConfigurationValues );
		normalizeConfiguredTransactionType( resolvedConfigurationValues );
		return createResolvedSettings(
				resolvedConfigurationValues,
				true
		);
	}

	/// Resolves settings from Hibernate's programmatic JPA bootstrap
	/// configuration and runtime integration settings.
	///
	/// ORM's environment baseline is overlaid with the configuration object's raw
	/// properties, and integration settings overlay them both.
	///
	/// @param persistenceConfiguration The programmatic persistence-unit
	/// configuration
	/// @param integrationSettings Runtime integration settings to overlay
	///
	/// @return The resolved bootstrap settings
	public static ResolvedBootstrapSettings resolve(
			HibernatePersistenceConfiguration persistenceConfiguration,
			Map<?, ?> integrationSettings) {
		final var resolvedConfigurationValues = copyEnvironmentProperties();
		overlay( persistenceConfiguration.properties(), resolvedConfigurationValues );
		overlayPersistenceConfiguration( persistenceConfiguration, resolvedConfigurationValues );
		overlay( integrationSettings, resolvedConfigurationValues );
		normalizeConfiguredTransactionType( resolvedConfigurationValues );
		return createResolvedSettings(
				resolvedConfigurationValues,
				true
		);
	}

	/// Resolves settings from a parsed persistence-unit descriptor and runtime
	/// integration settings.
	///
	/// ORM's environment baseline is overlaid with persistence-unit properties,
	/// and integration settings overlay them both.  This matches the JPA
	/// bootstrap shape where container or caller-provided integration values may
	/// override persistence-unit configuration.
	///
	/// @param persistenceUnitDescriptor The parsed persistence-unit descriptor
	/// @param integrationSettings Runtime integration settings to overlay
	///
	/// @return The resolved bootstrap settings
	public static ResolvedBootstrapSettings resolve(
			PersistenceUnitDescriptor persistenceUnitDescriptor,
			Map<?, ?> integrationSettings) {
		final var resolvedConfigurationValues = copyEnvironmentProperties();
		overlay( persistenceUnitDescriptor.getProperties(), resolvedConfigurationValues );
		putIfNonNull( resolvedConfigurationValues, PERSISTENCE_UNIT_NAME, persistenceUnitDescriptor.getName() );
		normalizeDescriptorSettings(
				resolvedConfigurationValues,
				persistenceUnitDescriptor,
				integrationSettings
		);
		return createResolvedSettings(
				resolvedConfigurationValues,
				true
		);
	}

	private static ResolvedBootstrapSettings createResolvedSettings(
			Map<String, Object> configurationValues,
			boolean jpaBootstrap) {
		return new ResolvedBootstrapSettings(
				configurationValues,
				jpaBootstrap
		);
	}

	private static void normalizeJpaJdbcAliases(Map<String, Object> values, Map<?, ?> explicitValues) {
		for ( String[] aliases : new String[][] {
				{ URL, JAKARTA_JDBC_URL, JPA_JDBC_URL }, { DRIVER, JAKARTA_JDBC_DRIVER, JPA_JDBC_DRIVER },
				{ USER, JAKARTA_JDBC_USER, JPA_JDBC_USER }, { PASS, JAKARTA_JDBC_PASSWORD, JPA_JDBC_PASSWORD } } ) {
			final var value = coalesce(
					() -> explicitValues == null ? null : explicitValues.get( aliases[0] ),
					() -> explicitValues == null ? null : explicitValues.get( aliases[1] ),
					() -> explicitValues == null ? null : explicitValues.get( aliases[2] ),
					() -> values.get( aliases[0] ), () -> values.get( aliases[1] ), () -> values.get( aliases[2] ) );
			if ( value != null ) {
				for ( String alias : aliases ) { values.put( alias, value ); }
			}
		}
	}

	private static void normalizeDescriptorSettings(
			Map<String, Object> configurationValues,
			PersistenceUnitDescriptor persistenceUnitDescriptor,
			Map<?, ?> integrationSettings) {
		final var integrationSettingsCopy = integrationSettings == null
				? new HashMap<>()
				: new HashMap<>( integrationSettings );

		normalizeConnectionAccessUserAndPass( configurationValues, persistenceUnitDescriptor, integrationSettingsCopy );
		normalizeTransactionType( configurationValues, persistenceUnitDescriptor, integrationSettingsCopy );
		normalizeDataAccess( configurationValues, persistenceUnitDescriptor, integrationSettingsCopy );
		normalizeValidationMode( configurationValues, persistenceUnitDescriptor, integrationSettingsCopy );
		normalizeSharedCacheMode( configurationValues, persistenceUnitDescriptor, integrationSettingsCopy );
		overlay( integrationSettingsCopy, configurationValues );
	}

	private static void normalizeConnectionAccessUserAndPass(
			Map<String, Object> configurationValues,
			PersistenceUnitDescriptor persistenceUnitDescriptor,
			Map<?, ?> integrationSettingsCopy) {
		final var user = coalesce(
				() -> remove( integrationSettingsCopy, USER ),
				() -> remove( integrationSettingsCopy, JAKARTA_JDBC_USER ),
				() -> remove( integrationSettingsCopy, JPA_JDBC_USER ),
				() -> get( persistenceUnitDescriptor.getProperties(), USER ),
				() -> get( persistenceUnitDescriptor.getProperties(), JAKARTA_JDBC_USER ),
				() -> get( persistenceUnitDescriptor.getProperties(), JPA_JDBC_USER ),
				() -> configurationValues.get( USER ),
				() -> configurationValues.get( JAKARTA_JDBC_USER ),
				() -> configurationValues.get( JPA_JDBC_USER )
		);
		final var pass = coalesce(
				() -> remove( integrationSettingsCopy, PASS ),
				() -> remove( integrationSettingsCopy, JAKARTA_JDBC_PASSWORD ),
				() -> remove( integrationSettingsCopy, JPA_JDBC_PASSWORD ),
				() -> get( persistenceUnitDescriptor.getProperties(), PASS ),
				() -> get( persistenceUnitDescriptor.getProperties(), JAKARTA_JDBC_PASSWORD ),
				() -> get( persistenceUnitDescriptor.getProperties(), JPA_JDBC_PASSWORD ),
				() -> configurationValues.get( PASS ),
				() -> configurationValues.get( JAKARTA_JDBC_PASSWORD ),
				() -> configurationValues.get( JPA_JDBC_PASSWORD )
		);
		if ( user != null ) {
			configurationValues.put( USER, user );
			configurationValues.put( JAKARTA_JDBC_USER, user );
			configurationValues.put( JPA_JDBC_USER, user );
		}
		if ( pass != null ) {
			configurationValues.put( PASS, pass );
			configurationValues.put( JAKARTA_JDBC_PASSWORD, pass );
			configurationValues.put( JPA_JDBC_PASSWORD, pass );
		}
	}

	private static void normalizeTransactionType(
			Map<String, Object> configurationValues,
			PersistenceUnitDescriptor persistenceUnitDescriptor,
			Map<?, ?> integrationSettingsCopy) {
		final var transactionType = coalesce(
				() -> remove( integrationSettingsCopy, JAKARTA_TRANSACTION_TYPE ),
				() -> remove( integrationSettingsCopy, JPA_TRANSACTION_TYPE ),
				persistenceUnitDescriptor::getPersistenceUnitTransactionType,
				() -> configurationValues.get( JAKARTA_TRANSACTION_TYPE ),
				() -> configurationValues.get( JPA_TRANSACTION_TYPE )
		);
		if ( transactionType != null ) {
			applyTransactionType( configurationValues, transactionType );
		}
	}

	private static void normalizeConfiguredTransactionType(Map<String, Object> configurationValues) {
		final var transactionType = coalesce(
				() -> configurationValues.get( JAKARTA_TRANSACTION_TYPE ),
				() -> configurationValues.get( JPA_TRANSACTION_TYPE )
		);
		if ( transactionType != null ) {
			applyTransactionType( configurationValues, transactionType );
		}
	}

	private static void applyTransactionType(Map<String, Object> configurationValues, Object transactionType) {
		final PersistenceUnitTransactionType resolvedTransactionType = interpretTransactionType( transactionType );
		if ( resolvedTransactionType == null ) {
			return;
		}
		configurationValues.put( JAKARTA_TRANSACTION_TYPE, resolvedTransactionType );
		configurationValues.put( JPA_TRANSACTION_TYPE, resolvedTransactionType );
		configurationValues.putIfAbsent(
				TRANSACTION_COORDINATOR_STRATEGY,
				resolvedTransactionType == PersistenceUnitTransactionType.JTA ? "jta" : "jdbc"
		);
	}

	private static void normalizeDataAccess(
			Map<String, Object> configurationValues,
			PersistenceUnitDescriptor persistenceUnitDescriptor,
			Map<?, ?> integrationSettingsCopy) {
		if ( hasValue( integrationSettingsCopy, DATASOURCE ) ) {
			applyDataSource( configurationValues, integrationSettingsCopy, remove( integrationSettingsCopy, DATASOURCE ), null );
			return;
		}
		final var suppliedDataSource = remove( integrationSettingsCopy, JAKARTA_DATASOURCE );
		if ( suppliedDataSource != null ) {
			applyDataSource( configurationValues, integrationSettingsCopy, suppliedDataSource, null );
			return;
		}
		if ( hasValue( integrationSettingsCopy, JAKARTA_JTA_DATASOURCE ) ) {
			applyDataSource( configurationValues, integrationSettingsCopy, remove( integrationSettingsCopy, JAKARTA_JTA_DATASOURCE ), true );
			return;
		}
		if ( hasValue( integrationSettingsCopy, JPA_JTA_DATASOURCE ) ) {
			applyDataSource( configurationValues, integrationSettingsCopy, remove( integrationSettingsCopy, JPA_JTA_DATASOURCE ), true );
			return;
		}
		if ( integrationSettingsCopy.containsKey( JAKARTA_NON_JTA_DATASOURCE ) ) {
			applyDataSource( configurationValues, integrationSettingsCopy, remove( integrationSettingsCopy, JAKARTA_NON_JTA_DATASOURCE ), false );
			return;
		}
		if ( integrationSettingsCopy.containsKey( JPA_NON_JTA_DATASOURCE ) ) {
			applyDataSource( configurationValues, integrationSettingsCopy, remove( integrationSettingsCopy, JPA_NON_JTA_DATASOURCE ), false );
			return;
		}
		if ( hasValue( integrationSettingsCopy, URL ) ) {
			applyJdbcSettings(
					configurationValues,
					integrationSettingsCopy,
					integrationSettingsCopy.get( URL ),
					stringValue( coalesce(
							() -> integrationSettingsCopy.get( DRIVER ),
							() -> integrationSettingsCopy.get( JAKARTA_JDBC_DRIVER ),
							() -> integrationSettingsCopy.get( JPA_JDBC_DRIVER ),
							() -> configurationValues.get( DRIVER ),
							() -> configurationValues.get( JAKARTA_JDBC_DRIVER ),
							() -> configurationValues.get( JPA_JDBC_DRIVER )
					) )
			);
			return;
		}
		if ( hasValue( integrationSettingsCopy, JAKARTA_JDBC_URL ) ) {
			applyJdbcSettings(
					configurationValues,
					integrationSettingsCopy,
					integrationSettingsCopy.get( JAKARTA_JDBC_URL ),
					stringValue( coalesce(
							() -> integrationSettingsCopy.get( JAKARTA_JDBC_DRIVER ),
							() -> configurationValues.get( JAKARTA_JDBC_DRIVER )
					) )
			);
			return;
		}
		if ( hasValue( integrationSettingsCopy, JPA_JDBC_URL ) ) {
			applyJdbcSettings(
					configurationValues,
					integrationSettingsCopy,
					integrationSettingsCopy.get( JPA_JDBC_URL ),
					stringValue( coalesce(
							() -> integrationSettingsCopy.get( JPA_JDBC_DRIVER ),
							() -> configurationValues.get( JPA_JDBC_DRIVER )
					) )
			);
			return;
		}

		if ( persistenceUnitDescriptor.getJtaDataSource() != null ) {
			applyDataSource( configurationValues, integrationSettingsCopy, persistenceUnitDescriptor.getJtaDataSource(), true );
			return;
		}
		if ( persistenceUnitDescriptor.getNonJtaDataSource() != null ) {
			applyDataSource( configurationValues, integrationSettingsCopy, persistenceUnitDescriptor.getNonJtaDataSource(), false );
			return;
		}
		final var configuredDataSource = coalesce(
				() -> configurationValues.get( DATASOURCE ),
				() -> configurationValues.get( JAKARTA_DATASOURCE )
		);
		if ( configuredDataSource != null ) {
			applyDataSource( configurationValues, integrationSettingsCopy, configuredDataSource, null );
			return;
		}
		if ( hasValue( configurationValues, JAKARTA_JDBC_URL ) ) {
			applyJdbcSettings( configurationValues, integrationSettingsCopy, configurationValues.get( JAKARTA_JDBC_URL ), stringValue( configurationValues.get( JAKARTA_JDBC_DRIVER ) ) );
			return;
		}
		if ( hasValue( configurationValues, JPA_JDBC_URL ) ) {
			applyJdbcSettings( configurationValues, integrationSettingsCopy, configurationValues.get( JPA_JDBC_URL ), stringValue( configurationValues.get( JPA_JDBC_DRIVER ) ) );
			return;
		}
		if ( hasValue( configurationValues, URL ) ) {
			applyJdbcSettings( configurationValues, integrationSettingsCopy, configurationValues.get( URL ), stringValue( configurationValues.get( DRIVER ) ) );
		}
	}

	private static void applyDataSource(
			Map<String, Object> configurationValues,
			Map<?, ?> integrationSettingsCopy,
			Object dataSource,
			Boolean jta) {
		if ( dataSource == null ) {
			return;
		}
		// when JTA was not explicitly specified for the datasource, use the resolved transaction type
		final boolean isJta = jta == null
				? configurationValues.get( JAKARTA_TRANSACTION_TYPE ) == PersistenceUnitTransactionType.JTA
				: jta;
		if ( isJta ) {
			configurationValues.put( JAKARTA_JTA_DATASOURCE, dataSource );
			configurationValues.put( JPA_JTA_DATASOURCE, dataSource );
			removeKeys( configurationValues, JAKARTA_NON_JTA_DATASOURCE, JPA_NON_JTA_DATASOURCE );
		}
		else {
			configurationValues.put( JAKARTA_NON_JTA_DATASOURCE, dataSource );
			configurationValues.put( JPA_NON_JTA_DATASOURCE, dataSource );
			removeKeys( configurationValues, JAKARTA_JTA_DATASOURCE, JPA_JTA_DATASOURCE );
		}
		configurationValues.put( DATASOURCE, dataSource );
		if ( dataSource instanceof DataSource ) {
			configurationValues.put( JAKARTA_DATASOURCE, dataSource );
		}
		else {
			configurationValues.remove( JAKARTA_DATASOURCE );
		}
		removeKeys(
				configurationValues,
				DRIVER,
				JAKARTA_JDBC_DRIVER,
				JPA_JDBC_DRIVER,
				URL,
				JAKARTA_JDBC_URL,
				JPA_JDBC_URL
		);
		removeKeys(
				integrationSettingsCopy,
				DATASOURCE,
				JAKARTA_DATASOURCE,
				JAKARTA_JTA_DATASOURCE,
				JPA_JTA_DATASOURCE,
				JAKARTA_NON_JTA_DATASOURCE,
				JPA_NON_JTA_DATASOURCE,
				DRIVER,
				JAKARTA_JDBC_DRIVER,
				JPA_JDBC_DRIVER,
				URL,
				JAKARTA_JDBC_URL,
				JPA_JDBC_URL
		);
	}

	private static void applyJdbcSettings(
			Map<String, Object> configurationValues,
			Map<?, ?> integrationSettingsCopy,
			Object url,
			String driver) {
		configurationValues.put( URL, url );
		configurationValues.put( JAKARTA_JDBC_URL, url );
		configurationValues.put( JPA_JDBC_URL, url );
		if ( isNotEmpty( driver ) ) {
			configurationValues.put( DRIVER, driver );
			configurationValues.put( JAKARTA_JDBC_DRIVER, driver );
			configurationValues.put( JPA_JDBC_DRIVER, driver );
		}
		else {
			removeKeys( configurationValues, DRIVER, JAKARTA_JDBC_DRIVER, JPA_JDBC_DRIVER );
		}
		removeKeys(
				configurationValues,
				DATASOURCE,
				JAKARTA_DATASOURCE,
				JAKARTA_JTA_DATASOURCE,
				JPA_JTA_DATASOURCE,
				JAKARTA_NON_JTA_DATASOURCE,
				JPA_NON_JTA_DATASOURCE
		);
		removeKeys(
				integrationSettingsCopy,
				DRIVER,
				JAKARTA_JDBC_DRIVER,
				JPA_JDBC_DRIVER,
				URL,
				JAKARTA_JDBC_URL,
				JPA_JDBC_URL,
				USER,
				JAKARTA_JDBC_USER,
				JPA_JDBC_USER,
				PASS,
				JAKARTA_JDBC_PASSWORD,
				JPA_JDBC_PASSWORD,
				DATASOURCE,
				JAKARTA_DATASOURCE,
				JAKARTA_JTA_DATASOURCE,
				JPA_JTA_DATASOURCE,
				JAKARTA_NON_JTA_DATASOURCE,
				JPA_NON_JTA_DATASOURCE
		);
	}

	private static void normalizeValidationMode(
			Map<String, Object> configurationValues,
			PersistenceUnitDescriptor persistenceUnitDescriptor,
			Map<?, ?> integrationSettingsCopy) {
		final var jakartaIntegrationMode = remove( integrationSettingsCopy, JAKARTA_VALIDATION_MODE );
		final var legacyIntegrationMode = remove( integrationSettingsCopy, JPA_VALIDATION_MODE );
		if ( jakartaIntegrationMode != null ) {
			configurationValues.put( JAKARTA_VALIDATION_MODE, jakartaIntegrationMode );
			configurationValues.remove( JPA_VALIDATION_MODE );
			return;
		}
		if ( legacyIntegrationMode != null ) {
			DEPRECATION_LOGGER.deprecatedSetting( JPA_VALIDATION_MODE, JAKARTA_VALIDATION_MODE );
			configurationValues.put( JAKARTA_VALIDATION_MODE, legacyIntegrationMode );
			configurationValues.put( JPA_VALIDATION_MODE, legacyIntegrationMode );
			return;
		}
		final var descriptorMode = persistenceUnitDescriptor.getValidationMode();
		if ( descriptorMode != null ) {
			configurationValues.put( JAKARTA_VALIDATION_MODE, descriptorMode );
			configurationValues.remove( JPA_VALIDATION_MODE );
			return;
		}
		final var configuredMode = configurationValues.get( JAKARTA_VALIDATION_MODE );
		if ( configuredMode != null ) {
			configurationValues.remove( JPA_VALIDATION_MODE );
			return;
		}
		final var legacyConfiguredMode = configurationValues.remove( JPA_VALIDATION_MODE );
		if ( legacyConfiguredMode != null ) {
			DEPRECATION_LOGGER.deprecatedSetting( JPA_VALIDATION_MODE, JAKARTA_VALIDATION_MODE );
			configurationValues.put( JAKARTA_VALIDATION_MODE, legacyConfiguredMode );
			configurationValues.put( JPA_VALIDATION_MODE, legacyConfiguredMode );
		}
	}

	private static void normalizeSharedCacheMode(
			Map<String, Object> configurationValues,
			PersistenceUnitDescriptor persistenceUnitDescriptor,
			Map<?, ?> integrationSettingsCopy) {
		final var jakartaIntegrationMode = remove( integrationSettingsCopy, JAKARTA_SHARED_CACHE_MODE );
		final var legacyIntegrationMode = remove( integrationSettingsCopy, JPA_SHARED_CACHE_MODE );
		if ( jakartaIntegrationMode != null ) {
			configurationValues.put( JAKARTA_SHARED_CACHE_MODE, jakartaIntegrationMode );
			configurationValues.remove( JPA_SHARED_CACHE_MODE );
			return;
		}
		if ( legacyIntegrationMode != null ) {
			DEPRECATION_LOGGER.deprecatedSetting( JPA_SHARED_CACHE_MODE, JAKARTA_SHARED_CACHE_MODE );
			configurationValues.put( JAKARTA_SHARED_CACHE_MODE, legacyIntegrationMode );
			configurationValues.put( JPA_SHARED_CACHE_MODE, legacyIntegrationMode );
			return;
		}
		final var descriptorMode = persistenceUnitDescriptor.getSharedCacheMode();
		if ( descriptorMode != null ) {
			configurationValues.put( JAKARTA_SHARED_CACHE_MODE, descriptorMode );
			configurationValues.remove( JPA_SHARED_CACHE_MODE );
			return;
		}
		final var configuredMode = configurationValues.get( JAKARTA_SHARED_CACHE_MODE );
		if ( configuredMode != null ) {
			configurationValues.remove( JPA_SHARED_CACHE_MODE );
			return;
		}
		final var legacyConfiguredMode = configurationValues.remove( JPA_SHARED_CACHE_MODE );
		if ( legacyConfiguredMode != null ) {
			DEPRECATION_LOGGER.deprecatedSetting( JPA_SHARED_CACHE_MODE, JAKARTA_SHARED_CACHE_MODE );
			configurationValues.put( JAKARTA_SHARED_CACHE_MODE, legacyConfiguredMode );
			configurationValues.put( JPA_SHARED_CACHE_MODE, legacyConfiguredMode );
		}
	}

	private static boolean hasValue(Map<?, ?> values, String key) {
		final var value = values.get( key );
		return value != null && !( value instanceof String stringValue && isEmpty( stringValue ) );
	}

	private static Object get(Map<?, ?> values, String key) {
		return values == null ? null : values.get( key );
	}

	private static Object remove(Map<?, ?> values, String key) {
		return values == null ? null : values.remove( key );
	}

	private static void removeKeys(Map<?, ?> values, String... keys) {
		if ( values == null ) {
			return;
		}
		for ( String key : keys ) {
			values.remove( key );
		}
	}

	@SafeVarargs
	private static <T> T coalesce(Supplier<T>... suppliers) {
		for ( Supplier<T> supplier : suppliers ) {
			final var value = supplier.get();
			if ( value != null ) {
				return value;
			}
		}
		return null;
	}

	private static String stringValue(Object value) {
		return value == null ? null : value.toString();
	}

	private static LinkedHashMap<String, Object> copyEnvironmentProperties() {
		return copyConfigurationValues( Environment.getProperties() );
	}

	private static LinkedHashMap<String, Object> copyConfigurationValues(Map<?, ?> configurationValues) {
		final var result = new LinkedHashMap<String, Object>();
		overlay( configurationValues, result );
		return result;
	}

	private static void overlay(Map<?, ?> source, Map<String, Object> target) {
		if ( source == null ) {
			return;
		}
		source.forEach( (key, value) -> {
			if ( key != null ) {
				target.put( key.toString(), value );
			}
		} );
	}

	private static void overlayPersistenceConfiguration(
			HibernatePersistenceConfiguration persistenceConfiguration,
			Map<String, Object> target) {
		putIfNonNull( target, PERSISTENCE_UNIT_NAME, persistenceConfiguration.name() );
		putIfNonNull( target, JAKARTA_TRANSACTION_TYPE, persistenceConfiguration.transactionType() );
		putIfNonNull( target, JAKARTA_JTA_DATASOURCE, persistenceConfiguration.jtaDataSource() );
		putIfNonNull( target, JAKARTA_NON_JTA_DATASOURCE, persistenceConfiguration.nonJtaDataSource() );
		putIfNonNull( target, JAKARTA_VALIDATION_MODE, persistenceConfiguration.validationMode() );
		putIfNonNull( target, JAKARTA_SHARED_CACHE_MODE, persistenceConfiguration.sharedCacheMode() );
	}

	private static void putIfNonNull(Map<String, Object> target, String key, Object value) {
		if ( value != null ) {
			target.putIfAbsent( key, value );
		}
	}

}
