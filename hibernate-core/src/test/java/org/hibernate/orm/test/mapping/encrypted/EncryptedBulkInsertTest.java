package org.hibernate.orm.test.mapping.encrypted;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@RequiresDialect(CockroachDialect.class)
@RequiresDialect(H2Dialect.class)
@RequiresDialect(OracleDialect.class)
@RequiresDialect(PostgreSQLDialect.class)
@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
@RequiresDialect(value = MariaDBDialect.class, majorVersion = 11, minorVersion = 2)
@RequiresDialect(value = SQLServerDialect.class, majorVersion = 14)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = {
		EncryptedAttributeTest.Secret.class, EncryptedAttributeTest.GeneratedSecret.class, EncryptedBulkInsertTest.BulkSecret.class
})
@SessionFactory
public class EncryptedBulkInsertTest {
	private static final String TEXT = "Español 日本語 🔐";
	private static final byte[] BYTES = { 0, 1, -1, 0, 42 };

	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from BulkSecret" ).executeUpdate();
			session.createMutationQuery( "delete from GeneratedSecret" ).executeUpdate();
			session.createMutationQuery( "delete from Secret" ).executeUpdate();
		} );
	}

	@Test
	void insertSelectWithPooledIdAndSecondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, BYTES ) );
			session.persist( new EncryptedAttributeTest.Secret( 2, TEXT, BYTES ) );
		} );
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"insert into BulkSecret (text,data,extra) select text,data,text from Secret" ).executeUpdate() ).isEqualTo( 2 ) );
		assertBulkSecrets( scope );
	}

	@Test
	void insertValuesWithPooledIdAndSecondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"insert into BulkSecret (text,data,extra) values (:text,:data,:text),(:text,:data,:text)" )
				.setParameter( "text", TEXT ).setParameter( "data", BYTES ).executeUpdate() ).isEqualTo( 2 ) );
		assertBulkSecrets( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void updateWithSecondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int i = 0; i < 2; i++ ) {
				final var secret = new BulkSecret();
				secret.text = "before";
				secret.extra = "before";
				secret.data = BYTES;
				session.persist( secret );
			}
		} );
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update BulkSecret set text = :text, extra = :text"
		).setParameter( "text", TEXT ).executeUpdate() ).isEqualTo( 2 ) );
		assertBulkSecrets( scope );
		scope.inSession( session -> {
			final var ciphertext = session.createNativeQuery( "select extra from encrypted_bulk_extra", byte[].class )
					.getResultList();
			assertThat( ciphertext ).hasSize( 2 );
			assertThat( ciphertext.get( 0 ) ).isNotEqualTo( ciphertext.get( 1 ) );
		} );
	}

	@Test
	@SkipForDialect(dialectClass = OracleDialect.class, reason = "Oracle does not support INSERT SELECT with RETURNING")
	void insertSelectWithIdentityAndSecondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new EncryptedAttributeTest.Secret( 1, TEXT, BYTES ) ) );
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"insert into GeneratedSecret (text,extra) select text,text from Secret" ).executeUpdate() ).isEqualTo( 1 ) );
		scope.inTransaction( session -> {
			final var secret = session.createQuery( "from GeneratedSecret", EncryptedAttributeTest.GeneratedSecret.class )
					.getSingleResult();
			assertThat( secret.text ).isEqualTo( TEXT );
			assertThat( secret.extra ).isEqualTo( TEXT );
		} );
	}

	private void assertBulkSecrets(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery( "from BulkSecret", BulkSecret.class ).getResultList() )
					.hasSize( 2 ).allSatisfy( secret -> {
						assertThat( secret.text ).isEqualTo( TEXT );
						assertThat( secret.data ).isEqualTo( BYTES );
						assertThat( secret.extra ).isEqualTo( TEXT );
					} );
			final var ciphertext = session.createNativeQuery( "select text from encrypted_bulk order by id", byte[].class )
					.getResultList();
			assertThat( ciphertext.get( 0 ) ).isNotEqualTo( ciphertext.get( 1 ) );
			assertThat( session.createQuery( "from BulkSecret where text = :t", BulkSecret.class )
					.setParameter( "t", TEXT ).getResultList() ).hasSize( 2 );
			assertThat( session.createQuery( "from BulkSecret where extra = :t", BulkSecret.class )
					.setParameter( "t", TEXT ).getResultList() ).hasSize( 2 );
		} );
	}

	@Entity(name = "BulkSecret")
	@Table(name = "encrypted_bulk")
	@SecondaryTable(name = "encrypted_bulk_extra")
	public static class BulkSecret {
		@Id
		@GeneratedValue
		Long id;
		@Encrypted(indexColumn = "text_hmac")
		String text;
		@Encrypted
		byte[] data;
		@Encrypted(indexColumn = "extra_hmac")
		@Column(table = "encrypted_bulk_extra")
		String extra;
	}
}
