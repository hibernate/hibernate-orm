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
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.exception.EncryptedValueException;
import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// An encrypted attribute with a blind index is compared for equality using its blind
/// index, which every write maintains.
@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = { EncryptedBlindIndexTest.Account.class, EncryptedBlindIndexTest.Customer.class })
@SessionFactory(useCollectingStatementInspector = true)
@SkipForDialect(dialectClass = InformixDialect.class,
		reason = "Blind index uses `byte` type which fails with: Blobs are not allowed in this expression")
class EncryptedBlindIndexTest {
	private static final byte[] TOKEN = { 0, 1, -1, 0, 42 };

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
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
				.isEqualTo( blindIndex( "email", "alice@example.org" ) );
		assertThat( stored( scope, "account_number_hmac", 1 ) )
				.isEqualTo( blindIndex( "account_number", "N1" ) );
		assertThat( stored( scope, "token_lookup", 1 ) )
				.isEqualTo( EncryptionTestSupport.blindIndex( "encrypted_account.token", TOKEN ) );
		assertThat( stored( scope, "token_lookup", 2 ) ).isNull();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void preserveContextAcrossRename(SessionFactoryScope scope) {
		persistAccounts( scope );
		// Move the stored bytes unchanged to a new table with different column names.
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"insert into encrypted_customer (id, address, address_hmac) "
						+ "select id, email, email_hmac from encrypted_account"
		).executeUpdate() );
		scope.inSession( session -> {
			final var customer = session.createSelectionQuery(
					"from Customer where address = :address",
					Customer.class
			).setParameter( "address", "alice@example.org" ).getSingleResult();
			assertThat( customer.id ).isEqualTo( 1 );
			assertThat( customer.address ).isEqualTo( "alice@example.org" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectCiphertextFromAnotherColumn(SessionFactoryScope scope) {
		persistAccounts( scope );
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update encrypted_account set note = email where id = 1"
		).executeUpdate() );
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createSelectionQuery(
				"select note from Account where id = 1",
				String.class
		).getSingleResult() ) ).isInstanceOf( EncryptedValueException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void rejectComparisonOfEncryptedColumns(SessionFactoryScope scope) {
		assertThatThrownBy( () -> scope.inSession( session -> session.createSelectionQuery(
				"select a.id from Account a, Account b where a.email = b.email",
				Integer.class
		).getResultList() ) ).hasMessageContaining( "encrypted attribute" );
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
				.isEqualTo( blindIndex( "email", "alice@example.com" ) );
		assertThat( stored( scope, "token_lookup", 1 ) ).isNull();

		scope.inTransaction( session -> {
			final var account = session.find( Account.class, 2 );
			account.email = "robert@example.org";
			account.token = TOKEN;
		} );
		assertThat( stored( scope, "email_hmac", 2 ) )
				.isEqualTo( blindIndex( "email", "robert@example.org" ) );
		assertThat( stored( scope, "token_lookup", 2 ) )
				.isEqualTo( EncryptionTestSupport.blindIndex( "encrypted_account.token", TOKEN ) );

		scope.inSession( session -> {
			assertThat( ids( session.createSelectionQuery( "select id from Account where email = :email", Integer.class )
					.setParameter( "email", "alice@example.com" ).getResultList() ) )
					.containsExactly( 1 );
			assertThat( session.createSelectionQuery( "select id from Account where email = :email", Integer.class )
					.setParameter( "email", "bob@example.org" ).getResultList() )
					.isEmpty();
		} );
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

	private static byte[] blindIndex(String column, String value) throws Exception {
		return EncryptionTestSupport.blindIndex( "encrypted_account." + column, value.getBytes( UTF_8 ) );
	}

	private static byte[] stored(SessionFactoryScope scope, String column, int id) {
		return scope.fromSession( session -> session.createNativeQuery(
				"select " + column + " from encrypted_account where id = " + id, byte[].class )
				.getSingleResultOrNull() );
	}

	@Entity(name = "Customer")
	@Table(name = "encrypted_customer")
	static class Customer {
		@Id
		int id;
		@Encrypted(context = "encrypted_account.email", indexColumn = "address_hmac")
		String address;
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
