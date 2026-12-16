package org.hibernate.orm.test.mapping.encrypted;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import java.nio.file.Path;
import java.util.Base64;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/// The key is supplied by a configured [KeyManager], with no
/// `hibernate.encryption.key` setting.
@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = @Setting(
		name = AvailableSettings.ENCRYPTION_KEY_MANAGER,
		value = "org.hibernate.orm.test.mapping.encrypted.KeyManagerTest$TestKeyManager"
))
@DomainModel(annotatedClasses = EncryptedAttributeTest.Secret.class)
@SessionFactory
class KeyManagerTest {
	private static final String TEXT = "supplied by a key manager";
	private static final byte[] DATA = { 0, 1, -1, 0, 42, 0 };

	public static class TestKeyManager implements KeyManager {
		@Override
		public void supplyKey(KeyRequest request) {
			assertThat( request.tenantIdentifier() ).isNull();
			assertThat( request.version() ).isOne();
			request.supply( Base64.getDecoder().decode( EncryptedAttributeTest.KEY ) );
		}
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
			final var secret = session.find( EncryptedAttributeTest.Secret.class, 1 );
			assertThat( secret.text ).isEqualTo( TEXT );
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
			assertThat( registry.requireService( ConfigurationService.class ).getSettings() )
					.containsEntry( AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD, "****" );
			assertThat( password ).isEqualTo( "test-store-password".toCharArray() );
			assertThat( factory.getProperties() ).containsEntry( AvailableSettings.ENCRYPTION_KEY_STORE_PASSWORD, "****" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void encryptedWithDerivedKey(SessionFactoryScope scope) throws Exception {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		final byte[] ciphertext = scope.fromSession( session -> session.createNativeQuery(
				"select secret_text from encrypted_secret where id = 1", byte[].class ).getSingleResult() );
		assertThat( EncryptionTestSupport.decryptAuthenticated( "encrypted_secret.secret_text", ciphertext ) ).isEqualTo( TEXT.getBytes( UTF_8 ) );
	}
}
