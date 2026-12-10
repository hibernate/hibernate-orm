package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Nulls;

import org.hibernate.Hibernate;
import org.hibernate.HibernateException;
import org.hibernate.ScrollMode;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.jpa.SpecHints;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.SortDirection;

import org.hibernate.testing.jdbc.CollectingStatementObserver;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pagination of a fetch join over a many-valued association must apply the
 * limit/offset to the parent entities (not to the cartesian product of SQL
 * rows). The intended strategy is to push the limit into a derived table
 * containing only the root, and place the fetch joins outside it, e.g.:
 * <pre>
 * select ... from (select * from Book b ... limit ?,?) b_
 *                 left join Author a_ on a_.book_isbn = b_.isbn
 * </pre>
 * The previous behaviour of fetching every row and slicing the parent list
 * in memory must no longer fire — verified here with
 * {@link QuerySettings#FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH} switched on,
 * which throws when the in-memory fallback would otherwise be applied.
 */
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationTest.Book.class,
		CollectionFetchPaginationTest.Author.class,
		CollectionFetchPaginationTest.Publisher.class
})
@ServiceRegistry(settings = @Setting(
		name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH,
		value = "true"
))
@SessionFactory(useCollectingStatementObserver = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
public class CollectionFetchPaginationTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final Publisher acme = new Publisher( 1L, "Acme" );
			final Publisher zenith = new Publisher( 2L, "Zenith" );
			s.persist( acme );
			s.persist( zenith );
			for ( int i = 0; i < 5; i++ ) {
				final Book b = new Book( "isbn-" + i, "Book " + i );
				b.setPublisher( i % 2 == 0 ? acme : zenith );
				for ( int j = 0; j < 3; j++ ) {
					b.addAuthor( new Author( i * 10L + j, "Author " + i + "/" + j ) );
				}
				s.persist( b );
			}
			// Two extra books with no authors — used by innerFetchJoin* tests to
			// verify that 'inner join fetch' filters them out even after pagination
			// is pushed into the derived table.
			s.persist( new Book( "no-authors-1", "Lonely 1" ) );
			s.persist( new Book( "no-authors-2", "Lonely 2" ) );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@CsvSource({ "false,false", "false,true", "true,false", "true,true" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21409")
	void cachedPlanWithChangingPagination(boolean stream, boolean hqlPagination, SessionFactoryScope scope) {
		final var sql = scope.getCollectingStatementObserver();
		final Integer[][] pages = {
				{ null, null },
				{ null, 2 },
				{ 2, null },
				{ 1, 2 },
				{ null, 3 },
				{ null, null }
		};
		scope.inTransaction( session -> {
			for ( var page : pages ) {
				session.clear();
				sql.clear();
				final var query = session.createSelectionQuery(
						"from Book b left join fetch b.authors order by b.isbn"
								+ (hqlPagination ? " limit :max offset :first" : ""),
						Book.class
				);
				if ( hqlPagination ) {
					query.setParameter( "first", 3 ).setParameter( "max", 1 );
				}
				final boolean apiPagination = page[0] != null || page[1] != null;
				if ( page[0] != null ) {
					query.setFirstResult( page[0] );
				}
				if ( page[1] != null ) {
					query.setMaxResults( page[1] );
				}
				try ( var results = stream ? query.getResultStream() : query.getResultList().stream() ) {
					final var books = results.toList();
					final int first;
					final int count;
					if ( hqlPagination && !apiPagination ) {
						first = 3;
						count = 1;
					}
					else {
						first = page[0] == null ? 0 : page[0];
						count = page[1] == null ? 7 - first : page[1];
					}
					assertEquals( count, books.size() );
					for ( int i = 0; i < books.size(); i++ ) {
						final var book = books.get( i );
						final int index = first + i;
						assertEquals( index < 5 ? "isbn-" + index : "no-authors-" + (index - 4), book.getIsbn() );
						assertTrue( Hibernate.isInitialized( book.getAuthors() ) );
						assertEquals( index < 5 ? 3 : 0, book.getAuthors().size() );
					}
				}
				assertEquals( 1, sql.getSqlQueries().size() );
				if ( apiPagination || hqlPagination ) {
					assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
				}
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSubqueryInSelect.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21409")
	void subqueryProjectionPaginatesWithFailureSettingEnabled(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var sql = scope.getCollectingStatementObserver();
			sql.clear();
			final var query = session.createSelectionQuery(
					"select b, (select count(*) from Author a where a.book = b)"
							+ " from Book b left join fetch b.authors order by b.isbn",
					Object[].class
			).setFirstResult( 1 ).setMaxResults( 2 );
			for ( boolean stream : new boolean[] { false, true } ) {
				session.clear();
				sql.clear();
				try ( var results = stream ? query.getResultStream() : query.getResultList().stream() ) {
					var rows = results.toList();
					assertEquals( 2, rows.size() );
					for ( int i = 0; i < rows.size(); i++ ) {
						var book = (Book) rows.get( i )[0];
						assertEquals( "isbn-" + (i + 1), book.getIsbn() );
						assertEquals( 3L, rows.get( i )[1] );
						assertTrue( Hibernate.isInitialized( book.getAuthors() ) );
						assertEquals( 3, book.getAuthors().size() );
					}
				}
				assertEquals( 1, sql.getSqlQueries().size() );
				assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
			}
		} );
	}

	@Test
	void fetchJoinWithMaxResults(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.authors order by b.isbn",
					Book.class
			).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			assertEquals( 3, books.get( 0 ).getAuthors().size() );
			assertEquals( 3, books.get( 1 ).getAuthors().size() );

			assertEquals( 1, sql.getSqlQueries().size() );
			// limit must be inside a derived table, not on the outer fetch join
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void implicitRootSelectionWithCollectionFetch(boolean stream, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var criteria = builder.createQuery( Book.class );
			var root = criteria.from( Book.class );
			root.fetch( "authors" );
			criteria.orderBy( builder.asc( root.get( "isbn" ) ) );
			var query = session.createSelectionQuery( criteria ).setMaxResults( 1 );
			var sql = scope.getCollectingStatementObserver();
			for ( int first = 0; first < 2; first++ ) {
				session.clear();
				sql.clear();
				query.setFirstResult( first );
				try ( var results = stream ? query.getResultStream() : query.getResultList().stream() ) {
					var books = results.toList();
					assertEquals( 1, books.size() );
					assertEquals( "isbn-" + first, books.get( 0 ).getIsbn() );
					assertTrue( Hibernate.isInitialized( books.get( 0 ).getAuthors() ) );
					assertEquals( 3, books.get( 0 ).getAuthors().size() );
				}
				assertEquals( 1, sql.getSqlQueries().size() );
				assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
			}
		} );
	}

	@ParameterizedTest
	@ValueSource(classes = { Object[].class, Tuple.class })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void wrappedFetchPaginationMatchesList(Class<?> resultType, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery(
					"select b from Book b join fetch b.authors order by b.isbn",
					resultType
			);
			var sql = scope.getCollectingStatementObserver();
			for ( int first : new int[] { 0, 1 } ) {
				for ( int max : new int[] { 1, 2 } ) {
					query.setFirstResult( first ).setMaxResults( max );
					session.clear();
					sql.clear();
					assertWrappedBooks( query.getResultList(), first, max );
					assertEquals( 1, sql.getSqlQueries().size() );
					var listSql = sql.getSqlQueries().get( 0 );
					assertTrue( listSql.toLowerCase().contains( "from (select" ) );
					session.clear();
					sql.clear();
					try ( var stream = query.getResultStream() ) {
						assertWrappedBooks( stream.toList(), first, max );
					}
					assertEquals( List.of( listSql ), sql.getSqlQueries() );
				}
			}
		} );
	}

	private static void assertWrappedBooks(List<?> rows, int first, int max) {
		assertEquals( max, rows.size() );
		for ( int i = 0; i < rows.size(); i++ ) {
			var row = rows.get( i );
			var book = (Book) (row instanceof Tuple tuple ? tuple.get( 0 ) : ((Object[]) row)[0]);
			assertEquals( "isbn-" + (first + i), book.getIsbn() );
			assertTrue( Hibernate.isInitialized( book.getAuthors() ) );
			assertEquals( 3, book.getAuthors().size() );
		}
	}

	@Test
	void fetchJoinWithInMemoryLimitHint(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.authors order by b.isbn",
					Book.class
			)
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true )
					.setMaxResults( 2 )
					.list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			assertEquals( 3, books.get( 0 ).getAuthors().size() );
			assertEquals( 3, books.get( 1 ).getAuthors().size() );

			assertEquals( 1, sql.getSqlQueries().size() );
			assertFalse( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	void fetchJoinWithInMemoryLimitHintAsScroll(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = new ArrayList<>();
			try ( var scroll = s.createSelectionQuery(
					"from Book b left join fetch b.authors order by b.isbn",
					Book.class
			)
					.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true )
					.setFirstResult( 1 )
					.setMaxResults( 2 )
					.scroll( ScrollMode.FORWARD_ONLY ) ) {
				while ( scroll.next() ) {
					books.add( scroll.get() );
				}
			}

			assertEquals( 2, books.size() );
			assertEquals( "isbn-1", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-2", books.get( 1 ).getIsbn() );
			assertEquals( 3, books.get( 0 ).getAuthors().size() );
			assertEquals( 3, books.get( 1 ).getAuthors().size() );

			assertEquals( 1, sql.getSqlQueries().size() );
			assertFalse( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	void fetchJoinWithExplicitLimitClause(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.authors order by b.isbn limit 2",
					Book.class
			).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			assertEquals( 3, books.get( 0 ).getAuthors().size() );
			assertEquals( 3, books.get( 1 ).getAuthors().size() );

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21372")
	void fetchJoinWithQueryOptionsReplacingLimitClause(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			// just as without the fetch join, a limit set via the query options
			// replaces the offset and limit written in the query
			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.authors order by b.isbn limit 1 offset 3",
					Book.class
			).setFirstResult( 1 ).setMaxResults( 2 ).list();

			assertEquals( List.of( "isbn-1", "isbn-2" ), books.stream().map( Book::getIsbn ).toList() );
			assertEquals( 3, books.get( 0 ).getAuthors().size() );
			assertEquals( 3, books.get( 1 ).getAuthors().size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21372")
	void fetchJoinWithPositionalEntityOrderBy(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = s.createSelectionQuery(
					"select b from Book b join fetch b.authors order by 1 desc",
					Book.class
			).setFirstResult( 1 ).setMaxResults( 2 ).list();

			// the derived table must be ordered before it is limited
			assertEquals( List.of( "isbn-3", "isbn-2" ), books.stream().map( Book::getIsbn ).toList() );
			assertEquals( 3, books.get( 0 ).getAuthors().size() );
			assertEquals( 3, books.get( 1 ).getAuthors().size() );

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	void entityGraphWithCollectionFetchAndMaxResults(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final var graph = s.createEntityGraph( Book.class );
			graph.addAttributeNode( "authors" );

			final List<Book> books = s.createSelectionQuery(
					"from Book b where b.isbn like 'isbn-%' order by b.isbn",
					Book.class
			).setEntityGraph( graph, GraphSemantic.FETCH )
					.setMaxResults( 2 )
					.list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			for ( Book b : books ) {
				assertEquals( 3, b.getAuthors().size() );
			}

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	void fetchJoinWithFirstAndMaxResults(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.authors order by b.isbn",
					Book.class
			).setFirstResult( 1 ).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-1", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-2", books.get( 1 ).getIsbn() );
			assertEquals( 3, books.get( 0 ).getAuthors().size() );
			assertEquals( 3, books.get( 1 ).getAuthors().size() );
		} );
	}

	@Test
	void fetchJoinWithMaxResultsAndRootPredicate(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.authors where b.isbn like 'isbn-%' order by b.isbn",
					Book.class
			).setMaxResults( 3 ).list();

			assertEquals( 3, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-2", books.get( 2 ).getIsbn() );
			for ( Book b : books ) {
				assertEquals( 3, b.getAuthors().size() );
			}
		} );
	}

	/**
	 * {@code inner join fetch} acts as a parent-row filter: only books that have
	 * at least one author should appear. After the fetch join moves to the outer,
	 * the rewrite preserves that filter by adding an {@code EXISTS} subquery to
	 * the inner — otherwise the inner pagination could pick up books with no
	 * authors and the outer inner-join would silently drop them, leaving fewer
	 * than {@code maxResults} rows in the result.
	 */
	@Test
	void innerFetchJoinWithMaxResults(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			// "no-authors-1" and "no-authors-2" come first when ordered by isbn —
			// without the EXISTS filter in the inner, they'd be picked up by the
			// inner LIMIT and the outer inner-join would drop them, leaving 0
			// results. With the filter, the inner skips them and we get isbn-0/1.
			final List<Book> books = s.createSelectionQuery(
					"from Book b inner join fetch b.authors order by b.isbn",
					Book.class
			).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			for ( Book b : books ) {
				assertEquals( 3, b.getAuthors().size() );
			}

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
			// The inner derived table carries an EXISTS predicate to mirror the
			// inner-join filter that's now sitting on the outer.
			assertTrue( generated.contains( "exists" ) );
		} );
	}

	/**
	 * Pagination ordered by a column on a fetched {@code @ManyToOne} target. The
	 * fetched singular join must stay inside the inner derived table so the
	 * inner ORDER BY can drive page membership — moving the join to the outer
	 * would force the inner to ORDER BY only the root and silently change which
	 * rows fall in each page.
	 */
	@Test
	void pageOrderedByFetchedSingularAttribute(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			// Acme = {isbn-0, isbn-2, isbn-4}, Zenith = {isbn-1, isbn-3}.
			// Ordered by publisher name then isbn: Acme/0, Acme/2, Acme/4, Zenith/1, Zenith/3.
			// First page (max=2): Acme/0, Acme/2.
			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.publisher p left join fetch b.authors "
							+ "where b.isbn like 'isbn-%' order by p.name, b.isbn",
					Book.class
			).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-2", books.get( 1 ).getIsbn() );
			assertEquals( "Acme", books.get( 0 ).getPublisher().getName() );
			assertEquals( "Acme", books.get( 1 ).getPublisher().getName() );
		} );
	}

	/**
	 * {@code getResultStream} bypasses {@code doList} entirely, going through
	 * {@code scroll} instead. The SQL-level pushdown still applies (the converter
	 * does that before execution), so streaming N parents must yield exactly the
	 * first N distinct parents with their full collections — not the cartesian
	 * product of every parent and every child.
	 */
	@Test
	void fetchJoinWithMaxResultsAsStream(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books;
			try ( var stream = s.createSelectionQuery(
					"from Book b left join fetch b.authors where b.isbn like 'isbn-%' "
							+ "order by b.isbn",
					Book.class
			).setMaxResults( 2 ).getResultStream() ) {
				books = stream.distinct().toList();
			}

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			for ( Book b : books ) {
				assertEquals( 3, b.getAuthors().size() );
			}

			// limit must be inside a derived table — otherwise the stream would
			// pull every cartesian row before the LIMIT applied
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void fetchJoinWithCollectionOrderMaxResultsAsStreamMaterializes(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();
			var query = s.createSelectionQuery(
					"from Book b left join fetch b.authors a where b.isbn like 'isbn-%' "
							+ "order by a.name desc, b.title",
					Book.class
			).setMaxResults( 2 );
			// The fallback honors the same explicit pagination policy as list execution.
			assertThrows( HibernateException.class, query::getResultList );
			assertThrows( HibernateException.class, query::getResultStream );
			try ( var stream = query.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ).getResultStream() ) {
				var books = stream.toList();
				assertEquals( 2, books.size() );
				assertEquals( "isbn-4", books.get( 0 ).getIsbn() );
				assertEquals( "isbn-3", books.get( 1 ).getIsbn() );
				for ( var book : books ) {
					assertEquals( 3, book.getAuthors().size() );
				}
			}
			assertEquals( 1, sql.getSqlQueries().size() );
		} );
	}

	/**
	 * {@code select distinct b} together with a fetch + limit. {@code usesDistinct}
	 * sets {@code needsDistinct=true} via a different path than the implicit
	 * "limit + collection fetch" needs-dedup path; this test makes sure the
	 * rewrite still produces N distinct parents.
	 */
	@Test
	void selectDistinctWithFetchAndLimit(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = s.createSelectionQuery(
					"select distinct b from Book b left join fetch b.authors order by b.isbn",
					Book.class
			).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			for ( Book b : books ) {
				assertEquals( 3, b.getAuthors().size() );
			}

			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	/**
	 * A plural fetch alongside a singular {@code @ManyToOne} fetch. Only the
	 * plural fetch moves to the outer query; the fetched publisher stays in the
	 * inner derived table so its columns can still participate in pagination
	 * ordering, and those columns are absorbed into the derived table for the
	 * outer SELECT to reach.
	 */
	@Test
	void fetchJoinWithSingularFetchToo(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = s.createSelectionQuery(
					"from Book b left join fetch b.publisher left join fetch b.authors order by b.isbn",
					Book.class
			).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-1", books.get( 1 ).getIsbn() );
			for ( Book b : books ) {
				assertEquals( 3, b.getAuthors().size() );
				assertNotNull( b.getPublisher() );
				assertEquals(
						b == books.get( 0 ) ? "Acme" : "Zenith",
						b.getPublisher().getName()
				);
			}

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
			// publisher stays in the inner derived table; author moves to the outer
			assertTrue( generated.contains( "publisher" ) );
			assertTrue( generated.contains( "author" ) );
		} );
	}

	/**
	 * Two root entities, paginated. Both roots end up in the inner derived
	 * table; {@code Publisher}'s columns are absorbed (renamed in the column
	 * list) and the outer's references to {@code p1_0.*} are rewritten to use
	 * the derived table.
	 */
	@Test
	void fetchJoinWithMultipleRoots(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisher(Book book, Publisher publisher) {}

			final List<BookPublisher> rows = s.createSelectionQuery(
					"select b, p from Book b left join fetch b.authors, Publisher p "
							+ "where b.publisher = p order by b.isbn",
					BookPublisher.class
			).setMaxResults( 2 ).list()
					.stream().distinct().toList();

			assertEquals( 2, rows.size() );
			assertEquals( "isbn-0", rows.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-1", rows.get( 1 ).book().getIsbn() );
			assertEquals( "Acme", rows.get( 0 ).publisher().getName() );
			assertEquals( "Zenith", rows.get( 1 ).publisher().getName() );

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
		} );
	}

	@Test
	void fetchJoinWithMultipleRootsAndPositionalOrderBy(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisherName(Book book, String publisherName) {}

			final List<BookPublisherName> rows = s.createSelectionQuery(
							"select b, p.name from Book b left join fetch b.authors, Publisher p "
							+ "where b.publisher = p order by 2, b.isbn",
							BookPublisherName.class
					).setMaxResults( 2 ).list()
					.stream().distinct().toList();

			assertEquals( 2, rows.size() );
			assertEquals( "isbn-0", rows.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-2", rows.get( 1 ).book().getIsbn() );
			assertEquals( "Acme", rows.get( 0 ).publisherName() );
			assertEquals( "Acme", rows.get( 1 ).publisherName() );

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
		} );
	}

	@Test
	void fetchJoinWithMultipleRootsAndPositionalExpressionOrderBy(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisherName(Book book, String publisherName) {}

			final List<BookPublisherName> rows = s.createSelectionQuery(
							"select b, lower(p.name) from Book b left join fetch b.authors, Publisher p "
							+ "where b.publisher = p order by 2, b.isbn",
							BookPublisherName.class
					).setMaxResults( 2 ).list()
					.stream().distinct().toList();

			assertEquals( 2, rows.size() );
			assertEquals( "isbn-0", rows.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-2", rows.get( 1 ).book().getIsbn() );
			assertEquals( "acme", rows.get( 0 ).publisherName() );
			assertEquals( "acme", rows.get( 1 ).publisherName() );

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
		} );
	}

	/**
	 * Non-fetch association join {@code join b.publisher p} alongside a plural
	 * fetch. The publisher is only used as a filter (not loaded), so it stays
	 * inside the inner derived table while the authors fetch moves to the outer.
	 */
	@Test
	void nonFetchJoinPlusFetchJoin(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Book> books = s.createSelectionQuery(
					"from Book b join b.publisher p left join fetch b.authors "
							+ "where p.name = 'Acme' order by b.isbn",
					Book.class
			).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).getIsbn() );
			assertEquals( "isbn-2", books.get( 1 ).getIsbn() );
			for ( Book b : books ) {
				assertEquals( 3, b.getAuthors().size() );
			}

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
			// The non-fetch publisher join must remain inside the derived table —
			// the outer query refers to it only via the WHERE predicate which moved
			// down to the inner.
			final int derivedClose = generated.indexOf( ')' );
			final String inner = generated.substring( 0, derivedClose );
			final String outer = generated.substring( derivedClose );
			assertTrue( inner.contains( "publisher" ) );
			assertTrue( outer.contains( "author" ) );
		} );
	}

	/**
	 * Non-fetch association join {@code join b.publisher p} alongside a plural
	 * fetch. The publisher is only used as a filter (not loaded), so it stays
	 * inside the inner derived table while the authors fetch moves to the outer.
	 */
	@Test
	void nonFetchJoinPlusFetchJoin2(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisher(Book book, Publisher publisher) {}

			final List<BookPublisher> books = s.createSelectionQuery(
					"select b, p from Book b join b.publisher p left join fetch b.authors "
					+ "where p.name = 'Acme' order by b.isbn",
					BookPublisher.class
			).setMaxResults( 2 ).list()
					.stream().distinct().toList();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-2", books.get( 1 ).book().getIsbn() );
			for ( var b : books ) {
				assertEquals( 3, b.book().getAuthors().size() );
			}
			assertEquals( "Acme", books.get( 0 ).publisher().getName() );
			assertEquals( "Acme", books.get( 1 ).publisher().getName() );

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
			// The non-fetch publisher join must remain inside the derived table —
			// the outer query refers to it only via the WHERE predicate which moved
			// down to the inner.
			final int derivedClose = generated.indexOf( ')' );
			final String inner = generated.substring( 0, derivedClose );
			final String outer = generated.substring( derivedClose );
			assertTrue( inner.contains( "publisher" ) );
			assertTrue( outer.contains( "author" ) );
		} );
	}

	/**
	 * A subquery in the select list has a table of its own, which is not a table
	 * of the query, and so the subquery is evaluated in the derived table, which
	 * exposes its value to the outer query.
	 */
	@ParameterizedTest
	@ValueSource(strings = {
			"(select count(*) from Author a where a.book = b)",
			"size(b.authors)",
			"1 + (select count(*) from Author a where a.book = b) - 1"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21408")
	void fetchJoinWithSubqueryInSelectList(String authorCount, SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final List<Object[]> rows = s.createSelectionQuery(
					"select b, " + authorCount + " from Book b left join fetch b.authors order by b.isbn",
					Object[].class
			).setFirstResult( 4 ).setMaxResults( 2 ).list();

			// the limit applies to the books, and not to the rows of the fetch join
			assertEquals(
					List.of( "isbn-4", "no-authors-1" ),
					rows.stream().map( row -> ( (Book) row[0] ).getIsbn() ).toList()
			);
			assertEquals( 3, ( (Book) rows.get( 0 )[0] ).getAuthors().size() );
			assertEquals( 3, ( (Number) rows.get( 0 )[1] ).intValue() );
			assertEquals( 0, ( (Book) rows.get( 1 )[0] ).getAuthors().size() );
			assertEquals( 0, ( (Number) rows.get( 1 )[1] ).intValue() );

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21408")
	void fetchJoinWithSubqueryInSelectListAndLimitClause(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			// the parameter of the subquery is bound before the parameter of the
			// restriction, since the subquery is evaluated in the derived table
			final List<Object[]> rows = s.createSelectionQuery(
					"select b, (select count(*) from Author a where a.book = b and a.name like :name) "
							+ "from Book b left join fetch b.authors "
							+ "where b.title like :title order by b.isbn offset 1 rows fetch first 2 rows only",
					Object[].class
			).setParameter( "name", "%/0" ).setParameter( "title", "Book %" ).list();

			assertEquals(
					List.of( "isbn-1", "isbn-2" ),
					rows.stream().map( row -> ( (Book) row[0] ).getIsbn() ).toList()
			);
			for ( var row : rows ) {
				assertEquals( 3, ( (Book) row[0] ).getAuthors().size() );
				assertEquals( 1L, row[1] );
			}

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	/**
	 * A subquery which refers to no column at all has nothing which the derived
	 * table might have to expose. But the select list of the outer query can't
	 * be rewritten when it holds a subquery, and so this subquery is evaluated
	 * in the derived table too.
	 */
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21408")
	void fetchJoinWithUncorrelatedSubqueryInSelectList(SessionFactoryScope scope) {
		final var sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final var rows = s.createSelectionQuery(
					"select b, (select count(*) from Author a) from Book b left join fetch b.authors order by b.isbn",
					Object[].class
			).setFirstResult( 4 ).setMaxResults( 2 ).list();

			assertEquals(
					List.of( "isbn-4", "no-authors-1" ),
					rows.stream().map( row -> ( (Book) row[0] ).getIsbn() ).toList()
			);
			assertEquals( 3, ( (Book) rows.get( 0 )[0] ).getAuthors().size() );
			assertEquals( 0, ( (Book) rows.get( 1 )[0] ).getAuthors().size() );
			for ( var row : rows ) {
				assertEquals( 15L, row[1] );
			}

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	/**
	 * An entity graph fetches the collection, and the query has no fetch join
	 * at all. Its limit still applies to the books, and the subquery in its
	 * select list is evaluated in the derived table.
	 */
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21408")
	void entityGraphWithSubqueryInSelectList(SessionFactoryScope scope) {
		final var sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final var graph = s.createEntityGraph( Book.class );
			graph.addAttributeNode( "authors" );

			final var rows = s.createSelectionQuery(
					"select b, (select count(*) from Author a where a.book = b) from Book b order by b.isbn",
					Object[].class
			).setHint( SpecHints.HINT_SPEC_FETCH_GRAPH, graph )
					.setFirstResult( 4 )
					.setMaxResults( 2 )
					.list();

			assertEquals(
					List.of( "isbn-4", "no-authors-1" ),
					rows.stream().map( row -> ( (Book) row[0] ).getIsbn() ).toList()
			);
			assertEquals( 3, ( (Book) rows.get( 0 )[0] ).getAuthors().size() );
			assertEquals( 3L, rows.get( 0 )[1] );
			assertEquals( 0, ( (Book) rows.get( 1 )[0] ).getAuthors().size() );
			assertEquals( 0L, rows.get( 1 )[1] );

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20942")
	void orderBySelectedExpressionIgnoringCase(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final var builder = s.getCriteriaBuilder();
			final var criteria = builder.createQuery( Object[].class );
			final var root = criteria.from( Book.class );
			root.fetch( "authors", JoinType.LEFT );
			final var title = root.<String>get( "title" );
			criteria.multiselect( title, root );
			// An ordering which ignores case is rendered from the selected
			// expression, and never as the position of the selection
			criteria.orderBy( builder.sort( title, SortDirection.DESCENDING, Nulls.NONE, true ) );
			final List<Object[]> rows = s.createSelectionQuery( criteria ).setMaxResults( 3 ).list();

			assertEquals( 3, rows.size() );
			assertEquals( "Lonely 2", rows.get( 0 )[0] );
			assertEquals( "Lonely 1", rows.get( 1 )[0] );
			assertEquals( "Book 4", rows.get( 2 )[0] );
			assertEquals( "isbn-4", ( (Book) rows.get( 2 )[1] ).getIsbn() );
			assertEquals( 3, ( (Book) rows.get( 2 )[1] ).getAuthors().size() );

			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	/**
	 * A row of a query whose from clause begins with a subquery, or with a CTE,
	 * is only identified by its number. The derived table which numbers the rows
	 * holds the query without its fetched collections, and so it also applies
	 * the limit, to the rows of the query, and not to the rows which the fetch
	 * adds. Here the query has a row for each author, with the book of the
	 * author, and all the authors of the book.
	 */
	@ParameterizedTest
	@ValueSource(strings = {
			"select s.authorId, b from (select a.id as authorId, a.book.isbn as isbn from Author a) s"
					+ " join Book b on b.isbn = s.isbn left join fetch b.authors order by s.authorId",
			"with ids as (select a.id as authorId, a.book.isbn as isbn from Author a)"
					+ " select s.authorId, b from ids s join Book b on b.isbn = s.isbn"
					+ " left join fetch b.authors order by s.authorId"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void fetchJoinAfterSubqueryOrCteWithFirstAndMaxResults(String hql, SessionFactoryScope scope) {
		final var sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final var rows = s.createSelectionQuery( hql, Object[].class )
					.setFirstResult( 2 )
					.setMaxResults( 3 )
					.list();

			assertAuthorRows( rows );
			assertEquals( 1, sql.getSqlQueries().size() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void fetchJoinAfterSubqueryWithLimitClause(SessionFactoryScope scope) {
		scope.inTransaction( s -> assertAuthorRows(
				s.createSelectionQuery( AUTHOR_ROWS + " offset 2 rows fetch first 3 rows only", Object[].class )
						.list()
		) );
	}

	/**
	 * A stream or a scroll applies a limit which the query does not as it reads
	 * the results, without complaint, so check that the limit changes the query.
	 */
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void fetchJoinAfterSubqueryWithFirstAndMaxResultsAsStreamOrScroll(boolean scroll, SessionFactoryScope scope) {
		final var sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			final var query = s.createSelectionQuery( AUTHOR_ROWS, Object[].class );
			sql.clear();
			assertEquals( 15, readAuthorRows( query, scroll ).size() );
			assertEquals( 1, sql.getSqlQueries().size() );
			final String unlimited = sql.getSqlQueries().get( 0 );

			s.clear();
			sql.clear();
			assertAuthorRows( readAuthorRows( query.setFirstResult( 2 ).setMaxResults( 3 ), scroll ) );
			assertEquals( 1, sql.getSqlQueries().size() );
			assertNotEquals( unlimited, sql.getSqlQueries().get( 0 ) );
		} );
	}

	private static List<Object[]> readAuthorRows(SelectionQuery<Object[]> query, boolean scroll) {
		if ( scroll ) {
			final List<Object[]> rows = new ArrayList<>();
			try ( var results = query.scroll( ScrollMode.FORWARD_ONLY ) ) {
				while ( results.next() ) {
					rows.add( results.get() );
				}
			}
			return rows;
		}
		else {
			try ( var stream = query.getResultStream() ) {
				return stream.toList();
			}
		}
	}

	/**
	 * The collection is fetched by an entity graph, and not by a fetch join.
	 */
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void entityGraphAfterSubqueryWithFirstAndMaxResults(SessionFactoryScope scope) {
		final var sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			final var graph = s.createEntityGraph( Book.class );
			graph.addAttributeNode( "authors" );

			final var books = s.createSelectionQuery(
					"select b from (select a.id as authorId, a.book.isbn as isbn from Author a) s"
							+ " join Book b on b.isbn = s.isbn order by s.authorId",
					Book.class
			).setEntityGraph( graph, GraphSemantic.FETCH )
					.setFirstResult( 2 )
					.setMaxResults( 3 )
					.list();

			assertEquals( List.of( "isbn-0", "isbn-1", "isbn-1" ), books.stream().map( Book::getIsbn ).toList() );
			for ( var book : books ) {
				assertTrue( Hibernate.isInitialized( book.getAuthors() ) );
				assertEquals( 3, book.getAuthors().size() );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
		} );
	}

	private static final String AUTHOR_ROWS =
			"select s.authorId, b from (select a.id as authorId, a.book.isbn as isbn from Author a) s"
					+ " join Book b on b.isbn = s.isbn left join fetch b.authors order by s.authorId";

	/// The third, fourth, and fifth of the rows of a query with a row for each author
	private static void assertAuthorRows(List<Object[]> rows) {
		assertEquals( List.of( 2L, 10L, 11L ), rows.stream().map( row -> row[0] ).toList() );
		assertEquals(
				List.of( "isbn-0", "isbn-1", "isbn-1" ),
				rows.stream().map( row -> ( (Book) row[1] ).getIsbn() ).toList()
		);
		for ( var row : rows ) {
			assertEquals( 3, ( (Book) row[1] ).getAuthors().size() );
		}
	}

	@Entity(name = "Book")
	public static class Book {
		@Id
		private String isbn;
		private String title;
		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "publisher_id")
		private Publisher publisher;
		@OneToMany(mappedBy = "book", cascade = CascadeType.ALL)
		private List<Author> authors = new ArrayList<>();

		public Book() {
		}

		public Book(String isbn, String title) {
			this.isbn = isbn;
			this.title = title;
		}

		@Override
		public String toString() {
			return isbn;
		}

		public String getIsbn() {
			return isbn;
		}

		public String getTitle() {
			return title;
		}

		public Publisher getPublisher() {
			return publisher;
		}

		public void setPublisher(Publisher publisher) {
			this.publisher = publisher;
		}

		public List<Author> getAuthors() {
			return authors;
		}

		public void addAuthor(Author a) {
			authors.add( a );
			a.setBook( this );
		}
	}

	@Entity(name = "Publisher")
	public static class Publisher {
		@Id
		private Long id;
		private String name;

		@Override
		public String toString() {
			return name;
		}

		public Publisher() {
		}

		public Publisher(Long id, String name) {
			this.id = id;
			this.name = name;
		}

		public Long getId() {
			return id;
		}

		public String getName() {
			return name;
		}
	}

	@Entity(name = "Author")
	public static class Author {
		@Id
		private Long id;
		private String name;
		@ManyToOne
		@JoinColumn(name = "book_isbn")
		private Book book;

		@Override
		public String toString() {
			return name;
		}

		public Author() {
		}

		public Author(Long id, String name) {
			this.id = id;
			this.name = name;
		}

		public Long getId() {
			return id;
		}

		public String getName() {
			return name;
		}

		public Book getBook() {
			return book;
		}

		public void setBook(Book b) {
			this.book = b;
		}
	}
}
