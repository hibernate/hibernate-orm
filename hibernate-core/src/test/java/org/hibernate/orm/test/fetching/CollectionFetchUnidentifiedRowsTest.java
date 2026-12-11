package org.hibernate.orm.test.fetching;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;


import org.hibernate.testing.orm.junit.DialectFeatureChecks.SupportsRowNumbering;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// When the identifiers of the entities which make up a row of a query which
/// fetches a collection don't identify the row, the rows of the query must be
/// numbered, and a database which can't number them rejects the query.
@DomainModel(annotatedClasses = {
		CollectionFetchUnidentifiedRowsTest.Book.class,
		CollectionFetchUnidentifiedRowsTest.Author.class,
		CollectionFetchUnidentifiedRowsTest.Editor.class,
		CollectionFetchUnidentifiedRowsTest.Review.class
})
@SessionFactory
class CollectionFetchUnidentifiedRowsTest {

	// the bag holds the same author twice, so two rows of the join have the same identifiers
	private static final String REPEATED_ELEMENT =
			"select b from Book b join b.authors a left join fetch b.reviews";

	// the rows which the fetch adds would be counted
	private static final String GROUPED =
			"select b, count(e) from Book b join b.editors e left join fetch b.reviews group by b";

	// a subquery has no identifier, so a row which it contributes to is only identified by its number
	private static final String SUBQUERY_ROOT =
			"select b from (select e.id as editorId, e.book.id as bookId from Editor e) s"
					+ " join Book b on b.id = s.bookId left join fetch b.reviews";

	private static final String CTE_ROOT =
			"with editors as (select e.id as editorId, e.book.id as bookId from Editor e)"
					+ " select b from editors s join Book b on b.id = s.bookId left join fetch b.reviews";

	// the left join can't be written with the entity first
	private static final String SUBQUERY_ROOT_LEFT_JOIN =
			"select s.editorId, b from (select e.id as editorId, e.book.id as bookId from Editor e) s"
					+ " left join Book b on b.id = s.bookId and s.editorId < 3 left join fetch b.reviews"
					+ " order by s.editorId";

	// the second fetch is written after the first, but its owner is the joined entity
	private static final String SUBQUERY_ROOT_TWO_FETCHES =
			"select b, s.editorId from (select e.id as editorId, e.book.id as bookId from Editor e) s"
					+ " join Book b on b.id = s.bookId left join fetch b.reviews left join fetch b.editors";

	private static final String ENTITY_JOIN_TWO_FETCHES =
			"select b, a.id from Editor e join Book b on b.id = e.book.id join b.authors a"
					+ " left join fetch b.reviews left join fetch b.editors";

	// a join written after the fetch of a collection still belongs to the rows of the query
	private static final String SUBQUERY_ROOT_JOIN_AFTER_FETCH =
			"select b, a.id from (select e.id as editorId, e.book.id as bookId from Editor e) s"
					+ " join Book b on b.id = s.bookId left join fetch b.reviews join b.authors a";

	private static final String ENTITY_JOIN_AFTER_FETCH =
			"select b, a.id from Book b join Editor e on e.book.id = b.id"
					+ " left join fetch b.reviews join b.authors a";

	// the join follows something which is fetched along with the collection
	private static final String JOIN_AFTER_NESTED_FETCH =
			"select b, a.id from Book b join Editor e on e.book.id = b.id"
					+ " left join fetch b.reviews r left join fetch r.book join b.authors a";

	private static final String JOIN_BETWEEN_FETCHES =
			"select b, a.id from Book b join Editor e on e.book.id = b.id"
					+ " left join fetch b.reviews r join b.authors a left join fetch r.book";

	private static final String SUBQUERY_ROOT_JOIN_BETWEEN_FETCHES =
			"select b, a.id from (select e.id as editorId, e.book.id as bookId from Editor e) s"
					+ " join Book b on b.id = s.bookId"
					+ " left join fetch b.reviews r join b.authors a left join fetch r.book";

