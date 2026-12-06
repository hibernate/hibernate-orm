package org.hibernate.orm.test.mapping.encrypted;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.NaturalId;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_16LE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// An encrypted attribute with a blind index is compared for equality using its blind
/// index, which every write maintains.
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@RequiresDialect(OracleDialect.class)
@RequiresDialect(PostgreSQLDialect.class)
@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
@RequiresDialect(value = MariaDBDialect.class, majorVersion = 11, minorVersion = 2)
@RequiresDialect(value = SQLServerDialect.class, majorVersion = 14)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = EncryptedBlindIndexTest.Account.class)
@SessionFactory(useCollectingStatementInspector = true)
class EncryptedBlindIndexTest {
	private static final byte[] TOKEN = { 0, 1, -1, 0, 42 };

	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery( "delete from Account" ).executeUpdate() );
	}

	private static void persistAccounts(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Account( 1, "N1", "alice@example.org", TOKEN, "first" ) );
			session.persist( new Account( 2, "N2", "bob@example.org", null, "second" ) );
			session.persist( new Account( 3, "N3", "carol@example.org", null, "third" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void blindIndexIsHmacOfValue(SessionFactoryScope scope) throws Exception {
		persistAccounts( scope );
		assertThat( stored( scope, "email_hmac", 1 ) )
				.isEqualTo( blindIndex( scope, "email", "alice@example.org" ) );
		assertThat( stored( scope, "account_number_hmac", 1 ) )
				.isEqualTo( blindIndex( scope, "account_number", "N1" ) );
		assertThat( stored( scope, "token_lookup", 1 ) )
				.isEqualTo( EncryptionTestSupport.blindIndex( "encrypted_account", "token", TOKEN ) );
		assertThat( stored( scope, "token_lookup", 2 ) ).isNull();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void equalityUsesBlindIndex(SessionFactoryScope scope) {
		persistAccounts( scope );
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inSession( session -> {
			inspector.clear();
			assertThat( ids( session.createSelectionQuery( "select id from Account where email = :email", Integer.class )
					.setParameter( "email", "bob@example.org" ).getResultList() ) )
					.containsExactly( 2 );
			assertThat( inspector.getSqlQueries().get( 0 ) ).contains( "email_hmac" );
			assertThat( ids( session.createSelectionQuery( "select id from Account where :email = email", Integer.class )
					.setParameter( "email", "bob@example.org" ).getResultList() ) )
					.containsExactly( 2 );
			assertThat( ids( session.createSelectionQuery( "select id from Account where email <> 'bob@example.org'", Integer.class )
					.getResultList() ) )
					.containsExactly( 1, 3 );
			assertThat( ids( session.createSelectionQuery( "select id from Account where email in (:emails)", Integer.class )
					.setParameter( "emails", List.of( "alice@example.org", "carol@example.org", "dave@example.org" ) )
					.getResultList() ) )
					.containsExactly( 1, 3 );
			assertThat( ids( session.createSelectionQuery( "select id from Account where token = :token", Integer.class )
					.setParameter( "token", TOKEN ).getResultList() ) )
					.containsExactly( 1 );
			assertThat( ids( session.createSelectionQuery( "select id from Account where token is null", Integer.class )
					.getResultList() ) )
					.containsExactly( 2, 3 );
			// comparison is exact
			assertThat( session.createSelectionQuery( "select id from Account where email = :email", Integer.class )
					.setParameter( "email", "BOB@example.org" ).getResultList() )
					.isEmpty();
			// an attribute without a blind index is compared after decryption
			assertThat( ids( session.createSelectionQuery( "select id from Account where note = :note", Integer.class )
					.setParameter( "note", "third" ).getResultList() ) )
					.containsExactly( 3 );
			// a grouped query compares the decrypted value
			assertThat( session.createSelectionQuery(
							"select email from Account group by email having email = :email", String.class )
					.setParameter( "email", "carol@example.org" ).getResultList() )
					.containsExactly( "carol@example.org" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void blindIndexOfParameterIsComputedInJava(SessionFactoryScope scope) {
		persistAccounts( scope );
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inSession( session -> {
			inspector.clear();
			assertThat( ids( session.createSelectionQuery( "select id from Account where email = :email", Integer.class )
					.setParameter( "email", "bob@example.org" ).getResultList() ) )
					.containsExactly( 2 );
			assertThat( ids( session.createSelectionQuery( "select id from Account where email in (:emails)", Integer.class )
					.setParameter( "emails", List.of( "alice@example.org", "carol@example.org" ) )
					.getResultList() ) )
					.containsExactly( 1, 3 );
			assertThat( ids( session.createSelectionQuery( "select id from Account where token = :token", Integer.class )
					.setParameter( "token", TOKEN ).getResultList() ) )
					.containsExactly( 1 );
			assertThat( ids( session.createSelectionQuery( "select id from Account where email = 'carol@example.org'", Integer.class )
					.getResultList() ) )
					.containsExactly( 3 );
			session.bySimpleNaturalId( Account.class ).load( "N2" );
			assertThat( inspector.getSqlQueries() ).hasSize( 5 ).allSatisfy( sql -> {
				final String restriction = sql.substring( sql.lastIndexOf( " where " ) );
				assertThat( restriction ).containsPattern( "_hmac|token_lookup" ).doesNotContainIgnoringCase( "hmac(" )
						.doesNotContainIgnoringCase( "sha2(" ).doesNotContainIgnoringCase( "dbms_crypto" )
						.doesNotContainIgnoringCase( "hashbytes(" );
				// the value of a literal does not occur in the SQL
				assertThat( sql ).doesNotContain( "carol" );
			} );

			// the blind index of an expression is computed by the database
			inspector.clear();
			assertThat( ids( session.createSelectionQuery( "select id from Account where email = concat(:name, '@example.org')", Integer.class )
					.setParameter( "name", "bob" ).getResultList() ) )
					.containsExactly( 2 );
			assertThat( inspector.getSqlQueries().get( 0 ) ).doesNotContain( "email_hmac=?" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void naturalIdUsesBlindIndex(SessionFactoryScope scope) {
		persistAccounts( scope );
		final SQLStatementInspector inspector = scope.getCollectingStatementInspector();
		scope.inSession( session -> {
			inspector.clear();
			final var account = session.bySimpleNaturalId( Account.class ).load( "N2" );
			assertThat( account.email ).isEqualTo( "bob@example.org" );
			assertThat( inspector.getSqlQueries().get( 0 ) ).contains( "account_number_hmac" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void updatesMaintainBlindIndex(SessionFactoryScope scope) throws Exception {
		persistAccounts( scope );
		scope.inTransaction( session -> {
			final var account = session.find( Account.class, 1 );
			account.email = "alice@example.com";
			account.token = null;
		} );
		assertThat( stored( scope, "email_hmac", 1 ) )
				.isEqualTo( blindIndex( scope, "email", "alice@example.com" ) );
		assertThat( stored( scope, "token_lookup", 1 ) ).isNull();

		// the value assigned to the index refers to the value before the update
		scope.inTransaction( session -> session.createMutationQuery(
				"update Account set email = concat(email, '.au') where id = 1" ).executeUpdate() );
		assertThat( stored( scope, "email_hmac", 1 ) )
				.isEqualTo( blindIndex( scope, "email", "alice@example.com.au" ) );

		scope.inTransaction( session -> session.createMutationQuery(
				"update Account set email = :email, token = :token where id = 2" )
				.setParameter( "email", "robert@example.org" )
				.setParameter( "token", TOKEN )
				.executeUpdate() );
		assertThat( stored( scope, "email_hmac", 2 ) )
				.isEqualTo( blindIndex( scope, "email", "robert@example.org" ) );
		assertThat( stored( scope, "token_lookup", 2 ) )
				.isEqualTo( EncryptionTestSupport.blindIndex( "encrypted_account", "token", TOKEN ) );

		scope.inSession( session -> {
			assertThat( ids( session.createSelectionQuery( "select id from Account where email = :email", Integer.class )
					.setParameter( "email", "alice@example.com.au" ).getResultList() ) )
					.containsExactly( 1 );
			assertThat( session.createSelectionQuery( "select id from Account where email = :email", Integer.class )
					.setParameter( "email", "bob@example.org" ).getResultList() )
					.isEmpty();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void insertsMaintainBlindIndex(SessionFactoryScope scope) throws Exception {
		persistAccounts( scope );
		scope.inTransaction( session -> {
			session.createMutationQuery(
					"insert into Account (id, number, email, token) values (4, 'N4', :email, :token)" )
					.setParameter( "email", "dave@example.org" )
					.setParameter( "token", TOKEN )
					.executeUpdate();
			session.createMutationQuery(
					"insert into Account (id, number, email) select id + 10, concat(number, 'b'), concat(email, '.au') from Account where id = 3" )
					.executeUpdate();
		} );
		assertThat( stored( scope, "email_hmac", 4 ) )
				.isEqualTo( blindIndex( scope, "email", "dave@example.org" ) );
		assertThat( stored( scope, "token_lookup", 4 ) )
				.isEqualTo( EncryptionTestSupport.blindIndex( "encrypted_account", "token", TOKEN ) );
		assertThat( stored( scope, "email_hmac", 13 ) )
				.isEqualTo( blindIndex( scope, "email", "carol@example.org.au" ) );
		assertThat( stored( scope, "account_number_hmac", 13 ) )
				.isEqualTo( blindIndex( scope, "account_number", "N3b" ) );
		scope.inSession( session -> assertThat( session.bySimpleNaturalId( Account.class ).load( "N3b" ).email )
				.isEqualTo( "carol@example.org.au" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void uniqueConstraintAppliesToBlindIndex(SessionFactoryScope scope) {
		persistAccounts( scope );
		assertThatThrownBy( () -> scope.inTransaction(
				session -> session.persist( new Account( 4, "N4", "alice@example.org", null, null ) ) ) )
				.isInstanceOf( PersistenceException.class );
		assertThatThrownBy( () -> scope.inTransaction(
				session -> session.persist( new Account( 4, "N1", "dave@example.org", null, null ) ) ) )
				.isInstanceOf( PersistenceException.class );
		scope.inTransaction( session -> session.persist( new Account( 4, "N4", "dave@example.org", null, null ) ) );
	}

	private static List<Integer> ids(List<Integer> ids) {
		return ids.stream().sorted().toList();
	}

	private static byte[] blindIndex(SessionFactoryScope scope, String column, String value) throws Exception {
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		// SQL Server hashes the UTF-16LE bytes of an NVARCHAR
		final byte[] bytes = dialect instanceof SQLServerDialect
				? value.getBytes( UTF_16LE )
				: value.getBytes( UTF_8 );
		return EncryptionTestSupport.blindIndex( "encrypted_account", column, bytes );
	}

	private static byte[] stored(SessionFactoryScope scope, String column, int id) {
		return scope.fromSession( session -> session.createNativeQuery(
				"select " + column + " from encrypted_account where id = " + id, byte[].class )
				.getSingleResultOrNull() );
	}

	@Entity(name = "Account")
	@Table(name = "encrypted_account")
	static class Account {
		@Id
		int id;
		@NaturalId
		@Encrypted(indexColumn = "account_number_hmac")
		@Column(name = "account_number", nullable = false)
		String number;
		@Encrypted(indexColumn = "email_hmac")
		@Column(name = "email", unique = true)
		String email;
		// The case of the name does not affect the key of the blind index
		@Encrypted(indexColumn = "token_lookup")
		@Column(name = "Token")
		byte[] token;
		@Encrypted
		@Column(name = "note")
		String note;

		Account() {
		}

		Account(int id, String number, String email, byte[] token, String note) {
			this.id = id;
			this.number = number;
			this.email = email;
			this.token = token;
			this.note = note;
		}
	}
}
