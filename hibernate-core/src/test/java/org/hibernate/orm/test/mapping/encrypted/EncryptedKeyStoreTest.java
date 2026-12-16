package org.hibernate.orm.test.mapping.encrypted;

import java.lang.reflect.Modifier;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import java.nio.file.Path;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyStore;
import java.security.NoSuchAlgorithmException;
import java.security.Provider;
import java.security.spec.AlgorithmParameterSpec;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.Mac;
import javax.crypto.MacSpi;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import javax.security.auth.callback.PasswordCallback;

import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.registry.internal.StandardServiceRegistryImpl;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.exception.EncryptedValueException;
import org.hibernate.service.StandardServiceInitiators;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.type.descriptor.java.TimeZoneJavaType;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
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
import static org.hibernate.testing.util.ReflectionUtil.getFieldValue;
import static org.junit.jupiter.api.Assumptions.abort;

class EncryptedKeyStoreTest {
	private static final byte[] KEY = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
	private static final String PASSWORD = "test-store-password";
	private static Path file;

	@BeforeAll
	static void createKeyStore(@TempDir Path directory) throws Exception {
		file = EncryptionTestSupport.keyStore( directory, PASSWORD.toCharArray() );
	}

	// Exercise individual aliases and versions without exposing key requests on the service.
	private static KeySource.Scope scope(KeySource source, String tenant) {
		final KeySource.Access access = getFieldValue( source, "access" );
		return tenant == null ? access.forSharedData() : access.forTenant( tenant, null, StringJavaType.INSTANCE );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void serviceOnlyExposesVersions() {
		assertThat( KeySource.class.getDeclaredMethods() )
				.filteredOn( method -> Modifier.isPublic( method.getModifiers() ) )
				.extracting( method -> method.getName() )
				.containsExactly( "versions" );
		assertThat( KeySource.class.getFields() ).isEmpty();
	}

	private static StandardServiceRegistryBuilder settings() {
		return new StandardServiceRegistryBuilder()
				.applySetting( ENCRYPTION_KEY_STORE, file.toString() )
				.applySetting( ENCRYPTION_KEY_STORE_PASSWORD, PASSWORD )
				.applySetting( ENCRYPTION_KEY_ALIAS, "hibernate" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keySuppliedAtRegistryReactivation() {
		final var registry = (StandardServiceRegistryImpl) new StandardServiceRegistryBuilder().build();
		registry.destroy();
		try ( registry ) {
			registry.resetAndReactivate(
					new BootstrapServiceRegistryBuilder().build(),
					StandardServiceInitiators.LIST,
					List.of(),
					Map.of( ENCRYPTION_KEY, EncryptedAttributeTest.KEY )
			);
			assertThat( registry.requireService( ConfigurationService.class ).getSettings() )
					.containsEntry( ENCRYPTION_KEY, "****" );
			assertThat( index( registry.requireService( KeySource.class ), null, 1 ) )
					.isEqualTo( expected( null, KEY ) );
		}
	}

	// Compare deterministic indexes without asking the provider to return a key.
	private static byte[] index(KeySource source, String tenant, int version) {
		final var versions = new KeyVersions( version, null );
		final var operations = scope( source, tenant ).open( versions, List.of( "account.email" ) );
		return operations.current().index( 0, new byte[] { 1, 2, 3 } );
	}

	private static byte[] expected(String tenant, byte[] key) {
		return index( new KeySource( request -> request.supply( key ), null ), tenant, 1 );
	}

	private static byte[] index(StandardServiceRegistryBuilder builder) {
		try ( var registry = builder.build() ) {
			return index( registry.requireService( KeySource.class ), null, 1 );
		}
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "acme")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void nonExtractableMasterKey(String tenant) throws NoSuchAlgorithmException {
		final var provider = tokenProvider();
		final var token = new KeySource( request -> {
			request.supply( TokenKey.INSTANCE, provider );
			assertThatThrownBy( () -> request.supply( KEY ) ).isInstanceOf( IllegalStateException.class );
		}, null );
		final var raw = new KeySource( request -> request.supply( KEY ), null );
		final var contexts = List.of( "account.email", "account.name" );
		final var operations = scope( token, tenant ).open( token.versions(), contexts ).current();
		final var reference = scope( raw, tenant ).open( raw.versions(), contexts ).current();
		final var value = new byte[] { 1, 2, 3 };
		for ( int i = 0; i < contexts.size(); i++ ) {
			assertThat( operations.index( i, value ) ).isEqualTo( reference.index( i, value ) );
			assertThat( operations.decrypt( i, reference.encrypt( i, value ) ) ).isEqualTo( value );
			assertThat( reference.decrypt( i, operations.encrypt( i, value ) ) ).isEqualTo( value );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void authorizedTenantIsFixedBeforeOpeningKeys() {
		final var requests = new AtomicInteger();
		final var source = new KeySource( request -> {
			assertThat( request.tenantIdentifier() ).isEqualTo( "UTC" );
			requests.incrementAndGet();
			request.supply( KEY );
		}, null );
		final KeySource.Access access = getFieldValue( source, "access" );
		final var id = TimeZone.getTimeZone( "UTC" );
		final var tenant = access.forTenant( id, null, TimeZoneJavaType.INSTANCE );
		id.setID( "Europe/Paris" );
		assertThat( requests ).hasValue( 0 );
		tenant.open( new KeyVersions( 1, 2 ), List.of( "account.email" ) );
		assertThat( requests ).hasValue( 2 );

		final var resolver = new EncryptedTenantTest.Resolver();
		assertThatThrownBy( () -> access.forTenant( "root", resolver, StringJavaType.INSTANCE ) )
				.isInstanceOf( HibernateException.class ).hasMessageContaining( "root tenant" );
		assertThatThrownBy( () -> access.forTenant( null, resolver, StringJavaType.INSTANCE ) )
				.isInstanceOf( HibernateException.class ).hasMessageContaining( "tenant identifier" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void decryptDuringRotation() {
		final var source = new KeySource( request -> request.supply( KEY ), null );
		final var operations = scope( source, null ).open( new KeyVersions( 254, 255 ), List.of( "account.email" ) );
		final var plaintext = new byte[] { 1, 2, 3 };
		final var current = operations.current().encrypt( 0, plaintext );
		final var next = operations.next().encrypt( 0, plaintext );
		assertThat( operations.decrypt( 0, current ) ).isEqualTo( plaintext );
		assertThat( operations.decrypt( 0, next ) ).isEqualTo( plaintext );
		current[1] = next[1];
		assertThatThrownBy( () -> operations.decrypt( 0, current ) ).isInstanceOf( EncryptedValueException.class );
		assertThatThrownBy( () -> operations.decrypt( 0, new byte[1] ) ).isInstanceOf( EncryptedValueException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void incompatibleProvider() throws NoSuchAlgorithmException {
		final var provider = tokenProvider();
		final var key = new SecretKeySpec( KEY, "HmacSHA256" );
		final var retained = new AtomicReference<KeyRequest>();
		final var source = new KeySource( request -> {
			retained.set( request );
			request.supply( key, provider );
		}, null );
		assertThatThrownBy( () -> index( source, null, 1 ) )
				.isInstanceOf( MappingException.class )
				.hasCauseInstanceOf( InvalidKeyException.class );
		assertThatThrownBy( () -> retained.get().supply( KEY ) ).isInstanceOf( IllegalStateException.class );
	}

	private static Provider tokenProvider() throws NoSuchAlgorithmException {
		final var provider = new TokenProvider();
		try {
			// Some runtimes require a signed JAR even for a test provider.
			Mac.getInstance( "HmacSHA256", provider );
			return provider;
		}
		catch (SecurityException e) {
			return abort( "JCE rejected the test provider: " + e.getMessage() );
		}
	}

	// Only the explicitly supplied provider may use this key. No global provider registration.
	private enum TokenKey implements SecretKey {
		INSTANCE;

		@Override
		public String getAlgorithm() {
			return "HmacSHA256";
		}

		@Override
		public String getFormat() {
			return null;
		}

		@Override
		public byte[] getEncoded() {
			throw new AssertionError( "Attempt to extract the master key" );
		}
	}

	private static class TokenProvider extends Provider {
		TokenProvider() {
			super( "TestToken", "1.0", "Test token for non-extractable master keys" );
			put( "Mac.HmacSHA256", TokenMac.class.getName() );
		}
	}

	public static class TokenMac extends MacSpi {
		private final Mac delegate;

		public TokenMac() throws NoSuchAlgorithmException {
			delegate = Mac.getInstance( "HmacSHA256" );
		}

		@Override
		protected void engineInit(Key key, AlgorithmParameterSpec params) throws InvalidKeyException {
			if ( key != TokenKey.INSTANCE ) {
				throw new InvalidKeyException( "Expected a token key" );
			}
			delegate.init( new SecretKeySpec( KEY, "HmacSHA256" ) );
		}

		@Override
		protected int engineGetMacLength() {
			return delegate.getMacLength();
		}

		@Override
		protected void engineUpdate(byte input) {
			delegate.update( input );
		}

		@Override
		protected void engineUpdate(byte[] input, int offset, int len) {
			delegate.update( input, offset, len );
		}

		@Override
		protected byte[] engineDoFinal() {
			return delegate.doFinal();
		}

		@Override
		protected void engineReset() {
			delegate.reset();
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
