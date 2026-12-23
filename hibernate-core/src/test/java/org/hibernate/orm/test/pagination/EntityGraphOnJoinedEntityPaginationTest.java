package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.JoinType;

import org.hibernate.Hibernate;
import org.hibernate.ScrollMode;
import org.hibernate.Session;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.graph.RootGraph;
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
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pagination of a query which fetches a collection of an entity which is not
 * its root: a joined entity, an entity reached by an implicit join, an element
 * of a joined collection, or an embeddable. The collection is fetched by an
 * entity graph, or by a join fetch. The limit applies to the rows of the query
 * as written, and every entity returned comes with its complete collection,
 * whether the query returns the entity itself, or an array or tuple which
 * holds it.
 */
@DomainModel(annotatedClasses = {
		EntityGraphOnJoinedEntityPaginationTest.Holder.class,
		EntityGraphOnJoinedEntityPaginationTest.Owner.class,
		EntityGraphOnJoinedEntityPaginationTest.Child.class,
		EntityGraphOnJoinedEntityPaginationTest.Toy.class
})
@SessionFactory(useCollectingStatementInspector = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-21375")
@Jira("https://hibernate.atlassian.net/browse/HHH-21377")
class EntityGraphOnJoinedEntityPaginationTest {

	static final String JOINED_OWNER = "select o from Holder h join h.owner o order by o.id";
	static final String JOINED_CHILD = "select c from Owner o join o.children c order by c.id";

	static final List<Integer> OWNER_IDS = List.of( 1, 2, 3, 4 );
	static final List<Integer> CHILD_IDS = List.of( 11, 12, 21, 22, 31, 32, 41, 42 );

	static final List<Case<?>> CASES = List.of(
			owners(
					"entity graph on a joined entity",
					session -> session.createSelectionQuery( JOINED_OWNER, Owner.class )
							.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) ),
					owner -> owner.children
			),
			owners(
					"join fetch on a joined entity",
					session -> session.createSelectionQuery(
							"select o from Holder h join h.owner o join fetch o.children order by o.id",
							Owner.class
					),
					owner -> owner.children
			),
			owners(
					"entity graph on an implicitly joined entity",
					session -> session.createSelectionQuery( "select h.owner from Holder h order by h.id", Owner.class )
							.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) ),
					owner -> owner.children
			),
			owners(
					"entity graph on an entity implicitly joined in an on clause",
					session -> session.createSelectionQuery(
									"select h.owner from Holder h join Holder g on g.owner.name = h.owner.name order by h.id",
									Owner.class
							)
							.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) ),
					owner -> owner.children
			),
			owners(
					"entity graph on an embeddable of a joined entity",
					session -> session.createSelectionQuery( JOINED_OWNER, Owner.class )
							.setHint( GraphSemantic.FETCH.getJakartaHintName(), phones( session ) ),
					owner -> owner.address.phones
			),
			owners(
					"join fetch on an embeddable",
					session -> session.createSelectionQuery(
							"select o from Owner o left join fetch o.address.phones order by o.id",
							Owner.class
					),
					owner -> owner.address.phones
			),
			owners(
					"join fetch on a fetched join of an embeddable",
					session -> session.createSelectionQuery(
							"select o from Owner o join fetch o.address a left join fetch a.phones order by o.id",
							Owner.class
					),
					owner -> owner.address.phones
			),
			owners(
					"join fetch on an aliased join of an embeddable",
					session -> session.createSelectionQuery(
							"select o from Owner o join o.address a left join fetch a.phones order by o.id",
							Owner.class
					),
					owner -> owner.address.phones
			),
			owners(
					"criteria fetch on a join of an embeddable",
					session -> {
						final var builder = session.getCriteriaBuilder();
						final var query = builder.createQuery( Owner.class );
						final var owner = query.from( Owner.class );
						owner.join( "address" ).fetch( "phones", JoinType.LEFT );
						query.select( owner ).orderBy( builder.asc( owner.get( "id" ) ) );
						return session.createSelectionQuery( query );
					},
					owner -> owner.address.phones
			),
			children(
					"entity graph on an element of a joined collection",
					session -> {
						final var graph = session.createEntityGraph( Child.class );
						graph.addAttributeNodes( "toys" );
						return session.createSelectionQuery( JOINED_CHILD, Child.class )
								.setHint( GraphSemantic.FETCH.getJakartaHintName(), graph );
					}
			),
			children(
					"join fetch on an element of a joined collection",
					session -> session.createSelectionQuery(
							"select c from Owner o join o.children c join fetch c.toys order by c.id",
							Child.class
					)
			),
			arrays(
					"array of a joined entity with a join fetch",
					session -> session.createSelectionQuery(
							"select o from Holder h join h.owner o join fetch o.children order by o.id",
							Object[].class
					),
					row -> ( (Owner) row[0] ).id,
					row -> ( (Owner) row[0] ).children,
					OWNER_IDS
			),
			arrays(
					"array of a joined entity with an entity graph",
					session -> session.createSelectionQuery( JOINED_OWNER, Object[].class )
							.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) ),
					row -> ( (Owner) row[0] ).id,
					row -> ( (Owner) row[0] ).children,
					OWNER_IDS
			),
			arrays(
					"array of an implicitly joined entity with an entity graph",
					session -> session.createSelectionQuery( "select h.owner from Holder h order by h.id", Object[].class )
							.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) ),
					row -> ( (Owner) row[0] ).id,
					row -> ( (Owner) row[0] ).children,
					OWNER_IDS
			),
			arrays(
					"array of a joined entity and its state with a join fetch",
					session -> session.createSelectionQuery(
							"select o, o.name from Holder h join h.owner o join fetch o.children order by o.id",
							Object[].class
					),
					row -> ( (Owner) row[0] ).id,
					row -> ( (Owner) row[0] ).children,
					OWNER_IDS
			),
			arrays(
					"array of an element of a joined collection with a join fetch",
					session -> session.createSelectionQuery(
							"select c from Owner o join o.children c join fetch c.toys order by c.id",
							Object[].class
					),
					row -> ( (Child) row[0] ).id,
					row -> ( (Child) row[0] ).toys,
					CHILD_IDS
			),
			new Case<>(
					"tuple of a joined entity with a join fetch",
					session -> session.createSelectionQuery(
							"select o from Holder h join h.owner o join fetch o.children order by o.id",
							Tuple.class
					),
					tuple -> tuple.get( 0, Owner.class ).id,
					tuple -> tuple.get( 0, Owner.class ).children,
					OWNER_IDS
			)
	);

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 4; id++ ) {
				final var owner = new Owner();
				owner.id = id;
				owner.name = "owner " + id;
				owner.address = new Address();
				owner.address.city = "city " + id;
				owner.address.phones.add( "1-" + id );
				owner.address.phones.add( "2-" + id );
				session.persist( owner );
				final var holder = new Holder();
				holder.id = id;
				holder.owner = owner;
				session.persist( holder );
				for ( int i = 1; i <= 2; i++ ) {
					final var child = new Child();
					child.id = id * 10 + i;
					child.owner = owner;
					session.persist( child );
					for ( int j = 1; j <= 2; j++ ) {
						final var toy = new Toy();
						toy.id = child.id * 10 + j;
						toy.child = child;
						session.persist( toy );
					}
				}
			}
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void withoutCollectionFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( JOINED_OWNER, Owner.class )
						.setFirstResult( 1 )
						.setMaxResults( 2 )
						.getResultList() )
				.extracting( owner -> owner.id )
				.containsExactly( 2, 3 ) );
	}

	@ParameterizedTest
	@CsvSource({
			"false, false, false",
			"false, false, true",
			"true, false, false",
			"true, false, true",
			"false, true, false",
			"false, true, true"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21378")
	void repeatedJoinedOwner(
			boolean fetchJoin,
			boolean entityGraph,
			boolean inMemory,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			session.getTransaction().markRollbackOnly();
			var holder = new Holder();
			holder.id = 5;
			holder.owner = session.getReference( Owner.class, 1 );
			session.persist( holder );
			session.flush();

			var ownerIds = List.of( 1, 2, 3, 4, 1 );
			for ( int first : new int[] { 0, 3, 4 } ) {
				var expectedIds = ownerIds.subList( first, ownerIds.size() );
				for ( boolean stream : new boolean[] { false, true } ) {
					session.clear();
					var query = session.createSelectionQuery(
							"select o from Holder h join h.owner o"
									+ ( fetchJoin ? " join fetch o.children" : "" )
									+ " order by h.id",
							Owner.class
					)
							.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory )
							.setFirstResult( first );
					if ( first > 0 ) {
						query.setMaxResults( expectedIds.size() );
					}
					if ( entityGraph ) {
						query.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) );
					}
					List<Owner> results;
					if ( stream ) {
						try ( var rows = query.getResultStream() ) {
							results = rows.toList();
						}
					}
					else {
						results = query.getResultList();
					}
					assertThat( results )
							.as( "offset %s, stream %s", first, stream )
							.extracting( owner -> owner.id )
							.containsExactlyElementsOf( expectedIds );
					if ( fetchJoin || entityGraph ) {
						assertThat( results ).allSatisfy( owner -> {
							assertThat( Hibernate.isInitialized( owner.children ) ).isTrue();
							assertThat( owner.children ).extracting( child -> child.id )
									.containsExactlyInAnyOrder( owner.id * 10 + 1, owner.id * 10 + 2 );
						} );
					}
				}
			}
		} );
	}

	@Test
	void entityGraphOfEntityWhichIsNotSelected(SessionFactoryScope scope) {
		// the entity graph fetches nothing, and so there is no derived table to limit
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select o.id from Owner o order by o.id", Integer.class )
					.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) )
					.setFirstResult( 1 )
					.setMaxResults( 2 )
					.getResultList() )
					.containsExactly( 2, 3 );
			try ( var stream = session.createSelectionQuery( "select o.id from Owner o order by o.id", Integer.class )
					.setHint( GraphSemantic.FETCH.getJakartaHintName(), children( session ) )
					.setFirstResult( 1 )
					.setMaxResults( 2 )
					.getResultStream() ) {
				assertThat( stream.toList() ).containsExactly( 2, 3 );
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void unpaginated(SessionFactoryScope scope) {
		assertPage( scope, query -> query, 0, Integer.MAX_VALUE );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void maxResults(SessionFactoryScope scope) {
		assertPage( scope, query -> query.setMaxResults( 2 ), 0, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void firstResult(SessionFactoryScope scope) {
		assertPage( scope, query -> query.setFirstResult( 3 ), 3, Integer.MAX_VALUE );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void firstResultAndMaxResults(SessionFactoryScope scope) {
		assertPage( scope, query -> query.setFirstResult( 1 ).setMaxResults( 2 ), 1, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void paginatesInDerivedTable(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		for ( var testCase : CASES ) {
			inspector.clear();
			scope.inTransaction( session ->
					testCase.query.apply( session ).setFirstResult( 1 ).setMaxResults( 2 ).getResultList() );
			scope.inTransaction( session -> {
				try ( var results = testCase.query.apply( session ).setFirstResult( 1 ).getResultStream() ) {
					results.toList();
				}
			} );
			// the collection is fetched by the one query, which limits its rows in a derived table
			assertThat( inspector.getSqlQueries() )
					.as( testCase.name )
					.hasSize( 2 )
					.allMatch( sql -> sql.contains( " from (select " ) );
		}
	}

	private static void assertPage(
			SessionFactoryScope scope,
			UnaryOperator<SelectionQuery<?>> pagination,
			int first,
			int max) {
		for ( var testCase : CASES ) {
			assertPage( scope, testCase, pagination, first, max );
		}
	}

	private static <T> void assertPage(
			SessionFactoryScope scope,
			Case<T> testCase,
			UnaryOperator<SelectionQuery<?>> pagination,
			int first,
			int max) {
		final var expectedIds = testCase.ids.stream().skip( first ).limit( max ).toList();
		for ( boolean inMemory : new boolean[] { false, true } ) {
			final Function<Session, SelectionQuery<T>> query = session -> {
				final var selectionQuery =
						testCase.query.apply( session )
								.setHint( HibernateHints.HINT_LIMIT_IN_MEMORY, inMemory );
				pagination.apply( selectionQuery );
				return selectionQuery;
			};
			final String description = testCase.name + ( inMemory ? ", in memory" : "" );
			scope.inTransaction( session ->
					testCase.assertResults( description + ", list", query.apply( session ).getResultList(), expectedIds ) );
			scope.inTransaction( session -> {
				try ( var results = query.apply( session ).getResultStream() ) {
					testCase.assertResults( description + ", stream", results.toList(), expectedIds );
				}
			} );
			scope.inTransaction( session -> {
				final List<T> scrolled = new ArrayList<>();
				try ( var results = query.apply( session ).scroll( ScrollMode.FORWARD_ONLY ) ) {
					while ( results.next() ) {
						scrolled.add( results.get() );
					}
				}
				testCase.assertResults( description + ", scroll", scrolled, expectedIds );
			} );
		}
	}

	private static Case<Owner> owners(
			String name,
			Function<Session, SelectionQuery<Owner>> query,
			Function<Owner, Collection<?>> fetched) {
		return new Case<>( name, query, owner -> owner.id, fetched, OWNER_IDS );
	}

	private static Case<Child> children(String name, Function<Session, SelectionQuery<Child>> query) {
		return new Case<>( name, query, child -> child.id, child -> child.toys, CHILD_IDS );
	}

	private static Case<Object[]> arrays(
			String name,
			Function<Session, SelectionQuery<Object[]>> query,
			Function<Object[], Integer> id,
			Function<Object[], Collection<?>> fetched,
			List<Integer> ids) {
		return new Case<>( name, query, id, fetched, ids );
	}

	private static RootGraph<Owner> children(Session session) {
		final var graph = session.createEntityGraph( Owner.class );
		graph.addAttributeNodes( "children" );
		return graph;
	}

	private static RootGraph<Owner> phones(Session session) {
		final var graph = session.createEntityGraph( Owner.class );
		graph.addSubgraph( "address" ).addAttributeNodes( "phones" );
		return graph;
	}

	record Case<T>(
			String name,
			Function<Session, SelectionQuery<T>> query,
			Function<T, Integer> id,
			Function<T, Collection<?>> fetched,
			List<Integer> ids) {

		void assertResults(String description, List<T> results, List<Integer> expectedIds) {
			assertThat( results ).as( description ).extracting( id ).containsExactlyElementsOf( expectedIds );
			assertThat( results ).as( description ).allSatisfy( result -> {
				final var collection = fetched.apply( result );
				assertThat( Hibernate.isInitialized( collection ) ).isTrue();
				assertThat( collection ).hasSize( 2 );
			} );
		}
	}

	@Entity(name = "Holder")
	static class Holder {
		@Id
		Integer id;
		@ManyToOne
		Owner owner;
	}

	@Embeddable
	static class Address {
		String city;
		@ElementCollection
		Set<String> phones = new HashSet<>();
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		Integer id;
		String name;
		@Embedded
		Address address;
		@OneToMany(mappedBy = "owner")
		Set<Child> children = new HashSet<>();
	}

	@Entity(name = "Child")
	static class Child {
		@Id
		Integer id;
		@ManyToOne
		Owner owner;
		@OneToMany(mappedBy = "child")
		Set<Toy> toys = new HashSet<>();
	}

	@Entity(name = "Toy")
	static class Toy {
		@Id
		Integer id;
		@ManyToOne
		Child child;
	}
}
