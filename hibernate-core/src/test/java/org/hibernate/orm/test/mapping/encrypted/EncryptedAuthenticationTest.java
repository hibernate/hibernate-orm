package org.hibernate.orm.test.mapping.encrypted;

import java.util.List;

import jakarta.persistence.PersistenceException;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Check the stored format independently with the JDK and reject modified ciphertext.
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = EncryptedAttributeTest.Secret.class)
@SessionFactory
class EncryptedAuthenticationTest {
	private static final String TEXT = "role=user;name=alice";
	private static final byte[] DATA = { 0, 1, -1, 0, 42, 0, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7 };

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
	@SkipForDialect(dialectClass = PostgreSQLDialect.class, matchSubTypes = true,
			reason = "pgcrypto uses the OpenPGP format")
	@SkipForDialect(dialectClass = SQLServerDialect.class, matchSubTypes = true,
			reason = "ENCRYPTBYPASSPHRASE uses its own format")
	void independentlyDecryptable(SessionFactoryScope scope) throws Exception {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		assertThat( EncryptionTestSupport.decryptAuthenticated(
				"encrypted_secret.secret_text",
				stored( scope, "secret_text" )
		) )
				.isEqualTo( TEXT.getBytes( UTF_8 ) );
		assertThat( EncryptionTestSupport.decryptAuthenticated(
				"Secret.données",
				stored( scope, "secret_data" )
		) )
				.isEqualTo( DATA );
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
	void readsCiphertextProducedByJdk(SessionFactoryScope scope) throws Exception {
		final var text = "Español 日本語 🔐";
		final var encryptedText = EncryptionTestSupport.encryptAuthenticated(
				"encrypted_secret.secret_text",
				text.getBytes( UTF_8 )
		);
		final var encryptedData = EncryptionTestSupport.encryptAuthenticated( "Secret.données", DATA );
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement(
					"insert into encrypted_secret (id, secret_text, secret_data) values (1, ?, ?)"
			) ) {
				statement.setBytes( 1, encryptedText );
				statement.setBytes( 2, encryptedData );
				assertThat( statement.executeUpdate() ).isEqualTo( 1 );
			}
		} ) );
		scope.inTransaction( session -> {
			final var secret = session.find( EncryptedAttributeTest.Secret.class, 1 );
			assertThat( secret.text ).isEqualTo( text );
			assertThat( secret.data ).isEqualTo( DATA );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@SkipForDialect(
			dialectClass = PostgreSQLDialect.class,
			matchSubTypes = true,
			reason = "pgcrypto uses the OpenPGP format"
	)
	@SkipForDialect(
			dialectClass = OracleDialect.class,
			matchSubTypes = true,
			reason = "OracleEncryptedAttributeTest covers the RAW size limit"
	)
	void authenticatesLongCiphertext(SessionFactoryScope scope) throws Exception {
		// At maximum size the HMAC inner pad and the versioned ciphertext
		// together exceed SQL Server's limit of 8000 bytes for varbinary(n).
		final var data = new byte[7911];
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, data ) ) );
		scope.inTransaction( session -> assertThat( session.find( EncryptedAttributeTest.Secret.class, 1 ).data )
				.isEqualTo( data ) );
		EncryptionTestSupport.verifyMac( "encrypted_secret.secret_text", stored( scope, "secret_text" ) );
		EncryptionTestSupport.verifyMac( "Secret.données", stored( scope, "secret_data" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialect(PostgreSQLDialect.class)
	void postgresqlUsesSaltedS2k(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		// The S2K type follows the Hibernate header, OpenPGP packet header, version, and cipher id.
		for ( var column : List.of( "secret_text", "secret_data" ) ) {
			assertThat( stored( scope, column )[6] ).as( column ).isEqualTo( (byte) 1 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void modifiedCiphertextIsRejected(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		for ( String column : List.of( "secret_text", "secret_data" ) ) {
			final byte[] original = stored( scope, column );
			assertThat( original ).startsWith( 1, 1 );
			// Cover the format version, key version, ciphertext, and last byte.
			for ( int position : new int[] { 0, 1, 2, original.length - 1 } ) {
				final byte[] modified = original.clone();
				modified[position] ^= 1;
				store( scope, column, modified );
				assertReadFails( scope );
			}
			store( scope, column, original );
			scope.inTransaction( session -> {
				final var secret = session.find( EncryptedAttributeTest.Secret.class, 1 );
				assertThat( secret.text ).isEqualTo( TEXT );
				assertThat( secret.data ).isEqualTo( DATA );
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@SkipForDialect(
			dialectClass = PostgreSQLDialect.class,
			matchSubTypes = true,
			reason = "The header is outside the OpenPGP message"
	)
	void unknownVersionWithValidMacIsRejected(SessionFactoryScope scope) throws Exception {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		final var original = stored( scope, "secret_text" );
		for ( int position : new int[] { 0, 1 } ) {
			final var modified = original.clone();
			modified[position] = 2;
			// Isolate the header check from MAC verification.
			final var tag = EncryptionTestSupport.authenticationTag( "encrypted_secret.secret_text", modified );
			System.arraycopy( tag, 0, modified, modified.length - tag.length, tag.length );
			store( scope, "secret_text", modified );
			assertReadFails( scope );
		}
	}

	private static void assertReadFails(SessionFactoryScope scope) {
		// On PostgreSQL find() can return null when the transaction is marked for rollback.
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createSelectionQuery(
				"from Secret",
				EncryptedAttributeTest.Secret.class
		).getSingleResult() ) ).isInstanceOf( PersistenceException.class );
	}

	private static byte[] stored(SessionFactoryScope scope, String column) {
		return scope.fromSession( session -> session.createNativeQuery(
				"select " + column + " from encrypted_secret where id = 1", byte[].class ).getSingleResult() );
	}

	private static void store(SessionFactoryScope scope, String column, byte[] ciphertext) {
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update encrypted_secret set " + column + " = :ciphertext where id = 1" )
				.setParameter( "ciphertext", ciphertext ).executeUpdate() );
	}
}
