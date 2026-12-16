package org.hibernate.orm.test.mapping.encrypted;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.security.auth.callback.PasswordCallback;

import org.hibernate.MappingException;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.dialect.encryption.StandardCiphertextFormat;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.spi.KeyRequest;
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
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_MANAGER;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY_STORE_PASSWORD;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_NEXT_TENANT_KEY_ALIAS;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_TENANT_KEY_ALIAS;

class EncryptedKeyStoreTest {
	private static final byte[] KEY = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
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

	// Compare deterministic indexes without asking the provider to return a key.
	private static byte[] index(KeySource source, String tenant, int version) {
		return source.request( new KeyRequest.Jvm(
				tenant,
				version,
				StandardCiphertextFormat.INSTANCE,
				List.of( "account.email" )
		) ).index( 0, new byte[] { 1, 2, 3 } );
	}

	private static byte[] expected(String tenant, byte[] key) {
		return index( new KeySource( request -> request.supply( key ), true ), tenant, 1 );
	}

	private static byte[] index(StandardServiceRegistryBuilder builder) {
		try ( var registry = builder.build() ) {
			return index( registry.requireService( KeySource.class ), null, 1 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void versionedAliases() {
		try ( var registry = settings()
				.applySetting( ENCRYPTION_NEXT_KEY_ALIAS, "hibernate-globex" )
				.applySetting( ENCRYPTION_NEXT_TENANT_KEY_ALIAS, "hibernate-{tenant}" )
				.build() ) {
			final var source = registry.requireService( KeySource.class );
			assertThat( source.versions().current() ).isOne();
			assertThat( source.versions().next() ).isEqualTo( 2 );
			assertThat( index( source, null, 2 ) ).isEqualTo( expected( null, new byte[32] ) );
			assertThat( index( source, "acme", 2 ) ).isEqualTo( expected( "acme", KEY ) );
			assertThatThrownBy( () -> index( source, "acme", 3 ) ).isInstanceOf( MappingException.class );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyStoreSettings() {
		assertThat( index( settings().applySetting( ENCRYPTION_KEY_ALIAS, "hibernate:keys,old" ) ) )
				.isEqualTo( expected( null, KEY ) );
		try ( var registry = settings().build() ) {
			final var source = registry.requireService( KeySource.class );
			assertThat( index( source, null, 1 ) ).isEqualTo( expected( null, KEY ) );
			assertThat( index( source, "globex", 1 ) ).isEqualTo( expected( "globex", KEY ) );
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { ENCRYPTION_KEY_ALIAS, ENCRYPTION_NEXT_KEY_ALIAS })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void fixedAliasRejectsTenantPlaceholder(String setting) {
		try ( var registry = settings().applySetting( setting, "hibernate-{tenant}" ).build() ) {
			assertThatThrownBy( () -> registry.requireService( KeySource.class ) )
					.hasCauseInstanceOf( MappingException.class )
					.hasMessageContaining( setting )
					.hasMessageContaining( "{tenant}" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void sharedAndTenantAliases() {
		try ( var registry = settings().applySetting( ENCRYPTION_TENANT_KEY_ALIAS, "hibernate-{tenant}" ).build() ) {
			final var source = registry.requireService( KeySource.class );
			assertThat( index( source, null, 1 ) ).isEqualTo( expected( null, KEY ) );
			assertThat( index( source, "globex", 1 ) ).isEqualTo( expected( "globex", new byte[32] ) );
			assertThatThrownBy( () -> index( source, "missing", 1 ) )
					.isInstanceOf( MappingException.class ).hasMessageContaining( "hibernate-missing" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void tenantOnlyKeyManager() {
		try ( var registry = builderSettings()
				.applySetting( ENCRYPTION_TENANT_KEY_ALIAS, "hibernate-{tenant}" )
				.applySetting( ENCRYPTION_NEXT_TENANT_KEY_ALIAS, "next-{tenant}" )
				.build() ) {
			final var source = registry.requireService( KeySource.class );
			assertThat( index( source, "globex", 1 ) ).isEqualTo( expected( "globex", new byte[32] ) );
			assertThat( index( source, "globex", 2 ) ).isEqualTo( expected( "globex", KEY ) );
			assertThatThrownBy( () -> index( source, null, 1 ) )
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
			final var source = registry.requireService( KeySource.class );
			assertThat( index( source, null, 1 ) ).isEqualTo( expected( null, KEY ) );
			assertThat( index( source, "acme", 1 ) ).isEqualTo( expected( "acme", new byte[32] ) );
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
		assertThatThrownBy( () -> index( settings().applySetting( ENCRYPTION_TENANT_KEY_ALIAS, " " ) ) )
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
				var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
						registry,
						EncryptedMappingTest.Unencrypted.class
					) ) ) {
			assertThat( factory.getProperties() ).containsEntry( ENCRYPTION_KEY_STORE, "****" );
			final var source = registry.requireService( KeySource.class );
			assertThat( requests ).hasValue( 0 );
			assertThat( index( source, null, 1 ) ).isEqualTo( expected( null, KEY ) );
			assertThat( requests ).hasValue( 1 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void explicitKeyManagerTakesPrecedence() {
		final var settings = settings()
				.applySetting( ENCRYPTION_KEY_ALIAS, "missing" )
				.applySetting(
						ENCRYPTION_KEY_MANAGER,
						new KeyManagerTest.TestKeyManager()
				);
		assertThat( index( settings ) ).isEqualTo( expected( null, KEY ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void wrongPassword() {
		final var settings = settings().applySetting( ENCRYPTION_KEY_STORE_PASSWORD, "incorrect-password" );
		assertThatThrownBy( () -> index( settings ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "hibernate" )
				.satisfies( e -> assertThat( getStackTrace( e ) ).doesNotContain( "incorrect-password" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void invalidEntry() {
		assertThatThrownBy( () -> index( settings().applySetting( ENCRYPTION_KEY_ALIAS, "missing" ) ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "missing" );
		assertThatThrownBy( () -> index( settings().applySetting( ENCRYPTION_KEY_ALIAS, "short" ) ) )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( "32-byte" );
	}

	@ParameterizedTest
	@ValueSource(strings = { ENCRYPTION_KEY_STORE, ENCRYPTION_KEY_ALIAS, ENCRYPTION_KEY_STORE_PASSWORD })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void incompleteSettings(String missing) {
		final var builder = settings();
		builder.getSettings().remove( missing );
		assertThatThrownBy( () -> index( builder ) ).hasStackTraceContaining( missing );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void conflictingSettings() {
		assertThatThrownBy( () -> index( settings().applySetting( ENCRYPTION_KEY, EncryptedAttributeTest.KEY ) ) )
				.hasStackTraceContaining( ENCRYPTION_KEY_STORE )
				.satisfies( e -> assertThat( getStackTrace( e ) ).doesNotContain( EncryptedAttributeTest.KEY, PASSWORD ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unusedKeyStoreIsNotOpened() {
		try ( var registry = settings().applySetting( ENCRYPTION_KEY_STORE, "missing.p12" ).build() ) {
			MetadataBuildingTestHelper.buildMetadata( registry, EncryptedMappingTest.Unencrypted.class );
		}
	}
}
