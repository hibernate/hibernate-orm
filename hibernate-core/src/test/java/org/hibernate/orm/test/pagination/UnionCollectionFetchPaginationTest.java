package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Tuple;

import org.hibernate.Hibernate;
import org.hibernate.QueryException;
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

import static java.util.Comparator.comparing;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
 * <p>
 * A {@code union all} returns an owner once for each operand which returns it,
 * and every one of those results comes with the complete collection.
 */
@DomainModel(annotatedClasses = {
		UnionCollectionFetchPaginationTest.Author.class,
		UnionCollectionFetchPaginationTest.Book.class,
		UnionCollectionFetchPaginationTest.Review.class,
		UnionCollectionFetchPaginationTest.Animal.class,
		UnionCollectionFetchPaginationTest.Dog.class,
		UnionCollectionFetchPaginationTest.Toy.class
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

	// authors 1 and 2 in the first operand, 2, 3, 4 and 5 in the second
	private static final String OVERLAPPING_UNION_ALL =
			"(select a from Author a left join fetch a.books where a.id <= 2"
					+ " union all select a from Author a left join fetch a.books where a.id >= 2)"
					+ " order by 1";

	// author 2, the last of authors 1 and 2
	private static final String LIMITED_OPERAND =
			"(select a from Author a join fetch a.books where a.id <= 2 order by a.id desc limit 1)";

	// authors 3 and 4
	private static final String UNLIMITED_OPERAND =
			"select a from Author a join fetch a.books where a.id >= 3";

	private static final String OVERLAPPING_UNION_ALL_WITHOUT_FETCH =
			"(select a from Author a where a.id <= 2"
					+ " union all select a from Author a where a.id >= 2)"
					+ " order by 1";

	// animal 1, a dog, in the first operand, animals 1 and 2 in the second
	private static final String JOINED_INHERITANCE_UNION =
			"(select a from Animal a left join fetch a.toys where a.id <= 1"
					+ " union select a from Animal a left join fetch a.toys where a.id >= 1)"
					+ " order by 1";

	// the additional root repeats each animal once for each of its toys
	private static final String JOINED_INHERITANCE_WITH_ADDITIONAL_ROOT =
			"select a from Animal a left join fetch a.toys, Toy t where t.owner = a";

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var dog = new Dog( 1, "Collie" );
			final var animal = new Animal( 2 );
			session.persist( dog );
			session.persist( animal );
			session.persist( new Toy( 11, dog ) );
			session.persist( new Toy( 12, dog ) );
			session.persist( new Toy( 21, animal ) );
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
				UNION + clauses,
				THREE_OPERANDS,
				INNER_AND_LEFT,
				LEFT_AND_INNER,
				INNER_DISCARDING_AND_LEFT,
				LEFT_AND_INNER_DISCARDING
		);
	}

	// The rows of a union all are numbered in the derived table which limits them
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void paginatesUnionAllInDerivedTable(SessionFactoryScope scope) {
		final String clauses = " offset 1 rows fetch first 2 rows only";
		assertPaginatedInDerivedTable(
				scope,
				UNION_ALL,
				UNION_ALL + clauses,
				OVERLAPPING_UNION_ALL,
				OVERLAPPING_UNION_ALL + clauses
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
	@Jira("https://hibernate.atlassian.net/browse/HHH-21372")
	void rejectsNestedInnerJoinFetchWithMultipleRoots(SessionFactoryScope scope) {
		var hql = NESTED_INNER_AND_LEFT.replace( "from Author a", "from Author x, Author a" );
		scope.inSession( session -> assertThatThrownBy( () ->
				session.createSelectionQuery( hql, Author.class ) )
				.isInstanceOf( SemanticException.class )
				.hasMessageContaining( "incomplete collection" ) );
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

	@ParameterizedTest
	@ValueSource(classes = { Author.class, Object[].class, Tuple.class })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21379")
	void unionAllReturnsOwnerOfEachOperand(
			Class<?> resultType,
			SessionFactoryScope scope
	) {
		assertAuthors(
				scope,
				resultType,
				OVERLAPPING_UNION_ALL,
				query -> query,
				1,
				2,
				2,
				3,
				4,
				5
		);
		assertAuthors(
				scope,
				resultType,
				OVERLAPPING_UNION_ALL,
				query -> query.setMaxResults( 2 ),
				1,
				2
		);
		assertAuthors(
				scope,
				resultType,
				OVERLAPPING_UNION_ALL,
				query -> query.setFirstResult( 1 ).setMaxResults( 3 ),
				2,
				2,
				3
		);
		assertAuthors(
				scope,
				resultType,
				OVERLAPPING_UNION_ALL,
				query -> query.setFirstResult( 2 ),
				2,
				3,
				4,
				5
		);
		assertAuthors(
				scope,
				resultType,
				OVERLAPPING_UNION_ALL + " desc",
				query -> query.setMaxResults( 5 ),
				5,
				4,
				3,
				2,
				2
		);
		assertAuthors(
				scope,
				resultType,
				OVERLAPPING_UNION_ALL + " offset 1 rows fetch first 2 rows only",
				query -> query,
				2,
				2
		);
		// an inner join discards the author with no books
		assertAuthors(
				scope,
				resultType,
				OVERLAPPING_UNION_ALL.replace( "left join", "join" ),
				query -> query,
				1,
				2,
				2,
				3,
				4
		);
		// just as many results as the query returns without the fetch
		scope.inTransaction( session -> {
			assertEquals( 6L,
					session.createSelectionQuery( OVERLAPPING_UNION_ALL, Author.class ).getResultCount() );
			assertEquals( 6,
					session.createSelectionQuery( OVERLAPPING_UNION_ALL_WITHOUT_FETCH, Author.class )
							.getResultList().size() );
		} );
	}

	@ParameterizedTest
	@ValueSource(classes = { Author.class, Object[].class, Tuple.class })
	@RequiresDialectFeature(feature = SupportsIntersectAll.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21379")
	void intersectAll(
			Class<?> resultType,
			SessionFactoryScope scope
	) {
		final String hql =
				"(select a from Author a join fetch a.books where a.id <= 4"
						+ " intersect all select a from Author a join fetch a.books where a.id >= 2)"
						+ " order by 1";
		assertAuthors( scope, resultType, hql, query -> query, 2, 3, 4 );
		assertAuthors( scope, resultType, hql, query -> query.setMaxResults( 2 ), 2, 3 );
		assertAuthors(
				scope,
				resultType,
				hql,
				query -> query.setFirstResult( 1 ).setMaxResults( 1 ),
				3
		);
		assertAuthors( scope, resultType, hql, query -> query.setFirstResult( 2 ), 4 );
		assertAuthors( scope, resultType, hql, query -> query.setFirstResult( 3 ) );
	}

	@ParameterizedTest
	@ValueSource(classes = { Author.class, Object[].class, Tuple.class })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsExceptAll.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21379")
	void exceptAll(
			Class<?> resultType,
			SessionFactoryScope scope
	) {
		final String hql =
				"(select a from Author a join fetch a.books"
						+ " except all select a from Author a join fetch a.books where a.id = 2)"
						+ " order by 1";
		assertAuthors( scope, resultType, hql, query -> query, 1, 3, 4 );
		assertAuthors( scope, resultType, hql, query -> query.setMaxResults( 2 ), 1, 3 );
		assertAuthors(
				scope,
				resultType,
				hql,
				query -> query.setFirstResult( 1 ).setMaxResults( 1 ),
				3
		);
		assertAuthors( scope, resultType, hql, query -> query.setFirstResult( 2 ), 4 );
		assertAuthors( scope, resultType, hql, query -> query.setFirstResult( 3 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void unionAllOfSameQuery(SessionFactoryScope scope) {
		final String operand = "select a from Author a left join fetch a.books";
		final String hql = "(" + operand + " union all " + operand + ") order by 1";
		assertAuthors( scope, hql, query -> query, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 3 ), 1, 2, 2 );
		scope.inTransaction( session ->
				assertEquals( 10L, session.createSelectionQuery( hql, Author.class ).getResultCount() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void unionAllOfDistinctOperands(SessionFactoryScope scope) {
		// the distinct of an operand does not make the results of the union all distinct
		final String hql = OVERLAPPING_UNION_ALL.replace( "select a", "select distinct a" );
		assertAuthors( scope, hql, query -> query, 1, 2, 2, 3, 4, 5 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 3 ), 2, 2, 3 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void unionAllFetchedByEntityGraphOrFetchProfile(SessionFactoryScope scope) {
		final List<UnaryOperator<SelectionQuery<Author>>> fetches =
				List.of( fetchByEntityGraph( scope ), query -> query.enableFetchProfile( "author-books" ) );
		for ( var fetch : fetches ) {
			assertAuthors( scope, OVERLAPPING_UNION_ALL_WITHOUT_FETCH, fetch, 1, 2, 2, 3, 4, 5 );
			assertAuthors( scope, OVERLAPPING_UNION_ALL_WITHOUT_FETCH,
					query -> fetch.apply( query ).setFirstResult( 1 ).setMaxResults( 3 ), 2, 2, 3 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void unionAllOfThreeOperands(SessionFactoryScope scope) {
		final String hql =
				"(select a from Author a left join fetch a.books where a.id <= 2"
						+ " union all select a from Author a left join fetch a.books where a.id >= 2"
						+ " union all select a from Author a left join fetch a.books where a.id = 2)"
						+ " order by 1";
		assertAuthors( scope, hql, query -> query, 1, 2, 2, 2, 3, 4, 5 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 2 ).setMaxResults( 3 ), 2, 2, 3 );
	}

	// A database with no set operation in a subquery has no nested set operation
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@SkipForDialect(dialectClass = MariaDBDialect.class,
			reason = "MariaDB reports a duplicate column name for a nested set operation"
					+ " whose operands select two columns with the same name")
	void unionAllOfUnion(SessionFactoryScope scope) {
		// the union returns each author once, and then the last operand returns author 2 again
		final String hql =
				"((select a from Author a left join fetch a.books where a.id <= 2"
						+ " union select a from Author a left join fetch a.books where a.id >= 2)"
						+ " union all select a from Author a left join fetch a.books where a.id = 2)"
						+ " order by 1";
		assertAuthors( scope, hql, query -> query, 1, 2, 2, 3, 4, 5 );
		assertAuthors( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 3 ), 2, 2, 3 );
	}

	@ParameterizedTest
	@ValueSource(classes = { Author.class, Object[].class, Tuple.class })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@SkipForDialect(dialectClass = MariaDBDialect.class,
			reason = "MariaDB reports a duplicate column name for a nested set operation"
					+ " whose operands select two columns with the same name")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21378")
	void nestedUnionAll(
			Class<?> resultType,
			SessionFactoryScope scope
	) {
		final var first = "select a from Author a left join fetch a.books where a.id <= 2";
		final var second = "select a from Author a left join fetch a.books where a.id >= 2";
		final var third = "select a from Author a left join fetch a.books where a.id = 2";
		for ( var operands : List.of(
				"(" + first + " union all " + second + ") union all " + third,
				first + " union all (" + second + " union all " + third + ")",
				first + " union all ((" + second + ") union all (" + third + "))"
		) ) {
			final var hql = "(" + operands + ") order by 1";
			assertAuthors( scope, resultType, hql, query -> query, 1, 2, 2, 2, 3, 4, 5 );
			assertAuthors(
					scope,
					resultType,
					hql,
					query -> query.setFirstResult( 2 ).setMaxResults( 3 ),
					2,
					2,
					3
			);
		}
	}

	@ParameterizedTest
	@ValueSource(classes = { Author.class, Object[].class, Tuple.class })
	@RequiresDialectFeature(feature = SupportsIntersectAll.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21378")
	void nestedIntersectAll(
			Class<?> resultType,
			SessionFactoryScope scope
	) {
		final var operand = "select a from Author a left join fetch a.books";
		final var union = "(" + operand + " union all " + operand + ")";
		for ( var operands : List.of( operand + " intersect all " + union, union + " intersect all " + operand ) ) {
			final var hql = "(" + operands + ") order by 1";
			assertAuthors( scope, resultType, hql, query -> query, 1, 2, 3, 4, 5 );
			assertAuthors(
					scope,
					resultType,
					hql,
					query -> query.setFirstResult( 1 ).setMaxResults( 2 ),
					2,
					3
			);
		}
	}

	@ParameterizedTest
	@ValueSource(classes = { Author.class, Object[].class, Tuple.class })
	@RequiresDialectFeature(feature = SupportsExcept.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@SkipForDialect(dialectClass = MariaDBDialect.class,
			reason = "MariaDB reports a duplicate column name for a nested set operation"
					+ " whose operands select two columns with the same name")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21378")
	void nestedExcept(
			Class<?> resultType,
			SessionFactoryScope scope
	) {
		final var operand = "select a from Author a left join fetch a.books";
		final var union = "(" + operand + " union all " + operand + ")";
		final var hql = "(" + union + " except " + operand + " where a.id = 2) order by 1";
		assertAuthors( scope, resultType, hql, query -> query, 1, 3, 4, 5 );
		assertAuthors(
				scope,
				resultType,
				hql,
				query -> query.setFirstResult( 1 ).setMaxResults( 2 ),
				3,
				4
		);
	}

	@ParameterizedTest
	@ValueSource(classes = { Author.class, Object[].class, Tuple.class })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsExceptAll.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21378")
	void nestedExceptAll(
			Class<?> resultType,
			SessionFactoryScope scope
	) {
		final var operand = "select a from Author a left join fetch a.books";
		final var union = "(" + operand + " union all " + operand + ")";
		final var empty = "(" + operand + " except all " + union + ") order by 1";
		assertAuthors( scope, resultType, empty, query -> query );
		assertAuthors( scope, resultType, empty, query -> query.setMaxResults( 2 ) );
		final var hql = "(" + union + " except all " + operand + ") order by 1";
		assertAuthors( scope, resultType, hql, query -> query, 1, 2, 3, 4, 5 );
		assertAuthors(
				scope,
				resultType,
				hql,
				query -> query.setFirstResult( 1 ).setMaxResults( 2 ),
				2,
				3
		);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"select a from Author a where exists (select b from Author b join fetch b.books)",
			"select a from Author a where exists (select b from Author b union all"
					+ " (select b from Author b join fetch b.books))",
			"select a from Author a where exists ((select b from Author b join fetch b.books)"
					+ " union all select b from Author b)",
			"with authors as (select a as author from Author a join fetch a.books)"
					+ " select a.author from authors a"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21378")
	void rejectsFetchInSubqueryOrCte(
			String hql,
			SessionFactoryScope scope
	) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createSelectionQuery( hql, Author.class ) )
				.isInstanceOf( SemanticException.class )
				.hasMessageContaining( "The 'from' clause of a subquery has a 'fetch'" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21378")
	void preservesNestedOperandError(SessionFactoryScope scope) {
		final var hql = "select a from Author a union all"
				+ " (select a from Author a right join fetch a.books)";
		scope.inSession( session -> assertThatThrownBy( () -> session.createSelectionQuery( hql, Author.class ) )
				.isInstanceOf( SemanticException.class )
				.hasMessageContaining( "Fetch join is a right outer join" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"select a from Author a union all select a from Author a right join fetch a.books",
			"select a from Author a union all select a from Author a"
					+ " union all select a from Author a right join fetch a.books",
			"select a from Author a intersect select a from Author a right join fetch a.books"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21421")
	void preservesLaterOperandError(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createSelectionQuery( hql, Author.class ) )
				.isInstanceOf( SemanticException.class )
				.hasMessageContaining( "Fetch join is a right outer join" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"select a.id from Author a union all (select a.id from Author a where a.id = 3 limit 1)",
			"(select a.id from Author a where a.id = 3 limit 1) union all select a.id from Author a"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21421")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void limitWithoutOrderByInOperand(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertEquals(
				List.of( 1, 2, 3, 3, 4, 5 ),
				session.createSelectionQuery( hql, Integer.class ).getResultList().stream().sorted().toList()
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21421")
	void limitWithoutOrderByInOperandOfSubquery(SessionFactoryScope scope) {
		final var hql = "select a from Author a where a.id in"
				+ " (select a.id from Author a union all (select a.id from Author a limit 1))";
		scope.inSession( session -> assertThatThrownBy( () -> session.createSelectionQuery( hql, Author.class ) )
				.isInstanceOf( SemanticException.class )
				.hasMessageContaining( "requires an 'order by' clause when used in a subquery" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			LIMITED_OPERAND + " union all " + UNLIMITED_OPERAND,
			UNLIMITED_OPERAND + " union all " + LIMITED_OPERAND,
			LIMITED_OPERAND + " union " + UNLIMITED_OPERAND,
			UNLIMITED_OPERAND + " union " + LIMITED_OPERAND
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21426")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void limitInOperandWhichFetches(String hql, SessionFactoryScope scope) {
		assertSortedAuthors( scope, hql, query -> query, 2, 3, 4 );
		assertSortedAuthors( scope, hql, query -> query.setMaxResults( 5 ), 2, 3, 4 );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			LIMITED_OPERAND + " union all " + LIMITED_OPERAND,
			LIMITED_OPERAND + " union all select a from Author a join fetch a.books where a.id = 2",
			"select a from Author a join fetch a.books where a.id = 2 union all " + LIMITED_OPERAND
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21426")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void limitInOperandOfOverlappingUnionAll(String hql, SessionFactoryScope scope) {
		assertSortedAuthors( scope, hql, query -> query, 2, 2 );
		assertSortedAuthors( scope, hql, query -> query.setMaxResults( 1 ), 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void unionAllSelectingOwnerWithItsState(SessionFactoryScope scope) {
		final String hql =
				"(select a, a.name from Author a left join fetch a.books where a.id <= 2"
						+ " union all select a, a.name from Author a left join fetch a.books where a.id >= 2)"
						+ " order by 2";
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> {
				final var rows =
						session.createSelectionQuery( hql, Object[].class )
								.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
								.setFirstResult( 1 )
								.setMaxResults( 3 )
								.getResultList();
				assertAuthors( rows.stream().map( row -> (Author) row[0] ).toList(), 2, 2, 3 );
				assertEquals( List.of( "Author 2", "Author 2", "Author 3" ),
						rows.stream().map( row -> row[1] ).toList() );
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void joinedInheritanceUnion(SessionFactoryScope scope) {
		assertAnimals( scope, JOINED_INHERITANCE_UNION, query -> query, 1, 2 );
		assertAnimals( scope, JOINED_INHERITANCE_UNION, query -> query.setMaxResults( 1 ), 1 );
		assertAnimals( scope, JOINED_INHERITANCE_UNION, query -> query.setFirstResult( 1 ), 2 );
		assertAnimals( scope, JOINED_INHERITANCE_UNION + " desc", query -> query.setMaxResults( 1 ), 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void joinedInheritanceUnionAll(SessionFactoryScope scope) {
		final String hql = JOINED_INHERITANCE_UNION.replace( " union ", " union all " );
		assertAnimals( scope, hql, query -> query, 1, 1, 2 );
		assertAnimals( scope, hql, query -> query.setMaxResults( 2 ), 1, 1 );
		assertAnimals( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 1, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void joinedInheritanceUnionWithAdditionalRoot(SessionFactoryScope scope) {
		final String hql =
				"(" + JOINED_INHERITANCE_WITH_ADDITIONAL_ROOT + " union " + JOINED_INHERITANCE_WITH_ADDITIONAL_ROOT
						+ ") order by 1";
		assertAnimals( scope, hql, query -> query, 1, 2 );
		assertAnimals( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	void joinedInheritanceUnionAllWithAdditionalRoot(SessionFactoryScope scope) {
		final String hql =
				"(" + JOINED_INHERITANCE_WITH_ADDITIONAL_ROOT + " union all " + JOINED_INHERITANCE_WITH_ADDITIONAL_ROOT
						+ ") order by 1";
		assertAnimals( scope, hql, query -> query, 1, 1, 1, 1, 2, 2 );
		assertAnimals( scope, hql, query -> query.setFirstResult( 3 ).setMaxResults( 2 ), 1, 2 );
		scope.inTransaction( session ->
				assertEquals( 6L, session.createSelectionQuery( hql, Animal.class ).getResultCount() ) );
	}

	// Nothing but a row number tells the results of such an operand apart
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class, reverse = true)
	void rejectsUnionAllWhoseRowsCannotBeNumbered(SessionFactoryScope scope) {
		final String hql = multipleRootsUnion( true ).replace( " union ", " union all " );
		scope.inTransaction( session -> assertThatThrownBy( () ->
				session.createSelectionQuery( hql, Author.class ).getResultList() )
				.isInstanceOf( QueryException.class )
				.hasMessageContaining( "rows of the set operation cannot be identified" )
				.hasMessageContaining( "cannot number the rows of a query" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void rejectsUnionAllWhoseOperandsCannotBeNumbered(SessionFactoryScope scope) {
		// each operand returns an author once for each of their books, along with the book
		final String operand = "select a, b.id from Author a left join fetch a.books, Book b where b.author = a";
		final String hql = "(" + operand + " union all " + operand + ") order by 2";
		scope.inTransaction( session -> assertThatThrownBy( () ->
				session.createSelectionQuery( hql, Object[].class ).getResultList() )
				.isInstanceOf( QueryException.class )
				.hasMessageContaining( "rows of the set operation cannot be identified" ) );
	}

	private static void assertAnimals(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Animal>> pagination,
			Integer... expectedIds) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> {
				final var animals =
						pagination.apply( session.createSelectionQuery( hql, Animal.class )
										.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory ) )
								.getResultList();
				assertEquals( List.of( expectedIds ), animals.stream().map( animal -> animal.id ).toList() );
				for ( var animal : animals ) {
					assertTrue( Hibernate.isInitialized( animal.toys ) );
					assertEquals( animal.id == 1 ? 2 : 1, animal.toys.size() );
					if ( animal.id == 1 ) {
						assertEquals( "Collie", assertInstanceOf( Dog.class, animal ).breed );
					}
				}
			} );
		}
	}

	private static void assertAuthors(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Author>> pagination,
			Integer... expectedIds
	) {
		assertAuthors( scope, Author.class, hql, pagination, expectedIds );
	}

	private static <R> void assertAuthors(
			SessionFactoryScope scope,
			Class<R> resultType,
			String hql,
			UnaryOperator<SelectionQuery<R>> pagination,
			Integer... expectedIds
	) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session -> {
				final var authors =
						pagination.apply( query( session, hql, resultType, inMemory ) )
								.getResultList();
				assertAuthors( authors, expectedIds );
			} );
			scope.inTransaction( session -> {
				try ( var authors =
						pagination.apply( query( session, hql, resultType, inMemory ) )
								.getResultStream() ) {
					assertAuthors( authors.toList(), expectedIds );
				}
			} );
		}
	}

	// The results of a set operation with no ordering of its own, sorted by identifier
	private static void assertSortedAuthors(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Author>> pagination,
			Integer... expectedIds
	) {
		for ( boolean inMemory : new boolean[] { false, true } ) {
			scope.inTransaction( session ->
					assertAuthors(
							sorted( pagination.apply( query( session, hql, Author.class, inMemory ) ).getResultList() ),
							expectedIds
					) );
			scope.inTransaction( session -> {
				try ( var authors = pagination.apply( query( session, hql, Author.class, inMemory ) ).getResultStream() ) {
					assertAuthors( sorted( authors.toList() ), expectedIds );
				}
			} );
		}
	}

	private static List<Author> sorted(List<Author> authors) {
		return authors.stream().sorted( comparing( author -> author.id ) ).toList();
	}

	private static <R> SelectionQuery<R> query(
			Session session,
			String hql,
			Class<R> resultType,
			boolean inMemory
	) {
		return session.createSelectionQuery( hql, resultType )
				.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory );
	}

	private static void assertAuthors(List<?> results, Integer... expectedIds) {
		final var authors = results.stream().map( UnionCollectionFetchPaginationTest::author ).toList();
		assertEquals( List.of( expectedIds ), authors.stream().map( author -> author.id ).toList() );
		for ( var author : authors ) {
			assertTrue( Hibernate.isInitialized( author.books ) );
			assertEquals( bookCount( author.id ), author.books.size() );
		}
	}

	private static Author author(Object result) {
		if ( result instanceof Tuple tuple ) {
			return tuple.get( 0, Author.class );
		}
		else if ( result instanceof Object[] array ) {
			return (Author) array[0];
		}
		else {
			return (Author) result;
		}
	}

	public static class SupportsExcept implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport().supports( SetOperator.EXCEPT );
		}
	}

	public static class SupportsIntersectAll implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getSetOperationSupport().supports( SetOperator.INTERSECT_ALL );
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

	@Entity(name = "Animal")
	@Inheritance(strategy = InheritanceType.JOINED)
	public static class Animal {
		@Id
		Integer id;
		@OneToMany(mappedBy = "owner")
		Set<Toy> toys = new HashSet<>();

		Animal() {
		}

		Animal(Integer id) {
			this.id = id;
		}
	}

	@Entity(name = "Dog")
	public static class Dog extends Animal {
		String breed;

		Dog() {
		}

		Dog(Integer id, String breed) {
			super( id );
			this.breed = breed;
		}
	}

	@Entity(name = "Toy")
	public static class Toy {
		@Id
		Integer id;
		@ManyToOne
		Animal owner;

		Toy() {
		}

		Toy(Integer id, Animal owner) {
			this.id = id;
			this.owner = owner;
		}
	}
}
