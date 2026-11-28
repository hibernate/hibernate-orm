package org.hibernate.orm.test.query.hql;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DomainModel(annotatedClasses = {
		MapKeyOuterJoinTest.Warehouse.class,
		MapKeyOuterJoinTest.StockItem.class,
		MapKeyOuterJoinTest.Product.class,
		MapKeyOuterJoinTest.RestrictedItem.class
})
@SessionFactory
@JiraKey("HHH-21308")
class MapKeyOuterJoinTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var keyboard = new Product( 1, "Keyboard" );
			final var monitor = new Product( 2, "Monitor" );
			final var stock = new StockItem();
			stock.id = 1;
			stock.quantity = 10;
			stock.product = keyboard;
			final var warehouse = new Warehouse();
			warehouse.id = 1;
			warehouse.stockQuantities.put( keyboard, 10 );
			warehouse.stockItems.put( keyboard, stock );
			warehouse.allocatedItems.put( keyboard, stock );
			warehouse.sharedItems.put( keyboard, stock );
			warehouse.derivedItems.put( keyboard, stock );
			warehouse.derivedStockItems.put( keyboard, stock );
			session.persist( keyboard );
			session.persist( monitor );
			session.persist( stock );
			session.persist( warehouse );

			final var emptyWarehouse = new Warehouse();
			emptyWarehouse.id = 2;
			session.persist( emptyWarehouse );

			final var items = new RestrictedItem[4];
			for ( int id = 0; id < items.length; id++ ) {
				items[id] = new RestrictedItem();
				items[id].id = id;
				session.persist( items[id] );
			}
			warehouse.restrictedItems.put( items[0], items[1] ); // Hidden key
			warehouse.restrictedItems.put( items[1], items[1] );
			warehouse.restrictedItems.put( items[2], items[1] );
			warehouse.restrictedItems.put( items[3], items[0] ); // Hidden value
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@CsvSource({
			"stockQuantities, s",
			"stockItems, s.quantity",
			"allocatedItems, s.quantity",
			"sharedItems, s.quantity"
	})
	void rightJoinExcludesUnassociatedKeysAcrossProjections(String collection, String value, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String from = " from Warehouse w right join w." + collection + " s";
			// Monitor is a possible key, but is not an entry of any map.
			assertThat( session.createQuery( "select w.id, " + value + ", key(s).name" + from, Object[].class )
					.getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( 1, 10, "Keyboard" ) );
			assertThat( session.createQuery( "select count(*)" + from, Long.class ).getSingleResult() )
					.isEqualTo( 1L );
			assertThat( session.createQuery( "select " + value + from, Integer.class ).getResultList() )
					.containsExactly( 10 );
			assertThat( session.createQuery( "select key(s).id" + from, Integer.class ).getResultList() )
					.containsExactly( 1 );
			assertThat( session.createQuery( "select key(s).name" + from, String.class ).getResultList() )
					.containsExactly( "Keyboard" );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesEntriesWhenOnPredicateDoesNotMatch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select w.id, s.quantity, key(s).name from Warehouse w right join w.stockItems s"
					+ " on key(s).name = 'Monitor'", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( null, 10, "Keyboard" ) );
		} );
	}

	@Test
	void rightJoinPreservesEntryWithNullJoinColumnKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update StockItem set product_id = null where id = 1" ).executeUpdate() );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.quantity, key(s).name from Warehouse w right join w.stockItems s",
						Object[].class ).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactly( tuple( 1, 10, null ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesNullKeyEntryWhenOnPredicateDoesNotMatch(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update StockItem set product_id = null where id = 1" ).executeUpdate() );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.quantity, key(s).name from Warehouse w right join w.stockItems s"
						+ " on key(s).name = 'Monitor'", Object[].class ).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactly( tuple( null, 10, null ) ) );
	}

	@ParameterizedTest
	@CsvSource({
			"stockQuantities, s",
			"stockItems, s.quantity",
			"allocatedItems, s.quantity",
			"sharedItems, s.quantity"
	})
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinExcludesUnassociatedKeysAndPreservesEmptyOwners(
			String collection, String value, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String from = " from Warehouse w full join w." + collection + " s";
			// Preserve the empty warehouse, but not Monitor, which is not an entry of any map.
			assertThat( session.createQuery( "select w.id, " + value + ", key(s).name" + from, Object[].class )
					.getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( 1, 10, "Keyboard" ), tuple( 2, null, null ) );
			assertThat( session.createQuery( "select " + value + from, Integer.class ).getResultList() )
					.containsExactlyInAnyOrder( 10, null );
			assertThat( session.createQuery( "select key(s).id" + from, Integer.class ).getResultList() )
					.containsExactlyInAnyOrder( 1, null );
			assertThat( session.createQuery( "select key(s).name" + from, String.class ).getResultList() )
					.containsExactlyInAnyOrder( "Keyboard", null );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinPreservesUnmatchedOwnersAndEntries(SessionFactoryScope scope) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.quantity, key(s).name from Warehouse w full join w.stockItems s"
						+ " on key(s).name = 'Monitor'", Object[].class ).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactlyInAnyOrder(
								tuple( 1, null, null ), tuple( 2, null, null ), tuple( null, 10, "Keyboard" ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinPreservesEntryWithNullJoinColumnKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update StockItem set product_id = null where id = 1" ).executeUpdate() );
		scope.inTransaction( session -> {
			final String hql = "select w.id, s.quantity, key(s).name from Warehouse w full join w.stockItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, 10, null ), tuple( 2, null, null ) );
			assertThat( session.createQuery(
					hql + " on key(s).name = 'Monitor'", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, null, null ), tuple( 2, null, null ),
							tuple( null, 10, null ) );
		} );
	}

	@Test
	void rightJoinExcludesUnassociatedValuesAndPreservesNullDerivedKeys(SessionFactoryScope scope) {
		setUpDerivedKeys( scope );
		addUnassociatedValue( scope );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id, key(s).name from Warehouse w right join w.derivedItems s",
						Object[].class ).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2] )
						.containsExactlyInAnyOrder( tuple( 1, 1, "Keyboard" ), tuple( 1, 2, null ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinPreservesUnmatchedDerivedKeyEntries(SessionFactoryScope scope) {
		setUpDerivedKeys( scope );
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select w.id, s.id, key(s).name from Warehouse w right join w.derivedItems s"
					+ " on key(s).name = 'Monitor'", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( null, 1, "Keyboard" ), tuple( null, 2, null ) );
			assertThat( session.createQuery(
					"select s.id, key(s).name from Warehouse w right join w.derivedStockItems s on s.id > 0",
					Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1] )
					.containsExactlyInAnyOrder( tuple( 1, "Keyboard" ), tuple( 2, null ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinPreservesOwnersAndNullableDerivedKeyEntries(SessionFactoryScope scope) {
		setUpDerivedKeys( scope );
		addUnassociatedValue( scope );
		scope.inTransaction( session -> {
			final String hql = "select w.id, s.id, key(s).name from Warehouse w full join w.derivedItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, 1, "Keyboard" ), tuple( 1, 2, null ), tuple( 2, null, null ) );
			assertThat( session.createQuery(
					hql + " on key(s).name = 'Monitor'", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, null, null ), tuple( 2, null, null ),
							tuple( null, 1, "Keyboard" ), tuple( null, 2, null ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void rightJoinSupportsRestrictionsOnBothKeyAndValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = "select w.id, s.id, key(s).id from Warehouse w right join w.restrictedItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( 1, 1, 1 ), tuple( 1, 1, 2 ) );
			assertThat( session.createQuery( hql + " on 1=0", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( null, 1, 1 ), tuple( null, 1, 2 ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void fullJoinFiltersEntriesWithoutDroppingOwners(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final String hql = "select w.id, s.id, key(s).id from Warehouse w full join w.restrictedItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder( tuple( 1, 1, 1 ), tuple( 1, 1, 2 ), tuple( 2, null, null ) );
			assertThat( session.createQuery( hql + " on 1=0", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactlyInAnyOrder(
							tuple( 1, null, null ), tuple( 2, null, null ), tuple( null, 1, 1 ), tuple( null, 1, 2 ) );
		} );
	}

	private void setUpDerivedKeys(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var stock = new StockItem();
			stock.id = 2;
			session.persist( stock );
			final var warehouse = session.find( Warehouse.class, 1 );
			warehouse.derivedItems.put( null, stock );
			warehouse.derivedStockItems.put( null, stock );
		} );
	}

	private void addUnassociatedValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var stock = new StockItem();
			stock.id = 3;
			stock.product = session.getReference( Product.class, 1 );
			session.persist( stock );
		} );
	}

	@Entity(name = "Warehouse")
	static class Warehouse {
		@Id
		Integer id;

		@ElementCollection
		@MapKeyJoinColumn(name = "product_id")
		Map<Product, Integer> stockQuantities = new HashMap<>();

		@OneToMany
		@JoinColumn(name = "warehouse_id")
		@MapKeyJoinColumn(name = "product_id", nullable = true)
		Map<Product, StockItem> stockItems = new HashMap<>();

		@OneToMany
		@JoinTable(name = "warehouse_allocated_stock")
		@MapKeyJoinColumn(name = "product_id")
		Map<Product, StockItem> allocatedItems = new HashMap<>();

		@ManyToMany
		@JoinTable(name = "warehouse_shared_stock")
		@MapKeyJoinColumn(name = "product_id")
		Map<Product, StockItem> sharedItems = new HashMap<>();

		@ManyToMany
		@JoinTable(name = "warehouse_derived_stock")
		@MapKey(name = "product")
		Map<Product, StockItem> derivedItems = new HashMap<>();

		@OneToMany
		@JoinColumn(name = "derived_warehouse_id")
		@MapKey(name = "product")
		Map<Product, StockItem> derivedStockItems = new HashMap<>();

		@ManyToMany
		@JoinTable(name = "warehouse_restricted_stock")
		@MapKeyJoinColumn(name = "product_id")
		Map<RestrictedItem, RestrictedItem> restrictedItems = new HashMap<>();
	}

	@Entity(name = "StockItem")
	static class StockItem {
		@Id
		Integer id;
		Integer quantity;

		@ManyToOne
		@JoinColumn(name = "derived_product_id")
		Product product;
	}

	@Entity(name = "Product")
	static class Product {
		@Id
		Integer id;
		String name;

		Product() {
		}

		Product(Integer id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "RestrictedItem")
	@SQLRestriction("id > 0")
	static class RestrictedItem {
		@Id
		Integer id;
	}
}
