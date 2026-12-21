package org.hibernate.agroal.internal;

import java.io.Serial;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import io.agroal.api.configuration.AgroalConnectionFactoryConfiguration.TransactionIsolation;
import jakarta.annotation.Nonnull;
import org.hibernate.HibernateException;
import org.hibernate.cfg.AgroalSettings;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProviderConfigurationException;
import org.hibernate.engine.jdbc.connections.spi.DatabaseConnectionInfo;
import org.hibernate.exception.JDBCConnectionException;
import org.hibernate.service.UnknownUnwrapTypeException;
import org.hibernate.service.spi.Configurable;
import org.hibernate.service.spi.Stoppable;

import io.agroal.api.AgroalDataSource;
import io.agroal.api.configuration.supplier.AgroalConnectionFactoryConfigurationSupplier;
import io.agroal.api.configuration.supplier.AgroalPropertiesReader;
import io.agroal.api.security.NamePrincipal;
import io.agroal.api.security.SimplePassword;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;
import static org.hibernate.cfg.AgroalSettings.AGROAL_CONFIG_PREFIX;
import static org.hibernate.engine.jdbc.connections.internal.ConnectionProviderInitiator.extractIsolation;
import static org.hibernate.engine.jdbc.connections.internal.ConnectionProviderInitiator.toIsolationNiceName;
import static org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl.getCatalog;
import static org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl.getDriverName;
import static org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl.getFetchSize;
import static org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl.getIsolation;
import static org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl.getSchema;
import static org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl.hasCatalog;
import static org.hibernate.engine.jdbc.connections.internal.DatabaseConnectionInfoImpl.hasSchema;
import static org.hibernate.engine.jdbc.connections.internal.ConnectionPoolLogging.CONNECTION_POOL_LOGGER;

/**
 * {@link ConnectionProvider} based on Agroal connection pool.
 * <p>
 * To force the use of this {@code ConnectionProvider} set
 * {@value org.hibernate.cfg.JdbcSettings#CONNECTION_PROVIDER}
 * to {@code agroal}.
 * <p>
 * Usual hibernate connection properties are supported:
 * <pre>
 *     hibernate.connection.driver_class
 *     hibernate.connection.url
 *     hibernate.connection.username
 *     hibernate.connection.password
 *     hibernate.connection.autocommit
 *     hibernate.connection.isolation
 * </pre>
 * <p>
 * Other configuration options are available, using the {@code hibernate.agroal} prefix.
 *
 * @see AgroalSettings
 * @see AgroalPropertiesReader
 * @see AvailableSettings#CONNECTION_PROVIDER
 *
 * @author Luis Barreiro
 */
public class AgroalConnectionProvider implements ConnectionProvider, Configurable, Stoppable {

	public static final String CONFIG_PREFIX = AGROAL_CONFIG_PREFIX + ".";

	@Serial
	private static final long serialVersionUID = 1L;
	private AgroalDataSource agroalDataSource = null;

	// --- Configurable

	private static String extractIsolationAsString(Map<String, Object> properties) {
		final Integer isolation = extractIsolation( properties );
		return isolation != null
				// Agroal resolves transaction isolation from the 'nice' name
				? toIsolationNiceName( isolation )
				: null;
	}

	private static void resolveIsolationSetting(Map<String, Object> properties, AgroalConnectionFactoryConfigurationSupplier cf) {
		final String isolationString = extractIsolationAsString( properties );
		if ( isolationString != null ) {
			cf.jdbcTransactionIsolation( TransactionIsolation.valueOf( isolationString ) );
		}
	}

	private static <T> void copyProperty(Map<String, Object> properties, String key, Consumer<T> consumer, Function<String, T> converter) {
		final Object value = properties.get( key );
		if ( value != null ) {
			consumer.accept( converter.apply( value.toString() ) );
		}
	}

