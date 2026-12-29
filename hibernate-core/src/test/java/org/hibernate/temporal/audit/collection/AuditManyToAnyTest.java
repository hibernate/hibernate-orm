package org.hibernate.temporal.audit.collection;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;

import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.ManyToAny;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@AuditedTest
@DomainModel(annotatedClasses = {
		AuditManyToAnyTest.Document.class,
		AuditManyToAnyTest.Tag.class,
		AuditManyToAnyTest.Category.class,
		DefaultChangelog.class
})
@SessionFactory
class AuditManyToAnyTest {
	private Object created;
	private Object replaced;
	private Object added;
	private Object reloaded;

	@BeforeClassTemplate
	void setUp(SessionFactoryScope scope) {
		created = scope.fromTransaction( session -> {
			var first = new Tag( 1, "red" );
			session.persist( first );
			session.persist( new Tag( 2, "red" ) );
			var document = new Document();
			document.id = 1;
			document.addTag( first );
			session.persist( document );
			return session.getCurrentChangesetIdentifier();
		} );
		replaced = scope.fromTransaction( session -> {
			var document = session.find( Document.class, 1 );
			var second = session.find( Tag.class, 2 );
			document.tags.set( 0, second );
			document.links.set( 0, new Link( second ) );
			return session.getCurrentChangesetIdentifier();
		} );
		added = scope.fromTransaction( session -> {
			var document = session.find( Document.class, 1 );
			document.addTag( session.find( Tag.class, 1 ) );
			document.addTag( session.find( Tag.class, 2 ) );
			return session.getCurrentChangesetIdentifier();
		} );
		reloaded = scope.fromTransaction( session -> {
			// The category and the second tag have the same identifier.
			var category = new Category();
			category.id = 2;
			session.persist( category );
			session.find( Document.class, 1 ).addTag( category );
			session.flush();
			session.clear();
			session.find( Document.class, 1 ).addTag( session.find( Category.class, 2 ) );
			return session.getCurrentChangesetIdentifier();
		} );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void distinguishEqualTags(SessionFactoryScope scope) {
		assertTags( scope, created, "T1" );
		assertTags( scope, replaced, "T2" );
		assertTags( scope, added, "T1", "T2", "T2" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void clearSessionBetweenFlushes(SessionFactoryScope scope) {
		assertTags( scope, reloaded, "T1", "T2", "T2", "C2", "C2" );
		// Only the two new occurrences of the category need audit rows.
		scope.inSession( session -> {
			for ( var table : List.of( "document_tags_AUD", "Document_links_AUD" ) ) {
				assertThat( session.createNativeQuery(
						"select count(*) from " + table + " where REV = :rev",
						Long.class
				).setParameter( "rev", reloaded ).getSingleResult() ).as( table ).isEqualTo( 2L );
			}
		} );
	}

	private static void assertTags(SessionFactoryScope scope, Object revision, String... keys) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( revision ).openSession() ) {
			var document = session.find( Document.class, 1 );
			assertThat( document.tags )
					.extracting( AuditManyToAnyTest::tagKey )
					.as( "Document.tags" )
					.containsExactlyInAnyOrder( keys );
			assertThat( document.links )
					.extracting( link -> tagKey( link.tag() ) )
					.as( "Document.links" )
					.containsExactlyInAnyOrder( keys );
		}
	}

	private static String tagKey(Object value) {
		return value instanceof Tag tag ? "T" + tag.id : "C" + ( (Category) value ).id;
	}

	@Audited
	@Entity(name = "Document")
	static class Document {
		@Id
		int id;

		@ManyToAny
		@AnyDiscriminatorValue(discriminator = "T", entity = Tag.class)
		@AnyDiscriminatorValue(discriminator = "C", entity = Category.class)
		@AnyKeyJavaClass(Integer.class)
		@Column(name = "tag_type")
		@JoinTable(
				name = "document_tags",
				joinColumns = @JoinColumn(name = "document_id"),
				inverseJoinColumns = @JoinColumn(name = "tag_id")
		)
		List<Object> tags = new ArrayList<>();

		@ElementCollection
		List<Link> links = new ArrayList<>();

		void addTag(Object tag) {
			tags.add( tag );
			links.add( new Link( tag ) );
		}
	}

	@Embeddable
	record Link(
			@Any
			@AnyDiscriminatorValue(discriminator = "T", entity = Tag.class)
			@AnyDiscriminatorValue(discriminator = "C", entity = Category.class)
			@AnyKeyJavaClass(Integer.class)
			@Column(name = "tag_type")
			@JoinColumn(name = "tag_id")
			Object tag
	) {
	}

	@Audited
	@Entity(name = "Category")
	static class Category {
		@Id
		int id;
	}

	@Audited
	@Entity(name = "Tag")
	static class Tag {
		@Id
		int id;
		String name;

		Tag() {
		}

		Tag(int id, String name) {
			this.id = id;
			this.name = name;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Tag tag && name.equals( tag.name );
		}

		@Override
		public int hashCode() {
			return name.hashCode();
		}
	}
}
