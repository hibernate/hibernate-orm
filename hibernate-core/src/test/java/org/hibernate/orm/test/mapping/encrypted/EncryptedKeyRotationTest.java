package org.hibernate.orm.test.mapping.encrypted;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.Session;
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

/// Values are encrypted using the current key, and decrypted using the key
/// whose version is stored with each value, so that the key may be rotated by
/// rewriting the values encrypted using the earlier key. The key of a blind
/// index does not change.
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@RequiresDialect(OracleDialect.class)
@RequiresDialect(PostgreSQLDialect.class)
@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
@RequiresDialect(value = MariaDBDialect.class, majorVersion = 11, minorVersion = 2)
@RequiresDialect(value = SQLServerDialect.class, majorVersion = 14)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = EncryptedKeyRotationTest.Customer.class)
@SessionFactory
class EncryptedKeyRotationTest {
	static final String NEW_KEY = "ZmVkY2JhOTg3NjU0MzIxMGZlZGNiYTk4NzY1NDMyMTA=";
	private static final byte[] DATA = { 0, 1, -1, 0, 42 };

	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery( "delete from Customer" ).executeUpdate() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rotateKey(SessionFactoryScope scope) {
		// encrypted using the original key, which has version 1
		scope.inTransaction( session -> {
			session.persist( new Customer( 1, "alice@example.org", DATA ) );
			session.persist( new Customer( 2, "bob@example.org", null ) );
		} );
		assertThat( versions( scope.getSessionFactory() ) ).containsExactly( 1, 1, 1 );

		withKeys( "2:" + NEW_KEY + ", 1:" + EncryptedAttributeTest.KEY, null, rotated -> {
			rotated.inTransaction( session -> {
				// values encrypted using the earlier key remain readable and searchable
				assertThat( session.find( Customer.class, 1 ).data ).isEqualTo( DATA );
				assertThat( emails( session, "bob@example.org" ) ).containsExactly( "bob@example.org" );
				session.persist( new Customer( 3, "carol@example.org", DATA ) );
			} );
			assertThat( versions( rotated ) ).containsExactly( 1, 1, 1, 2, 2 );
			// the original key cannot decrypt a value encrypted using the new key
			assertThatThrownBy( () -> scope.inTransaction( session -> session.createSelectionQuery(
					"from Customer where id = 3", Customer.class ).getSingleResult() ) )
					.isInstanceOf( PersistenceException.class );

			// rewriting a value encrypts it using the current key
			rotated.inTransaction( session -> session.createMutationQuery(
					"update Customer set email = email, data = data" ).executeUpdate() );
			assertThat( versions( rotated ) ).containsExactly( 2, 2, 2, 2, 2 );
		} );

		// once no value is encrypted using the earlier key, it is needed only
		// as the index key
		withKeys( "2:" + NEW_KEY, EncryptedAttributeTest.KEY, current -> current.inTransaction( session -> {
			assertThat( session.find( Customer.class, 1 ).data ).isEqualTo( DATA );
			assertThat( emails( session, "carol@example.org" ) ).containsExactly( "carol@example.org" );
			assertThat( emails( session, "alice@example.org" ) ).containsExactly( "alice@example.org" );
		} ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@SkipForDialect(dialectClass = PostgreSQLDialect.class, matchSubTypes = true,
			reason = "pgcrypto uses the OpenPGP format")
	@SkipForDialect(dialectClass = SQLServerDialect.class, matchSubTypes = true,
			reason = "ENCRYPTBYPASSPHRASE uses its own format")
	void encryptedUsingCurrentKey(SessionFactoryScope scope) {
		withKeys( "7:" + NEW_KEY + "," + EncryptedAttributeTest.KEY, null, rotated -> {
			rotated.inTransaction( session -> session.persist( new Customer( 1, "alice@example.org", DATA ) ) );
			rotated.inSession( session -> {
				final byte[] email = session.createNativeQuery(
						"select email from encrypted_customer where id = 1", byte[].class ).getSingleResult();
				final byte[] data = session.createNativeQuery(
						"select payload from encrypted_customer where id = 1", byte[].class ).getSingleResult();
				try {
					assertThat( EncryptionTestSupport.decryptAuthenticated( email, 7, NEW_KEY ) )
							.isEqualTo( "alice@example.org".getBytes( UTF_8 ) );
					assertThat( EncryptionTestSupport.decryptAuthenticated( data, 7, NEW_KEY ) )
							.isEqualTo( DATA );
				}
				catch (Exception e) {
					throw new AssertionError( e );
				}
			} );
		} );
	}

	private static List<String> emails(Session session, String email) {
		return session.createSelectionQuery( "select email from Customer where email = :email", String.class )
				.setParameter( "email", email ).getResultList();
	}

	/// The versions of the keys of the stored values which are not null
	private static List<Integer> versions(org.hibernate.SessionFactory factory) {
		final List<Integer> versions = new ArrayList<>();
		factory.inSession( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement();
					var rows = statement.executeQuery( "select email, payload from encrypted_customer order by id" ) ) {
				while ( rows.next() ) {
					for ( int column = 1; column <= 2; column++ ) {
						final byte[] stored = rows.getBytes( column );
						if ( stored != null ) {
							versions.add( stored[0] & 0xff );
						}
					}
				}
			}
		} ) );
		return versions;
	}

	/// Runs the given action with a second `SessionFactory` sharing the schema,
	/// with the given keys
	private static void withKeys(String keys, String indexKey, Consumer<org.hibernate.SessionFactory> action) {
		final var builder = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY, keys );
		if ( indexKey != null ) {
			builder.applySetting( AvailableSettings.ENCRYPTION_INDEX_KEY, indexKey );
		}
		try ( var registry = builder.build();
				var factory = new MetadataSources( registry ).addAnnotatedClass( Customer.class )
						.buildMetadata().buildSessionFactory() ) {
			action.accept( factory );
		}
	}

	@Entity(name = "Customer")
	@Table(name = "encrypted_customer")
	static class Customer {
		@Id
		int id;
		@Encrypted(indexColumn = "email_hmac")
		@Column(name = "email")
		String email;
		@Encrypted
		@Column(name = "payload")
		byte[] data;

		Customer() {
		}

		Customer(int id, String email, byte[] data) {
			this.id = id;
			this.email = email;
			this.data = data;
		}
	}
}
