package org.hibernate.orm.test.mapping.encrypted;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.annotations.Encrypted;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.EncryptionSettings.ENCRYPTION_KEY;
import static org.hibernate.orm.test.mapping.encrypted.EncryptedAttributeTest.KEY;

/// Queries which select an entity with encrypted attributes, where the SQL
/// compares or passes along whole rows.
@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = @Setting(name = ENCRYPTION_KEY, value = KEY))
@DomainModel(annotatedClasses = {
		EncryptedEntityQueryTest.Document.class,
		EncryptedEntityQueryTest.Page.class
})
@SessionFactory
class EncryptedEntityQueryTest {

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 3; id++ ) {
				final var document = new Document();
				document.id = id;
				document.title = "title";
				// Equal plaintexts have different ciphertexts
				document.secret = "secret";
				document.extra = "extra" + id;
				document.details = new Details();
				document.details.note = "note";
				session.persist( document );
				for ( int number = 1; number <= 2; number++ ) {
					final var page = new Page();
					page.id = id * 10 + number;
					page.document = document;
					document.pages.add( page );
					session.persist( page );
				}
			}
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static boolean isDecrypted(Document document) {
		return "secret".equals( document.secret )
			&& ( "extra" + document.id ).equals( document.extra )
			&& "note".equals( document.details.note );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void distinctEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery(
						"select distinct d from EncryptedDocument d join d.pages p",
						Document.class
				).getResultList()
		).hasSize( 3 ).allMatch( EncryptedEntityQueryTest::isDecrypted ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void distinctWithFetchedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery(
						"select distinct p from EncryptedPage p join fetch p.document",
						Page.class
				).getResultList()
		).hasSize( 6 ).allMatch( page -> isDecrypted( page.document ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void paginatedCollectionFetch(SessionFactoryScope scope) {
		for ( var select : List.of( "select d", "select distinct d" ) ) {
			scope.inTransaction( session -> assertThat(
					session.createSelectionQuery(
							select + " from EncryptedDocument d left join fetch d.pages order by d.id",
							Document.class
					).setMaxResults( 2 ).getResultList()
			).hasSize( 2 ).allMatch( document -> isDecrypted( document ) && document.pages.size() == 2 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	void unionOfEntities(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select d from EncryptedDocument d where d.id < 3"
							+ " union all select d from EncryptedDocument d where d.id > 1",
					Document.class
			).getResultList() ).hasSize( 4 ).allMatch( EncryptedEntityQueryTest::isDecrypted );
			assertThat( session.createSelectionQuery(
					"select d from EncryptedDocument d where d.id < 3"
							+ " union select d from EncryptedDocument d where d.id > 1",
					Document.class
			).getResultList() ).hasSize( 3 ).allMatch( EncryptedEntityQueryTest::isDecrypted );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	void orderedUnionOfEntities(SessionFactoryScope scope) {
		final var union = "(select d from EncryptedDocument d union all select d from EncryptedDocument d)";
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( union + " order by title, id", Document.class ).getResultList()
		).hasSize( 6 ).allMatch( EncryptedEntityQueryTest::isDecrypted ) );
		// An ordering of a query group refers to a selected column by its position
		assertRejected( scope, union + " order by secret", null );
		assertRejected( scope, union + " order by extra", null );
		assertRejected( scope, union + " order by details", null );
		assertRejected( scope, union + " order by details, id", null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void orderedNestedQuery(SessionFactoryScope scope) {
		assertRejected(
				scope,
				"(select d from EncryptedDocument d order by d.id fetch first 2 rows only) order by secret",
				null
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void embeddableWithoutItsEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select d.details from EncryptedDocument d", Details.class )
						.getResultList()
		).hasSize( 3 ).allMatch( details -> "note".equals( details.note ) ) );
		// The key of the entity is not selected, so equal values are not equal rows
		assertRejected( scope, "select distinct d.details from EncryptedDocument d", null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void attributeAlongsideItsEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select d, d.secret from EncryptedDocument d", Object[].class )
						.getResultList()
		).hasSize( 3 ).allMatch( row -> isDecrypted( (Document) row[0] ) && "secret".equals( row[1] ) ) );
		assertRejected( scope, "select distinct d, d.secret from EncryptedDocument d", null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void orderedPaginatedCollectionFetch(SessionFactoryScope scope) {
		assertRejected( scope, "select d from EncryptedDocument d left join fetch d.pages order by d.secret", 2 );
	}

	private static void assertRejected(SessionFactoryScope scope, String hql, Integer maxResults) {
		assertThatThrownBy( () -> scope.inTransaction( session -> {
			final var query = session.createSelectionQuery( hql, Object.class );
			if ( maxResults != null ) {
				query.setMaxResults( maxResults );
			}
			query.getResultList();
		} ) ).hasMessageContaining( "encrypted attribute" );
	}

	@Entity(name = "EncryptedDocument")
	@Table(name = "encrypted_document")
	@SecondaryTable(name = "encrypted_document_extra")
	static class Document {
		@Id
		Integer id;
		String title;
		@Encrypted
		@Column(name = "secret_text")
		String secret;
		@Encrypted
		@Column(name = "extra_text", table = "encrypted_document_extra")
		String extra;
		@Embedded
		Details details;
		@OneToMany(mappedBy = "document")
		List<Page> pages = new ArrayList<>();
	}

	@Embeddable
	static class Details {
		@Encrypted
		@Column(name = "note_text")
		String note;
	}

	@Entity(name = "EncryptedPage")
	@Table(name = "encrypted_page")
	static class Page {
		@Id
		Integer id;
		@ManyToOne
		Document document;
	}
}
