package org.hibernate.orm.test.mapping.encrypted;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Encrypted;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static jakarta.persistence.GenerationType.IDENTITY;
import static org.assertj.core.api.Assertions.assertThat;

@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = AvailableSettings.STATEMENT_BATCH_SIZE, value = "5")
})
@MessageKeyInspection(
		logger = @Logger(loggerName = "org.hibernate.orm.jdbc.bind"),
		messageKey = "binding parameter")
@DomainModel(annotatedClasses = {
		EncryptedAttributeTest.Secret.class,
		EncryptedAttributeTest.GeneratedSecret.class,
		EncryptedAttributeTest.LargeSecret.class
})
@SessionFactory(useCollectingStatementInspector = true)
public class EncryptedAttributeTest {
	// Public test fixture, never a production key.
	static final String KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
	private static final String TEXT = "Español 日本語 🔐";
	private static final byte[] BYTES = { 0, 1, -1, 0, 42, 0 };

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from GeneratedSecret" ).executeUpdate();
			session.createMutationQuery( "delete from LargeSecret" ).executeUpdate();
			session.createMutationQuery( "delete from Secret" ).executeUpdate();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void roundTripAndPredicates(SessionFactoryScope scope, MessageKeyWatcher bindLog) throws Exception {
		scope.inTransaction( session -> {
			session.persist( new Secret( 1, TEXT, BYTES ) );
			session.persist( new Secret( 2, TEXT, BYTES ) );
			session.persist( new Secret( 3, "", new byte[0] ) );
			session.persist( new Secret( 4, null, null ) );
			session.persist( new Secret( 5, TEXT.repeat( 30 ), BYTES ) );
		} );
		assertCiphertext( scope, 2 );
		scope.inTransaction( session -> {
			assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( TEXT );
			assertThat( session.find( Secret.class, 1 ).data ).isEqualTo( BYTES );
			assertThat( session.find( Secret.class, 3 ).text ).isNullOrEmpty();
			assertThat( session.find( Secret.class, 3 ).data ).isNullOrEmpty();
			assertThat( session.find( Secret.class, 4 ).text ).isNull();
			assertThat( session.find( Secret.class, 4 ).data ).isNull();
			assertThat( session.find( Secret.class, 5 ).text ).isEqualTo( TEXT.repeat( 30 ) );
			assertThat( session.createQuery( "select text from Secret where id=1", String.class )
					.getSingleResult() ).isEqualTo( TEXT );
			assertThat( session.createQuery( "select id from Secret where text is null", Integer.class )
					.getResultList() ).contains( 4 );
			session.find( Secret.class, 1 ).text = "changed";
		} );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( "changed" ) );
		assertThat( bindLog.wasTriggered() ).isTrue();
		final var encryptionKey = EncryptionTestSupport.encryptionKey( "encrypted_secret.secret_text" );
		final var base64Key = Base64.getEncoder().encodeToString( encryptionKey );
		assertThat( bindLog.getTriggeredMessages() ).allSatisfy( message -> assertThat( message )
				.doesNotContain(
						TEXT,
						KEY,
						Arrays.toString( Base64.getDecoder().decode( KEY ) ),
						"0123456789abcdef0123456789abcdef",
						base64Key,
						Arrays.toString( encryptionKey )
				) );
		assertThat( scope.getCollectingStatementInspector().getSqlQueries() )
				.allSatisfy( sql -> assertThat( sql ).doesNotContain( KEY, base64Key, "{hibernate-encrypted}" ) );
		assertThat( scope.getSessionFactory().getProperties() ).doesNotContainValue( KEY );
	}

	@Test
	void statelessWrites(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> session.insert( new Secret( 1, TEXT, BYTES ) ) );
		scope.inStatelessTransaction( session -> {
			final var secret = session.get( Secret.class, 1 );
			assertThat( secret.text ).isEqualTo( TEXT );
			secret.text = "stateless";
			session.update( secret );
		} );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( "stateless" ) );
	}

	@Test
	void statelessUpsert(SessionFactoryScope scope) {
		final var secret = new Secret( 1, TEXT, BYTES );
		scope.inStatelessTransaction( session -> session.upsert( secret ) );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( TEXT ) );
		secret.text = "upserted";
		scope.inStatelessTransaction( session -> session.upsert( secret ) );
		scope.inTransaction( session -> assertThat( session.find( Secret.class, 1 ).text ).isEqualTo( "upserted" ) );
	}

	// A column of this length is a LOB on some databases, whatever the length of the value.
	@ParameterizedTest
	@ValueSource(ints = { 1000, 3000, 100000 })
	void largeStatelessUpsert(int length, SessionFactoryScope scope) {
		final var secret = new LargeSecret();
		secret.id = 1;
		secret.data = new byte[length];
		scope.inStatelessTransaction( session -> session.upsert( secret ) );
		scope.inTransaction( session -> assertThat( session.find( LargeSecret.class, 1 ).data ).hasSize( length ) );
		secret.data = new byte[length + 1];
		scope.inStatelessTransaction( session -> session.upsert( secret ) );
		scope.inTransaction( session -> assertThat( session.find( LargeSecret.class, 1 ).data ).hasSize( length + 1 ) );
	}

	@ParameterizedTest
	@ValueSource(ints = { 1000, 3000, 100000 })
	void largeSecondaryTable(int length, SessionFactoryScope scope) {
		final var text = "x".repeat( length );
		scope.inTransaction( session -> {
			final var secret = new LargeSecret();
			secret.id = 1;
			secret.data = new byte[length];
			session.persist( secret );
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( LargeSecret.class, 1 );
			assertThat( loaded.data ).hasSize( length );
			assertThat( loaded.extra ).isNull();
			loaded.extra = new byte[length];
			loaded.text = text;
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( LargeSecret.class, 1 );
			assertThat( loaded.extra ).hasSize( length );
			assertThat( loaded.text ).isEqualTo( text );
			loaded.extra = new byte[length + 1];
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( LargeSecret.class, 1 );
			assertThat( loaded.extra ).hasSize( length + 1 );
			assertThat( loaded.text ).isEqualTo( text );
			loaded.extra = null;
			loaded.text = null;
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( LargeSecret.class, 1 );
			assertThat( loaded.extra ).isNull();
			assertThat( loaded.text ).isNull();
			assertThat( loaded.data ).hasSize( length );
		} );
	}

	@Entity(name = "LargeSecret")
	@Table(name = "encrypted_large")
	@SecondaryTable(name = "encrypted_large_extra")
	public static class LargeSecret {
		@Id
		int id;
		@Encrypted
		@Column(name = "secret_data", length = 200000)
		byte[] data;
		@Encrypted
		@Column(name = "secret_extra", table = "encrypted_large_extra", length = 200000)
		byte[] extra;
		@Encrypted
		@Column(name = "secret_text", table = "encrypted_large_extra", length = 100000)
		String text;
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsIdentityColumns.class)
	void identityAndSecondaryTable(SessionFactoryScope scope) {
		final var secret = new GeneratedSecret();
		secret.text = TEXT;
		secret.extra = "first";
		scope.inTransaction( session -> session.persist( secret ) );
		assertThat( secret.id ).isNotNull();
		scope.inTransaction( session -> {
			final var loaded = session.find( GeneratedSecret.class, secret.id );
			assertThat( loaded.text ).isEqualTo( TEXT );
			assertThat( loaded.extra ).isEqualTo( "first" );
			loaded.extra = "second";
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( GeneratedSecret.class, secret.id );
			assertThat( loaded.extra ).isEqualTo( "second" );
			loaded.extra = null;
		} );
		scope.inTransaction( session -> {
			final var loaded = session.find( GeneratedSecret.class, secret.id );
			assertThat( loaded.extra ).isNull();
			loaded.extra = TEXT;
		} );
		scope.inTransaction( session -> assertThat( session.find( GeneratedSecret.class, secret.id ).extra ).isEqualTo( TEXT ) );
	}

	@Entity(name = "GeneratedSecret")
	@Table(name = "encrypted_generated")
	@SecondaryTable(name = "encrypted_extra")
	public static class GeneratedSecret {
		@Id
		@GeneratedValue(strategy = IDENTITY)
		Integer id;
		@Encrypted
		String text;
		@Encrypted
		@Column(table = "encrypted_extra")
		String extra;
	}

	private void assertCiphertext(SessionFactoryScope scope, int count) {
		final List<byte[]> ciphertext = scope.fromTransaction( session -> session.doReturningWork( connection -> {
			final List<byte[]> result = new ArrayList<>();
			try ( var statement = connection.createStatement();
					var rows = statement.executeQuery( "select secret_text from encrypted_secret where id<=2 order by id" ) ) {
				while ( rows.next() ) {
					result.add( rows.getBytes( 1 ) );
				}
			}
			return result;
		} ) );
		assertThat( ciphertext ).hasSize( count );
		assertThat( Arrays.equals( ciphertext.get( 0 ), ciphertext.get( 1 ) ) ).isFalse();
		// Compare only the ciphertext, excluding the header, IV, and authentication tag.
		assertThat( Arrays.copyOfRange( ciphertext.get( 0 ), 18, ciphertext.get( 0 ).length - 32 ) )
				.isNotEqualTo( Arrays.copyOfRange( ciphertext.get( 1 ), 18, ciphertext.get( 1 ).length - 32 ) );
		assertThat( ciphertext ).allSatisfy( value -> {
			assertThat( value ).isNotEqualTo( TEXT.getBytes( StandardCharsets.UTF_8 ) );
			assertThat( value.length ).isGreaterThan( 16 );
		} );
	}

	@DynamicUpdate
	@Entity(name = "Secret")
	@Table(name = "encrypted_secret")
	public static class Secret {
		@Id
		int id;
		@Version
		int version;
		@Encrypted
		@Column(name = "secret_text", length = 483)
		String text;
		@Encrypted(context = "Secret.données")
		@Column(name = "secret_data", length = 1935)
		byte[] data;

		Secret() {
		}

		Secret(int id, String text, byte[] data) {
			this.id = id;
			this.text = text;
			this.data = data;
		}
	}
}
