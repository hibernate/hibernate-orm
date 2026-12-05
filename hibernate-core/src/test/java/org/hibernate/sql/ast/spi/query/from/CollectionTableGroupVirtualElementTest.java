package org.hibernate.sql.ast.spi.query.from;

import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyJoinColumn;

import org.hibernate.Hibernate;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DomainModel(
		annotatedClasses = {
				CollectionTableGroupVirtualElementTest.Warehouse.class,
				CollectionTableGroupVirtualElementTest.Product.class
		},
		xmlMappings = "org/hibernate/sql/ast/spi/query/from/CollectionTableGroupVirtualElementTest.hbm.xml"
)
@SessionFactory
@JiraKey("HHH-21308")
class CollectionTableGroupVirtualElementTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var product = new Product();
			product.id = 1;
			session.persist( product );
			final var stockLevel = new StockLevel();
			stockLevel.quantity = 10;
			final var warehouse = new Warehouse();
			warehouse.id = 1;
			warehouse.stock.put( product, stockLevel );
			session.persist( warehouse );
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void nativeQueryLoadsEntityKeyedMapWithEmbeddableValues(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var warehouse = session.find( Warehouse.class, 1 );
			assertThat( Hibernate.isInitialized( warehouse.stock ) ).isFalse();

			session.createNamedQuery( "loadWarehouseStock", Object.class )
					.setParameter( "warehouseId", warehouse.id )
					.getResultList();

			assertThat( Hibernate.isInitialized( warehouse.stock ) ).isTrue();
			assertThat( warehouse.stock.entrySet() )
					.extracting( entry -> entry.getKey().id, entry -> entry.getValue().quantity )
					.containsExactly( tuple( 1, 10 ) );
		} );
	}

	@Entity(name = "StockWarehouse")
	static class Warehouse {
		@Id
		Integer id;

		@ElementCollection
		@CollectionTable(name = "stock_entries", joinColumns = @JoinColumn(name = "warehouse_id"))
		@MapKeyJoinColumn(name = "product_id")
		Map<Product, StockLevel> stock = new HashMap<>();
	}

	@Entity(name = "StockProduct")
	static class Product {
		@Id
		Integer id;
	}

	@Embeddable
	static class StockLevel {
		Integer quantity;
	}
}
