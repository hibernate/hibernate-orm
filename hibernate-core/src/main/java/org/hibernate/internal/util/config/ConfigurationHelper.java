package org.hibernate.internal.util.config;

import java.security.KeyStore;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.Incubating;
import org.hibernate.Internal;
import org.hibernate.cfg.EncryptionSettings;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.JdbcTypeNameMapper;

import static org.hibernate.cfg.JdbcSettings.JDBC_TIME_ZONE;
import static org.hibernate.cfg.MappingSettings.PREFERRED_ARRAY_JDBC_TYPE;
import static org.hibernate.cfg.MappingSettings.PREFERRED_BOOLEAN_JDBC_TYPE;
import static org.hibernate.cfg.MappingSettings.PREFERRED_DURATION_JDBC_TYPE;
import static org.hibernate.cfg.MappingSettings.PREFERRED_INSTANT_JDBC_TYPE;
import static org.hibernate.cfg.MappingSettings.PREFERRED_UUID_JDBC_TYPE;
import static org.hibernate.internal.util.StringHelper.isBlank;
import static org.hibernate.internal.util.StringHelper.isNotEmpty;
import static org.hibernate.internal.log.IncubationLogging.INCUBATION_LOGGER;

/**
 * Collection of helper methods for dealing with configuration settings.
 *
 * @author Gavin King
 * @author Steve Ebersole
 */
public final class ConfigurationHelper {

	private static final String PLACEHOLDER_START = "${";

	/**
	 * Disallow instantiation
	 */
	private ConfigurationHelper() {
	}

	/**
	 * Get the config value as a {@link String}
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 *
	 * @return The value, or null if not found
	 */
	public static String getString(String name, Map<?,?> values) {
		final Object value = values.get( name );
		return value == null ? null : value.toString();
	}

	/**
	 * Get the config value as a {@link String}
	 *
	 * @param preferred The preferred config setting name.
	 * @param fallback The fallback config setting name, when the preferred
	 *                 configuration is not set.
	 * @param values The map of config values
	 *
	 * @return The value, or null if not found
	 */
	public static String getString(String preferred, String fallback, Map<?,?> values) {
		final String preferredValue = getString( preferred, values );
		return preferredValue == null ? getString( fallback, values ) : preferredValue;
	}

	/**
	 * Get the config value as a {@link String}
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 * @param defaultValue The default value to use if not found
	 *
	 * @return The value.
	 */
	public static @Nonnull String getString(String name, Map<?,?> values, @Nonnull String defaultValue) {
		return getString( name, values, () -> defaultValue );
	}

	/**
	 * Get the config value as a {@link String}
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 *
	 * @return The value, or null if not found
	 */
	public static String getString(String name, Map<?,?> values, Supplier<String> defaultValueSupplier) {
		final Object value = values.get( name );
		return value != null ? value.toString() : defaultValueSupplier.get();
	}

	/**
	 * Get the config value as a boolean (default of false)
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 *
	 * @return The value.
	 */
	public static boolean getBoolean(String name, Map<?,?> values) {
		return getBoolean( name, values, false );
	}

	/**
	 * Get the config value as a boolean.
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 * @param defaultValue The default value to use if not found
	 *
	 * @return The value.
	 */
	public static boolean getBoolean(String name, Map<?,?> values, boolean defaultValue) {
		final Object raw = values.get( name );
		final Boolean value = toBoolean( raw, defaultValue );
		if ( value == null ) {
			throw new ConfigurationException(
					"Could not determine how to handle configuration raw [name=" + name + ", value=" + raw + "] as boolean"
			);
		}
		else {
			return value;
		}
	}

	public static Boolean toBoolean(Object value, boolean defaultValue) {
		if ( value == null ) {
			return defaultValue;
		}
		else if (value instanceof Boolean bool) {
			return bool;
		}
		else if (value instanceof String string) {
			return Boolean.parseBoolean(string);
		}
		else {
			return null;
		}
	}

	/**
	 * Get the config value as a boolean (default of false)
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 *
	 * @return The value.
	 */
	public static Boolean getBooleanWrapper(String name, Map<?,?> values, Boolean defaultValue) {
		final Object value = values.get( name );
		if ( value == null ) {
			return defaultValue;
		}
		else if (value instanceof Boolean bool) {
			return bool;
		}
		else if (value instanceof String string) {
			return Boolean.valueOf(string);
		}
		else {
			throw new ConfigurationException(
					"Could not determine how to handle configuration value [name=" + name + ", value=" + value + "] as boolean"
			);
		}
	}

