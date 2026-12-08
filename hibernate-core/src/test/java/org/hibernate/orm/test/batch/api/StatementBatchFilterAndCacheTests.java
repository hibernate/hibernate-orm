package org.hibernate.orm.test.batch.api;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.Batch;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests for the interaction of a [Batch] with filters and with the
/// second-level cache.
///
/// @author Steve Ebersole
@ServiceRegistry(settings = @Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
@DomainModel(annotatedClasses = StatementBatchFilterAndCacheTests.Stock.class)
@SessionFactory
public class StatementBatchFilterAndCacheTests {
	private static final String UPDATE_STOCK = "update Stock set quantity = :quantity where id = :id";

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Stock( 1, "EU", 10 ) );
			session.persist( new Stock( 2, "US", 20 ) );
			session.persist( new Stock( 3, "EU", 30 ) );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void filterEnabledAtCreation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "region" ).setParameter( "region", "EU" );
			final var batch = session.createBatch( UPDATE_STOCK, new Batch.Size( 2 ) );
			// has no effect on the batch
			session.disableFilter( "region" );
			for ( int i = 1; i <= 3; i++ ) {
				final int id = i;
				batch.add( row -> row.setParameter( "id", id ).setParameter( "quantity", id * 100 ) );
			}
			final var result = batch.execute();
			assertEquals( 3, result.getRowsExecuted() );
			result.getRowsAffected().ifPresent( affected -> assertEquals( 2, affected ) );
		} );
		scope.inTransaction( session -> {
			assertEquals( 100, session.find( Stock.class, 1 ).quantity );
			assertEquals( 20, session.find( Stock.class, 2 ).quantity );
			assertEquals( 300, session.find( Stock.class, 3 ).quantity );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void filterEnabledAfterCreation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var batch = session.createBatch( UPDATE_STOCK, new Batch.Size( 2 ) );
			// has no effect on the batch
			session.enableFilter( "region" ).setParameter( "region", "EU" );
			for ( int i = 1; i <= 3; i++ ) {
				final int id = i;
				batch.add( row -> row.setParameter( "id", id ).setParameter( "quantity", id * 100 ) );
			}
			final var result = batch.execute();
			result.getRowsAffected().ifPresent( affected -> assertEquals( 3, affected ) );
		} );
		scope.inTransaction( session -> assertEquals( 200, session.find( Stock.class, 2 ).quantity ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void secondLevelCache(SessionFactoryScope scope) {
		final var cache = scope.getSessionFactory().getCache();
		scope.inTransaction( session -> {
			session.find( Stock.class, 1 );
			session.find( Stock.class, 2 );
		} );
		assertTrue( cache.containsEntity( Stock.class, 1 ) );
		assertTrue( cache.containsEntity( Stock.class, 2 ) );
		scope.inTransaction( session -> {
			final var batch = session.createBatch( UPDATE_STOCK, new Batch.Size( 2 ) );
			batch.add( row -> row.setParameter( "id", 1 ).setParameter( "quantity", 111 ) );
			batch.execute();
		} );
		// as for any bulk update, every entity of the type is evicted
		assertFalse( cache.containsEntity( Stock.class, 1 ) );
		assertFalse( cache.containsEntity( Stock.class, 2 ) );
		scope.inTransaction( session -> assertEquals( 111, session.find( Stock.class, 1 ).quantity ) );
	}

	@Entity(name = "Stock")
	@Table(name = "batch_stock")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	@FilterDef(name = "region", parameters = @ParamDef(name = "region", type = String.class))
	@Filter(name = "region", condition = "region = :region")
	public static class Stock {
		@Id
		Integer id;
		String region;
		Integer quantity;

		Stock() {
		}

		Stock(Integer id, String region, Integer quantity) {
			this.id = id;
			this.region = region;
			this.quantity = quantity;
		}
	}
}
