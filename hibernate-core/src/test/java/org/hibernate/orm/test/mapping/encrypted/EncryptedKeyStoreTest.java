package org.hibernate.orm.test.mapping.encrypted;

import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import javax.security.auth.callback.PasswordCallback;

import org.hibernate.MappingException;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.testing.orm.junit.Jira;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.util.Throwables.getStackTrace;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_PROVIDER;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_TENANT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;

class EncryptedKeyStoreTest {
	private static final String PASSWORD = "test-store-password";
	private static Path file;

	@BeforeAll
	static void createKeyStore(@TempDir Path directory) throws Exception {
		file = EncryptionTestSupport.keyStore( directory, PASSWORD.toCharArray() );
	}

	private static StandardServiceRegistryBuilder settings() {
		return new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_STORE, file.toString() )
				.applySetting( ENCRYPTION_KEY_STORE_PASSWORD, PASSWORD )
				.applySetting( ENCRYPTION_KEY_ALIAS, "hibernate" );
	}

	private static byte[] key(StandardServiceRegistryBuilder builder) {
		try ( var registry = builder.build() ) {
			return registry.requireService( EncryptionKeyProvider.class ).getKey( null, 1 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void versionedAliases() {
		try ( var registry = settings()
				.applySetting( ENCRYPTION_NEXT_KEY_ALIAS, "hibernate-globex" )
				.applySetting( ENCRYPTION_NEXT_TENANT_KEY_ALIAS, "hibernate-{tenant}" )
				.build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.getCurrentVersion() ).isOne();
			assertThat( provider.getNextVersion() ).isEqualTo( 2 );
			assertThat( provider.getKey( null, 2 ) ).isEqualTo( new byte[32] );
			assertThat( provider.getKey( "acme", 2 ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThatThrownBy( () -> provider.getKey( "acme", 3 ) ).isInstanceOf( MappingException.class );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyStoreSettings() {
		assertThat( key( settings().applySetting( ENCRYPTION_KEY_ALIAS, "hibernate:keys,old" ) ) )
				.isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
		try ( var registry = settings().build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.getKey( null, 1 ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThat( provider.getKey( "globex", 1 ) ).isEqualTo( provider.getKey( null, 1 ) );
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { ENCRYPTION_KEY_ALIAS, ENCRYPTION_NEXT_KEY_ALIAS })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void fixedAliasRejectsTenantPlaceholder(String setting) {
		try ( var registry = settings().applySetting( setting, "hibernate-{tenant}" ).build() ) {
			assertThatThrownBy( () -> registry.requireService( EncryptionKeyProvider.class ) )
					.hasCauseInstanceOf( MappingException.class )
					.hasMessageContaining( setting )
					.hasMessageContaining( "{tenant}" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sharedAndTenantAliases() {
		try ( var registry = settings().applySetting( ENCRYPTION_TENANT_KEY_ALIAS, "hibernate-{tenant}" ).build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.getKey( null, 1 ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThat( provider.getKey( "globex", 1 ) ).isEqualTo( new byte[32] );
			assertThatThrownBy( () -> provider.getKey( "missing", 1 ) )
					.isInstanceOf( MappingException.class ).hasMessageContaining( "hibernate-missing" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void tenantOnlyProvider() {
		try ( var registry = builderSettings()
				.applySetting( ENCRYPTION_TENANT_KEY_ALIAS, "hibernate-{tenant}" )
				.applySetting( ENCRYPTION_NEXT_TENANT_KEY_ALIAS, "next-{tenant}" )
				.build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.getKey( "globex", 1 ) ).isEqualTo( new byte[32] );
			assertThat( provider.getKey( "globex", 2 ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThatThrownBy( () -> provider.getKey( null, 1 ) )
					.isInstanceOf( MappingException.class ).hasMessageContaining( ENCRYPTION_KEY_ALIAS );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void fixedTenantAlias() {
		try ( var registry = builderSettings()
				.applySetting( ENCRYPTION_KEY_ALIAS, "hibernate" )
				.applySetting( ENCRYPTION_TENANT_KEY_ALIAS, "hibernate-globex" )
				.build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.getKey( null, 1 ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThat( provider.getKey( "acme", 1 ) ).isEqualTo( new byte[32] );
		}
	}

	private static StandardServiceRegistryBuilder builderSettings() {
		final var protection = new KeyStore.PasswordProtection( PASSWORD.toCharArray() );
		final var builder = KeyStore.Builder.newInstance( file.toFile(), protection );
		return new StandardServiceRegistryBuilder().applySetting( ENCRYPTION_KEY_STORE, builder );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void blankTenantAlias() {
		assertThatThrownBy( () -> key( settings().applySetting( ENCRYPTION_TENANT_KEY_ALIAS, " " ) ) )
				.hasStackTraceContaining( ENCRYPTION_TENANT_KEY_ALIAS );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyStoreBuilder() {
		final var requests = new AtomicInteger();
		final var protection = new KeyStore.CallbackHandlerProtection( callbacks -> {
			requests.incrementAndGet();
			( (PasswordCallback) callbacks[0] ).setPassword( PASSWORD.toCharArray() );
		} );
		final var builder = KeyStore.Builder.newInstance( file.toFile(), protection );
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_STORE, builder )
				.applySetting( ENCRYPTION_KEY_ALIAS, "hibernate" )
				.build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedMappingTest.Unencrypted.class )
						.buildMetadata().buildSessionFactory() ) {
			assertThat( factory.getProperties() ).containsEntry( ENCRYPTION_KEY_STORE, "****" );
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( requests ).hasValue( 0 );
			assertThat( provider.getKey( null, 1 ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThat( requests ).hasValue( 1 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void explicitProviderTakesPrecedence() {
		final var settings = settings()
				.applySetting( ENCRYPTION_KEY_ALIAS, "missing" )
				.applySetting( ENCRYPTION_KEY_PROVIDER, new EncryptedKeyProviderTest.KeyProvider() );
		assertThat( key( settings ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void wrongPassword() {
		final var settings = settings().applySetting( ENCRYPTION_KEY_STORE_PASSWORD, "incorrect-password" );
		assertThatThrownBy( () -> key( settings ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "hibernate" )
				.satisfies( e -> assertThat( getStackTrace( e ) ).doesNotContain( "incorrect-password" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void invalidEntry() {
		assertThatThrownBy( () -> key( settings().applySetting( ENCRYPTION_KEY_ALIAS, "missing" ) ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "missing" );
		assertThatThrownBy( () -> key( settings().applySetting( ENCRYPTION_KEY_ALIAS, "short" ) ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "32-byte" );
	}

	@ParameterizedTest
	@ValueSource(strings = { ENCRYPTION_KEY_STORE, ENCRYPTION_KEY_ALIAS, ENCRYPTION_KEY_STORE_PASSWORD })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void incompleteSettings(String missing) {
		final var builder = settings();
		builder.getSettings().remove( missing );
		assertThatThrownBy( () -> key( builder ) ).hasStackTraceContaining( missing );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void conflictingSettings() {
		assertThatThrownBy( () -> key( settings().applySetting( ENCRYPTION_KEY, EncryptedAttributeTest.KEY ) ) )
				.hasStackTraceContaining( ENCRYPTION_KEY_STORE )
				.satisfies( e -> assertThat( getStackTrace( e ) ).doesNotContain( EncryptedAttributeTest.KEY, PASSWORD ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unusedKeyStoreIsNotOpened() {
		try ( var registry = settings().applySetting( ENCRYPTION_KEY_STORE, "missing.p12" ).build() ) {
			new MetadataSources( registry ).addAnnotatedClass( EncryptedMappingTest.Unencrypted.class ).buildMetadata();
		}
	}
}
