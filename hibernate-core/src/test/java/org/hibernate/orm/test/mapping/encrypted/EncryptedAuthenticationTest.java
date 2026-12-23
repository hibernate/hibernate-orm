package org.hibernate.orm.test.mapping.encrypted;

import java.util.List;
import java.util.HexFormat;
import java.util.Base64;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.exception.EncryptedValueException;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Check the stored format independently with the JDK and reject modified ciphertext.
@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = { EncryptedAttributeTest.Secret.class, EncryptedAuthenticationTest.LargeSecret.class })
@SessionFactory
class EncryptedAuthenticationTest {
	private static final String TEXT = "role=user;name=alice";
	private static final byte[] DATA = { 0, 1, -1, 0, 42, 0, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7 };

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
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
	void readsCiphertextProducedByJdk(SessionFactoryScope scope) throws Exception {
		final var text = "Español 日本語 🔐";
		final var encryptedText = EncryptionTestSupport.encryptAuthenticated(
				"encrypted_secret.secret_text",
				text.getBytes( UTF_8 )
		);
		final var encryptedData = EncryptionTestSupport.encryptAuthenticated( "Secret.données", DATA );
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.prepareStatement(
					"insert into encrypted_secret (id, version, secret_text, secret_data) values (1, 0, ?, ?)"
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

	@ParameterizedTest
	@ValueSource(ints = { 8192, 65536 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsKeyRotation.class)
	void authenticatesLongCiphertext(int length, SessionFactoryScope scope) throws Exception {
		final var secret = new LargeSecret();
		secret.id = 1;
		secret.data = new byte[length];
		scope.inTransaction( session -> session.persist( secret ) );
		scope.inTransaction( session -> assertThat( session.find( LargeSecret.class, 1 ).data ).isEqualTo( secret.data ) );
		EncryptionTestSupport.verifyMac( "large_secret.data", storedLargeValue( scope ) );
		try ( var factory = EncryptedKeyRotationTest.factory( EncryptedKeyRotationTest.rotation(), LargeSecret.class ) ) {
			factory.getSchemaManager().executeKeyRotation().toCompletableFuture().join();
			assertThat( storedLargeValue( scope ) ).startsWith( 1, 2 );
			factory.inTransaction( session ->
					assertThat( session.find( LargeSecret.class, 1 ).data ).isEqualTo( secret.data ) );
		}
	}

	private static byte[] storedLargeValue(SessionFactoryScope scope) {
		return scope.fromSession( session -> session.createNativeQuery(
				"select data from large_secret",
				byte[].class
		).getSingleResult() );
	}

	@Entity(name = "LargeSecret")
	@Table(name = "large_secret")
	static class LargeSecret {
		@Id int id;
		@Encrypted @Column(length = 65536) byte[] data;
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

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectsEarlierOpenPgpFormat(SessionFactoryScope scope) {
		// Fixed old-format bytes, encrypted with this model's derived key and version 1 header.
		final var old = HexFormat.of().parseHex(
				"0101c30c040901021c46f1f32f469c39d24c01a788c8bceb201a85b0fcbd2dd37cd0270449e40bbbb63e26715a41f2f20fa0c3256b73cee683f8505c0c2935f9224d4c05533a4c0608bfaf2642c28e2f15f5de0875c51480b8e9631bc40e"
		);
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		store( scope, "secret_text", old );
		assertReadFails( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void readsPriorStandardUtf8Format(SessionFactoryScope scope) {
		// StandardCiphertextFormat at 07ff8e23a589, KEY, context encrypted_secret.secret_text.
		// Generated once with that writer and checked with its reader before retaining these bytes.
		final var prior = Base64.getDecoder().decode(
				"AQEU3bDpV4qgLj7qswq1xTLyIB6epA5CIrytNTz4YeA8wC22fG/NDr98/l/Eof4nmqTCa7iAK1LzmLQn/X3c/8NkypEBXrjdLdj7QnzeDMXZlw=="
		);
		final var expected = "Español 日本語 🔐";
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		store( scope, "secret_text", prior );
		scope.inSession( session -> {
			assertThat( session.find( EncryptedAttributeTest.Secret.class, 1 ).text ).isEqualTo( expected );
			assertThat( session.createSelectionQuery( "select s.text from Secret s where s.id=1", String.class ).getSingleResult() )
					.isEqualTo( expected );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void rejectsPriorSqlServerUtf16Format(SessionFactoryScope scope) {
		// SQLServerCiphertextFormat at 07ff8e23a589, same key/context and UTF-16LE plaintext.
		// Its prior reader successfully decoded this fixture; the Java-only reader must reject it.
		final var prior = Base64.getDecoder().decode(
				"AQECAAAAbhubXV7vKXZ3BQzotUNgFTQX9ezSi/M9MqZY/6qX7C2J8FOkpZ6K/sUDUsu6vBAnj7XxBDtw7FdT1UFkejGCwcY9i9rNsvPbJCNrmiXcC06cPweKvs7cSeSiR4SmyTP6rhNXdTi6r43vX628AD+f8Q=="
		);
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, DATA ) ) );
		store( scope, "secret_text", prior );
		assertReadFails( scope );
	}

	private static void assertReadFails(SessionFactoryScope scope) {
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createSelectionQuery(
				"from Secret",
				EncryptedAttributeTest.Secret.class
		).getSingleResult() ) )
				.isInstanceOf( EncryptedValueException.class )
				.hasMessage( "Invalid encrypted value" );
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
