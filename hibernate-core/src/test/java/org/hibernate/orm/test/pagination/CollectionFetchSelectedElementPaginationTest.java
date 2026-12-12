package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;
import org.hibernate.QueryException;
import org.hibernate.ScrollMode;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.query.SelectionQuery;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A query which selects an element through a separate ordinary join has a
/// result for each element of the collection.
/// Its limit applies to those results, and not to the owners of the
/// collection, and the fetched collections are complete.
@DomainModel(annotatedClasses = {
		CollectionFetchSelectedElementPaginationTest.Owner.class,
		CollectionFetchSelectedElementPaginationTest.Item.class,
		CollectionFetchSelectedElementPaginationTest.Tag.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
class CollectionFetchSelectedElementPaginationTest {

	// owner 1 has items 11 and 12, owner 2 has item 21, and owner 3 has none,
	// and owner 1 has tags 101 and 102, owner 2 has tag 201, and owner 3 has none
	private static final String ATTRIBUTE =
			"select o, i.id from Owner o left join o.items i left join fetch o.items order by o.id";
	private static final String ELEMENT =
			"select o, i from Owner o join o.items i left join fetch o.items order by o.id";

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 3; id++ ) {
				final var owner = new Owner();
				owner.id = id;
				session.persist( owner );
				for ( int i = 1; i <= 3 - id; i++ ) {
					final var item = new Item();
					item.id = id * 10 + i;
					item.owner = owner;
					session.persist( item );
					final var tag = new Tag();
					tag.id = id * 100 + i;
					tag.owner = owner;
					session.persist( tag );
				}
			}
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void attributeOfElementWithoutLimit(SessionFactoryScope scope) {
		assertResults( scope, ATTRIBUTE, query -> query, "1/11/2", "1/12/2", "2/21/1", "3/null/0" );
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( ATTRIBUTE, Object[].class ).getResultCount()
		).isEqualTo( 4L ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void attributeOfElementWithQueryOptionLimit(SessionFactoryScope scope) {
		assertResults( scope, ATTRIBUTE, query -> query.setMaxResults( 2 ), "1/11/2", "1/12/2" );
		assertResults( scope, ATTRIBUTE, query -> query.setFirstResult( 2 ), "2/21/1", "3/null/0" );
		assertResults( scope, ATTRIBUTE, query -> query.setFirstResult( 2 ).setMaxResults( 1 ), "2/21/1" );
		assertResults( scope, ATTRIBUTE, query -> query.setFirstResult( 3 ).setMaxResults( 5 ), "3/null/0" );
		assertResults( scope, ATTRIBUTE, query -> query.setFirstResult( 4 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void attributeOfElementWithLimitInQuery(SessionFactoryScope scope) {
		assertResults( scope, ATTRIBUTE + " fetch first 2 rows only", query -> query, "1/11/2", "1/12/2" );
		assertResults( scope, ATTRIBUTE + " offset 2 rows", query -> query, "2/21/1", "3/null/0" );
		assertResults( scope, ATTRIBUTE + " offset 2 rows fetch first 1 rows only", query -> query, "2/21/1" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void elementWithQueryOptionLimit(SessionFactoryScope scope) {
		assertResults( scope, ELEMENT, query -> query, "1/11/2", "1/12/2", "2/21/1" );
		assertResults( scope, ELEMENT, query -> query.setMaxResults( 2 ), "1/11/2", "1/12/2" );
		assertResults( scope, ELEMENT, query -> query.setFirstResult( 2 ), "2/21/1" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void elementWithLimitInQuery(SessionFactoryScope scope) {
		assertResults( scope, ELEMENT + " fetch first 2 rows only", query -> query, "1/11/2", "1/12/2" );
		assertResults( scope, ELEMENT + " offset 2 rows fetch first 5 rows only", query -> query, "2/21/1" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
	void expressionOfElementWithLimit(SessionFactoryScope scope) {
		final String hql = "select o, i.id + 100 from Owner o join o.items i left join fetch o.items order by o.id";
		assertResults( scope, hql, query -> query.setMaxResults( 2 ), "1/111/2", "1/112/2" );
		assertResults( scope, hql + " offset 2 rows", query -> query, "2/121/1" );
	}

	@ParameterizedTest
	@ValueSource(strings = { "join fetch o.items", "left join fetch o.items", "join fetch o.items fetched" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementWithoutLimit(String fetch, SessionFactoryScope scope) {
		final var hql = "select o, element(o.items).id from Owner o " + fetch + " order by o.id";
		assertResults( scope, hql, query -> query, "1/11/2", "1/12/2", "2/21/1" );
		assertCount( scope, hql, 3 );
	}

	@ParameterizedTest
	@ValueSource(strings = { "element(o.items).id", "element(o.items)" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementWithQueryOptionLimit(String selection, SessionFactoryScope scope) {
		final var hql = "select o, " + selection + " from Owner o join fetch o.items order by o.id";
		assertResults( scope, hql, query -> query.setMaxResults( 2 ), "1/11/2", "1/12/2" );
		assertResults( scope, hql, query -> query.setFirstResult( 2 ), "2/21/1" );
		assertResults( scope, hql, query -> query.setFirstResult( 2 ).setMaxResults( 1 ), "2/21/1" );
		assertResults( scope, hql, query -> query.setFirstResult( 3 ) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "element(o.items).id", "element(o.items)" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementWithLimitInQuery(String selection, SessionFactoryScope scope) {
		final var hql = "select o, " + selection + " from Owner o join fetch o.items order by o.id";
		assertResults( scope, hql + " fetch first 2 rows only", query -> query, "1/11/2", "1/12/2" );
		assertResults( scope, hql + " offset 2 rows", query -> query, "2/21/1" );
		assertResults( scope, hql + " offset 2 rows fetch first 1 rows only", query -> query, "2/21/1" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementsWithSameSelectedValue(SessionFactoryScope scope) {
		final var hql = "select o, element(o.items).id - element(o.items).id"
				+ " from Owner o join fetch o.items order by o.id";
		assertResults( scope, hql, query -> query, "1/0/2", "1/0/2", "2/0/1" );
		assertResults( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), "1/0/2", "2/0/1" );
		assertResults( scope, hql + " offset 1 rows fetch first 2 rows only", query -> query, "1/0/2", "2/0/1" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void restrictedImplicitElementWithLimit(SessionFactoryScope scope) {
		final var hql = "select o, element(o.items).id from Owner o join fetch o.items"
				+ " where element(o.items).id = 12 order by o.id";
		assertResults( scope, hql, query -> query.setMaxResults( 1 ), "1/12/2" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void orderedImplicitElementWithLimit(SessionFactoryScope scope) {
		final var hql = "select o, element(o.items).id from Owner o join fetch o.items"
				+ " order by o.id, element(o.items).id";
		assertResults( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 1 ), "1/12/2" );
		assertResults( scope, hql + " offset 1 rows fetch first 1 rows only", query -> query, "1/12/2" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void distinctImplicitElementValues(SessionFactoryScope scope) {
		final var hql = "select distinct o, element(o.items).id - element(o.items).id"
				+ " from Owner o join fetch o.items order by o.id";
		assertResults( scope, hql, query -> query, "1/0/2", "2/0/1" );
		assertResults( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 1 ), "2/0/1" );
		assertResults( scope, hql + " offset 1 rows fetch first 1 rows only", query -> query, "2/0/1" );
	}

	@ParameterizedTest
	@ValueSource(strings = { "element(o.tags).id", "element(o.tags)" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementOfOtherCollection(String selection, SessionFactoryScope scope) {
		// the tags are not fetched, and each tag of an owner is a result
		final var hql = "select o, " + selection + " from Owner o join fetch o.items order by o.id";
		assertResults( scope, hql, query -> query, "1/101/2", "1/102/2", "2/201/1" );
		assertCount( scope, hql, 3 );
		assertResults( scope, hql, query -> query.setMaxResults( 2 ), "1/101/2", "1/102/2" );
		assertResults( scope, hql, query -> query.setFirstResult( 2 ).setMaxResults( 1 ), "2/201/1" );
		assertResults( scope, hql + " fetch first 2 rows only", query -> query, "1/101/2", "1/102/2" );
		assertResults( scope, hql + " offset 2 rows", query -> query, "2/201/1" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void restrictedImplicitElementOfOtherCollection(SessionFactoryScope scope) {
		final var hql = "select o, 0 from Owner o join fetch o.items"
				+ " where element(o.tags).id > 0 order by o.id";
		assertResults( scope, hql, query -> query, "1/0/2", "1/0/2", "2/0/1" );
		assertResults( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), "1/0/2", "2/0/1" );
		assertResults( scope, hql + " offset 1 rows fetch first 2 rows only", query -> query, "1/0/2", "2/0/1" );
		assertResults( scope, hql.replace( "> 0", "= 102" ), query -> query.setMaxResults( 1 ), "1/0/2" );
	}

	@ParameterizedTest
	@ValueSource(strings = { "tags", "items" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void ownersRestrictedByImplicitElement(String collection, SessionFactoryScope scope) {
		// the query has the same results whether or not it fetches the items
		final var unfetched = "select o from Owner o where element(o." + collection + ").id > 0 order by o.id";
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( unfetched, Owner.class ).getResultList()
		).extracting( owner -> owner.id ).containsExactly( 1, 1, 2 ) );
		final var hql = "select o from Owner o join fetch o.items"
				+ " where element(o." + collection + ").id > 0 order by o.id";
		assertOwners( scope, hql, query -> query, 1, 1, 2 );
		assertOwners( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 1, 2 );
		assertOwners( scope, hql + " offset 1 rows fetch first 2 rows only", query -> query, 1, 2 );
		assertCount( scope, hql, 3 );
	}

	@ParameterizedTest
	@ValueSource(strings = { "tags", "items" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementInJoinPredicate(String collection, SessionFactoryScope scope) {
		final var target = collection.equals( "tags" ) ? "Tag" : "Item";
		final var hql = "select o from Owner o join fetch o.items"
				+ " join " + target + " e on e.id = element(o." + collection + ").id order by o.id";
		assertOwners( scope, hql, query -> query, 1, 1, 2 );
		assertOwners( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 1, 2 );
		assertCount( scope, hql, 3 );
	}

	@ParameterizedTest
	@ValueSource(strings = { "tags", "items" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementInSubquery(String collection, SessionFactoryScope scope) {
		// an implicit join in a subquery is not a join of the rows of the query
		final var target = collection.equals( "tags" ) ? "Tag" : "Item";
		final var hql = "select o from Owner o join fetch o.items"
				+ " where exists (select 1 from " + target + " e where e.id = element(o." + collection + ").id)"
				+ " order by o.id";
		assertOwners( scope, hql, query -> query, 1, 2 );
		assertOwners( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 1 ), 2 );
		assertCount( scope, hql, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementBelowJoinedElement(SessionFactoryScope scope) {
		// the implicit join belongs to the owner of a joined item, and each of its
		// rows is a result for each item of the owner
		final var hql = "select o, element(i.owner.tags).id from Owner o join o.items i join fetch o.items"
				+ " order by o.id";
		assertResults( scope, hql, query -> query, "1/101/2", "1/101/2", "1/102/2", "1/102/2", "2/201/1" );
		assertResults( scope, hql, query -> query.setMaxResults( 4 ), "1/101/2", "1/101/2", "1/102/2", "1/102/2" );
		assertResults( scope, hql, query -> query.setFirstResult( 4 ), "2/201/1" );
		assertCount( scope, hql, 5 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitElementsOfTwoCollections(SessionFactoryScope scope) {
		// each tag of an owner is a result for each item of the owner
		final var hql = "select o, element(o.tags).id from Owner o join fetch o.items"
				+ " where element(o.items).id > 0 order by o.id";
		assertResults( scope, hql, query -> query, "1/101/2", "1/101/2", "1/102/2", "1/102/2", "2/201/1" );
		assertResults( scope, hql, query -> query.setMaxResults( 4 ), "1/101/2", "1/101/2", "1/102/2", "1/102/2" );
		assertResults( scope, hql + " offset 4 rows", query -> query, "2/201/1" );
		assertCount( scope, hql, 5 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void distinctImplicitElementOfOtherCollection(SessionFactoryScope scope) {
		final var hql = "select distinct o, 0 from Owner o join fetch o.items"
				+ " where element(o.tags).id > 0 order by o.id";
		assertResults( scope, hql, query -> query, "1/0/2", "2/0/1" );
		assertResults( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 1 ), "2/0/1" );
	}

	@ParameterizedTest
	@ValueSource(strings = { "tags", "items" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void unionAllOfImplicitElement(String collection, SessionFactoryScope scope) {
		// each row of the implicit join is a result of its operand
		final var hql = "(select o from Owner o join fetch o.items where element(o." + collection + ").id > 0"
				+ " union all select o from Owner o join fetch o.items where o.id = 2) order by 1";
		assertOwners( scope, hql, query -> query, 1, 1, 2, 2 );
		assertOwners( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 1, 2 );
		assertOwners( scope, hql, query -> query.setFirstResult( 3 ), 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	@RequiresDialectFeature(feature = UnionCollectionFetchPaginationTest.SupportsIntersectAll.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void intersectAllOfImplicitElement(SessionFactoryScope scope) {
		// each operand returns the first owner twice, and so does their intersection
		final var operand = "select o from Owner o join fetch o.items where element(o.tags).id > 0";
		final var hql = "(" + operand + " intersect all " + operand + ") order by 1";
		assertOwners( scope, hql, query -> query, 1, 1, 2 );
		assertOwners( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 1, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsExceptAll.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnionInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void exceptAllOfImplicitElement(SessionFactoryScope scope) {
		// the first operand returns the first owner twice, and the second never returns it
		final var hql = "(select o from Owner o join fetch o.items where element(o.tags).id > 0"
				+ " except all select o from Owner o join fetch o.items where o.id = 2) order by 1";
		assertOwners( scope, hql, query -> query, 1, 1 );
		assertOwners( scope, hql, query -> query.setFirstResult( 1 ), 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUnion.class)
	void unionOfImplicitElement(SessionFactoryScope scope) {
		// a union removes the results which repeat an owner
		final var hql = "(select o from Owner o join fetch o.items where element(o.tags).id > 0"
				+ " union select o from Owner o join fetch o.items where o.id = 2) order by 1";
		assertOwners( scope, hql, query -> query, 1, 2 );
		assertOwners( scope, hql, query -> query.setFirstResult( 1 ).setMaxResults( 1 ), 2 );
	}

	private static void assertCount(SessionFactoryScope scope, String hql, long count) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( hql, Object.class ).getResultCount()
		).isEqualTo( count ) );
	}

	/// Asserts that the given query returns the owners with the given ids, in
	/// order, as a list and as a stream, each with every one of its items.
	private static void assertOwners(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Owner>> limit,
			Integer... ids) {
		scope.inTransaction( session -> assertOwners(
				limit.apply( session.createSelectionQuery( hql, Owner.class ) ).getResultList(),
				ids
		) );
		scope.inTransaction( session -> {
			try ( var stream = limit.apply( session.createSelectionQuery( hql, Owner.class ) ).getResultStream() ) {
				assertOwners( stream.toList(), ids );
			}
		} );
	}

	private static void assertOwners(List<Owner> owners, Integer... ids) {
		assertThat( owners ).extracting( owner -> owner.id ).containsExactly( ids );
		for ( var owner : owners ) {
			assertThat( Hibernate.isInitialized( owner.items ) ).isTrue();
			assertThat( owner.items ).hasSize( 3 - owner.id );
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"(select o from Owner o join fetch o.items order by o.id limit 2) order by 1 desc",
			"(select o from Owner o join fetch o.items order by o.id desc limit :limit) limit 3"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void parenthesizedCollectionFetch(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var query = session.createSelectionQuery( hql, Owner.class );
			if ( hql.contains( ":limit" ) ) {
				query.setParameter( "limit", 2 );
			}
			final var owners = query.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 2, 1 );
			for ( var owner : owners ) {
				assertThat( Hibernate.isInitialized( owner.items ) ).isTrue();
				assertThat( owner.items ).hasSize( 3 - owner.id );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void nestedParenthesizedCollectionFetch(SessionFactoryScope scope) {
		final var limited = "(select o from Owner o left join fetch o.items order by o.id limit :limit)";
		final var offset = "(" + limited + " offset 1) limit 1";
		assertOwners( scope, offset, query -> query.setParameter( "limit", 3 ).setMaxResults( 2 ), 2, 3 );
		assertOwners( scope, offset, query -> query.setParameter( "limit", 3 ).setFirstResult( 1 ), 3 );
		final var capped = "(" + limited + " limit 2) offset 1";
		assertOwners( scope, capped, query -> query.setParameter( "limit", 3 ).setMaxResults( 3 ), 1, 2 );
		assertOwners( scope, capped, query -> query.setParameter( "limit", 3 ).setFirstResult( 2 ) );
		scope.inSession( session -> {
			final var owners = session.createSelectionQuery(
							"((select o from Owner o join fetch o.items order by o.id desc limit :limit) offset 1) limit 1",
							Owner.class
					)
					.setParameter( "limit", 2 )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1 );
			assertThat( owners.get( 0 ).items ).hasSize( 2 );
			// the 'offset' of the nested query cannot be applied in memory
			assertThatThrownBy( () -> session.createSelectionQuery(
							"((select o from Owner o join fetch o.items order by o.id desc limit :limit) offset :offset) limit 1",
							Owner.class
					)
					.setParameter( "limit", 2 )
					.setParameter( "offset", 1 )
					.getResultList() )
					.hasMessageContaining( "nested within it cannot be applied" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void nestedLimitWithInMemoryHint(SessionFactoryScope scope) {
		// The hint applies only to the outer limit.
		assertOwners(
				scope,
				"(select o from Owner o join fetch o.items order by o.id desc limit 1) limit 3",
				query -> query.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ),
				2
		);
		assertOwners(
				scope,
				"(select o from Owner o join o.tags t join fetch o.items order by t.id offset 1) limit 3",
				query -> query.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, true ),
				1, 2
		);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"((select o from Owner o left join fetch o.items where o.id < 3"
					+ " union select o from Owner o left join fetch o.items where o.id = 3) order by 1 limit 1) limit 3",
			"((select o from Owner o left join fetch o.items where o.id < 3"
					+ " union all select o from Owner o left join fetch o.items where o.id = 3) order by 1 limit 1) limit 3"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21442")
	void rejectsNestedPaginationInMemory(String hql, SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () ->
				session.createSelectionQuery( hql, Owner.class ).getResultList() )
				.isInstanceOf( QueryException.class )
				.hasMessageContaining( "nested within it cannot be applied" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"join o.items i where i.id > 0",
			"where element(o.items).id > 0"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21419")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOrderByInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void parenthesizedCollectionFetchWithRepeatedOwner(String restriction, SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var owners = session.createSelectionQuery(
							"(select o from Owner o join fetch o.items " + restriction
									+ " order by o.id limit :limit) limit 3",
							Owner.class
					)
					.setParameter( "limit", 2 )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			for ( var owner : owners ) {
				assertThat( Hibernate.isInitialized( owner.items ) ).isTrue();
				assertThat( owner.items ).hasSize( 2 );
			}
		} );
	}

	/// Asserts the results of the given query, as a list, as a stream, and as
	/// a scrollable result, each as the owner id, the selected value, and the
	/// number of fetched items. The query is ordered by owner alone, and so
	/// the results of one owner come in any order.
	private static void assertResults(
			SessionFactoryScope scope,
			String hql,
			UnaryOperator<SelectionQuery<Object[]>> limit,
			String... expected) {
		scope.inTransaction( session -> assertRows(
				limit.apply( session.createSelectionQuery( hql, Object[].class ) ).getResultList(),
				expected
		) );
		scope.inTransaction( session -> {
			try ( var stream = limit.apply( session.createSelectionQuery( hql, Object[].class ) ).getResultStream() ) {
				assertRows( stream.toList(), expected );
			}
		} );
		scope.inTransaction( session -> {
			final List<Object[]> rows = new ArrayList<>();
			try ( var results = limit.apply( session.createSelectionQuery( hql, Object[].class ) )
					.scroll( ScrollMode.FORWARD_ONLY ) ) {
				while ( results.next() ) {
					rows.add( results.get() );
				}
			}
			assertRows( rows, expected );
		} );
	}

	private static void assertRows(List<Object[]> rows, String... expected) {
		assertThat( rows )
				.extracting( row -> {
					final var owner = (Owner) row[0];
					assertThat( Hibernate.isInitialized( owner.items ) ).isTrue();
					final Object value =
							row[1] instanceof Item item ? item.id
									: row[1] instanceof Tag tag ? tag.id
									: row[1];
					return owner.id + "/" + value + "/" + owner.items.size();
				} )
				.containsExactlyInAnyOrder( expected );
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Integer id;
		@OneToMany(mappedBy = "owner")
		Set<Item> items = new HashSet<>();
		@OneToMany(mappedBy = "owner")
		Set<Tag> tags = new HashSet<>();
	}

	@Entity(name = "Item")
	static class Item {
		@Id
		Integer id;
		@ManyToOne
		Owner owner;
	}

	@Entity(name = "Tag")
	static class Tag {
		@Id
		Integer id;
		@ManyToOne
		Owner owner;
	}
}
