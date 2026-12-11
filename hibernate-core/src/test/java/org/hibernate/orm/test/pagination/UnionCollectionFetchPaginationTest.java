package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfile.FetchOverride;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.SetOperator;

import org.hibernate.testing.orm.junit.DialectFeatureCheck;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pagination of a set operation whose operands fetch a collection. The limit
 * applies once, to the owners returned by the whole query, and every owner
 * comes with its complete collection, for a list and for a stream alike. It
 * is applied by the database, in a derived table over the set operation of
 * the owners, unless pagination in memory is requested.
 * <p>
 * The operands need not fetch the collection with the same type of join. An
 * inner join only discards the owners of its own operand. The collection may
 * also be fetched by an entity graph or a fetch profile.
 */
@DomainModel(annotatedClasses = {
		UnionCollectionFetchPaginationTest.Author.class,
		UnionCollectionFetchPaginationTest.Book.class,
		UnionCollectionFetchPaginationTest.Review.class
})
@SessionFactory(useCollectingStatementInspector = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
@Jira("https://hibernate.atlassian.net/browse/HHH-21372")
public class UnionCollectionFetchPaginationTest {

	// authors 1 and 2 in the first operand, 2, 3 and 4 in the second
	private static final String UNION =
			"(select a from Author a join fetch a.books where a.id <= 2"
					+ " union select a from Author a join fetch a.books where a.id >= 2)"
					+ " order by 1";

	// authors 1 and 2 in the first operand, 3 and 4 in the second
	private static final String UNION_ALL =
			"(select a from Author a join fetch a.books where a.id <= 2"
					+ " union all select a from Author a join fetch a.books where a.id >= 3)"
					+ " order by 1";

	// author 1 in the first operand, 2 in the second, 3 and 4 in the third
	private static final String THREE_OPERANDS =
			"(select a from Author a join fetch a.books where a.id <= 1"
					+ " union select a from Author a join fetch a.books where a.id = 2"
					+ " union select a from Author a join fetch a.books where a.id >= 3)"
					+ " order by 1";

	// authors 2, 3 and 4 belong to both the union and the last operand
	private static final String NESTED =
			"((select a from Author a join fetch a.books where a.id <= 2"
					+ " union select a from Author a join fetch a.books where a.id >= 2)"
					+ " intersect select a from Author a join fetch a.books where a.id >= 2)"
					+ " order by 1";

	// author 5, who has no books, only belongs to the operand with the left join
	private static final String INNER_AND_LEFT =
			"(select a from Author a join fetch a.books where a.id <= 2"
					+ " union select a from Author a left join fetch a.books where a.id >= 4)"
					+ " order by 1";

	private static final String LEFT_AND_INNER =
			"(select a from Author a left join fetch a.books where a.id >= 4"
					+ " union select a from Author a join fetch a.books where a.id <= 2)"
					+ " order by 1";

	// author 5 only belongs to the operand with the inner join, which discards an author with no books
	private static final String INNER_DISCARDING_AND_LEFT =
			"(select a from Author a join fetch a.books where a.id >= 4"
					+ " union select a from Author a left join fetch a.books where a.id <= 2)"
					+ " order by 1";

	private static final String LEFT_AND_INNER_DISCARDING =
			"(select a from Author a left join fetch a.books where a.id <= 2"
					+ " union select a from Author a join fetch a.books where a.id >= 4)"
					+ " order by 1";

	// only the books of authors 1 and 2 have a review
	private static final String NESTED_INNER_AND_LEFT =
			"(select a from Author a join fetch a.books b join fetch b.reviews where a.id <= 2"
					+ " union select a from Author a left join fetch a.books b left join fetch b.reviews where a.id >= 4)"
					+ " order by 1";

	private static final String NESTED_LEFT_FETCH =
			"(select a from Author a join fetch a.books b left join fetch b.reviews where a.id <= 2"
					+ " union select a from Author a left join fetch a.books b left join fetch b.reviews where a.id >= 4)"
					+ " order by 1";

	// authors 1 and 2 in the first operand, 2, 3, 4 and 5 in the second, without a fetch join
	private static final String UNION_WITHOUT_FETCH =
			"(select a from Author a where a.id <= 2"
					+ " union select a from Author a where a.id >= 2)"
					+ " order by 1";

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 5; id++ ) {
				final var author = new Author( id, "Author " + id );
				session.persist( author );
				for ( int number = 1; number <= bookCount( id ); number++ ) {
					final var book = new Book( id * 10 + number, author );
					session.persist( book );
					if ( id <= 2 ) {
						session.persist( new Review( book.id, book ) );
					}
				}
			}
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static int bookCount(int authorId) {
		return authorId == 5 ? 0 : authorId % 3 + 1;
	}

	@Test
	void unpaginated(SessionFactoryScope scope) {
		assertAuthors( scope, UNION, query -> query, 1, 2, 3, 4 );
		assertAuthors( scope, UNION_ALL, query -> query, 1, 2, 3, 4 );
	}

	@Test
	void offset(SessionFactoryScope scope) {
		assertAuthors( scope, UNION, query -> query.setFirstResult( 1 ), 2, 3, 4 );
		assertAuthors( scope, UNION_ALL, query -> query.setFirstResult( 1 ), 2, 3, 4 );
		assertAuthors( scope, UNION, query -> query.setFirstResult( 3 ), 4 );
		assertAuthors( scope, UNION_ALL, query -> query.setFirstResult( 4 ) );
	}

	@Test
	void offsetAndLimit(SessionFactoryScope scope) {
		assertAuthors( scope, UNION, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 3 );
		assertAuthors( scope, UNION_ALL, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 3 );
		assertAuthors( scope, UNION, query -> query.setFirstResult( 2 ).setMaxResults( 5 ), 3, 4 );
		assertAuthors( scope, UNION_ALL, query -> query.setFirstResult( 2 ).setMaxResults( 1 ), 3 );
	}

	@Test
	void limit(SessionFactoryScope scope) {
		assertAuthors( scope, UNION, query -> query.setMaxResults( 3 ), 1, 2, 3 );
		assertAuthors( scope, UNION_ALL, query -> query.setMaxResults( 3 ), 1, 2, 3 );
	}

	@Test
	void offsetAndFetchClauses(SessionFactoryScope scope) {
		final String clauses = " offset 1 rows fetch first 2 rows only";
		assertAuthors( scope, UNION + clauses, query -> query, 2, 3 );
		assertAuthors( scope, UNION_ALL + clauses, query -> query, 2, 3 );
	}

	@Test
	void parameterizedOffsetAndFetchClauses(SessionFactoryScope scope) {
		final String clauses = " offset :skipped rows fetch first :fetched rows only";
		final UnaryOperator<SelectionQuery<Author>> arguments =
				query -> query.setParameter( "skipped", 1 ).setParameter( "fetched", 2 );
		assertAuthors( scope, UNION + clauses, arguments, 2, 3 );
		assertAuthors( scope, UNION_ALL + clauses, arguments, 2, 3 );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void paginatesInDerivedTable(SessionFactoryScope scope) {
		final String clauses = " offset 1 rows fetch first 2 rows only";
		assertPaginatedInDerivedTable(
				scope,
				UNION,
				UNION_ALL,
				UNION + clauses,
				UNION_ALL + clauses,
				THREE_OPERANDS,
				INNER_AND_LEFT,
				LEFT_AND_INNER,
				INNER_DISCARDING_AND_LEFT,
				LEFT_AND_INNER_DISCARDING
		);
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = SupportsIntersect.class)
	void paginatesNestedSetOperationsInDerivedTable(SessionFactoryScope scope) {
		assertPaginatedInDerivedTable( scope, NESTED );
	}

	private static void assertPaginatedInDerivedTable(SessionFactoryScope scope, String... queries) {
		assertPaginatedInDerivedTable( scope, query -> query, queries );
	}

	private static void assertPaginatedInDerivedTable(
			SessionFactoryScope scope,
			UnaryOperator<SelectionQuery<Author>> fetch,
			String... queries) {
		final var inspector = scope.getCollectingStatementInspector();
		final List<UnaryOperator<SelectionQuery<Author>>> paginations = List.of(
				query -> query.setFirstResult( 1 ).setMaxResults( 2 ),
				query -> query.setFirstResult( 1 ),
				query -> query.setMaxResults( 3 )
		);
		for ( String hql : queries ) {
			for ( var pagination : paginations ) {
				inspector.clear();
				scope.inTransaction( session ->
						pagination.apply( fetch.apply( session.createSelectionQuery( hql, Author.class ) ) )
								.getResultList() );
				// the books are fetched by the one query, which limits its authors in a derived table
				assertEquals( 1, inspector.getSqlQueries().size() );
				assertTrue( inspector.getSqlQueries().get( 0 ).contains( " from (select " ) );
			}
		}
	}

	@Test
	void threeOperands(SessionFactoryScope scope) {
		assertAuthors( scope, THREE_OPERANDS, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 3 );
		assertAuthors( scope, THREE_OPERANDS, query -> query.setFirstResult( 3 ), 4 );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void multipleRoots(boolean selectedRootFirst, SessionFactoryScope scope) {
		var hql = multipleRootsUnion( selectedRootFirst );
		assertAuthors( scope, hql, query -> query, 1, 2, 3, 4 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 3 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 3 ), 4 );
		scope.inTransaction( session ->
				assertEquals( 4L, session.createSelectionQuery( hql, Author.class ).getResultCount() ) );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21372")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void multipleRootsPaginatedInDerivedTable(boolean selectedRootFirst, SessionFactoryScope scope) {
		assertPaginatedInDerivedTable( scope, multipleRootsUnion( selectedRootFirst ) );
	}

	private static String multipleRootsUnion(boolean selectedRootFirst) {
		// The additional root repeats each author once for each of their books.
		var first = "select a from Author a left join fetch a.books, Book b where b.author = a";
		var second = "select a from Book b, Author a left join fetch a.books where b.author = a";
		return "(" + ( selectedRootFirst ? first + " union " + second : second + " union " + first )
				+ ") order by 1";
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void multipleRootsUnionAll(boolean selectedRootFirst, SessionFactoryScope scope) {
		var hql = multipleRootsUnion( selectedRootFirst ).replace( " union ", " union all " );
		assertAuthors( scope, hql, query -> query, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 3, 3, 4, 4, 4, 4 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 3 ).setMaxResults( 4 ), 1, 2, 2, 2 );
		scope.inTransaction( session ->
				assertEquals( 16L, session.createSelectionQuery( hql, Author.class ).getResultCount() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21372")
	void multipleRootsWithNestedFetches(SessionFactoryScope scope) {
		var hql = NESTED_LEFT_FETCH.replace( "from Author a", "from Author x, Author a" );
		assertAuthors( scope, hql, query -> query, 1, 2, 4, 5 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 4 );
	}

	@Test
	@RequiresDialectFeature(feature = SupportsIntersect.class)
	@SkipForDialect(dialectClass = MariaDBDialect.class,
			reason = "MariaDB reports a duplicate column name for a nested set operation"
					+ " whose operands select two columns with the same name")
	void nestedSetOperations(SessionFactoryScope scope) {
		assertAuthors( scope, NESTED, query -> query, 2, 3, 4 );
		assertAuthors( scope, NESTED, query -> query.setFirstResult( 1 ).setMaxResults( 1 ), 3 );
		assertAuthors( scope, NESTED, query -> query.setMaxResults( 2 ), 2, 3 );
	}

	@Test
	void innerAndLeftJoinFetch(SessionFactoryScope scope) {
		for ( String hql : List.of( INNER_AND_LEFT, LEFT_AND_INNER ) ) {
			assertAuthors( scope, hql, query -> query, 1, 2, 4, 5 );
			assertAuthors( scope, hql, query -> query.setMaxResults( 10 ), 1, 2, 4, 5 );
			assertAuthors( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 3 ), 2, 4, 5 );
			assertAuthors( scope, hql, query -> query.setFirstResult( 3 ), 5 );
			assertAuthors( scope, hql + " desc", query -> query.setMaxResults( 2 ), 5, 4 );
		}
	}

	@Test
	void innerJoinFetchDiscardsOwnersOfItsOperand(SessionFactoryScope scope) {
		for ( String hql : List.of( INNER_DISCARDING_AND_LEFT, LEFT_AND_INNER_DISCARDING ) ) {
			assertAuthors( scope, hql, query -> query, 1, 2, 4 );
			assertAuthors( scope, hql, query -> query.setMaxResults( 10 ), 1, 2, 4 );
			assertAuthors( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 3 ), 2, 4 );
			assertAuthors( scope, hql, query -> query.setFirstResult( 2 ), 4 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void rejectsNestedInnerJoinFetch(SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () ->
				session.createSelectionQuery( NESTED_INNER_AND_LEFT, Author.class ) )
				.isInstanceOf( SemanticException.class )
				.hasMessageContaining( "incomplete collection" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16596")
	void nestedLeftJoinFetch(SessionFactoryScope scope) {
		assertAuthors( scope, NESTED_LEFT_FETCH, query -> query, 1, 2, 4, 5 );
		assertAuthors( scope, NESTED_LEFT_FETCH, query -> query.setMaxResults( 10 ), 1, 2, 4, 5 );
		assertAuthors( scope, NESTED_LEFT_FETCH, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 4 );
		assertAuthors( scope, NESTED_LEFT_FETCH, query -> query.setFirstResult( 2 ), 4, 5 );
	}

	@Test
	void entityGraph(SessionFactoryScope scope) {
		final var fetch = fetchByEntityGraph( scope );
		assertAuthors( scope, UNION_WITHOUT_FETCH, fetch, 1, 2, 3, 4, 5 );
		assertAuthors( scope, UNION_WITHOUT_FETCH, query -> fetch.apply( query ).setMaxResults( 2 ), 1, 2 );
		assertAuthors( scope, UNION_WITHOUT_FETCH,
				query -> fetch.apply( query ).setFirstResult( 1 ).setMaxResults( 3 ), 2, 3, 4 );
		assertAuthors( scope, UNION_WITHOUT_FETCH, query -> fetch.apply( query ).setFirstResult( 3 ), 4, 5 );
	}

	@Test
	void fetchProfile(SessionFactoryScope scope) {
		final UnaryOperator<SelectionQuery<Author>> fetch = query -> query.enableFetchProfile( "author-books" );
		assertAuthors( scope, UNION_WITHOUT_FETCH, fetch, 1, 2, 3, 4, 5 );
		assertAuthors( scope, UNION_WITHOUT_FETCH, query -> fetch.apply( query ).setMaxResults( 2 ), 1, 2 );
		assertAuthors( scope, UNION_WITHOUT_FETCH,
				query -> fetch.apply( query ).setFirstResult( 1 ).setMaxResults( 3 ), 2, 3, 4 );
		assertAuthors( scope, UNION_WITHOUT_FETCH, query -> fetch.apply( query ).setFirstResult( 3 ), 4, 5 );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void paginatesEntityGraphAndFetchProfileInDerivedTable(SessionFactoryScope scope) {
		assertPaginatedInDerivedTable( scope, fetchByEntityGraph( scope ), UNION_WITHOUT_FETCH );
		assertPaginatedInDerivedTable( scope, query -> query.enableFetchProfile( "author-books" ), UNION_WITHOUT_FETCH );
	}

	private static UnaryOperator<SelectionQuery<Author>> fetchByEntityGraph(SessionFactoryScope scope) {
		final var graph = scope.getSessionFactory().createEntityGraph( Author.class );
		graph.addAttributeNodes( "books" );
		return query -> query.setEntityGraph( graph, GraphSemantic.FETCH );
	}

	@Test
	void descendingOrder(SessionFactoryScope scope) {
		assertAuthors( scope, UNION + " desc", query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 3, 2 );
		assertAuthors( scope, UNION_ALL + " desc", query -> query.setMaxResults( 1 ), 4 );
	}

	@Test
	void queryOptionsReplaceOffsetAndFetchClauses(SessionFactoryScope scope) {
		final String clauses = " offset 3 rows fetch first 1 rows only";
		assertAuthors( scope, UNION + clauses, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2, 3 );
		assertAuthors( scope, UNION + clauses, query -> query.setMaxResults( 2 ), 1, 2 );
		assertAuthors( scope, UNION + clauses, query -> query.setFirstResult( 2 ), 3, 4 );
	}

	private static void assertAuthors(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Author>> pagination,
			Integer... expectedIds) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> {
				final var authors =
						pagination.apply( query( session, hql, inMemory ) )
								.getResultList();
				assertAuthors( authors, expectedIds );
			} );
			scope.inTransaction( session -> {
				try ( var authors =
						pagination.apply( query( session, hql, inMemory ) )
								.getResultStream() ) {
					assertAuthors( authors.toList(), expectedIds );
				}
			} );
		}
	}

	private static SelectionQuery<Author> query(Session session, String hql, boolean inMemory) {
		return session.createSelectionQuery( hql, Author.class )
				.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory );
	}

	private static void assertAuthors(List<Author> authors, Integer... expectedIds) {
		assertEquals( List.of( expectedIds ), authors.stream().map( author -> author.id ).toList() );
		for ( var author : authors ) {
			assertTrue( Hibernate.isInitialized( author.books ) );
			assertEquals( bookCount( author.id ), author.books.size() );
		}
	}

	public static class SupportsIntersect implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport().supports( SetOperator.INTERSECT );
		}
	}

	@Entity(name = "Author")
	@FetchProfile(
			name = "author-books",
			fetchOverrides = @FetchOverride(entity = Author.class, association = "books", mode = FetchMode.JOIN)
	)
	public static class Author {
		@Id
		Integer id;
		String name;
		@OneToMany(mappedBy = "author")
		Set<Book> books = new HashSet<>();

		Author() {
		}

		Author(Integer id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Book")
	public static class Book {
		@Id
		Integer id;
		@ManyToOne
		Author author;
		@OneToMany(mappedBy = "book")
		Set<Review> reviews = new HashSet<>();

		Book() {
		}

		Book(Integer id, Author author) {
			this.id = id;
			this.author = author;
		}
	}

	@Entity(name = "Review")
	public static class Review {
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