	@Override
	public void configure(@Nonnull Map<String, Object> properties) throws HibernateException {
		CONNECTION_POOL_LOGGER.configuringConnectionPool( "Agroal" );
		try {
			final var config = toStringValuedProperties( properties );
			if ( !properties.containsKey( AgroalSettings.AGROAL_MAX_SIZE ) ) {
				final String maxSize =
						properties.containsKey( JdbcSettings.POOL_SIZE )
								? properties.get( JdbcSettings.POOL_SIZE ).toString()
								: String.valueOf( 10 );
				config.put( AgroalSettings.AGROAL_MAX_SIZE, maxSize );
			}
			final var agroalProperties =
					new AgroalPropertiesReader( CONFIG_PREFIX ).readProperties( config );
			agroalProperties.modify()
					.connectionPoolConfiguration( cp -> cp.connectionFactoryConfiguration( cf -> {
				copyProperty( properties, JdbcSettings.DRIVER, cf::connectionProviderClassName, identity() );
				copyProperty( properties, JdbcSettings.URL, cf::jdbcUrl, identity() );
				copyProperty( properties, JdbcSettings.USER, cf::principal, NamePrincipal::new );
				copyProperty( properties, JdbcSettings.PASS, cf::credential, SimplePassword::new );
				copyProperty( properties, JdbcSettings.AUTOCOMMIT, cf::autoCommit, Boolean::valueOf );
				copyProperty( properties, JdbcSettings.LOGIN_TIMEOUT, cf::loginTimeout,
						value -> Duration.ofSeconds( Integer.parseInt( value ) ) );
				resolveIsolationSetting( properties, cf );
				return cf;
			} ) );

			agroalDataSource = AgroalDataSource.from( agroalProperties );
		}
		catch ( Exception e ) {
			CONNECTION_POOL_LOGGER.unableToInstantiateConnectionPool( e );
			throw new ConnectionProviderConfigurationException(
					"Could not configure Agroal: " + e.getMessage(),  e );
		}
	}

	private static Map<String,String> toStringValuedProperties(Map<String,Object> properties) {
		return properties.entrySet().stream()
				.collect( toMap( Map.Entry::getKey, e -> e.getValue().toString() ) );
	}

	// --- ConnectionProvider

	@Override
	@Nonnull
	public Connection getConnection() throws SQLException {
		if ( agroalDataSource == null ) {
			throw new IllegalStateException( "AgroalConnectionProvider is not configured" );
		}
		return agroalDataSource.getConnection();
	}

	@Override
	public void closeConnection(@Nonnull Connection connection) throws SQLException {
		connection.close();
	}

	@Override
	public boolean supportsAggressiveRelease() {
		// Agroal supports integration with Narayana as the JTA provider, that would enable aggressive release
		// That logic is similar with what Hibernate does (however with better performance since it's integrated in the pool)
		// and therefore that integration is not leveraged right now.
		return false;
	}

	@Override
	@Nonnull
	public DatabaseConnectionInfo getDatabaseConnectionInfo(@Nonnull Dialect dialect) {
		final var poolConfig = agroalDataSource.getConfiguration().connectionPoolConfiguration();
		final var connectionConfig = poolConfig.connectionFactoryConfiguration();
		try ( var connection = agroalDataSource.getConnection() ) {
			final var info = new DatabaseConnectionInfoImpl(
					AgroalConnectionProvider.class,
					connectionConfig.jdbcUrl(),
					// Attempt to resolve the driver name from the dialect,
					// in case it wasn't explicitly set and access to the
					// database metadata is allowed
					connectionConfig.connectionProviderClass() != null
							? connectionConfig.connectionProviderClass().toString()
							: getDriverName( connection ),
					dialect.getClass(),
					dialect.getVersion(),
					hasSchema( connection ),
					hasCatalog( connection ),
					getSchema( connection ),
					getCatalog( connection ),
					Boolean.toString( connectionConfig.autoCommit() ),
					connectionConfig.jdbcTransactionIsolation() != null
						&& connectionConfig.jdbcTransactionIsolation().isDefined()
							? toIsolationNiceName( connectionConfig.jdbcTransactionIsolation().level() )
							: toIsolationNiceName( getIsolation( connection ) ),
					poolConfig.minSize(),
					poolConfig.maxSize(),
					getFetchSize( connection )
			);
			if ( !connection.getAutoCommit() ) {
				connection.rollback();
			}
			return info;
		}
		catch (SQLException e) {
			throw new JDBCConnectionException( "Could not create connection", e );
		}
	}

	@Override
	public boolean isUnwrappableAs(@Nonnull Class<?> unwrapType) {
		return unwrapType.isAssignableFrom( AgroalConnectionProvider.class )
			|| unwrapType.isAssignableFrom( AgroalDataSource.class );
	}

	@Override
	@SuppressWarnings( "unchecked" )
	public <T> T unwrap(@Nonnull Class<T> unwrapType) {
		if ( unwrapType.isAssignableFrom( AgroalConnectionProvider.class ) ) {
			return (T) this;
		}
		else if ( unwrapType.isAssignableFrom( AgroalDataSource.class ) ) {
			return (T) agroalDataSource;
		}
		else {
			throw new UnknownUnwrapTypeException( unwrapType );
		}
	}

	// --- Stoppable

	@Override
	public void stop() {
		if ( agroalDataSource != null ) {
			CONNECTION_POOL_LOGGER.cleaningUpConnectionPool(
					agroalDataSource.getConfiguration()
							.connectionPoolConfiguration()
							.connectionFactoryConfiguration()
							.jdbcUrl() );
			agroalDataSource.close();
		}
	}
}
