package org.hibernate.orm.test.mapping.encrypted;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// An update with a join, which some databases, including Oracle, render as an
/// update of an inline view or a merge, encrypts the assigned value and
/// maintains the blind index.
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
		EncryptedJoinedUpdateTest.Owner.class, EncryptedJoinedUpdateTest.Note.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
class EncryptedJoinedUpdateTest {
	@BeforeAll
	void prepareEncryption(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var alice = new Owner( 1, "alice" );
			session.persist( alice );
			session.persist( new Note( 1, alice, "old", "other" ) );
		} );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void joinedUpdateWithParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update Note n set n.text = :t where n.owner.name = 'alice'" )
				.setParameter( "t", "new" ).executeUpdate() ).isEqualTo( 1 ) );
		check( scope, "new", "other" );
	}

	@Test
	void joinedUpdateFromColumn(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update Note n set n.text = n.other where n.owner.name = 'alice'" ).executeUpdate() ).isEqualTo( 1 ) );
		check( scope, "other", "other" );
	}

	@Test
	void joinedUpdateIndexed(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"update Note n set n.other = :t where n.owner.name = 'alice'" )
				.setParameter( "t", "changed" ).executeUpdate() ).isEqualTo( 1 ) );
		check( scope, "old", "changed" );
		scope.inTransaction( session -> assertThat( session.createQuery(
				"from Note where other = 'changed'", Note.class ).getResultList() ).hasSize( 1 ) );
	}

	private static void check(SessionFactoryScope scope, String text, String other) {
		scope.inTransaction( session -> {
			final var note = session.find( Note.class, 1 );
			assertThat( note.text ).isEqualTo( text );
			assertThat( note.other ).isEqualTo( other );
		} );
	}

	@Entity(name = "Owner")
	@Table(name = "encrypted_join_owner")
	static class Owner {
		@Id
		int id;
		String name;

		Owner() {
		}

		Owner(int id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Note")
	@Table(name = "encrypted_join_note")
	static class Note {
		@Id
		int id;
		@ManyToOne
		Owner owner;
		@Encrypted
		String text;
		@Encrypted(indexColumn = "other_hmac")
		String other;

		Note() {
		}

		Note(int id, Owner owner, String text, String other) {
			this.id = id;
			this.owner = owner;
			this.text = text;
			this.other = other;
		}
	}
}
