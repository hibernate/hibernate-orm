package org.hibernate.orm.test.mapping.encrypted;

import java.util.Properties;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.jpa.boot.spi.PersistenceUnitDescriptor;
import org.hibernate.jpa.internal.util.LogHelper;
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
import static org.hibernate.jpa.internal.JpaLogger.NAME;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@MessageKeyInspection(logger = @Logger(loggerName = NAME), messageKey = "HHH008541")
class EncryptedLoggingTest {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void persistenceUnitMasksKey(boolean inheritedProperty, MessageKeyWatcher watcher) {
		final var properties = new Properties();
		properties.setProperty( AvailableSettings.ENCRYPTION_KEY, EncryptedAttributeTest.KEY );
		properties.setProperty( AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD, "test-store-password" );
		final var descriptor = mock( PersistenceUnitDescriptor.class );
		when( descriptor.getProperties() ).thenReturn( inheritedProperty ? new Properties( properties ) : properties );
		final var previousLevel = LogManager.getLogger( NAME ).getLevel();
		try {
			Configurator.setLevel( NAME, Level.DEBUG );
			LogHelper.logPersistenceUnitInformation( descriptor );
			assertThat( watcher.wasTriggered() ).isTrue();
			assertThat( watcher.getTriggeredMessages() ).allSatisfy( message -> assertThat( message )
					.contains( AvailableSettings.ENCRYPTION_KEY, AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD )
					.doesNotContain( EncryptedAttributeTest.KEY, "test-store-password" ) );
			assertThat( properties.getProperty( AvailableSettings.ENCRYPTION_KEY ) ).isEqualTo( EncryptedAttributeTest.KEY );
		}
		finally {
			Configurator.setLevel( NAME, previousLevel );
		}
	}
}
