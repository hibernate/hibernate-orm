package org.hibernate.orm.test.pagination;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.Hibernate;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// A query which fetches a collection and has a window function, in its
/// select list or its order by clause, is paginated in a derived table.
/// A separate ordinary join supplies collection elements used by selected
/// window functions, while the fetch join initializes the complete collection.
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationWindowFunctionTest.Owner.class,
		CollectionFetchPaginationWindowFunctionTest.Item.class
})
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
@Jira("https://hibernate.atlassian.net/browse/HHH-21394")
class CollectionFetchPaginationWindowFunctionTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// owner 1 has two items, owner 2 has one, owner 3 has none
			for ( int id = 1; id <= 3; id++ ) {
				var owner = new Owner();
				owner.id = id;
				session.persist( owner );
				for ( int i = 1; i <= 3 - id; i++ ) {
					var item = new Item();
					item.id = id * 10 + i;
					item.owner = owner;
					session.persist( item );
				}
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void selectedAggregateWindowWithOffset(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Object[]> rows = session.createSelectionQuery(
					"select o, count(*) over () from Owner o left join fetch o.items order by o.id offset 1 rows",
					Object[].class ).getResultList();
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).id ).containsExactly( 2, 3 );
			// the window counts the owners, not the rows of the fetched collection
			assertThat( rows ).extracting( row -> ( (Number) row[1] ).intValue() ).containsExactly( 3, 3 );
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).items.size() ).containsExactly( 1, 0 );
		} );
	}

	@Test
	void selectedWindowFunctionWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Object[]> rows = session.createSelectionQuery(
					"select o, row_number() over (order by o.id) from Owner o left join fetch o.items "
							+ "order by o.id fetch first 2 rows only",
					Object[].class ).getResultList();
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).id ).containsExactly( 1, 2 );
			assertThat( rows ).extracting( row -> ( (Number) row[1] ).intValue() ).containsExactly( 1, 2 );
			assertThat( rows ).allSatisfy( row -> assertThat( Hibernate.isInitialized( ( (Owner) row[0] ).items ) ).isTrue() );
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).items.size() ).containsExactly( 2, 1 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFrames.class)
	void selectedWindowFunctionWithFrame(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Object[]> rows = session.createSelectionQuery(
					"select o, sum(o.id) over (order by o.id rows between 1 preceding and current row) "
							+ "from Owner o left join fetch o.items order by o.id offset 1 rows",
					Object[].class ).getResultList();
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).id ).containsExactly( 2, 3 );
			assertThat( rows ).extracting( row -> ( (Number) row[1] ).intValue() ).containsExactly( 3, 5 );
		} );
	}

	@Test
	void windowFunctionInOrderByWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Owner> owners = session.createSelectionQuery(
							"select o from Owner o left join fetch o.items "
									+ "order by max(o.id) over (partition by o.id) desc fetch first 2 rows only",
							Owner.class )
					.getResultList();
			assertThat( owners ).extracting( o -> o.id ).containsExactly( 3, 2 );
			assertThat( owners ).extracting( o -> o.items.size() ).containsExactly( 0, 1 );
		} );
	}

	@Test
	void windowFunctionInOrderByCountsOwners(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// the window counts one row for each owner, not one for each of its items
			final List<Owner> owners = session.createSelectionQuery(
							"select o from Owner o left join fetch o.items "
									+ "order by count(*) over (partition by o.id), o.id fetch first 2 rows only",
							Owner.class )
					.getResultList();
			assertThat( owners ).extracting( o -> o.id ).containsExactly( 1, 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void windowOrderedByJoinedElement(SessionFactoryScope scope) {
		final String hql = "select o, count(i.id) over (order by i.id)"
				+ " from Owner o join o.items i left join fetch o.items order by o.id";
		scope.inTransaction( session -> {
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql + " fetch first 2 rows only", Object[].class ).getResultList(),
					"1/1/2", "1/2/2"
			);
			// the window counts the items of every owner, and not just those of the page
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql + " offset 2 rows", Object[].class ).getResultList(),
					"2/3/1"
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFrames.class)
	void windowFrameOverJoinedElements(SessionFactoryScope scope) {
		final String hql =
				"select o, sum(i.id) over (partition by o.id order by i.id rows between 1 preceding and current row) "
						+ "from Owner o join o.items i left join fetch o.items order by o.id";
		scope.inTransaction( session -> {
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql + " fetch first 2 rows only", Object[].class ).getResultList(),
					"1/11/2", "1/23/2"
			);
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql + " offset 2 rows", Object[].class ).getResultList(),
					"2/21/1"
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void filteredWindowOverJoinedElements(SessionFactoryScope scope) {
		final String hql = "select o, count(i.id) filter (where i.id < 20) over () "
				+ "from Owner o join o.items i left join fetch o.items order by o.id";
		scope.inTransaction( session -> {
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql + " fetch first 2 rows only", Object[].class ).getResultList(),
					"1/2/2", "1/2/2"
			);
			// the items of the first owner are counted, though it is not in the page
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql + " offset 2 rows", Object[].class ).getResultList(),
					"2/2/1"
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void windowOverJoinedElementsWithQueryOptionLimit(SessionFactoryScope scope) {
		final String hql = "select o, count(i.id) over () from Owner o join o.items i left join fetch o.items order by o.id";
		scope.inTransaction( session -> {
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql, Object[].class ).setMaxResults( 2 ).getResultList(),
					"1/3/2", "1/3/2"
			);
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql, Object[].class ).setFirstResult( 2 ).getResultList(),
					"2/3/1"
			);
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql, Object[].class )
							.setFirstResult( 1 )
							.setMaxResults( 1 )
							.getResultList(),
					"1/3/2"
			);
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21413")
	void windowOverElementsOfSeparateOuterJoin(SessionFactoryScope scope) {
		// an owner with no items is a result too
		final String hql = "select o, count(i.id) over () from Owner o left join o.items i left join fetch o.items order by o.id";
		scope.inTransaction( session -> {
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql, Object[].class ).getResultList(),
					"1/3/2", "1/3/2", "2/3/1", "3/3/0"
			);
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql + " offset 2 rows", Object[].class ).getResultList(),
					"2/3/1", "3/3/0"
			);
			assertOwnerValueAndItems(
					session.createSelectionQuery( hql, Object[].class )
							.setFirstResult( 3 )
							.setMaxResults( 5 )
							.getResultList(),
					"3/3/0"
			);
		} );
	}

	/// Asserts the results of a query whose window function refers to the
	/// elements of an ordinary join, and so has a result for each of
	/// its elements, as the owner id, the value of the window function, and
	/// the number of fetched items. The results are ordered by owner alone.
	private static void assertOwnerValueAndItems(List<Object[]> rows, String... expected) {
		assertThat( rows )
				.extracting( row -> {
					final var owner = (Owner) row[0];
					assertThat( Hibernate.isInitialized( owner.items ) ).isTrue();
					return owner.id + "/" + ( (Number) row[1] ).intValue() + "/" + owner.items.size();
				} )
				.containsExactlyInAnyOrder( expected );
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Integer id;
		@OneToMany(mappedBy = "owner")
		Set<Item> items = new HashSet<>();
	}

	@Entity(name = "Item")
	static class Item {
		@Id
		Integer id;
		@ManyToOne
		Owner owner;
	}
}
