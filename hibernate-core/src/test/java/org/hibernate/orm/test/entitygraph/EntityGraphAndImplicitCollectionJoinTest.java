package org.hibernate.orm.test.entitygraph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.hibernate.Hibernate;
import org.hibernate.QueryException;
import org.hibernate.Session;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.graph.GraphSemantic;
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

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A collection fetched by an entity graph or fetch profile is fetched by a join
/// of its own, and never by an implicit join of the collection, which is a join
/// of the rows of the query, and may be restricted. So the fetch neither loses an
/// element of the collection, nor changes the results of the query.
@DomainModel(annotatedClasses = {
		EntityGraphAndImplicitCollectionJoinTest.Cart.class,
		EntityGraphAndImplicitCollectionJoinTest.Item.class,
		EntityGraphAndImplicitCollectionJoinTest.Line.class
})
@SessionFactory
public class EntityGraphAndImplicitCollectionJoinTest {

	private static final String PROFILE = "cart-collections";

	private static final String SEVERAL_MATCHES =
			"select cart from Cart cart where element(cart.items).code in ('A', 'B') order by cart.id";

	/// The ways in which the items and quantities of a cart are fetched without a fetch join
	private static final List<Fetching> FETCHINGS = List.of(
			new Fetching( "fetch graph", (session, query) -> applyGraph( session, query, GraphSemantic.FETCH ) ),
			new Fetching( "load graph", (session, query) -> applyGraph( session, query, GraphSemantic.LOAD ) ),
			new Fetching( "fetch profile", (session, query) -> session.enableFetchProfile( PROFILE ) )
	);

	@BeforeAll
	void createTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var a = new Item( 1L, "A" );
			final var b = new Item( 2L, "B" );
			final var c = new Item( 3L, "C" );
			session.persist( a );
			session.persist( b );
			session.persist( c );

			final var first = new Cart( 1L );
			first.items.add( a );
			first.items.add( b );
			first.gifts.add( a );
			first.gifts.add( b );
			first.quantities.put( "A", 1 );
			first.quantities.put( "B", 2 );
			session.persist( first );
			session.persist( new Line( 1L, "A", first ) );
			session.persist( new Line( 2L, "B", first ) );

