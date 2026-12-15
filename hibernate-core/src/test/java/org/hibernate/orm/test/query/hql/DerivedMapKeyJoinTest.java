package org.hibernate.orm.test.query.hql;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DomainModel(annotatedClasses = {
		DerivedMapKeyJoinTest.Warehouse.class,
		DerivedMapKeyJoinTest.StockItem.class,
		DerivedMapKeyJoinTest.Product.class,
		DerivedMapKeyJoinTest.RequiredWarehouse.class,
		DerivedMapKeyJoinTest.RequiredStock.class,
		DerivedMapKeyJoinTest.NotFoundStock.class,
		DerivedMapKeyJoinTest.CompositeStock.class
})
@SessionFactory(useCollectingStatementInspector = true)
class DerivedMapKeyJoinTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var product = new Product();
			product.id = 1;
			product.name = "Keyboard";
			var stock = new StockItem();
			stock.id = 3;
			stock.product = product;
			var itemWithNullKey = new StockItem();
			itemWithNullKey.id = 2;
			var warehouse = new Warehouse();
			warehouse.id = 4;
			warehouse.manyToManyItems.put( product, stock );
			warehouse.oneToManyItems.put( product, stock );
			warehouse.manyToManyItems.put( null, itemWithNullKey );
			warehouse.oneToManyItems.put( null, itemWithNullKey );
			var compositeStock = new CompositeStock();
			compositeStock.product = product;
			compositeStock.alternateProduct = product;
			warehouse.compositeItems.put( product, compositeStock );
			session.persist( product );
			session.persist( compositeStock );
			session.persist( stock );
			session.persist( itemWithNullKey );
			session.persist( warehouse );

			var emptyWarehouse = new Warehouse();
			emptyWarehouse.id = 5;
			session.persist( emptyWarehouse );

			var requiredWarehouse = new RequiredWarehouse();
			requiredWarehouse.id = 6;
			var requiredStock = new RequiredStock();
			requiredStock.id = 7;
			requiredStock.warehouse = requiredWarehouse;
			requiredStock.product = product;
			requiredWarehouse.items.put( product, requiredStock );
			requiredWarehouse.joinTableItems.put( product, requiredStock );
			session.persist( requiredWarehouse );
			session.persist( requiredStock );

			var emptyRequiredWarehouse = new RequiredWarehouse();
			emptyRequiredWarehouse.id = 9;
			session.persist( emptyRequiredWarehouse );

			var notFoundStock = new NotFoundStock();
			notFoundStock.id = 8;
			notFoundStock.warehouse = requiredWarehouse;
			notFoundStock.product = product;
			requiredWarehouse.notFoundItems.put( product, notFoundStock );
			session.persist( notFoundStock );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void elementIdProjectionDoesNotInitializeRequiredMapKeyJoin(SessionFactoryScope scope) {
		var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select s.id from RequiredWarehouse w join w.items s join s.product p",
					Integer.class
			).getResultList() ).containsExactly( 7 );
			inspector.assertExecutedCount( 1 );
			inspector.assertNumberOfJoins( 0, 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToRequiredMapKeyExcludesNullRowsAfterRightJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select x.id from RequiredWarehouse w join w.items s"
					+ " right join Warehouse x on x.id = w.id",
					Integer.class
			).getResultList() ).containsExactlyInAnyOrder( 4, 5 );
			assertThat( session.createQuery(
					"select x.id from RequiredWarehouse w join w.items s"
					+ " right join Warehouse x on x.id = w.id join s.product p",
					Integer.class
			).getResultList() ).isEmpty();
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToRequiredMapKeyExcludesNullRowsAfterNestedCollectionJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select w.id from RequiredWarehouse w left join w.joinTableItems s on s.id = 99",
					Integer.class
			).getResultList() ).containsExactlyInAnyOrder( 6, 9 );
			assertThat( session.createQuery(
					"select w.id from RequiredWarehouse w left join w.joinTableItems s on s.id = 99"
					+ " join s.product p",
					Integer.class
			).getResultList() ).isEmpty();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void movingMapKeyJoinDoesNotInitializeElementWithPendingJoins(SessionFactoryScope scope) {
		var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select w.id, q.id from Warehouse w join w.compositeItems s"
					+ " left join s.alternateProduct q join s.product r",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1] )
					.containsExactly( tuple( 4, 1 ) );
			inspector.assertExecutedCount( 1 );
			inspector.assertNumberOfJoins( 0, 2 );
			assertThat( inspector.getSqlQueries().get( 0 ) )
					.doesNotContainPattern( "(?i)\\bjoin CompositeStock\\b" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void repeatedMapKeyJoinReusesProductJoin(SessionFactoryScope scope) {
		var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select s.id, p.name, q.name from RequiredWarehouse w"
					+ " join w.joinTableItems s join s.product p join s.product q",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( 7, "Keyboard", "Keyboard" ) );
			inspector.assertExecutedCount( 1 );
			// Collection table, stock table, and a single product table join.
			inspector.assertNumberOfJoins( 0, 3 );
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"manyToManyItems, left",
			"oneToManyItems, left",
			"manyToManyItems, inner",
			"oneToManyItems, inner"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void mapKeyJoinPrecedesEarlierJoinPredicate(
			String collectionAttribute,
			String earlierJoinType,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			var rows = session.createQuery(
					"select w.id, q.id from Warehouse w left join w." + collectionAttribute + " s"
					+ " " + earlierJoinType + " join s.alternateProduct q on key(s).name = q.name"
					+ " join s.product r",
					Object[].class
			).getResultList();
			if ( earlierJoinType.equals( "left" ) ) {
				assertThat( rows )
						.extracting( row -> row[0], row -> row[1] )
						.containsExactly( tuple( 4, null ) );
			}
			else {
				assertThat( rows ).isEmpty();
			}
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"manyToManyItems, left",
			"oneToManyItems, left",
			"manyToManyItems, inner",
			"oneToManyItems, inner"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void mapKeyJoinPrecedesMatchingEarlierJoinPredicate(
			String collectionAttribute,
			String earlierJoinType,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			session.find( StockItem.class, 3 ).alternateProduct = session.find( Product.class, 1 );
		} );
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, q.id from Warehouse w left join w." + collectionAttribute + " s"
						+ " " + earlierJoinType + " join s.alternateProduct q on key(s).name = q.name"
						+ " join s.product r",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1] )
						.containsExactly( tuple( 4, 1 ) ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void leftJoinWithMapKeyPredicatePreservesEmptyOwners(SessionFactoryScope scope) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id from Warehouse w"
						+ " left join w.manyToManyItems s on s.product.id = 1",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1] )
						.containsExactlyInAnyOrder( tuple( 4, 3 ), tuple( 5, null ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void mapKeyJoinWithCompositeIdPredicateAvoidsElementJoin(SessionFactoryScope scope) {
		var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select w.id, p.name from Warehouse w"
					+ " left join w.compositeItems s on s.alternateProduct.id = 1"
					+ " join s.product p",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1] )
					.containsExactly( tuple( 4, "Keyboard" ) );
			inspector.assertExecutedCount( 1 );
			// The collection table supplies both identifier associations without joining CompositeStock.
			inspector.assertNumberOfJoins( 0, 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToRequiredMapKeyExcludesMissingTarget(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// @NotFound allows a non-null foreign key to reference a missing product.
			session.createNativeMutationQuery(
					"update NotFoundStock set not_found_product_id = 99 where id = 8"
			).executeUpdate();
		} );
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select s.id from RequiredWarehouse w join w.notFoundItems s",
					Integer.class
			).getResultList() ).containsExactly( 8 );
			assertThat( session.createQuery(
					"select s.id from RequiredWarehouse w join w.notFoundItems s join s.product p",
					Integer.class
			).getResultList() ).isEmpty();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToRequiredMapKeyExcludesUnmatchedOwnersAfterInterveningRightJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select x.id from RequiredWarehouse w join w.items s"
					+ " right join RequiredWarehouse x on x.id = w.id",
					Integer.class
			).getResultList() ).containsExactlyInAnyOrder( 6, 9 );
			assertThat( session.createQuery(
					"select x.id from RequiredWarehouse w join w.items s"
					+ " right join RequiredWarehouse x on x.id = w.id join s.product p",
					Integer.class
			).getResultList() ).containsExactly( 6 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToRequiredMapKeyExcludesMissingTargetAfterInterveningRightJoin(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createNativeMutationQuery(
				"update NotFoundStock set not_found_product_id = 99 where id = 8"
		).executeUpdate() );
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select s.id from RequiredWarehouse w join w.notFoundItems s"
					+ " right join RequiredWarehouse x on x.id = w.id",
					Integer.class
			).getResultList() ).containsExactlyInAnyOrder( 8, null );
			assertThat( session.createQuery(
					"select s.id from RequiredWarehouse w join w.notFoundItems s"
					+ " right join RequiredWarehouse x on x.id = w.id join s.product p",
					Integer.class
			).getResultList() ).isEmpty();
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"manyToManyItems, 4",
			"oneToManyItems, 3"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void mapKeyJoinIsReusedWhenAnotherRootHasARightJoin(
			String collectionAttribute,
			int expectedJoins,
			SessionFactoryScope scope
	) {
		var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select s.id, p.name, key(s).name"
					+ " from Product unused right join Product preserved on unused.id = preserved.id,"
					+ " Warehouse w left join w." + collectionAttribute + " s join s.product p",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( 3, "Keyboard", "Keyboard" ) );
			inspector.assertExecutedCount( 1 );
			inspector.assertNumberOfJoins( 0, expectedJoins );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "manyToManyItems", "oneToManyItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerMapKeyJoinFiltersUnmatchedRowsAfterFullJoin(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id, p.id, q.id from Warehouse w left join w." + collectionAttribute
						+ " s full join s.alternateProduct q join s.product p",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
						.containsExactly( tuple( 4, 3, 1, null ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerMapKeyJoinFiltersUnmatchedRowsAfterNestedRightJoin(SessionFactoryScope scope) {
		assertInnerMapKeyJoinFiltersUnmatchedRowsAfterNestedRightJoin( "oneToManyItems", scope );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerMapKeyJoinFiltersUnmatchedRowsAfterNestedManyToManyRightJoin(SessionFactoryScope scope) {
		assertInnerMapKeyJoinFiltersUnmatchedRowsAfterNestedRightJoin( "manyToManyItems", scope );
	}

	private void assertInnerMapKeyJoinFiltersUnmatchedRowsAfterNestedRightJoin(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select q.id from Warehouse w left join w." + collectionAttribute
					+ " s on s.id <> 99 right join s.alternateProduct q",
					Integer.class
			).getResultList() ).containsExactly( 1 );
			assertThat( session.createQuery(
					"select q.id from Warehouse w left join w." + collectionAttribute
					+ " s on s.id <> 99 right join s.alternateProduct q join s.product p",
					Integer.class
			).getResultList() ).isEmpty();
		} );
	}

	@ParameterizedTest
	@CsvSource({
			"left, manyToManyItems",
			"left, oneToManyItems",
			"right, manyToManyItems",
			"right, oneToManyItems"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToDerivedMapKeyExcludesNullKeysAfterOuterMapJoin(
			String outerJoinType,
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id, p.id, key(s).name from Warehouse w " + outerJoinType + " join w."
						+ collectionAttribute + " s join s.product p",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
						.containsExactly( tuple( 4, 3, 1, "Keyboard" ) ) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "manyToManyItems", "oneToManyItems" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void leftJoinToDerivedMapKeyPreservesNullKeysAndEmptyOwners(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id, p.id, p.name from Warehouse w left join w."
						+ collectionAttribute + " s left join s.product p",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
						.containsExactlyInAnyOrder(
								tuple( 4, 3, 1, "Keyboard" ),
								tuple( 4, 2, null, null ),
								tuple( 5, null, null, null )
						) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "manyToManyItems", "oneToManyItems" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToDerivedMapKeyExcludesUnmatchedOwnersAfterInterveningRightJoin(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery(
					"select x.id from Warehouse w left join w." + collectionAttribute
					+ " s right join Warehouse x on x.id = w.id and w.id = 4 where w.id is null",
					Integer.class
			).getResultList() ).containsExactly( 5 );
			assertThat( session.createQuery(
					"select x.id from Warehouse w left join w." + collectionAttribute
					+ " s right join Warehouse x on x.id = w.id and w.id = 4"
					+ " join s.product p where w.id is null",
					Integer.class
			).getResultList() ).isEmpty();
			assertThat( session.createQuery(
					"select x.id, s.id, p.id from Warehouse w left join w." + collectionAttribute
					+ " s right join Warehouse x on x.id = w.id and w.id = 4 join s.product p",
					Object[].class
			).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( 4, 3, 1 ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(strings = { "manyToManyItems", "oneToManyItems" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToDerivedMapKeyFiltersRowsWithoutSelectingTheKey(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id from Warehouse w left join w."
						+ collectionAttribute + " s join s.product p",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1] )
						.containsExactly( tuple( 4, 3 ) ) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "manyToManyItems", "oneToManyItems" })
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void innerJoinToDerivedMapKeyFiltersRowsAfterNestedCollectionJoin(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select w.id, s.id, p.id, key(s).name from Warehouse w left join w."
						+ collectionAttribute + " s on s.id <> 99 join s.product p",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
						.containsExactly( tuple( 4, 3, 1, "Keyboard" ) ) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "manyToManyItems", "oneToManyItems" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void rightJoinAfterInnerJoinToDerivedMapKeyStillPreservesUnmatchedOwners(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select x.id, w.id, s.id, p.id, key(s).name from Warehouse w left join w."
						+ collectionAttribute + " s join s.product p"
						+ " right join Warehouse x on x.id = w.id",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3], row -> row[4] )
						.containsExactlyInAnyOrder(
								tuple( 4, 4, 3, 1, "Keyboard" ),
								tuple( 5, null, null, null, null )
						) );
	}

	@ParameterizedTest
	@ValueSource(strings = { "manyToManyItems", "oneToManyItems" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21381")
	void rightAttributeJoinAfterInnerJoinToDerivedMapKeyStillPreservesUnmatchedProducts(
			String collectionAttribute,
			SessionFactoryScope scope
	) {
		scope.inTransaction( session ->
				assertThat( session.createQuery(
						"select q.id, w.id, s.id, p.id from Warehouse w left join w."
						+ collectionAttribute + " s join s.product p"
						+ " right join s.alternateProduct q",
						Object[].class
				).getResultList() )
						.extracting( row -> row[0], row -> row[1], row -> row[2], row -> row[3] )
						.containsExactly( tuple( 1, null, null, null ) ) );
	}

	@Entity(name = "Warehouse")
	static class Warehouse {
		@Id
		Integer id;

		@ManyToMany
		@JoinTable(name = "warehouse_derived_stock")
		@MapKey(name = "product")
		Map<Product, StockItem> manyToManyItems = new HashMap<>();

		@OneToMany
		@JoinColumn(name = "derived_warehouse_id")
		@MapKey(name = "product")
		Map<Product, StockItem> oneToManyItems = new HashMap<>();

		@ManyToMany
		@MapKey(name = "product")
		Map<Product, CompositeStock> compositeItems = new HashMap<>();
	}

	@Entity(name = "CompositeStock")
	@IdClass(CompositeStockId.class)
	static class CompositeStock {
		@Id
		@ManyToOne(optional = false)
		Product product;

		@Id
		@ManyToOne(optional = false)
		Product alternateProduct;
	}

	record CompositeStockId(Integer product, Integer alternateProduct) implements Serializable {
	}

	@Entity(name = "StockItem")
	static class StockItem {
		@Id
		Integer id;

		@ManyToOne
		@JoinColumn(name = "derived_product_id")
		Product product;

		@ManyToOne
		Product alternateProduct;
	}

	@Entity(name = "Product")
	static class Product {
		@Id
		Integer id;
		String name;
	}

	@Entity(name = "RequiredWarehouse")
	static class RequiredWarehouse {
		@Id
		Integer id;

		@OneToMany(mappedBy = "warehouse")
		@MapKey(name = "product")
		Map<Product, RequiredStock> items = new HashMap<>();

		@ManyToMany
		@MapKey(name = "product")
		Map<Product, RequiredStock> joinTableItems = new HashMap<>();

		@OneToMany(mappedBy = "warehouse")
		@MapKey(name = "product")
		Map<Product, NotFoundStock> notFoundItems = new HashMap<>();
	}

	@Entity(name = "RequiredStock")
	static class RequiredStock {
		@Id
		Integer id;

		@ManyToOne(optional = false)
		RequiredWarehouse warehouse;

		@ManyToOne(optional = false)
		Product product;
	}

	@Entity(name = "NotFoundStock")
	static class NotFoundStock {
		@Id
		Integer id;

		@ManyToOne(optional = false)
		RequiredWarehouse warehouse;

		@ManyToOne(optional = false)
		@NotFound(action = NotFoundAction.IGNORE)
		@JoinColumn(name = "not_found_product_id")
		Product product;
	}
}
