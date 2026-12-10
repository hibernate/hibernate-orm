package org.hibernate.orm.test.fetching;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.hibernate.Hibernate;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Tuple;

import static org.assertj.core.api.Assertions.assertThat;

/// A fetch join of a collection must not multiply the results of a query,
/// whether the owner of the collection is selected alone, as an element
/// of an array or tuple, or as an argument of an instantiation.
@DomainModel(annotatedClasses = {
		CollectionFetchNonEntityResultTest.Book.class,
		CollectionFetchNonEntityResultTest.Author.class,
		CollectionFetchNonEntityResultTest.Cover.class,
		CollectionFetchNonEntityResultTest.Publisher.class
})
@SessionFactory(useCollectingStatementInspector = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
class CollectionFetchNonEntityResultTest {

	private static final String FETCH = " from Book b left join fetch b.authors ";
	private static final String ORDER = " order by b.id";

	// books 1 and 2 belong to the first operand, and books 2, 3 and 4 to the second
	private static final String UNION =
			"(select b" + FETCH + "where b.id <= 2"
					+ " union select b" + FETCH + "where b.id >= 2)"
					+ " order by 1";

	// the union has no duplicates, even though the set operation it contains does
	private static final String NESTED_UNION =
			"((select b" + FETCH + "where b.id <= 2"
					+ " union all select b" + FETCH + "where b.id = 2)"
					+ " union select b" + FETCH + "where b.id >= 2)"
					+ " order by 1";

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final int[] authorCounts = { 2, 3, 1, 2 };
			int authorId = 0;
			final var publisher = new Publisher( 1, "Publisher 1" );
			session.persist( publisher );
			// publishers 2 and 3 have no book, and covers 5 and 6 are not the cover of a book
			session.persist( new Publisher( 2, "Publisher 2" ) );
			session.persist( new Publisher( 3, "Publisher 3" ) );
			session.persist( new Cover( 5, null ) );
			session.persist( new Cover( 6, null ) );
			for ( int i = 0; i < authorCounts.length; i++ ) {
				final var book = new Book( i + 1, "Book " + ( i + 1 ) );
				book.publisher = publisher;
				session.persist( book );
				session.persist( new Cover( i + 1, book ) );
				for ( int j = 0; j < authorCounts[i]; j++ ) {
					session.persist( new Author( ++authorId, "Author " + authorId, book ) );
				}
			}
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void entityAndAttribute(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( "select b, b.title" + FETCH + ORDER, Object[].class )
						.getResultList(),
				row -> {
					assertThat( row[1] ).isEqualTo( ( (Book) row[0] ).title );
					return (Book) row[0];
				},
				1, 2, 3, 4
		) );
		scope.inTransaction( session -> {
			try ( var stream =
						session.createSelectionQuery( "select b, b.title" + FETCH + ORDER, Object[].class )
								.getResultStream() ) {
				assertBooks( stream.toList(), row -> (Book) row[0], 1, 2, 3, 4 );
			}
		} );
	}

	@Test
	void entityTwice(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( "select b, b" + FETCH + ORDER, Object[].class )
						.getResultList(),
				row -> {
					assertThat( row[1] ).isSameAs( row[0] );
					return (Book) row[0];
				},
				1, 2, 3, 4
		) );
	}

	@Test
	void entityAsArray(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( "select b" + FETCH + ORDER, Object[].class )
						.getResultList(),
				row -> (Book) row[0],
				1, 2, 3, 4
		) );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-20178" )
	void pairsOfEntities(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery(
					"select b, c from Book b left join fetch b.authors, Book c left join fetch c.authors"
							+ " where b.id <= 2 and c.id <= 2 order by b.id, c.id",
					Object[].class
			).getResultList();
			assertBooks( rows, row -> (Book) row[0], 1, 1, 2, 2 );
			assertBooks( rows, row -> (Book) row[1], 1, 2, 1, 2 );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-20178" )
	void pairsWithMissingEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery(
					"select c, b from Cover c left join c.book b left join fetch b.authors order by c.id",
					Object[].class
			).getResultList();
			assertThat( rows ).extracting( row -> ( (Cover) row[0] ).id ).containsExactly( 1, 2, 3, 4, 5, 6 );
			assertBooks( rows.subList( 0, 4 ), row -> (Book) row[1], 1, 2, 3, 4 );
			assertThat( rows.subList( 4, 6 ) ).allSatisfy( row -> assertThat( row[1] ).isNull() );
		} );
	}

	@Test
	void tuple(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( "select b as book, b.title as title" + FETCH + ORDER, Tuple.class )
						.getResultList(),
				tuple -> tuple.get( "book", Book.class ),
				1, 2, 3, 4
		) );
	}

	@Test
	void instantiation(SessionFactoryScope scope) {
		final String hql = "select new " + BookView.class.getName() + "(b, b.title)" + FETCH + ORDER;
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( hql, BookView.class ).getResultList(),
				BookView::book,
				1, 2, 3, 4
		) );
		scope.inTransaction( session -> {
			try ( var stream = session.createSelectionQuery( hql, BookView.class ).getResultStream() ) {
				assertBooks( stream.toList(), BookView::book, 1, 2, 3, 4 );
			}
		} );
	}

	@Test
	void tupleTransformer(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertBooks(
				session.createQuery( "select b, b.title" + FETCH + ORDER, Object[].class )
						.setTupleTransformer( (tuple, aliases) -> new BookView( (Book) tuple[0], (String) tuple[1] ) )
						.getResultList(),
				BookView::book,
				1, 2, 3, 4
		) );
	}

	@Test
	void singleResult(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var view =
					session.createSelectionQuery(
									"select new " + BookView.class.getName() + "(b, b.title)" + FETCH
											+ "where b.title = ?1",
									BookView.class
							)
							.setParameter( 1, "Book 2" )
							.getSingleResult();
			assertBooks( List.of( view ), BookView::book, 2 );
			final var row =
					session.createSelectionQuery( "select b, b" + FETCH + "where b.title = ?1", Object[].class )
							.setParameter( 1, "Book 2" )
							.getSingleResult();
			assertThat( row[0] ).isSameAs( view.book() );
		} );
	}

	@Test
	void pagination(SessionFactoryScope scope) {
		final String hql = "select b, b.title" + FETCH + ORDER;
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( hql, Object[].class )
						.setFirstResult( 1 ).setMaxResults( 2 )
						.getResultList(),
				row -> (Book) row[0],
				2, 3
		) );
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( hql + " offset 1 rows fetch first 2 rows only", Object[].class )
						.getResultList(),
				row -> (Book) row[0],
				2, 3
		) );
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( hql, Object[].class )
						.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true )
						.setFirstResult( 1 ).setMaxResults( 2 )
						.getResultList(),
				row -> (Book) row[0],
				2, 3
		) );
		scope.inTransaction( session -> {
			try ( var stream =
						session.createSelectionQuery( hql, Object[].class )
								.setFirstResult( 1 ).setMaxResults( 2 )
								.getResultStream() ) {
				assertBooks( stream.toList(), row -> (Book) row[0], 2, 3 );
			}
		} );
	}

	@Test
	void paginatedInstantiation(SessionFactoryScope scope) {
		final String hql = "select new " + BookView.class.getName() + "(b, b.title)" + FETCH + ORDER;
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( hql, BookView.class )
						.setFirstResult( 1 ).setMaxResults( 2 )
						.getResultList(),
				BookView::book,
				2, 3
		) );
		scope.inTransaction( session -> {
			try ( var stream =
						session.createSelectionQuery( hql, BookView.class )
								.setFirstResult( 1 ).setMaxResults( 2 )
								.getResultStream() ) {
				assertBooks( stream.toList(), BookView::book, 2, 3 );
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	void union(SessionFactoryScope scope) {
		assertUnion( scope, UNION );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@SkipForDialect(dialectClass = MariaDBDialect.class,
			reason = "MariaDB reports a duplicate column name for a nested set operation"
					+ " whose operands select two columns with the same name")
	@SkipForDialect(dialectClass = SybaseASEDialect.class,
			reason = "Sybase ASE takes a nested set operation for a derived table with no correlation name")
	void nestedUnion(SessionFactoryScope scope) {
		assertUnion( scope, NESTED_UNION );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	void valuesOfUnionAreKept(SessionFactoryScope scope) {
		// the results for covers 1 and 2 hold the same book, and differ in nothing else
		final String operand =
				"select b, c.id from Book b join Cover c on c.id <= 2 left join fetch b.authors where b.id = 1";
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( operand + " union " + operand, Object[].class )
					.getResultList();
			assertThat( rows ).extracting( row -> ( (Book) row[0] ).id ).containsOnly( 1 );
			assertThat( rows ).extracting( row -> row[1] ).contains( 1, 2 );
		} );
	}

	private static void assertUnion(SessionFactoryScope scope, String hql) {
		assertUnion( scope, hql, query -> query, 1, 2, 3, 4 );
		assertUnion( scope, hql, query -> query.setMaxResults( 2 ), 1, 2 );
		assertUnion( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 3 );
		assertUnion( scope, hql, query -> query.setFirstResult( 3 ), 4 );
		assertUnion( scope, hql + " offset 1 rows fetch first 2 rows only", query -> query, 2, 3 );
	}

	private static void assertUnion(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<?>> pagination,
			Integer... ids) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> assertBooks(
					paginated( session.createSelectionQuery( hql, Object[].class ), pagination, inMemory )
							.getResultList(),
					row -> (Book) row[0],
					ids
			) );
			scope.inTransaction( session -> assertBooks(
					paginated( session.createSelectionQuery( hql, Tuple.class ), pagination, inMemory )
							.getResultList(),
					tuple -> tuple.get( 0, Book.class ),
					ids
			) );
			scope.inTransaction( session -> {
				try ( var stream =
							paginated( session.createSelectionQuery( hql, Object[].class ), pagination, inMemory )
									.getResultStream() ) {
					assertBooks( stream.toList(), row -> (Book) row[0], ids );
				}
			} );
		}
	}

	private static <T> SelectionQuery<T> paginated(
			SelectionQuery<T> query,
			UnaryOperator<SelectionQuery<?>> pagination,
			boolean inMemory) {
		pagination.apply( query.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory ) );
		return query;
	}

	@Test
	void rowsOfJoinIdentifiedByEntitiesAreNotNumbered(SessionFactoryScope scope) {
		// the join of a one-to-many set multiplies the rows, but the identifiers of
		// the books and authors identify them, and so they're neither numbered nor
		// read into memory: the query has no derived table
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			final var books = session.createSelectionQuery(
					"select b from Book b join b.authors a left join fetch b.authors order by b.id, a.id",
					Book.class
			).getResultList();
			assertThat( books ).extracting( book -> book.id ).containsExactly( 1, 1, 2, 2, 2, 3, 4, 4 );
			for ( var book : books ) {
				assertThat( Hibernate.isInitialized( book.authors ) ).isTrue();
			}
			assertThat( books.get( 0 ).authors ).hasSize( 2 );
			assertThat( books.get( 2 ).authors ).hasSize( 3 );
		} );
		inspector.assertExecutedCount( 1 );
		assertThat( inspector.getSqlQueries().get( 0 ) ).doesNotContain( "(select" );
	}

	@Test
	void joinedEntity(SessionFactoryScope scope) {
		// the query selects an entity which is not its root, and only state of that entity
		final String from = " from Cover c join c.book b left join fetch b.authors order by b.id";
		scope.inTransaction( session -> {
			assertBooks(
					session.createSelectionQuery( "select b" + from, Object[].class ).getResultList(),
					row -> (Book) row[0],
					1, 2, 3, 4
			);
			assertBooks(
					session.createSelectionQuery( "select b" + from, Tuple.class ).getResultList(),
					tuple -> tuple.get( 0, Book.class ),
					1, 2, 3, 4
			);
			assertBooks(
					session.createSelectionQuery( "select b, b.title" + from, Object[].class ).getResultList(),
					row -> {
						assertThat( row[1] ).isEqualTo( ( (Book) row[0] ).title );
						return (Book) row[0];
					},
					1, 2, 3, 4
			);
			assertBooks(
					session.createSelectionQuery(
							"select new " + BookView.class.getName() + "(b, b.title)" + from,
							BookView.class
					).getResultList(),
					BookView::book,
					1, 2, 3, 4
			);
		} );
		scope.inTransaction( session -> {
			try ( var stream = session.createSelectionQuery( "select b" + from, Object[].class ).getResultStream() ) {
				assertBooks( stream.toList(), row -> (Book) row[0], 1, 2, 3, 4 );
			}
		} );
	}

	@Test
	void valuesOfRestrictedOuterJoinAreKept(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// whether the publisher is joined depends on the cover, which is not selected
			assertThat( session.createSelectionQuery(
					"select b, p.name from Cover c join Book b on b.id = 1"
							+ " left join b.publisher p on c.id = 1"
							+ " left join fetch b.authors"
							+ " where c.id <= 2 order by c.id",
					Object[].class )
					.getResultList() )
					.extracting( row -> row[1] )
					.containsOnly( "Publisher 1", null );
			// or on an element of the fetched collection
			assertThat( session.createSelectionQuery(
					"select b, p.name from Book b join fetch b.authors a"
							+ " left join b.publisher p on a.id = 1"
							+ " where b.id = 1 order by a.id",
					Object[].class )
					.getResultList() )
					.extracting( row -> row[1] )
					.containsExactly( "Publisher 1", null );
		} );
	}

	@Test
	void valuesOfRightJoinAreKept(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// publishers 2 and 3 are not the publisher of a book, and so no book determines them
			assertThat( session.createSelectionQuery(
					"select b, c, p.name from Book b right join b.publisher p"
							+ " left join Cover c on c.id = 1"
							+ " left join fetch b.authors",
					Object[].class )
					.getResultList() )
					.extracting( row -> row[2] )
					.contains( "Publisher 2", "Publisher 3" );
		} );
	}

	@Test
	void valuesOfEntityJoinAreKept(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// a cover joined by a predicate is not determined by the book
			assertThat( session.createSelectionQuery(
					"select b, c.id from Book b join Cover c on c.id <= 2"
							+ " left join fetch b.authors"
							+ " where b.id = 1",
					Object[].class )
					.getResultList() )
					.extracting( row -> row[1] )
					.containsOnly( 1, 2 );
		} );
	}

	@Test
	void rowsWithoutEntitiesAreKept(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// covers 5 and 6 select no book, and so there are no rows of a fetched collection to merge
			assertThat( session.createSelectionQuery(
					"select b, b from Cover c left join c.book b left join fetch b.authors", Object[].class )
					.getResultList() )
					.filteredOn( row -> row[0] == null )
					.hasSize( 2 );
		} );
	}

	@Test
	void rowsOfOtherJoinsAreKept(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// each author of a book is a distinct result, even when the selected values repeat
			assertThat( session.createSelectionQuery(
					"select b, b.title from Book b join b.authors a order by b.id", Object[].class )
					.getResultList() )
					.hasSize( 8 );
			assertThat( session.createSelectionQuery(
					"select a.book, a.book.title from Author a order by a.id", Object[].class )
					.getResultList() )
					.hasSize( 8 );
			// and a fetch join of the same collection does not change that
			assertThat( session.createSelectionQuery(
					"select b, b.title from Book b join b.authors a left join fetch b.authors order by b.id",
					Object[].class )
					.getResultList() )
					.hasSize( 8 );
			// nor are the rows of a second root
			assertThat( session.createSelectionQuery(
					"select b from Cover c, Book b left join fetch b.authors where c.id <= 2", Object[].class )
					.getResultList() )
					.hasSizeGreaterThanOrEqualTo( 8 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void rowsOfJoinToSharedEntityAreKept(SessionFactoryScope scope) {
		// a book is the book of each of its authors, and so it is a result for each of them
		final var books = new Integer[] { 1, 1, 2, 2, 2, 3, 4, 4 };
		final String from = " from Author a join a.book b left join fetch b.authors order by a.id";
		scope.inTransaction( session -> {
			assertBooks(
					session.createSelectionQuery( "select b" + from, Object[].class ).getResultList(),
					row -> (Book) row[0],
					books
			);
			assertBooks(
					session.createSelectionQuery( "select b, b.title" + from, Object[].class ).getResultList(),
					row -> (Book) row[0],
					books
			);
			assertBooks(
					session.createSelectionQuery( "select b" + from, Tuple.class ).getResultList(),
					tuple -> tuple.get( 0, Book.class ),
					books
			);
			try ( var stream = session.createSelectionQuery( "select b" + from, Object[].class ).getResultStream() ) {
				assertBooks( stream.toList(), row -> (Book) row[0], books );
			}
		} );
		// a page holds the results of the query, whether it is cut by the database or in memory
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> assertBooks(
					session.createSelectionQuery( "select b, b.title" + from, Object[].class )
							.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
							.setFirstResult( 1 )
							.setMaxResults( 3 )
							.getResultList(),
					row -> (Book) row[0],
					1, 2, 2
			) );
		}
		// but when the author is selected too, the author and book identify the result
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( "select a, b" + from, Object[].class ).getResultList(),
				row -> (Book) row[1],
				books
		) );
		// and a list of entities holds the book once for each of its authors too,
		// whether or not the query fetches a collection
		scope.inTransaction( session -> {
			assertBooks(
					session.createSelectionQuery( "select b" + from, Book.class ).getResultList(),
					UnaryOperator.identity(),
					books
			);
			assertBooks(
					session.createSelectionQuery( "select b from Author a join a.book b order by a.id", Book.class )
							.getResultList(),
					UnaryOperator.identity(),
					books
			);
			assertBooks(
					session.createSelectionQuery( "select b" + from, Book.class )
							.setFirstResult( 1 )
							.setMaxResults( 3 )
							.getResultList(),
					UnaryOperator.identity(),
					1, 2, 2
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void rowsOfSecondRootAreKept(SessionFactoryScope scope) {
		// each book is a result for each publisher, whose identifiers identify the
		// rows of the query, even when the database can't number them
		final var books = new Integer[] { 1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4, 4 };
		final String from = " from Book b left join fetch b.authors, Publisher p order by b.id, p.id";
		scope.inTransaction( session -> {
			assertBooks(
					session.createSelectionQuery( "select b" + from, Book.class ).getResultList(),
					UnaryOperator.identity(),
					books
			);
			assertBooks(
					session.createSelectionQuery( "select b, p.name" + from, Object[].class ).getResultList(),
					row -> (Book) row[0],
					books
			);
			assertBooks(
					session.createSelectionQuery( "select b, p.name" + from, Object[].class )
							.setFirstResult( 2 )
							.setMaxResults( 3 )
							.getResultList(),
					row -> (Book) row[0],
					1, 2, 2
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void rowsOfTwoRootsWithFetchedCollectionsAreKept(SessionFactoryScope scope) {
		// collections of two roots are fetched, so the identifiers of the books and
		// the publisher identify the rows of the query, which is paginated in memory
		final String hql = "select b, c from Book b left join fetch b.authors,"
				+ " Book c left join fetch c.authors, Publisher p"
				+ " where b.id <= 2 and c.id <= 2 and p.id <= 2 order by b.id, c.id, p.id";
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( hql, Object[].class ).getResultList();
			assertBooks( rows, row -> (Book) row[0], 1, 1, 1, 1, 2, 2, 2, 2 );
			assertBooks( rows, row -> (Book) row[1], 1, 1, 2, 2, 1, 1, 2, 2 );
			final var page = session.createSelectionQuery( hql, Object[].class )
					.setFirstResult( 1 )
					.setMaxResults( 3 )
					.getResultList();
			assertBooks( page, row -> (Book) row[0], 1, 1, 1 );
			assertBooks( page, row -> (Book) row[1], 1, 2, 2 );
		} );
		scope.inTransaction( session -> {
			try ( var stream = session.createSelectionQuery( hql, Object[].class ).getResultStream() ) {
				final var rows = stream.toList();
				assertBooks( rows, row -> (Book) row[0], 1, 1, 1, 1, 2, 2, 2, 2 );
				assertBooks( rows, row -> (Book) row[1], 1, 1, 2, 2, 1, 1, 2, 2 );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void rowsOfLeftJoinBelowFetchedCollectionAreKept(SessionFactoryScope scope) {
		// a join which is not fetched is a join of the rows of the query
		scope.inTransaction( session -> assertThat( session.createSelectionQuery(
						"select b, b.title from Book b left join fetch b.authors a left join a.book ab order by b.id",
						Object[].class
				).getResultList() )
				.hasSize( 8 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void windowFunctionIgnoresFetchedRows(SessionFactoryScope scope) {
		// a fetch join changes neither the number of results nor the rows
		// over which an aggregate or window function is computed
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery(
					"select b, row_number() over (order by b.id), count(*) over ()" + FETCH + ORDER,
					Object[].class
			).getResultList();
			assertBooks( rows, row -> (Book) row[0], 1, 2, 3, 4 );
			assertThat( rows ).extracting( row -> ( (Number) row[1] ).intValue() )
					.containsExactly( 1, 2, 3, 4 );
			assertThat( rows ).extracting( row -> ( (Number) row[2] ).intValue() )
					.containsExactly( 4, 4, 4, 4 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void distinctWindowFunctionIgnoresFetchedRows(SessionFactoryScope scope) {
		// the rows of a distinct query are not identified, but a window function
		// is still computed over its rows, and not over those which a fetch adds
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery(
					"select distinct b, row_number() over ()" + FETCH,
					Object[].class
			).getResultList();
			assertThat( rows ).extracting( row -> ( (Book) row[0] ).id )
					.containsExactlyInAnyOrder( 1, 2, 3, 4 );
			assertThat( rows ).extracting( row -> ( (Number) row[1] ).intValue() )
					.containsExactlyInAnyOrder( 1, 2, 3, 4 );
		} );
		final String hql =
				"select distinct b, row_number() over (order by b.id), count(*) over ()" + FETCH + ORDER;
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( hql, Object[].class ).getResultList();
			assertBooks( rows, row -> (Book) row[0], 1, 2, 3, 4 );
			assertThat( rows ).extracting( row -> ( (Number) row[1] ).intValue() )
					.containsExactly( 1, 2, 3, 4 );
			assertThat( rows ).extracting( row -> ( (Number) row[2] ).intValue() )
					.containsExactly( 4, 4, 4, 4 );
		} );
		scope.inTransaction( session -> {
			final var page =
					session.createSelectionQuery( hql, Object[].class )
							.setFirstResult( 1 ).setMaxResults( 2 )
							.getResultList();
			assertBooks( page, row -> (Book) row[0], 2, 3 );
			assertThat( page ).extracting( row -> ( (Number) row[1] ).intValue() )
					.containsExactly( 2, 3 );
			assertThat( page ).extracting( row -> ( (Number) row[2] ).intValue() )
					.containsExactly( 4, 4 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinctAggregateIgnoresFetchedRows(SessionFactoryScope scope) {
		// nor is a fetched collection grouped or aggregated
		final String hql =
				"select distinct b, count(c) from Book b left join Cover c on c.book = b"
						+ " left join fetch b.authors group by b order by b.id";
		scope.inTransaction( session -> {
			final var rows = session.createSelectionQuery( hql, Object[].class ).getResultList();
			assertBooks( rows, row -> (Book) row[0], 1, 2, 3, 4 );
			assertThat( rows ).extracting( row -> ( (Number) row[1] ).intValue() )
					.containsExactly( 1, 1, 1, 1 );
		} );
		scope.inTransaction( session -> {
			final var page =
					session.createSelectionQuery( hql, Object[].class )
							.setFirstResult( 1 ).setMaxResults( 2 )
							.getResultList();
			assertBooks( page, row -> (Book) row[0], 2, 3 );
			assertThat( page ).extracting( row -> ( (Number) row[1] ).intValue() )
					.containsExactly( 1, 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void distinctAggregateOrderIgnoresFetchedRows(SessionFactoryScope scope) {
		// an aggregate by which the query is ordered is computed over its rows,
		// whether or not the query also selects it
		final String from =
				" from Book b left join Cover c on c.book = b left join fetch b.authors group by b";
		assertOrderedBooks( scope, "select distinct b, count(c) as total" + from + " order by count(c), b.id", 1, 2, 3, 4 );
		assertOrderedBooks( scope, "select distinct b, count(c)" + from + " order by max(c.id) desc", 4, 3, 2, 1 );
		assertOrderedBooks( scope, "select distinct b, count(c)" + from + " order by count(c) + b.id desc", 4, 3, 2, 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void aggregateOrderIgnoresFetchedRows(SessionFactoryScope scope) {
		final String from =
				" from Book b left join Cover c on c.book = b left join fetch b.authors group by b";
		assertOrderedBooks( scope, "select b, count(c) as total" + from + " order by count(c), b.id", 1, 2, 3, 4 );
		assertOrderedBooks( scope, "select b, count(c)" + from + " order by max(c.id) desc", 4, 3, 2, 1 );
		assertOrderedBooks( scope, "select b, count(c)" + from + " order by count(c) + b.id desc", 4, 3, 2, 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void windowFunctionOrderIgnoresFetchedRows(SessionFactoryScope scope) {
		// a window function by which the query is ordered is computed over its
		// rows, and so every book is counted once, however many authors it has
		assertOrderedBooks( scope, "select b" + FETCH + "order by count(*) over (partition by b.id) desc, b.id", 1, 2, 3, 4 );
		assertOrderedBooks( scope, "select b, b.title" + FETCH + "order by count(*) over (partition by b.id) desc, b.id", 1, 2, 3, 4 );
		// a fetched association which is not a collection adds no rows
		assertOrderedBooks(
				scope,
				"select b from Book b join fetch b.publisher p left join fetch b.authors"
						+ " order by count(*) over (partition by p.id, b.id) desc, b.id",
				1, 2, 3, 4
		);
		assertOrderedBooks( scope, "select b" + FETCH + "order by row_number() over (order by b.id) desc", 4, 3, 2, 1 );
		assertOrderedBooks( scope, "select distinct b" + FETCH + "order by row_number() over (order by b.id) desc", 4, 3, 2, 1 );
		assertOrderedBooks(
				scope,
				"select distinct b, row_number() over (order by b.id)" + FETCH
						+ "order by row_number() over (order by b.id) desc",
				4, 3, 2, 1
		);
	}

	/// The books which the given query selects first, in the given order, with
	/// their authors, and then the second and third of them, as a page.
	private static void assertOrderedBooks(SessionFactoryScope scope, String hql, Integer... ids) {
		final Function<Object, Book> book = result -> (Book) ( result instanceof Object[] array ? array[0] : result );
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( hql, Object.class ).getResultList(),
				book,
				ids
		) );
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( hql, Object.class )
						.setFirstResult( 1 ).setMaxResults( 2 )
						.getResultList(),
				book,
				ids[1], ids[2]
		) );
	}

	@Test
	void elementsOfFetchedCollectionAreKept(SessionFactoryScope scope) {
		final String hql = "select b, a.name from Book b join fetch b.authors a order by a.id";
		scope.inTransaction( session -> {
			// each element of the fetched collection is a distinct result when it is selected
			assertThat( session.createSelectionQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[1] )
					.containsExactly( authorNames() );
			try ( var stream = session.createSelectionQuery( hql, Object[].class ).getResultStream() ) {
				assertThat( stream.toList() )
						.extracting( row -> row[1] )
						.containsExactly( authorNames() );
			}
			// and likewise each element of an implicitly joined collection
			assertThat( session.createSelectionQuery(
					"select b, element(b.authors).name" + FETCH + ORDER, Object[].class )
					.getResultList() )
					.extracting( row -> row[1] )
					.contains( authorNames() );
			// and each element to which a subquery refers
			assertThat( session.createSelectionQuery(
					"select b, (select k.id from Cover k where k.id = a.id)"
							+ " from Book b join fetch b.authors a where b.id = 1 order by a.id",
					Object[].class )
					.getResultList() )
					.extracting( row -> row[1] )
					.containsExactly( 1, 2 );
		} );
	}

	@Test
	void collectionSize(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertBooks(
				session.createSelectionQuery( "select b, size(b.authors)" + FETCH + ORDER, Object[].class )
						.getResultList(),
				row -> {
					assertThat( row[1] ).isEqualTo( ( (Book) row[0] ).authors.size() );
					return (Book) row[0];
				},
				1, 2, 3, 4
		) );
	}

	private static Object[] authorNames() {
		final var names = new Object[8];
		for ( int i = 0; i < names.length; i++ ) {
			names[i] = "Author " + ( i + 1 );
		}
		return names;
	}

	private static <T> void assertBooks(List<T> results, Function<T, Book> book, Integer... ids) {
		assertThat( results ).extracting( result -> book.apply( result ).id ).containsExactly( ids );
		for ( var result : results ) {
			final var authors = book.apply( result ).authors;
			assertThat( Hibernate.isInitialized( authors ) ).isTrue();
			assertThat( authors ).hasSize( List.of( 2, 3, 1, 2 ).get( book.apply( result ).id - 1 ) );
		}
	}

	public record BookView(Book book, String title) {
	}

	@Entity(name = "Book")
	public static class Book {
		@Id
		Integer id;
		String title;
		@ManyToOne(fetch = FetchType.LAZY)
		Publisher publisher;
		@OneToMany(mappedBy = "book")
		Set<Author> authors = new HashSet<>();

		Book() {
		}

		Book(Integer id, String title) {
			this.id = id;
			this.title = title;
		}
	}

	@Entity(name = "Publisher")
	public static class Publisher {
		@Id
		Integer id;
		String name;

		Publisher() {
		}

		Publisher(Integer id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Cover")
	public static class Cover {
		@Id
		Integer id;
		@OneToOne
		Book book;

		Cover() {
		}

		Cover(Integer id, Book book) {
			this.id = id;
			this.book = book;
		}
	}

	@Entity(name = "Author")
	public static class Author {
		@Id
		Integer id;
		String name;
		@ManyToOne
		Book book;

		Author() {
		}

		Author(Integer id, String name, Book book) {
			this.id = id;
			this.name = name;
			this.book = book;
		}
	}
}
