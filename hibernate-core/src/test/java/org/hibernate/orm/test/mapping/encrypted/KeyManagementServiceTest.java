package org.hibernate.orm.test.mapping.encrypted;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import java.nio.file.Path;
import java.util.Base64;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/// The key is supplied by a registered [KeyManagementService], with no
/// `hibernate.encryption.key` setting.
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@ServiceRegistry(services = @ServiceRegistry.Service(
		role = KeyManagementService.class,
		impl = KeyManagementServiceTest.TestKeyManagementService.class))
@DomainModel(annotatedClasses = EncryptedAttributeTest.Secret.class)
@SessionFactory
class KeyManagementServiceTest {
	private static final String TEXT = "supplied by a service";
	private static final byte[] DATA = { 0, 1, -1, 0, 42, 0 };

	public static class TestKeyManagementService implements KeyManagementService {
		@Override
		public @Nonnull byte[] getKey(@Nullable String tenantIdentifier, int version) {
			assertThat( tenantIdentifier ).isNull();
			assertThat( version ).isOne();
			return Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		}
	}

	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery( "delete from Secret" ).executeUpdate() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void roundTrip(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		scope.inTransaction( session -> {
			final var secret = session.createSelectionQuery( "from Secret where text = :text",
					EncryptedAttributeTest.Secret.class ).setParameter( "text", TEXT ).getSingleResult();
			assertThat( secret.data ).isEqualTo( DATA );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void readWithKeyStore(SessionFactoryScope scope, @TempDir Path directory) throws Exception {
		final var password = "test-store-password".toCharArray();
		final var file = EncryptionTestSupport.keyStore( directory, password );
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY_STORE, file.toString() )
				.applySetting( AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD, password )
				.applySetting( AvailableSettings.ENCRYPTION_KEY_ALIAS, "hibernate" )
				.build();
				var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
						registry,
						EncryptedAttributeTest.Secret.class
					) ) ) {
			factory.inTransaction( session -> {
				final var secret = session.find( EncryptedAttributeTest.Secret.class, 1 );
				assertThat( secret.text ).isEqualTo( TEXT );
				assertThat( secret.data ).isEqualTo( DATA );
			} );
			assertThat( password ).isEqualTo( "test-store-password".toCharArray() );
			assertThat( factory.getProperties() ).containsEntry( AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD, "****" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@SkipForDialect(
			dialectClass = PostgreSQLDialect.class,
			matchSubTypes = true,
			reason = "pgcrypto uses the OpenPGP format"
	)
	@SkipForDialect(
			dialectClass = SQLServerDialect.class,
			matchSubTypes = true,
			reason = "ENCRYPTBYPASSPHRASE uses its own format"
	)
	void encryptedWithDerivedKey(SessionFactoryScope scope) throws Exception {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		final byte[] ciphertext = scope.fromSession( session -> session.createNativeQuery(
				"select secret_text from encrypted_secret where id = 1", byte[].class ).getSingleResult() );
		assertThat( EncryptionTestSupport.decryptAuthenticated( "encrypted_secret.secret_text", ciphertext ) ).isEqualTo( TEXT.getBytes( UTF_8 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialect(PostgreSQLDialect.class)
	void postgresqlUsesDerivedKey(SessionFactoryScope scope) throws Exception {
		assertDecryptedData( scope, "pgp_sym_decrypt_bytea(substr(secret_data,3),:key)" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialect(value = SQLServerDialect.class, majorVersion = 14)
	void sqlServerUsesDerivedKey(SessionFactoryScope scope) throws Exception {
		// Strip the header and MAC, then discard the random prefix after decryption.
		assertDecryptedData(
				scope,
				"substring(decryptbypassphrase(cast(:key as nvarchar(44)),"
						+ "substring(secret_data,3,datalength(secret_data)-34)),17,8000)"
		);
	}

	private static void assertDecryptedData(SessionFactoryScope scope, String expression) throws Exception {
		final var key = EncryptionTestSupport.encryptionKey( "Secret.données" );
		final var passphrase = Base64.getEncoder().encodeToString( key );
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		final var data = scope.fromSession( session -> session.createNativeQuery(
				"select " + expression + " from encrypted_secret where id = 1",
				byte[].class
		).setParameter( "key", passphrase ).getSingleResult() );
		assertThat( data ).isEqualTo( DATA );
	}
}