	private static final String JOINS_BETWEEN_NESTED_FETCHES =
			"select b, a.id from Book b left join fetch b.reviews r"
					+ " join Editor e on e.book.id = b.id left join fetch r.book rb"
					+ " join b.authors a left join fetch rb.editors";

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var author = new Author( 1 );
			session.persist( author );
			final var book = new Book( 1 );
			book.authors.add( author );
			book.authors.add( author );
			session.persist( book );
			for ( int i = 1; i <= 3; i++ ) {
				session.persist( new Editor( i, book ) );
			}
			for ( int i = 1; i <= 2; i++ ) {
				session.persist( new Review( i, book ) );
			}
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void repeatedElementOfBag(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var books = session.createSelectionQuery( REPEATED_ELEMENT, Book.class ).getResultList();
			assertThat( books ).hasSize( 2 );
			assertThat( books.get( 0 ) ).isSameAs( books.get( 1 ) );
			assertThat( books.get( 0 ).reviews ).hasSize( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void groupedRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( GROUPED, Object[].class ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( ( (Book) rows.get( 0 )[0] ).reviews ).hasSize( 2 );
			assertThat( ( (Number) rows.get( 0 )[1] ).intValue() ).isEqualTo( 3 );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { SUBQUERY_ROOT, CTE_ROOT })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void subqueryOrCteBeforeEntity(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var books = session.createSelectionQuery( hql, Book.class ).getResultList();
			// a result for each editor, and not for each review of the book of each editor
			assertThat( books ).hasSize( 3 );
			assertThat( books.get( 1 ) ).isSameAs( books.get( 0 ) );
			assertThat( books.get( 2 ) ).isSameAs( books.get( 0 ) );
			assertThat( books.get( 0 ).reviews ).hasSize( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void subqueryBeforeLeftJoinedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( SUBQUERY_ROOT_LEFT_JOIN, Object[].class ).getResultList();
			assertThat( rows ).hasSize( 3 );
			assertThat( rows ).extracting( row -> row[0] ).containsExactly( 1, 2, 3 );
			assertThat( rows.get( 1 )[1] ).isSameAs( rows.get( 0 )[1] );
			assertThat( ( (Book) rows.get( 0 )[1] ).reviews ).hasSize( 2 );
			assertThat( rows.get( 2 )[1] ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void subqueryBeforeEntityWithLimit(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( SUBQUERY_ROOT_LEFT_JOIN, Object[].class )
					.setFirstResult( 1 )
					.setMaxResults( 2 )
					.getResultList();
			// the limit applies to the rows of the query, and not to the rows which the fetch adds
			assertThat( rows ).hasSize( 2 );
			assertThat( rows ).extracting( row -> row[0] ).containsExactly( 2, 3 );
			assertThat( ( (Book) rows.get( 0 )[1] ).reviews ).hasSize( 2 );
			assertThat( rows.get( 1 )[1] ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void twoFetchesOfJoinedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// a result for each editor
			final var rows = session.createSelectionQuery( SUBQUERY_ROOT_TWO_FETCHES, Object[].class ).getResultList();
			assertThat( rows ).hasSize( 3 );
			assertThat( ( (Book) rows.get( 0 )[0] ).reviews ).hasSize( 2 );
			assertThat( ( (Book) rows.get( 0 )[0] ).editors ).hasSize( 3 );
		} );
		scope.inTransaction( session -> {
			// a result for each editor, for each time the bag holds the author
			final var rows = session.createSelectionQuery( ENTITY_JOIN_TWO_FETCHES, Object[].class ).getResultList();
			assertThat( rows ).hasSize( 6 );
			assertThat( ( (Book) rows.get( 0 )[0] ).reviews ).hasSize( 2 );
			assertThat( ( (Book) rows.get( 0 )[0] ).editors ).hasSize( 3 );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			SUBQUERY_ROOT_JOIN_AFTER_FETCH,
			ENTITY_JOIN_AFTER_FETCH,
			JOIN_AFTER_NESTED_FETCH,
			JOIN_BETWEEN_FETCHES,
			SUBQUERY_ROOT_JOIN_BETWEEN_FETCHES,
			JOINS_BETWEEN_NESTED_FETCHES
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void joinWrittenAfterFetch(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( hql, Object[].class ).getResultList();
			// a result for each editor, for each time the bag holds the author
			assertThat( rows ).hasSize( 6 );
			assertThat( rows ).extracting( row -> row[1] ).containsOnly( 1 );
			assertThat( ( (Book) rows.get( 0 )[0] ).reviews ).hasSize( 2 );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			JOIN_BETWEEN_FETCHES,
			SUBQUERY_ROOT_JOIN_BETWEEN_FETCHES,
			JOINS_BETWEEN_NESTED_FETCHES
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class)
	void paginatedJoinBetweenFetches(String hql, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( hql, Object[].class )
					.setFirstResult( 1 )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( rows ).extracting( row -> row[1] ).containsOnly( 1 );
			for ( var row : rows ) {
				final var book = (Book) row[0];
				assertThat( book.reviews ).hasSize( 2 );
				assertThat( book.reviews ).extracting( review -> review.book ).containsOnly( book );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = SupportsRowNumbering.class, reverse = true)
	void rejectedWithoutRowNumbering(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThatThrownBy( () -> session.createSelectionQuery( REPEATED_ELEMENT, Book.class ).getResultList() )
					.hasStackTraceContaining( "joins a collection which may hold an element more than once" );
			assertThatThrownBy( () -> session.createSelectionQuery( GROUPED, Object[].class ).getResultList() )
					.hasStackTraceContaining( "groups its rows" );
			assertThatThrownBy( () -> session.createSelectionQuery( SUBQUERY_ROOT, Book.class ).getResultList() )
					.hasStackTraceContaining( "joins an element which is neither an entity nor an element of a collection" );
		} );
	}

	@Entity(name = "Book")
	static class Book {
		@Id
		Integer id;
		@ManyToMany
		List<Author> authors = new ArrayList<>();
		@OneToMany(mappedBy = "book")
		Set<Editor> editors = new HashSet<>();
		@OneToMany(mappedBy = "book")
		Set<Review> reviews = new HashSet<>();

		Book() {
		}

		Book(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Author")
	static class Author {
		@Id
		Integer id;

		Author() {
		}

		Author(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Editor")
	static class Editor {
		@Id
		Integer id;
		@ManyToOne
		Book book;

		Editor() {
		}

		Editor(Integer id, Book book) {
			this.id = id;
			this.book = book;
		}
	}

	@Entity(name = "Review")
	static class Review {
		@Id
		Integer id;
		@ManyToOne
		Book book;

		Review() {
		}

		Review(Integer id, Book book) {
			this.id = id;
			this.book = book;
		}
	}
}