	/**
	 * Get the config value as an int
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 * @param defaultValue The default value to use if not found
	 *
	 * @return The value.
	 */
	public static int getInt(String name, Map<?,?> values, int defaultValue) {
		final Object value = values.get( name );
		if ( value == null ) {
			return defaultValue;
		}
		else if (value instanceof Integer integer) {
			return integer;
		}
		else if (value instanceof String string) {
			return Integer.parseInt(string);
		}
		throw new ConfigurationException(
				"Could not determine how to handle configuration value [name=" + name +
						", value=" + value + "(" + value.getClass().getName() + ")] as int"
		);
	}

	/**
	 * Get the config value as an {@link Integer}
	 *
	 * @param name The config setting name.
	 * @param values The map of config values
	 *
	 * @return The value, or null if not found
	 */
	public static Integer getInteger(String name, Map<?,?> values) {
		final Object value = values.get( name );
		if ( value == null ) {
			return null;
		}
		else if (value instanceof Integer integer) {
			return integer;
		}
		else if (value instanceof String string) {
			//empty values are ignored
			final String trimmed = string.trim();
			return trimmed.isEmpty() ? null : Integer.valueOf( trimmed );
		}
		throw new ConfigurationException(
				"Could not determine how to handle configuration value [name=" + name +
						", value=" + value + "(" + value.getClass().getName() + ")] as Integer"
		);
	}

	public static long getLong(String name, Map<?,?> values, int defaultValue) {
		final Object value = values.get( name );
		if ( value == null ) {
			return defaultValue;
		}
		else if (value instanceof Long number) {
			return number;
		}
		else if (value instanceof String string) {
			return Long.parseLong(string);
		}
		else {
			throw new ConfigurationException(
					"Could not determine how to handle configuration value [name=" + name +
							", value=" + value + "(" + value.getClass().getName() + ")] as long"
			);
		}
	}

	private static final Set<String> SENSITIVE_SETTINGS = Set.of(
			JdbcSettings.USER,
			JdbcSettings.PASS,
			JdbcSettings.JAKARTA_JDBC_USER,
			JdbcSettings.JAKARTA_JDBC_PASSWORD,
			JdbcSettings.JPA_JDBC_USER,
			JdbcSettings.JPA_JDBC_PASSWORD,
			EncryptionSettings.ENCRYPTION_KEY,
			EncryptionSettings.ENCRYPTION_KEY_MANAGER,
			EncryptionSettings.ENCRYPTION_NEXT_KEY,
			EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD
	);

	/**
	 * Mask sensitive values in log messages and in the properties exposed by the session factory.
	 */
	public static Object maskSensitiveSetting(Object name, Object value) {
		// A builder provides access to the key store and its protection parameters.
		return SENSITIVE_SETTINGS.contains( name )
				|| EncryptionSettings.ENCRYPTION_KEY_STORE.equals( name ) && value instanceof KeyStore.Builder
				? "****"
				: value;
	}

	/**
	 * Extract a property value by name from the given properties object.
	 * <p>
	 * Both {@code null} and {@code empty string} are viewed as the same, and return null.
	 *
	 * @param propertyName The name of the property for which to extract value
	 * @param properties The properties object
	 * @return The property value; may be null.
	 */
	public static String extractPropertyValue(String propertyName, Properties properties) {
		final String value = properties.getProperty( propertyName );
		return isBlank( value ) ? null : value.trim();

	}
	/**
	 * Extract a property value by name from the given properties object.
	 * <p>
	 * Both {@code null} and {@code empty string} are viewed as the same, and return null.
	 *
	 * @param propertyName The name of the property for which to extract value
	 * @param properties The properties object
	 * @return The property value; may be null.
	 */
	public static String extractPropertyValue(String propertyName, Map<?,?> properties) {
		final String value = (String) properties.get( propertyName );
		return isBlank( value ) ? null : value.trim();
	}

