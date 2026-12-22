package org.hibernate.orm.test.mapping.encrypted;

import java.util.Properties;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.jpa.internal.util.LogHelper;
import org.hibernate.testing.orm.jpa.PersistenceUnitDescriptorAdapter;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.jpa.internal.PersistenceUnitLogging.NAME;

@MessageKeyInspection(logger = @Logger(loggerName = NAME), messageKey = "ORM214205")
class EncryptedLoggingTest {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void persistenceUnitMasksKey(boolean inheritedProperty, MessageKeyWatcher watcher) {
		final var properties = new Properties();
		properties.setProperty( AvailableSettings.ENCRYPTION_KEY, EncryptedAttributeTest.KEY );
		properties.setProperty( AvailableSettings.ENCRYPTION_KEY_MANAGER, "test-key-manager" );
		properties.setProperty( AvailableSettings.ENCRYPTION_NEXT_KEY, EncryptedKeyRotationTest.NEW_KEY );
		properties.setProperty( AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD, "test-store-password" );
		properties.setProperty( AvailableSettings.JAKARTA_JDBC_USER, "test-user" );
		properties.setProperty( AvailableSettings.JAKARTA_JDBC_PASSWORD, "test-jdbc-password" );
		properties.setProperty( AvailableSettings.ENCRYPTION_KEY_ALIAS, "test-alias" );
		final var settings = inheritedProperty ? new Properties( properties ) : properties;
		final var descriptor = new PersistenceUnitDescriptorAdapter() {
			@Override
			public Properties getProperties() {
				return settings;
			}
		};
		final var previousLevel = LogManager.getLogger( NAME ).getLevel();
		try {
			Configurator.setLevel( NAME, Level.DEBUG );
			LogHelper.logPersistenceUnitInformation( descriptor );
			assertThat( watcher.wasTriggered() ).isTrue();
			assertThat( watcher.getTriggeredMessages() ).allSatisfy( message -> assertThat( message )
					.contains( AvailableSettings.ENCRYPTION_KEY + ": ****" )
					.contains( AvailableSettings.ENCRYPTION_KEY_MANAGER + ": ****" )
					.contains( AvailableSettings.ENCRYPTION_NEXT_KEY + ": ****" )
					.contains( AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD + ": ****" )
					.contains( AvailableSettings.JAKARTA_JDBC_USER + ": ****" )
					.contains( AvailableSettings.JAKARTA_JDBC_PASSWORD + ": ****" )
					.contains( AvailableSettings.ENCRYPTION_KEY_ALIAS + ": test-alias" )
					.doesNotContain(
							EncryptedAttributeTest.KEY,
							EncryptedKeyRotationTest.NEW_KEY,
							"test-key-manager",
							"test-store-password",
							"test-user",
							"test-jdbc-password"
					) );
			assertThat( properties.getProperty( AvailableSettings.ENCRYPTION_KEY ) ).isEqualTo( EncryptedAttributeTest.KEY );
		}
		finally {
			Configurator.setLevel( NAME, previousLevel );
		}
	}
}
