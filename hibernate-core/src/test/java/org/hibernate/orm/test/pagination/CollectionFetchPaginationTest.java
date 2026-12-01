package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.HibernateException;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.jpa.HibernateHints;

import org.hibernate.testing.jdbc.CollectingStatementObserver;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
}, xmlMappings = "org/hibernate/orm/test/entitymode/map/basic/ProductLine.orm.xml")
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
			for ( int i = 0; i < 2; i++ ) {
				var productLine = new HashMap<String, Object>();
				productLine.put( "description", "Line " + i );
				var models = new ArrayList<Map<String, Object>>();
				productLine.put( "models", models );
				for ( int j = 0; j < 3; j++ ) {
					var model = new HashMap<String, Object>();
					model.put( "name", "Model " + i + "/" + j );
					model.put( "description", "Description " + j );
					model.put( "productLine", productLine );
					models.add( model );
				}
				s.persist( "ProductLine", productLine );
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
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void dynamicMapSelectionWithCollectionFetch(boolean stream, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var query = session.createQuery(
					"from ProductLine pl join fetch pl.models order by pl.description",
					Map.class
			).setMaxResults( 1 );
			var sql = scope.getCollectingStatementObserver();
			for ( int first = 0; first < 2; first++ ) {
				session.clear();
				sql.clear();
				query.setFirstResult( first );
				try ( var results = stream ? query.getResultStream() : query.getResultList().stream() ) {
					var lines = results.toList();
					assertEquals( 1, lines.size() );
					assertEquals( "Line " + first, lines.get( 0 ).get( "description" ) );
					var models = (List<?>) lines.get( 0 ).get( "models" );
					assertTrue( Hibernate.isInitialized( models ) );
					assertEquals( 3, models.size() );
				}
				assertEquals( 1, sql.getSqlQueries().size() );
				assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
			}
		} );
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
	 * Tuple results retain duplicates, so pagination must count result rows
	 * while still initializing the complete fetched collections.
	 */
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void fetchJoinWithMultipleRoots(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisher(Book book, Publisher publisher) {}

			final List<BookPublisher> rows = s.createSelectionQuery(
					"select b, p from Book b left join fetch b.authors, Publisher p "
							+ "where b.publisher = p order by b.isbn",
					BookPublisher.class
			).setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ).setMaxResults( 2 ).list();

			assertEquals( 2, rows.size() );
			assertEquals( "isbn-0", rows.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-0", rows.get( 1 ).book().getIsbn() );
			assertEquals( "Acme", rows.get( 0 ).publisher().getName() );
			assertEquals( "Acme", rows.get( 1 ).publisher().getName() );

			for ( var row : rows ) {
				assertEquals( 3, row.book().getAuthors().size() );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
			assertFalse( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void fetchJoinWithMultipleRootsAndPositionalOrderBy(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisherName(Book book, String publisherName) {}

			final List<BookPublisherName> rows = s.createSelectionQuery(
							"select b, p.name from Book b left join fetch b.authors, Publisher p "
							+ "where b.publisher = p order by 2, b.isbn",
							BookPublisherName.class
					).setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ).setMaxResults( 2 ).list();

			assertEquals( 2, rows.size() );
			assertEquals( "isbn-0", rows.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-0", rows.get( 1 ).book().getIsbn() );
			assertEquals( "Acme", rows.get( 0 ).publisherName() );
			assertEquals( "Acme", rows.get( 1 ).publisherName() );

			for ( var row : rows ) {
				assertEquals( 3, row.book().getAuthors().size() );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
			assertFalse( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void fetchJoinWithMultipleRootsAndPositionalExpressionOrderBy(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisherName(Book book, String publisherName) {}

			final List<BookPublisherName> rows = s.createSelectionQuery(
							"select b, lower(p.name) from Book b left join fetch b.authors, Publisher p "
							+ "where b.publisher = p order by 2, b.isbn",
							BookPublisherName.class
					).setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ).setMaxResults( 2 ).list();

			assertEquals( 2, rows.size() );
			assertEquals( "isbn-0", rows.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-0", rows.get( 1 ).book().getIsbn() );
			assertEquals( "acme", rows.get( 0 ).publisherName() );
			assertEquals( "acme", rows.get( 1 ).publisherName() );

			for ( var row : rows ) {
				assertEquals( 3, row.book().getAuthors().size() );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
			assertFalse( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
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
	 * Selecting both joined entities produces tuple rows, including duplicates.
	 * The limit applies to those rows after the collections are initialized.
	 */
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void nonFetchJoinPlusFetchJoin2(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( s -> {
			sql.clear();

			record BookPublisher(Book book, Publisher publisher) {}

			final List<BookPublisher> books = s.createSelectionQuery(
					"select b, p from Book b join b.publisher p left join fetch b.authors "
					+ "where p.name = 'Acme' order by b.isbn",
					BookPublisher.class
			).setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ).setMaxResults( 2 ).list();

			assertEquals( 2, books.size() );
			assertEquals( "isbn-0", books.get( 0 ).book().getIsbn() );
			assertEquals( "isbn-0", books.get( 1 ).book().getIsbn() );
			assertEquals( "Acme", books.get( 0 ).publisher().getName() );
			assertEquals( "Acme", books.get( 1 ).publisher().getName() );

			for ( var row : books ) {
				assertEquals( 3, row.book().getAuthors().size() );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
			assertFalse( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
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