			final var second = new Cart( 2L );
			second.items.add( a );
			second.items.add( c );
			second.gifts.add( a );
			second.gifts.add( c );
			second.quantities.put( "A", 1 );
			second.quantities.put( "C", 3 );
			session.persist( second );
			session.persist( new Line( 3L, "A", second ) );
			session.persist( new Line( 4L, "C", second ) );
		} );
	}

	@AfterAll
	void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinInWhereClause(SessionFactoryScope scope) {
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
						"select cart from Cart cart where element(cart.items).code = 'B'",
						Cart.class
				),
				1L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinInWhereClauseWithExplicitJoin(SessionFactoryScope scope) {
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
						"select cart from Cart cart join cart.items item on item.code = 'A'"
								+ " where element(cart.items).code = 'B'",
						Cart.class
				),
				1L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void implicitJoinInOnClause(SessionFactoryScope scope) {
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
						"select cart from Cart cart join Item other"
								+ " on other.id = element(cart.items).id and other.code = 'B'",
						Cart.class
				),
				1L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinInSubquery(SessionFactoryScope scope) {
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
						"select cart from Cart cart where exists ("
								+ "select other.id from Item other"
								+ " where other.id = element(cart.items).id and other.code = 'B'"
								+ ")",
						Cart.class
				),
				1L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinOfMapKey(SessionFactoryScope scope) {
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
						"select cart from Cart cart where key(cart.quantities) = 'B'",
						Cart.class
				),
				1L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinOfCriteriaPath(SessionFactoryScope scope) {
		assertCarts(
				scope,
				session -> {
					final var builder = session.getCriteriaBuilder();
					final var criteria = builder.createQuery( Cart.class );
					final var root = criteria.from( Cart.class );
					criteria.select( root )
							.where( builder.equal( root.get( "items" ).get( "code" ), "B" ) );
					return session.createSelectionQuery( criteria );
				},
				1L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinWithSeveralMatches(SessionFactoryScope scope) {
		// each row of the implicit join is a result, and the first cart has two
		assertCarts(
				scope,
				session -> session.createSelectionQuery( SEVERAL_MATCHES, Cart.class ),
				1L,
				1L,
				2L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinWithLimit(SessionFactoryScope scope) {
		assertCarts(
				scope,
				session -> session.createSelectionQuery( SEVERAL_MATCHES, Cart.class )
						.setFirstResult( 1 )
						.setMaxResults( 2 ),
				1L,
				2L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	void implicitJoinOfUnfetchedCollection(SessionFactoryScope scope) {
		// the lines are not fetched, and each row of their implicit join is a result
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
						"select cart from Cart cart where element(cart.lines).code in ('A', 'B') order by cart.id",
						Cart.class
				),
				1L,
				1L,
				2L
		);
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
								"select cart from Cart cart where element(cart.lines).code in ('A', 'B')"
										+ " order by cart.id",
								Cart.class
						)
						.setFirstResult( 1 )
						.setMaxResults( 2 ),
				1L,
				2L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void implicitJoinOfUnfetchedBag(SessionFactoryScope scope) {
		// a bag has no key which identifies the rows of its implicit join
		assertCarts(
				scope,
				session -> session.createSelectionQuery(
						"select cart from Cart cart where element(cart.gifts).code in ('A', 'B') order by cart.id",
						Cart.class
				),
				1L,
				1L,
				2L
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21407")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class, reverse = true)
	void implicitJoinOfUnfetchedBagWithoutRowNumbering(SessionFactoryScope scope) {
		for ( var fetching : FETCHINGS ) {
			scope.inTransaction( session -> {
				final var query = session.createSelectionQuery(
						"select cart from Cart cart where element(cart.gifts).code in ('A', 'B') order by cart.id",
						Cart.class
				);
				fetching.applier.accept( session, query );
				assertThatThrownBy( query::getResultList ).as( fetching.name )
						.isInstanceOf( QueryException.class )
						.hasMessageContaining( "joins a collection which may hold an element more than once" );
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinInSelectClause(SessionFactoryScope scope) {
		final var hql =
				"select cart, element(cart.items).code from Cart cart"
						+ " order by cart.id, element(cart.items).code";
		for ( var fetching : FETCHINGS ) {
			scope.inTransaction( session -> {
				final var query = session.createSelectionQuery( hql, Object[].class );
				fetching.applier.accept( session, query );
				final var rows = query.getResultList();
				assertThat( rows ).as( fetching.name )
						.extracting( row -> ( (Cart) row[0] ).id + (String) row[1] )
						.containsExactly( "1A", "1B", "2A", "2C" );
				for ( var row : rows ) {
					assertFetched( fetching.name, (Cart) row[0] );
				}
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	void implicitJoinOfOneToManyBag(SessionFactoryScope scope) {
		assertBagFetched( scope, "lines", cart -> cart.lines.stream().map( line -> line.code ).toList() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21411")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsRowNumbering.class)
	void implicitJoinOfManyToManyBag(SessionFactoryScope scope) {
		assertBagFetched( scope, "gifts", cart -> cart.gifts.stream().map( item -> item.code ).toList() );
	}

	/// The given query has the carts with the given ids as its results, whether or
	/// not anything is fetched, and every element of each fetched collection of a
	/// cart is fetched, and not only the elements which the query restricts.
	private static void assertCarts(
			SessionFactoryScope scope,
			Function<Session, SelectionQuery<Cart>> query,
			Long... ids) {
		scope.inTransaction( session -> {
			final var carts = query.apply( session ).getResultList();
			assertThat( carts ).as( "no fetch" ).extracting( cart -> cart.id ).containsExactly( ids );
		} );
		for ( var fetching : FETCHINGS ) {
			scope.inTransaction( session -> {
				final var cartQuery = query.apply( session );
				fetching.applier.accept( session, cartQuery );
				final var carts = cartQuery.getResultList();
				assertThat( carts ).as( fetching.name ).extracting( cart -> cart.id ).containsExactly( ids );
				for ( var cart : carts ) {
					assertFetched( fetching.name, cart );
				}
			} );
		}
	}

	/// Every cart has an item and a quantity `A`, along with `B` for the first cart,
	/// and `C` for the second
	private static void assertFetched(String fetching, Cart cart) {
		final var code = cart.id == 1L ? "B" : "C";
		assertThat( Hibernate.isInitialized( cart.items ) ).as( fetching ).isTrue();
		assertThat( cart.items ).as( fetching )
				.extracting( item -> item.code )
				.containsExactlyInAnyOrder( "A", code );
		assertThat( Hibernate.isInitialized( cart.quantities ) ).as( fetching ).isTrue();
		assertThat( cart.quantities ).as( fetching ).containsOnlyKeys( "A", code );
	}

	/// A bag has no key which identifies its rows, and so the rows which the fetch
	/// adds to a row of the implicit join must not be added to the bag more than once
	private static void assertBagFetched(
			SessionFactoryScope scope,
			String bag,
			Function<Cart, List<String>> codes) {
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Cart.class );
			graph.addAttributeNodes( bag );
			final var carts =
					session.createSelectionQuery(
									"select cart from Cart cart where element(cart." + bag + ").code in ('A', 'B')"
											+ " order by cart.id",
									Cart.class
							)
							.setEntityGraph( graph, GraphSemantic.FETCH )
							.getResultList();
			assertThat( carts ).extracting( cart -> cart.id ).containsExactly( 1L, 1L, 2L );
			for ( var cart : carts ) {
				assertThat( codes.apply( cart ) ).containsExactlyInAnyOrder( "A", cart.id == 1L ? "B" : "C" );
			}
		} );
	}

	private static void applyGraph(Session session, SelectionQuery<?> query, GraphSemantic semantic) {
		final var graph = session.createEntityGraph( Cart.class );
		graph.addAttributeNodes( "items", "quantities" );
		query.setHint( semantic.getJakartaHintName(), graph );
	}

	private record Fetching(String name, BiConsumer<Session, SelectionQuery<?>> applier) {
	}

	@Entity(name = "Cart")
	@Table(name = "graph_cart")
	@FetchProfile(
			name = PROFILE,
			fetchOverrides = {
					@FetchProfile.FetchOverride(entity = Cart.class, association = "items", mode = FetchMode.JOIN),
					@FetchProfile.FetchOverride(entity = Cart.class, association = "quantities", mode = FetchMode.JOIN)
			}
	)
	public static class Cart {
		@Id
		Long id;

		@ManyToMany
		Set<Item> items = new HashSet<>();

		@ManyToMany
		@JoinTable(name = "graph_cart_gift")
		List<Item> gifts = new ArrayList<>();

		@OneToMany(mappedBy = "cart")
		List<Line> lines = new ArrayList<>();

		@ElementCollection
		Map<String, Integer> quantities = new HashMap<>();

		Cart() {
		}

		Cart(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Item")
	@Table(name = "graph_item")
	public static class Item {
		@Id
		Long id;

		String code;

		Item() {
		}

		Item(Long id, String code) {
			this.id = id;
			this.code = code;
		}
	}

	@Entity(name = "Line")
	@Table(name = "graph_line")
	public static class Line {
		@Id
		Long id;

		String code;

		@ManyToOne(fetch = FetchType.LAZY)
		Cart cart;

		Line() {
		}

		Line(Long id, String code, Cart cart) {
			this.id = id;
			this.code = code;
			this.cart = cart;
		}
	}
}
