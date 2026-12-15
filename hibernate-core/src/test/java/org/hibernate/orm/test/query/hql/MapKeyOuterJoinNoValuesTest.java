package org.hibernate.orm.test.query.hql;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.sql.ast.spi.ValuesListSupport;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Execute nullable map-key restrictions using the single-row SELECT fallback.
 * This exercises the fallback on H2, not compatibility with another database.
 */
@RequiresDialect(H2Dialect.class)
@DomainModel(annotatedClasses = {
		MapKeyOuterJoinNoValuesTest.Warehouse.class,
		MapKeyOuterJoinNoValuesTest.StockItem.class,
		MapKeyOuterJoinNoValuesTest.Product.class
})
@SessionFactory(useCollectingStatementInspector = true)
@ServiceRegistry(settings = @Setting(
		name = AvailableSettings.DIALECT,
		value = "org.hibernate.orm.test.query.hql.MapKeyOuterJoinNoValuesTest$NoValuesDialect"
))
class MapKeyOuterJoinNoValuesTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var product = new Product();
			product.id = 1;
			product.name = "Keyboard";
			session.persist( product );
			final var stock = new StockItem();
			stock.id = 1;
			session.persist( stock );
			final var warehouse = new Warehouse();
			warehouse.id = 1;
			warehouse.stockItems.put( product, stock );
			session.persist( warehouse );
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@JiraKey("HHH-21308")
	void restrictionsUseSelectFallback(SessionFactoryScope scope) {
		assertThat( scope.getSessionFactory().getJdbcServices().getDialect() )
				.isInstanceOf( NoValuesDialect.class );
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( session -> {
			// Apply key filters after the key join using SELECT instead of a VALUES table.
			final var filter = session.enableFilter( "fallbackProducts" ).setParameter( "excluded", 2 );
			final var hql = "select w.id, s.id, key(s).name from FallbackWarehouse w right join w.stockItems s";
			assertThat( session.createQuery( hql, Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( 1, 1, "Keyboard" ) );
			assertThat( session.createQuery( hql + " on 1=0", Object[].class ).getResultList() )
					.extracting( row -> row[0], row -> row[1], row -> row[2] )
					.containsExactly( tuple( null, 1, "Keyboard" ) );
			// A hidden key excludes the entry, unlike a false owner ON predicate.
			filter.setParameter( "excluded", 1 );
			assertThat( session.createQuery( hql, Object[].class ).getResultList() ).isEmpty();
		} );
		assertThat( inspector.getSqlQueries() ).hasSize( 3 )
				.allSatisfy( sql -> assertThat( sql ).contains( "select 1" ).doesNotContain( "values (" ) );
	}

	@Entity(name = "FallbackWarehouse")
	static class Warehouse {
		@Id
		Integer id;

		@OneToMany
		@JoinColumn(name = "warehouse_id")
		@MapKeyJoinColumn(name = "product_id", nullable = true)
		Map<Product, StockItem> stockItems = new HashMap<>();
	}

	@Entity(name = "FallbackStockItem")
	static class StockItem {
		@Id
		Integer id;
	}

	@Entity(name = "FallbackProduct")
	@FilterDef(name = "fallbackProducts", applyToLoadByKey = true,
			parameters = @ParamDef(name = "excluded", type = Integer.class))
	@Filter(name = "fallbackProducts", condition = "id <> :excluded")
	static class Product {
		@Id
		Integer id;
		String name;
	}

	public static class NoValuesDialect extends H2Dialect {
		public NoValuesDialect(DialectResolutionInfo info) {
			super( info );
		}

		@Override
		public ValuesListSupport getValuesListSupport() {
			return ValuesListSupport.NONE;
		}
	}
}
