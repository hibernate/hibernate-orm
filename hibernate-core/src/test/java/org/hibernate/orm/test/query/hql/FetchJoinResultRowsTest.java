package org.hibernate.orm.test.query.hql;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.ScrollMode;
import org.hibernate.Session;
import org.hibernate.graph.GraphSemantic;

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

/// An ordinary join has the semantics of a join in SQL, and so a query has
/// a result for each of its rows, even when it repeats an entity. A fetch
/// join never multiplies the results of a query, and the fetched collection
/// holds each of its elements once, even when the owner occurs in several
/// results. An inner fetch join may still filter the results.
@DomainModel(annotatedClasses = {
		FetchJoinResultRowsTest.Owner.class,
		FetchJoinResultRowsTest.Tag.class,
		FetchJoinResultRowsTest.Item.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-20178")
class FetchJoinResultRowsTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// owner 1 has two tags and two items, owner 2 has one item, owner 3 has nothing
			for ( int id = 1; id <= 3; id++ ) {
				final var owner = new Owner();
				owner.id = id;
				session.persist( owner );
			}
			final var owner1 = session.find( Owner.class, 1 );
			final var owner2 = session.find( Owner.class, 2 );
			tag( session, 1, owner1 );
			tag( session, 2, owner1 );
			item( session, 11, owner1 );
			item( session, 12, owner1 );
			item( session, 21, owner2 );
		} );
	}

	private static void tag(Session session, int id, Owner owner) {
		final var tag = new Tag();
		tag.id = id;
		tag.owner = owner;
		session.persist( tag );
	}

	private static void item(Session session, int id, Owner owner) {
		final var item = new Item();
		item.id = id;
		item.owner = owner;
		session.persist( item );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void joinRepeatsEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select o from Owner o join o.tags t order by o.id", Owner.class ).getResultList() )
					.extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( session.createSelectionQuery(
					"select t.owner from Tag t order by t.id", Owner.class ).getResultList() )
					.extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( session.createSelectionQuery(
					"select o from Owner o join o.tags t order by o.id", Owner.class ).getResultStream().toList() )
					.extracting( owner -> owner.id ).containsExactly( 1, 1 );
		} );
	}

	@Test
	void distinctJoinDoesNotRepeatEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select distinct o from Owner o join o.tags t", Owner.class ).getResultList() )
					.extracting( owner -> owner.id ).containsExactly( 1 );
		} );
	}

	@Test
	void leftJoinFetchPreservesResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o left join fetch o.items order by o.id", Owner.class ).getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 2, 3 );
			assertThat( owners ).extracting( owner -> owner.items.size() ).containsExactly( 2, 1, 0 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void leftJoinFetchDoesNotMultiplyJoinedEntities(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.tags t left join fetch o.items order by o.id", Owner.class )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ) ).isSameAs( owners.get( 1 ) );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void leftJoinFetchDoesNotMultiplyTuples(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Object[]> rows = session.createSelectionQuery(
					"select o, t.id from Owner o join o.tags t left join fetch o.items order by o.id, t.id",
					Object[].class ).getResultList();
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).id ).containsExactly( 1, 1 );
			assertThat( rows ).extracting( row -> row[1] ).containsExactly( 1, 2 );
			assertThat( ( (Owner) rows.get( 0 )[0] ).items ).extracting( item -> item.id )
					.containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void leftJoinFetchOfNavigatedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Tag t join t.owner o left join fetch o.items order by t.id", Owner.class )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21389")
	void aggregateIgnoresFetchedRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// a fetch join adds no rows to the query, and so no input to its aggregates
			final var counted = session.createSelectionQuery(
					"select o, count(*) from Owner o left join fetch o.items group by o order by o.id",
					Object[].class );
			assertThat( counted.getResultList() ).extracting( row -> row[1] ).containsExactly( 1L, 1L, 1L );
			assertThat( counted.getResultCount() ).isEqualTo( 3 );
			final var filtered = session.createSelectionQuery(
					"select o, count(*) from Owner o join fetch o.items group by o order by o.id",
					Object[].class );
			assertThat( filtered.getResultList() ).extracting( row -> row[1] ).containsExactly( 1L, 1L );
			assertThat( filtered.getResultCount() ).isEqualTo( 2 );
			final var having = session.createSelectionQuery(
					"select o from Owner o left join fetch o.items group by o having count(*) = 1 order by o.id",
					Owner.class );
			assertThat( having.getResultList() ).extracting( owner -> owner.id ).containsExactly( 1, 2, 3 );
			assertThat( having.getResultCount() ).isEqualTo( 3 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void innerJoinFetchFilters(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o join fetch o.items order by o.id", Owner.class ).getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 2 );
			final var joined = session.createSelectionQuery(
					"select o from Owner o join o.tags t join fetch o.items order by o.id", Owner.class )
					.getResultList();
			assertThat( joined ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( joined.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void distinctWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select distinct o from Owner o join o.tags t left join fetch o.items", Owner.class )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1 );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void paginatedJoinWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.tags t left join fetch o.items order by o.id, t.id", Owner.class )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
			final var offset = session.createSelectionQuery(
					"select o from Owner o join o.tags t left join fetch o.items order by o.id, t.id", Owner.class )
					.setFirstResult( 1 )
					.setMaxResults( 5 )
					.getResultList();
			assertThat( offset ).extracting( owner -> owner.id ).containsExactly( 1 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21410")
	void paginatedEntityJoinWrittenAfterFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// the join of the entity belongs to the rows which are limited, even though it follows the fetch
			final var rows = session.createSelectionQuery(
					"select o, i.id from Owner o left join fetch o.tags join Item i on i.owner.id = o.id order by i.id",
					Object[].class )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).id ).containsExactly( 1, 1 );
			assertThat( rows ).extracting( row -> row[1] ).containsExactly( 11, 12 );
			assertThat( ( (Owner) rows.get( 0 )[0] ).tags ).extracting( tag -> tag.id ).containsExactlyInAnyOrder( 1, 2 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void streamedJoinWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.tags t left join fetch o.items order by o.id, t.id", Owner.class )
					.getResultStream().toList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void scrolledJoinWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final List<Object[]> rows = new ArrayList<>();
			try ( var results = session.createSelectionQuery(
					"select o, t.id from Owner o join o.tags t left join fetch o.items order by o.id, t.id",
					Object[].class ).scroll( ScrollMode.FORWARD_ONLY ) ) {
				while ( results.next() ) {
					rows.add( results.get() );
				}
			}
			assertThat( rows ).extracting( row -> ( (Owner) row[0] ).id ).containsExactly( 1, 1 );
			assertThat( rows ).extracting( row -> row[1] ).containsExactly( 1, 2 );
			assertThat( ( (Owner) rows.get( 0 )[0] ).items ).extracting( item -> item.id )
					.containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	void lockedJoinWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// a locked query has a result for each row of its join, like any other
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.tags t left join fetch o.items order by o.id", Owner.class )
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ) ).isSameAs( owners.get( 1 ) );
			assertThat( session.getLockMode( owners.get( 0 ) ) ).isEqualTo( LockModeType.PESSIMISTIC_WRITE );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsOnly( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	void lockedPaginatedFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o left join fetch o.items order by o.id", Owner.class )
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 2 );
			assertThat( owners ).allSatisfy( owner ->
					assertThat( session.getLockMode( owner ) ).isEqualTo( LockModeType.PESSIMISTIC_WRITE ) );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21397")
	void lockedPaginatedJoinWithFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.tags t left join fetch o.items order by o.id, t.id", Owner.class )
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ) ).isSameAs( owners.get( 1 ) );
			assertThat( session.getLockMode( owners.get( 0 ) ) ).isEqualTo( LockModeType.PESSIMISTIC_WRITE );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21397")
	void lockedPaginatedJoinWithInnerFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// the rows of the join are numbered in the derived table, which no
			// database can lock, even when it can lock a derived table which limits its rows
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.tags t join fetch o.items order by o.id, t.id", Owner.class )
					.setLockMode( LockModeType.PESSIMISTIC_WRITE )
					.setMaxResults( 2 )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ) ).isSameAs( owners.get( 1 ) );
			assertThat( session.getLockMode( owners.get( 0 ) ) ).isEqualTo( LockModeType.PESSIMISTIC_WRITE );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void entityGraphDoesNotMultiplyResults(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNodes( "items" );
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.tags t order by o.id", Owner.class )
					.setEntityGraph( graph, GraphSemantic.LOAD )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1 );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWindowFunctions.class)
	void entityGraphOfJoinedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNodes( "items" );
			final var owners = session.createSelectionQuery(
					"select o from Owner o join o.items i order by i.id", Owner.class )
					.setEntityGraph( graph, GraphSemantic.LOAD )
					.getResultList();
			assertThat( owners ).extracting( owner -> owner.id ).containsExactly( 1, 1, 2 );
			assertThat( owners.get( 0 ).items ).extracting( item -> item.id ).containsExactlyInAnyOrder( 11, 12 );
		} );
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Integer id;
		@OneToMany(mappedBy = "owner")
		Set<Tag> tags = new HashSet<>();
		// a bag, which would hold an element once for each row it is read from
		@OneToMany(mappedBy = "owner")
		List<Item> items = new ArrayList<>();
	}

	@Entity(name = "Tag")
	static class Tag {
		@Id
		Integer id;
		@ManyToOne
		Owner owner;
	}

	@Entity(name = "Item")
	static class Item {
		@Id
		Integer id;
		@ManyToOne
		Owner owner;
	}
}
