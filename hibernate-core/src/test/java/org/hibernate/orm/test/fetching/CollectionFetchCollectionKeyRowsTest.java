package org.hibernate.orm.test.fetching;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.dialect.Dialect;

import org.hibernate.testing.orm.junit.DialectFeatureChecks.SupportsOffsetInSubquery;
import org.hibernate.testing.orm.junit.DialectFeatureChecks.SupportsRowNumbering;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A row of a join of a collection which has a collection table is identified
/// by a key of that table, so that the rows which a fetch adds to it are merged
/// into one result without numbering the rows of the query: by the collection
/// id of an idbag, by the index of a list or the key of a map, even when the
/// collection holds an element twice, by the element of a set, even when
/// the element is not an entity, or by the element of a bag of entities whose
/// table has a unique key on the element.
@DomainModel(annotatedClasses = {
		CollectionFetchCollectionKeyRowsTest.Book.class,
		CollectionFetchCollectionKeyRowsTest.Author.class,
		CollectionFetchCollectionKeyRowsTest.Chapter.class,
		CollectionFetchCollectionKeyRowsTest.Review.class
})
@SessionFactory(useCollectingStatementInspector = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
class CollectionFetchCollectionKeyRowsTest {

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var author = new Author( 1 );
			final var other = new Author( 2 );
			session.persist( author );
			session.persist( other );
			// each collection of the first book has three rows, two of which
			// hold the same element, unless the collection is a set
			final var book = new Book( 1 );
			book.listed.addAll( List.of( author, author, other ) );
			book.credited.addAll( List.of( author, author, other ) );
			book.roles.putAll( Map.of( "writer", author, "illustrator", author, "editor", other ) );
			book.agents.put( author, other );
			book.agents.put( other, other );
			for ( int i = 1; i <= 3; i++ ) {
				final var chapter = new Chapter( i );
				session.persist( chapter );
				book.chapters.add( chapter );
			}
			book.translators.addAll( List.of( author, other ) );
			book.titles.addAll( List.of( "title", "title", "subtitle" ) );
			book.aliases.addAll( List.of( "alias", "alias", "nickname" ) );
			book.notes.putAll( Map.of( "first", "note", "second", "note", "third", "other" ) );
			book.keywords.addAll( Set.of( "one", "two", "three" ) );
			book.editions.addAll( Set.of(
					new Edition( "first", null ),
					new Edition( "second", null ),
					new Edition( "second", 2020 )
			) );
			book.codes.addAll( Set.of(
					new Code( "isbn", new byte[] { 1 } ),
					new Code( "isbn", new byte[] { 2 } ),
					new Code( "issn", new byte[] { 1 } )
			) );
			session.persist( book );
			for ( int i = 1; i <= 2; i++ ) {
				session.persist( new Review( i, book ) );
			}
			// the second book has reviews, but every other collection is empty
			final var empty = new Book( 2 );
			session.persist( empty );
			for ( int i = 3; i <= 5; i++ ) {
				session.persist( new Review( i, empty ) );
			}
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@CsvSource({
			// a list of entities, and of basic values, identified by its index
			"listed, 3", "titles, 3",
			// a map of entities, and of basic values, identified by its key
			"roles, 3", "notes, 3",
			// a map of entities identified by a key which is an entity
			"agents, 2",
			// an idbag of entities, and of basic values, identified by its collection id
			"credited, 3", "aliases, 3",
			// a set of basic values, and of embeddable values, identified by its element
			"keywords, 3", "editions, 3",
			// a bag of a one-to-many association with a join table, and of a
			// many-to-many association with a unique inverse join column,
			// identified by its element
			"chapters, 3", "translators, 2"
	})
	void rowsOfJoinAreIdentifiedByKey(String collection, int rows, SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			inspector.clear();
			final var books = session.createSelectionQuery(
							"select b from Book b join b." + collection + " e left join fetch b.reviews",
							Book.class )
					.getResultList();
			// the book is a result for each row of the join
			assertThat( books ).hasSize( rows );
			assertThat( books ).allSatisfy( book -> assertThat( book ).isSameAs( books.get( 0 ) ) );
			assertFetched( books.get( 0 ), 2 );
			assertRowsNotNumbered( inspector.getSqlQueries() );
		} );
		scope.inTransaction( session -> {
			inspector.clear();
			final var books = session.createSelectionQuery(
							"select b from Book b left join b." + collection + " e left join fetch b.reviews"
									+ " order by b.id",
							Book.class )
					.getResultList();
			// the book whose collection is empty is one more result
			assertThat( books ).hasSize( rows + 1 );
			assertThat( books.subList( 0, rows ) )
					.allSatisfy( book -> assertThat( book ).isSameAs( books.get( 0 ) ) );
			assertFetched( books.get( 0 ), 2 );
			assertThat( books.get( rows ).id ).isEqualTo( 2 );
			assertFetched( books.get( rows ), 3 );
			assertRowsNotNumbered( inspector.getSqlQueries() );
		} );
	}

	/// The rows of the join are paginated by the database, in a derived table
	/// which holds the key of each row when the database can't number its rows.
	@ParameterizedTest
	@ValueSource(strings = {
			"listed", "titles", "roles", "notes", "credited", "aliases", "keywords", "editions", "chapters"
	})
	void rowsOfJoinArePaginatedByKey(String collection, SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		// the first book has three rows, and the second book has one
		final String query =
				"select b from Book b left join b." + collection + " e left join fetch b.reviews order by b.id";
		scope.inTransaction( session -> {
			inspector.clear();
			final var books = session.createSelectionQuery( query, Book.class )
					.setFirstResult( 1 )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( books ).extracting( book -> book.id ).containsExactly( 1, 1 );
			assertThat( books.get( 1 ) ).isSameAs( books.get( 0 ) );
			assertFetched( books.get( 0 ), 2 );
			assertPaginatedByKey( inspector.getSqlQueries(), dialect );
		} );
		scope.inTransaction( session -> {
			inspector.clear();
			final var books = session.createSelectionQuery( query, Book.class )
					.setFirstResult( 2 )
					.setMaxResults( 5 )
					.getResultList();
			assertThat( books ).extracting( book -> book.id ).containsExactly( 1, 2 );
			assertFetched( books.get( 0 ), 2 );
			assertFetched( books.get( 1 ), 3 );
			assertPaginatedByKey( inspector.getSqlQueries(), dialect );
		} );
	}

	@Test
	void repeatedElementIsSelectedForEachRow(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			inspector.clear();
			final var rows = session.createSelectionQuery(
							"select b, e from Book b join b.titles e left join fetch b.reviews"
									+ " order by index(e)",
							Object[].class )
					.getResultList();
			assertThat( rows ).extracting( row -> row[1] ).containsExactly( "title", "title", "subtitle" );
			assertThat( rows ).allSatisfy( row -> assertThat( row[0] ).isSameAs( rows.get( 0 )[0] ) );
			assertFetched( (Book) rows.get( 0 )[0], 2 );
			assertRowsNotNumbered( inspector.getSqlQueries() );
		} );
		scope.inTransaction( session -> {
			inspector.clear();
			final var rows = session.createSelectionQuery(
							"select b, e from Book b join b.listed e left join fetch b.reviews"
									+ " order by index(e)",
							Object[].class )
					.getResultList();
			assertThat( rows ).extracting( row -> ( (Author) row[1] ).id ).containsExactly( 1, 1, 2 );
			assertFetched( (Book) rows.get( 0 )[0], 2 );
			assertRowsNotNumbered( inspector.getSqlQueries() );
		} );
	}

	@Test
	void rowsOfTwoJoinsAreIdentifiedByBothKeys(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			inspector.clear();
			final var books = session.createSelectionQuery(
							"select b from Book b join b.listed l join b.notes n left join fetch b.reviews",
							Book.class )
					.getResultList();
			assertThat( books ).hasSize( 9 );
			assertFetched( books.get( 0 ), 2 );
			assertRowsNotNumbered( inspector.getSqlQueries() );
		} );
	}

	/// The values of a binary column are arrays, which can't be compared, so
	/// the element does not identify the row, and the rows must be numbered.
	@Test
	void elementWhichCannotBeComparedDoesNotIdentifyRow(SessionFactoryScope scope) {
		final String query = "select b from Book b join b.codes e left join fetch b.reviews";
		if ( new SupportsRowNumbering().apply( scope.getSessionFactory().getJdbcServices().getDialect() ) ) {
			scope.inTransaction( session -> {
				final var books = session.createSelectionQuery( query, Book.class ).getResultList();
				assertThat( books ).hasSize( 3 );
				assertFetched( books.get( 0 ), 2 );
			} );
		}
		else {
			scope.inTransaction( session ->
					assertThatThrownBy( () -> session.createSelectionQuery( query, Book.class ).getResultList() )
							.hasStackTraceContaining( "joins a collection whose index or element cannot be compared" ) );
		}
	}

	private static void assertFetched(Book book, int reviews) {
		assertThat( Hibernate.isInitialized( book.reviews ) ).isTrue();
		// a bag has a review once for each row it is read from
		assertThat( book.reviews ).hasSize( reviews );
	}

	private static void assertPaginatedByKey(List<String> queries, Dialect dialect) {
		assertThat( queries ).hasSize( 1 );
		if ( new SupportsOffsetInSubquery().apply( dialect ) ) {
			// the rows are limited in a derived table, where they are numbered if
			// the database can number them, and identified by their keys if not
			assertThat( queries.get( 0 ).toLowerCase() )
					.contains( new SupportsRowNumbering().apply( dialect ) ? "hibernate_row_nr" : "hibernate_row_id" );
		}
	}

	private static void assertRowsNotNumbered(List<String> queries) {
		assertThat( queries ).hasSize( 1 );
		assertThat( queries.get( 0 ).toLowerCase() )
				.doesNotContain( "row_number" )
				.doesNotContain( "rownum" );
	}

	@Entity(name = "Book")
	@Table(name = "key_rows_book")
	static class Book {
		@Id
		Integer id;

		@ManyToMany
		@JoinTable(name = "key_rows_listed")
		@OrderColumn(name = "pos")
		List<Author> listed = new ArrayList<>();

		@ManyToMany
		@JoinTable(name = "key_rows_credited")
		@CollectionId(column = @Column(name = "credit_id"), generator = "increment")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		List<Author> credited = new ArrayList<>();

		@ManyToMany
		@JoinTable(name = "key_rows_roles")
		@MapKeyColumn(name = "role_name")
		Map<String, Author> roles = new HashMap<>();

		@ManyToMany
		@JoinTable(name = "key_rows_agents")
		@MapKeyJoinColumn(name = "client_id")
		Map<Author, Author> agents = new HashMap<>();

		@OneToMany
		@JoinTable(name = "key_rows_chapters")
		List<Chapter> chapters = new ArrayList<>();

		@ManyToMany
		@JoinTable(name = "key_rows_translators",
				inverseJoinColumns = @JoinColumn(name = "translator_id", unique = true))
		List<Author> translators = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "key_rows_titles")
		@OrderColumn(name = "pos")
		List<String> titles = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "key_rows_aliases")
		@CollectionId(column = @Column(name = "alias_id"), generator = "increment")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		List<String> aliases = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "key_rows_notes")
		@MapKeyColumn(name = "note_key")
		Map<String, String> notes = new HashMap<>();

		@ElementCollection
		@CollectionTable(name = "key_rows_keywords")
		Set<String> keywords = new HashSet<>();

		@ElementCollection
		@CollectionTable(name = "key_rows_editions")
		Set<Edition> editions = new HashSet<>();

		@ElementCollection
		@CollectionTable(name = "key_rows_codes")
		Set<Code> codes = new HashSet<>();

		@OneToMany(mappedBy = "book")
		List<Review> reviews = new ArrayList<>();

		Book() {
		}

		Book(Integer id) {
			this.id = id;
		}
	}

	@Embeddable
	record Edition(@Column(name = "edition_name", nullable = false) String name,
				@Column(name = "edition_year") Integer year) {
	}

	@Embeddable
	static class Code {
		@Column(name = "code_name", nullable = false)
		String name;
		@Column(name = "code_bytes", nullable = false, length = 16)
		byte[] bytes;

		Code() {
		}

		Code(String name, byte[] bytes) {
			this.name = name;
			this.bytes = bytes;
		}

		@Override
		public boolean equals(Object object) {
			return object instanceof Code code
				&& name.equals( code.name )
				&& Arrays.equals( bytes, code.bytes );
		}

		@Override
		public int hashCode() {
			return Objects.hash( name, Arrays.hashCode( bytes ) );
		}
	}

	@Entity(name = "Author")
	@Table(name = "key_rows_author")
	static class Author {
		@Id
		Integer id;

		Author() {
		}

		Author(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Chapter")
	@Table(name = "key_rows_chapter")
	static class Chapter {
		@Id
		Integer id;

		Chapter() {
		}

		Chapter(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Review")
	@Table(name = "key_rows_review")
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
