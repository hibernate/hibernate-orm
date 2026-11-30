package org.hibernate.orm.test.fetchprofiles.nested;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.Hibernate;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A fetch profile may request {@link FetchMode#NESTED} for a collection, using
 * {@link FetchProfile.FetchOverride} or {@link FetchProfileOverride}. Where the
 * dialect does not support it, the collection is fetched using a secondary select.
 */
@DomainModel(annotatedClasses = { NestedFetchProfileTest.Author.class, NestedFetchProfileTest.Book.class })
@SessionFactory(useCollectingStatementInspector = true)
class NestedFetchProfileTest {

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 2; id++ ) {
				final var author = new Author();
				author.id = id;
				author.name = "author " + id;
				author.tags.add( "tag " + id );
				session.persist( author );
				for ( long n = 1; n <= 2; n++ ) {
					final var book = new Book();
					book.id = id * 10 + n;
					book.title = "book " + book.id;
					book.author = author;
					session.persist( book );
				}
			}
		} );
		scope.getCollectingStatementInspector().clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	private static boolean nestedSupported(SessionFactoryScope scope) {
		return scope.getSessionFactory().getJdbcServices().getDialect().supportsNestedCollectionFetch();
	}

	private static void assertFetched(int collections, SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		if ( nestedSupported( scope ) ) {
			// the collections are aggregated in the query which loads their owner
			inspector.assertExecutedCount( 1 );
			assertThat( inspector.getSqlQueries().get( 0 ) ).contains( "json" );
		}
		else {
			assertThat( inspector.getSqlQueries() ).hasSizeGreaterThan( 1 ).noneMatch( sql -> sql.contains( "json" ) );
		}
	}

	@Test
	void findWithFetchOverride(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "author-with-books" );
			final var author = session.find( Author.class, 1L );
			assertFetched( 1, scope );
			assertThat( Hibernate.isInitialized( author.books ) ).isTrue();
			assertThat( Hibernate.isInitialized( author.tags ) ).isFalse();
			assertThat( author.books ).extracting( book -> book.title ).containsExactlyInAnyOrder( "book 11", "book 12" );
			assertThat( author.books ).allMatch( book -> book.author == author );
		} );
	}

	@Test
	void findWithFetchProfileOverride(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "author-with-tags" );
			final var author = session.find( Author.class, 2L );
			assertFetched( 1, scope );
			assertThat( Hibernate.isInitialized( author.tags ) ).isTrue();
			assertThat( Hibernate.isInitialized( author.books ) ).isFalse();
			assertThat( author.tags ).containsExactly( "tag 2" );
		} );
	}

	@Test
	void queryWithBothProfiles(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFetchProfile( "author-with-books" );
			session.enableFetchProfile( "author-with-tags" );
			final var authors = session.createSelectionQuery( "from NFPAuthor order by id", Author.class )
					.setMaxResults( 1 )
					.getResultList();
			assertFetched( 2, scope );
			assertThat( authors ).hasSize( 1 );
			final var author = authors.get( 0 );
			assertThat( Hibernate.isInitialized( author.books ) ).isTrue();
			assertThat( Hibernate.isInitialized( author.tags ) ).isTrue();
			assertThat( author.books ).hasSize( 2 );
			assertThat( author.tags ).containsExactly( "tag 1" );
		} );
	}

	@Test
	void profileNotEnabled(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var author = session.find( Author.class, 1L );
			final var inspector = scope.getCollectingStatementInspector();
			inspector.assertExecutedCount( 1 );
			assertThat( inspector.getSqlQueries().get( 0 ) ).doesNotContain( "json" );
			assertThat( Hibernate.isInitialized( author.books ) ).isFalse();
			assertThat( Hibernate.isInitialized( author.tags ) ).isFalse();
		} );
	}

	@Entity(name = "NFPAuthor")
	@FetchProfile(name = "author-with-books",
			fetchOverrides = @FetchProfile.FetchOverride(entity = Author.class, association = "books", mode = FetchMode.NESTED))
	@FetchProfile(name = "author-with-tags")
	static class Author {
		@Id
		Long id;
		String name;
		@OneToMany(mappedBy = "author")
		List<Book> books = new ArrayList<>();
		@ElementCollection
		@FetchProfileOverride(profile = "author-with-tags", mode = FetchMode.NESTED)
		Set<String> tags = new HashSet<>();
	}

	@Entity(name = "NFPBook")
	static class Book {
		@Id
		Long id;
		String title;
		@ManyToOne(fetch = FetchType.LAZY)
		Author author;
	}
}