	/**
	 * Handles interpolation processing for all entries in a properties object.
	 *
	 * @param configurationValues The configuration map.
	 */
	public static void resolvePlaceHolders(Map<?,Object> configurationValues) {
		final var entries = configurationValues.entrySet().iterator();
		while ( entries.hasNext() ) {
			final var entry = entries.next();
			if ( entry.getValue() instanceof String string ) {
				final String resolved = resolvePlaceHolder( string );
				if ( !string.equals( resolved ) ) {
					if ( resolved == null ) {
						entries.remove();
					}
					else {
						entry.setValue( resolved );
					}
				}
			}
		}
	}

	/**
	 * Handles interpolation processing for a single property.
	 *
	 * @param property The property value to be processed for interpolation.
	 * @return The (possibly) interpolated property value.
	 */
	public static String resolvePlaceHolder(String property) {
		if ( !property.contains( PLACEHOLDER_START ) ) {
			return property;
		}
		final var result = new StringBuilder();
		final char[] chars = property.toCharArray();
		for ( int pos = 0; pos < chars.length; pos++ ) {
			if ( chars[pos] == '$' ) {
				// peek ahead
				if ( chars[pos+1] == '{' ) {
					// we have a placeholder, spin forward till we find the end
					final var systemPropertyName = new StringBuilder();
					int x = pos + 2;
					for ( ; x < chars.length && chars[x] != '}'; x++ ) {
						systemPropertyName.append( chars[x] );
						// if we reach the end of the string w/o finding the
						// matching end, that is an exception
						if ( x == chars.length - 1 ) {
							throw new IllegalArgumentException( "unmatched placeholder start [" + property + "]" );
						}
					}
					final String systemProperty = extractFromSystem( systemPropertyName.toString() );
					result.append( systemProperty == null ? "" : systemProperty );
					pos = x + 1;
					// make sure spinning forward did not put us past the end of the buffer...
					if ( pos >= chars.length ) {
						break;
					}
				}
			}
			result.append( chars[pos] );
		}
		return result.isEmpty() ? null : result.toString();
	}

	private static String extractFromSystem(String systemPropertyName) {
		try {
			return System.getProperty( systemPropertyName );
		}
		catch( Throwable t ) {
			return null;
		}
	}

	@Nullable
	public static TimeZone getJdbcTimeZone(Map<String, Object> settings) {
		final var jdbcTimeZoneValue = settings.get( JDBC_TIME_ZONE );
		if ( jdbcTimeZoneValue instanceof TimeZone timeZone ) {
			return timeZone;
		}
		else if ( jdbcTimeZoneValue instanceof ZoneId zoneId ) {
			return TimeZone.getTimeZone( zoneId );
		}
		else if ( jdbcTimeZoneValue instanceof String string ) {
			return TimeZone.getTimeZone( ZoneId.of( string ) );
		}
		else if ( jdbcTimeZoneValue != null ) {
			throw new IllegalArgumentException( "Configuration property " + JDBC_TIME_ZONE
												+ " value [" + jdbcTimeZoneValue + "] is not supported" );
		}
		else {
			return null;
		}
	}

	private static Integer getConfiguredTypeCode(ServiceRegistry serviceRegistry, String setting) {
		return getConfiguredTypeCode( serviceRegistry.requireService( ConfigurationService.class ), setting );
	}

	private static Integer getConfiguredTypeCode(ConfigurationService configurationService, String setting) {
		final Integer typeCode =
				configurationService.getSetting( setting, TypeCodeConverter.INSTANCE );
		if ( typeCode != null ) {
			INCUBATION_LOGGER.incubatingSetting( setting );
		}
		return typeCode;
	}

	public static synchronized int getPreferredSqlTypeCodeForBoolean(ServiceRegistry serviceRegistry) {
		final Integer typeCode =
				getConfiguredTypeCode( serviceRegistry, PREFERRED_BOOLEAN_JDBC_TYPE );
		return typeCode != null
				? typeCode
				: serviceRegistry.requireService( JdbcServices.class )
						.getDialect().getPreferredSqlTypeCodeForBoolean();
	}

