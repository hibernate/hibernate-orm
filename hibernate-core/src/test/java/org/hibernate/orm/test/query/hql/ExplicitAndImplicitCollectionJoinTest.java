package org.hibernate.orm.test.query.hql;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		ExplicitAndImplicitCollectionJoinTest.Cart.class,
		ExplicitAndImplicitCollectionJoinTest.Item.class
})
@SessionFactory
@JiraKey("HHH-21396")
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
class ExplicitAndImplicitCollectionJoinTest {

	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var items = new Item[5];
			for ( int i = 1; i <= 4; i++ ) {
				items[i] = new Item();
				items[i].id = i;
				items[i].code = String.valueOf( (char) ( 'A' + i - 1 ) );
				session.persist( items[i] );
			}
			var cart1 = new Cart();
			cart1.id = 1;
			cart1.items.add( items[1] );
			cart1.items.add( items[2] );
			var cart2 = new Cart();
			cart2.id = 2;
			cart2.items.add( items[1] );
			cart2.items.add( items[3] );
			var cart3 = new Cart();
			cart3.id = 3;
			session.persist( cart1 );
			session.persist( cart2 );
			session.persist( cart3 );
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"inner | id = 1 | id = 2",
			"left  | id = 1 | id = 2",
			"right | id = 1 | id = 2",
			"inner | code = 'A' | code = 'B'",
			"left  | code = 'A' | code = 'B'",
			"right | code = 'A' | code = 'B'"
	})
	void collectionElementIsIndependentOfExplicitJoinPredicate(
			String joinType,
			String explicitPredicate,
			String implicitPredicate,
			SessionFactoryScope scope
	) {
		var query = "select cart.id, item.id from Cart cart " + joinType
					+ " join cart.items item on item." + explicitPredicate;
		assertEquals(
				List.of( "1:1" ),
				rows( scope, query + " where element(cart.items)." + implicitPredicate )
		);
	}

	@ParameterizedTest
	@ValueSource(strings = { "inner", "left", "right" })
	void collectionElementPreservesExplicitJoinRows(String joinType, SessionFactoryScope scope) {
		assertEquals(
				List.of( "1:1", "1:2" ),
				rows(
						scope,
						"select cart.id, item.id from Cart cart " + joinType
						+ " join cart.items item where element(cart.items).id = 2 order by item.id"
				)
		);
	}

	@Test
	void collectionElementRequiresAnOwner(SessionFactoryScope scope) {
		var query = "select cart.id, item.id from Cart cart right join cart.items item on item.id = 1";
		assertEquals( List.of(), rows( scope, query + " where element(cart.items).code = 'D'" ) );
		assertEquals( List.of( "null:4" ), rows( scope, query + " where element(item).code = 'D'" ) );
	}

	@Test
	void repeatedCollectionElementReferencesUseSameJoin(SessionFactoryScope scope) {
		assertEquals(
				List.of(),
				rows(
						scope,
						"select cart.id, item.id from Cart cart right join cart.items item "
						+ "where element(cart.items).id = 1 and element(cart.items).id = 2"
				)
		);
	}

	@ParameterizedTest
	@ValueSource(strings = { "inner", "left", "right" })
	void elementOfExplicitAliasUsesJoinedElement(String joinType, SessionFactoryScope scope) {
		var query = "select cart.id, item.id from Cart cart " + joinType
					+ " join cart.items item on item.code = 'A'";
		assertEquals(
				List.of( "1:1", "2:1" ),
				rows( scope, query + " where element(item).code = 'A' order by cart.id" )
		);
		assertEquals( List.of( "1:1" ), rows( scope, query + " where element(cart.items).code = 'B'" ) );
		var expected = joinType.equals( "right" ) ? List.of( "null:2" ) : List.<String>of();
		assertEquals( expected, rows( scope, query + " where element(item).code = 'B'" ) );
		assertEquals( expected, rows( scope, query + " where item.code = 'B'" ) );
	}

	private List<String> rows(SessionFactoryScope scope, String hql) {
		return scope.fromTransaction( session -> session.createQuery( hql, Object[].class )
				.getResultList().stream()
				.map( row -> row[0] + ":" + row[1] )
				.toList() );
	}

	@Entity(name = "Item")
	static class Item {
		@Id
		long id;

		@Column(unique = true)
		String code;
	}

	@Entity(name = "Cart")
	static class Cart {
		@Id
		long id;

		@ManyToMany
		Set<Item> items = new HashSet<>();
	}
}
