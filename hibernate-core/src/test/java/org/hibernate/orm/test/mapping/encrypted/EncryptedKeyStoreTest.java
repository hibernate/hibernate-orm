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
			return registry.requireService( EncryptionKeyProvider.class ).getKey();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyStoreSettings() {
		try ( var registry = settings().build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.getKey() ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThat( provider.forTenant( "globex" ).getKey() ).isEqualTo( provider.getKey() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void tenantAliases() {
		try ( var registry = settings().applySetting( ENCRYPTION_KEY_ALIAS, "hibernate-{tenant}" ).build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.forTenant( "acme" ).getKey() ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThat( provider.forTenant( "globex" ).getKey() ).isEqualTo( new byte[32] );
			assertThatThrownBy( provider::getKey ).isInstanceOf( MappingException.class ).hasMessageContaining( "{tenant}" );
			assertThatThrownBy( () -> provider.forTenant( "missing" ).getKey() )
					.isInstanceOf( MappingException.class ).hasMessageContaining( "hibernate-missing" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sharedAndTenantAliases() {
		try ( var registry = settings().applySetting( ENCRYPTION_TENANT_KEY_ALIAS, "hibernate-{tenant}" ).build() ) {
			final var provider = registry.requireService( EncryptionKeyProvider.class );
			assertThat( provider.getKey() ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
			assertThat( provider.forTenant( "globex" ).getKey() ).isEqualTo( new byte[32] );
			assertThatThrownBy( () -> provider.forTenant( "missing" ).getKey() )
					.isInstanceOf( MappingException.class ).hasMessageContaining( "hibernate-missing" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void tenantOnlyProvider() {
		final var protection = new KeyStore.PasswordProtection( PASSWORD.toCharArray() );
		final var builder = KeyStore.Builder.newInstance( file.toFile(), protection );
		final var provider = EncryptionKeyProvider.fromKeyStore( builder, null, "hibernate-{tenant}" );
		assertThat( provider.forTenant( "globex" ).getKey() ).isEqualTo( new byte[32] );
		assertThatThrownBy( provider::getKey ).isInstanceOf( MappingException.class ).hasMessageContaining( ENCRYPTION_KEY_ALIAS );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void fixedTenantAlias() {
		final var protection = new KeyStore.PasswordProtection( PASSWORD.toCharArray() );
		final var builder = KeyStore.Builder.newInstance( file.toFile(), protection );
		final var provider = EncryptionKeyProvider.fromKeyStore( builder, "hibernate", "hibernate-globex" );
		assertThat( provider.getKey() ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
		assertThat( provider.forTenant( "acme" ).getKey() ).isEqualTo( new byte[32] );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void blankTenantAlias() {
		assertThatThrownBy( () -> key( settings().applySetting( ENCRYPTION_TENANT_KEY_ALIAS, " " ) ) )
				.hasStackTraceContaining( ENCRYPTION_TENANT_KEY_ALIAS );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void explicitProviderTakesPrecedence() {
		final var requests = new AtomicInteger();
		final var protection = new KeyStore.CallbackHandlerProtection( callbacks -> {
			requests.incrementAndGet();
			( (PasswordCallback) callbacks[0] ).setPassword( PASSWORD.toCharArray() );
		} );
		final var builder = KeyStore.Builder.newInstance( file.toFile(), protection );
		final var provider = EncryptionKeyProvider.fromKeyStore( builder, "hibernate" );
		final var settings = settings()
				.applySetting( ENCRYPTION_KEY_ALIAS, "missing" )
				.applySetting( ENCRYPTION_KEY_PROVIDER, provider );
		assertThat( requests ).hasValue( 0 );
		assertThat( key( settings ) ).isEqualTo( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
		assertThat( requests ).hasValue( 1 );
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