	public static synchronized int getPreferredSqlTypeCodeForBoolean(ServiceRegistry serviceRegistry, Dialect dialect) {
		final Integer typeCode =
				getConfiguredTypeCode( serviceRegistry, PREFERRED_BOOLEAN_JDBC_TYPE );
		return typeCode != null ? typeCode : dialect.getPreferredSqlTypeCodeForBoolean();
	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForBoolean(ConfigurationService configurationService, Dialect dialect) {
		final Integer typeCode =
				getConfiguredTypeCode( configurationService, PREFERRED_BOOLEAN_JDBC_TYPE );
		return typeCode != null ? typeCode : dialect.getPreferredSqlTypeCodeForBoolean();
	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForDuration(ServiceRegistry serviceRegistry) {
		final Integer explicitSetting =
				getConfiguredTypeCode( serviceRegistry, PREFERRED_DURATION_JDBC_TYPE );
		return explicitSetting != null ? explicitSetting : SqlTypes.DURATION;

	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForDuration(ConfigurationService configurationService) {
		final Integer explicitSetting =
				getConfiguredTypeCode( configurationService, PREFERRED_DURATION_JDBC_TYPE );
		return explicitSetting != null ? explicitSetting : SqlTypes.DURATION;

	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForUuid(ServiceRegistry serviceRegistry) {
		final Integer explicitSetting =
				getConfiguredTypeCode( serviceRegistry, PREFERRED_UUID_JDBC_TYPE );
		return explicitSetting != null ? explicitSetting : SqlTypes.UUID;

	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForUuid(ConfigurationService configurationService) {
		final Integer explicitSetting =
				getConfiguredTypeCode( configurationService, PREFERRED_UUID_JDBC_TYPE );
		return explicitSetting != null ? explicitSetting : SqlTypes.UUID;

	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForInstant(ServiceRegistry serviceRegistry) {
		final Integer explicitSetting = getExplicitPreferredSqlTypeCodeForInstant( serviceRegistry );
		if ( explicitSetting == null ) {
			return SqlTypes.TIMESTAMP_UTC;
		}
		if ( explicitSetting == SqlTypes.INSTANT
				&& !serviceRegistry.requireService( JdbcServices.class )
						.getDialect()
						.getDirectJavaTimeJdbcSupport()
						.supports( java.time.Instant.class ) ) {
			return SqlTypes.TIMESTAMP_UTC;
		}
		return explicitSetting;
	}

	@Internal
	public static synchronized Integer getExplicitPreferredSqlTypeCodeForInstant(ServiceRegistry serviceRegistry) {
		return getConfiguredTypeCode( serviceRegistry, PREFERRED_INSTANT_JDBC_TYPE );
	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForInstant(ConfigurationService configurationService) {
		final Integer explicitSetting =
				getConfiguredTypeCode( configurationService, PREFERRED_INSTANT_JDBC_TYPE );
		return explicitSetting != null ? explicitSetting : SqlTypes.TIMESTAMP_UTC;

	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForArray(ServiceRegistry serviceRegistry) {
		final Integer explicitSetting =
				getConfiguredTypeCode( serviceRegistry, PREFERRED_ARRAY_JDBC_TYPE );
		return explicitSetting != null
				? explicitSetting
				: serviceRegistry.requireService( JdbcServices.class )
						.getDialect().getPreferredSqlTypeCodeForArray();
	}

	@Incubating(since = "9.0")
	public static synchronized int getPreferredSqlTypeCodeForArray(ConfigurationService configurationService, Dialect dialect) {
		final Integer explicitSetting =
				getConfiguredTypeCode( configurationService, PREFERRED_ARRAY_JDBC_TYPE );
		return explicitSetting != null
				? explicitSetting
				: dialect.getPreferredSqlTypeCodeForArray();
	}

	public static void setIfNotEmpty(String value, String settingName, Map<String, String> configuration) {
		if ( isNotEmpty( value ) ) {
			configuration.put( settingName, value );
		}
	}

	private static class TypeCodeConverter implements ConfigurationService.Converter<Integer> {

		public static final TypeCodeConverter INSTANCE = new TypeCodeConverter();

		@Override
		@Nonnull
		public Integer convert(@Nonnull Object value) {
			if ( value instanceof Number number ) {
				return number.intValue();
			}

			final String string = value.toString().toUpperCase( Locale.ROOT );
			final Integer typeCode = JdbcTypeNameMapper.getTypeCode( string );
			if ( typeCode != null ) {
				return typeCode;
			}
			try {
				return Integer.parseInt( string );
			}
			catch (NumberFormatException ex) {
				throw new IllegalArgumentException( String.format( "Couldn't interpret '%s' as JDBC type code or type code name", string ) );
			}
		}
	}
}
