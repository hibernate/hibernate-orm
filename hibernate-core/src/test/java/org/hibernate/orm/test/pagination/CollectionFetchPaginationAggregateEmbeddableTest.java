package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// An aggregate embeddable of the root entity is read from the derived table
/// which paginates a query with a collection fetch, as a single column.
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationAggregateEmbeddableTest.Author.class,
		CollectionFetchPaginationAggregateEmbeddableTest.Book.class
})
@ServiceRegistry(settings = @Setting(
		name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH,
		value = "true"
))
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonAggregate.class)
class CollectionFetchPaginationAggregateEmbeddableTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 3; id++ ) {
				var author = new Author();
				author.id = id;
				author.address = new Address();
				author.address.city = "city-" + id;
				author.address.zip = "zip-" + id;
				session.persist( author );
				for ( long bookId = 1; bookId <= 2; bookId++ ) {
					var book = new Book();
					book.id = id * 10 + bookId;
					book.author = author;
					author.books.add( book );
					session.persist( book );
				}
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void aggregateEmbeddableOfRoot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var authors = session.createSelectionQuery(
					"select a from AggregateAuthor a left join fetch a.books order by a.id",
					Author.class
			).setFirstResult( 1 ).setMaxResults( 2 ).getResultList();
			assertEquals( 2, authors.size() );
			for ( int i = 0; i < 2; i++ ) {
				assertAuthor( authors.get( i ), i + 2 );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void attributeOfAggregateEmbeddableOfRoot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var rows = session.createSelectionQuery(
					"select a.address.city, a from AggregateAuthor a left join fetch a.books order by a.id",
					Object[].class
			).setFirstResult( 1 ).setMaxResults( 2 ).getResultList();
			assertEquals( 2, rows.size() );
			for ( int i = 0; i < 2; i++ ) {
				assertEquals( "city-" + ( i + 2 ), rows.get( i )[0] );
				assertAuthor( (Author) rows.get( i )[1], i + 2 );
			}
		} );
	}

	private static void assertAuthor(Author author, long id) {
		assertEquals( id, author.id );
		assertEquals( "city-" + id, author.address.city );
		assertEquals( "zip-" + id, author.address.zip );
		assertTrue( Hibernate.isInitialized( author.books ) );
		assertEquals( 2, author.books.size() );
	}

	@Embeddable
	static class Address {
		String city;

		String zip;
	}

	@Entity(name = "AggregateAuthor")
	static class Author {
		@Id
		Long id;

		@Embedded
		@JdbcTypeCode(SqlTypes.JSON)
		Address address;

		@OneToMany(mappedBy = "author")
		Set<Book> books = new HashSet<>();
	}

	@Entity(name = "AggregateBook")
	static class Book {
		@Id
		Long id;

		@ManyToOne
		Author author;
	}
}
