package org.hibernate.boot.cfgxml.internal;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Properties;

import org.hibernate.boot.registry.BootstrapServiceRegistry;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.internal.util.config.ConfigurationException;

import jakarta.annotation.Nullable;

import static org.hibernate.boot.internal.BootConfigLogging.BOOT_CONFIG_LOGGER;

/**
 * Loads configuration properties.
 *
 * @author Steve Ebersole
 */
public class ConfigLoader {

	private final BootstrapServiceRegistry bootstrapServiceRegistry;
	private final @Nullable Map<String, Object> settings;

	public ConfigLoader(BootstrapServiceRegistry bootstrapServiceRegistry) {
		this( bootstrapServiceRegistry, null );
	}

	/**
	 * @param settings settings gathered (e.g. from system properties and {@code /hibernate.properties})
	 * before {@code hibernate.cfg.xml} is parsed, or {@code null} if no such settings are available
	 */
	public ConfigLoader(BootstrapServiceRegistry bootstrapServiceRegistry, @Nullable Map<String, Object> settings) {
		this.bootstrapServiceRegistry = bootstrapServiceRegistry;
		this.settings = settings;
	}

	private InputStream locateStream(String cfgXmlResourceName) {
		return bootstrapServiceRegistry.requireService( ClassLoaderService.class )
				.locateResourceStream( cfgXmlResourceName );
	}

	public Properties loadProperties(String resourceName) {
		final var stream = locateStream( resourceName );
		if ( stream == null ) {
			throw new ConfigurationException( "Unable to apply settings from properties file [" + resourceName + "]" );
		}

		try {
			return loadProperties( stream );
		}
		catch (IOException e) {
			throw new ConfigurationException( "Unable to apply settings from properties file [" + resourceName + "]", e );
		}
		finally {
			try {
				stream.close();
			}
			catch (IOException e) {
				BOOT_CONFIG_LOGGER.unableToClosePropertiesFileStream( resourceName, e );
			}
		}
	}

	public Properties loadProperties(File file) {
		try {
			final var stream = new FileInputStream( file );
			try {
				return loadProperties( stream );
			}
			catch (IOException e) {
				throw new ConfigurationException(
						"Unable to apply settings from properties file [" + file.getAbsolutePath() + "]",
						e
				);
			}
			finally {
				try {
					stream.close();
				}
				catch (IOException e) {
					BOOT_CONFIG_LOGGER.unableToClosePropertiesFileStream( file.getAbsolutePath(), e );
				}
			}
		}
		catch (FileNotFoundException e) {
			throw new ConfigurationException(
					"Unable to locate specified properties file [" + file.getAbsolutePath() + "]",
					e
			);
		}
	}

	private static Properties loadProperties(InputStream stream) throws IOException {
		final var properties = new Properties();
		properties.load( stream );
		return properties;
	}
}
