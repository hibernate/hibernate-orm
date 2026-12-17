package org.hibernate.orm.test.mapping.encrypted;

import org.hibernate.MappingException;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.engine.jdbc.connections.internal.DriverManagerConnectionProvider;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// MySQL encrypts using the `block_encryption_mode` of the connection, which
/// is checked when a `SessionFactory` with encrypted attributes is created.
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
class EncryptedBlockEncryptionModeTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectsOtherMode() {
		try ( var registry = builder( "aes-128-ecb" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( metadata ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "a connection obtained during bootstrap has 'aes-128-ecb'" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void acceptsAes256Cbc() {
		try ( var registry = builder( "aes-256-cbc" ).build() ) {
			try ( var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class ) ) ) {
				assertThat( factory.isOpen() ).isTrue();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void checkedWithCustomKeyManager() {
		try ( var registry = builder( "aes-128-ecb" )
				.applySetting( AvailableSettings.ENCRYPTION_KEY, "" )
				.applySetting(
						AvailableSettings.ENCRYPTION_KEY_MANAGER,
						new KeyManagerTest.TestKeyManager()
				)
				.build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( metadata ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "block_encryption_mode='aes-256-cbc'" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void jvmIgnoresConnectionMode() {
		try ( var registry = builder( "aes-128-ecb" )
				.applySetting( AvailableSettings.ENCRYPTION_EXECUTION, "jvm" ).build();
				var factory = SessionFactoryUtil.buildSessionFactory(
						MetadataBuildingTestHelper.buildMetadata( registry, EncryptedBlindIndexTest.Account.class )
				) ) {
			assertThat( factory.isOpen() ).isTrue();
		}
	}

	private static StandardServiceRegistryBuilder builder(String mode) {
		// Not the shared connection pool, so that every connection has the mode
		return new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY, EncryptedAttributeTest.KEY )
				.applySetting( AvailableSettings.CONNECTION_PROVIDER, DriverManagerConnectionProvider.class.getName() )
				.applySetting( DriverManagerConnectionProvider.INIT_SQL,
						"set session block_encryption_mode='" + mode + "'" );
	}
}
