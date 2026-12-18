package org.hibernate.orm.test.cache;

import java.sql.Connection;
import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Cacheable;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SharedCacheMode;

import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.dialect.lock.spi.Operation;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.PermitsReadWhileWriteUncommitted;
import org.hibernate.testing.orm.junit.PermitsWriteAfterReadStatement;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Jpa(
		annotatedClasses = { CacheStoreRefreshTest.Item.class, CacheStoreRefreshTest.Holder.class },
		sharedCacheMode = SharedCacheMode.ENABLE_SELECTIVE,
		generateStatistics = true,
		integrationSettings = {
				@Setting(name = CacheSettings.DEFAULT_CACHE_CONCURRENCY_STRATEGY, value = "read-write"),
				@Setting(name = CacheSettings.USE_MINIMAL_PUTS, value = "true")
		}
)
class CacheStoreRefreshTest {
	@BeforeEach
	void setUp(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			var item = new Item();
			item.id = 1;
			item.quantity = 10;
			em.persist( item );
			var holder = new Holder();
			holder.id = 1;
			holder.item = item;
			holder.tags.add( "old" );
			em.persist( holder );
		} );
		scope.getEntityManagerFactory().getCache().evictAll();
		scope.inTransaction( em -> {
			var item = em.find( Item.class, 1, CacheStoreMode.REFRESH );
			assertEquals( 10, item.quantity );
			assertEquals( Set.of( "old" ), em.find( Holder.class, 1 ).tags );
		} );

		// Change the row without invalidating the cached entry.
		scope.inTransaction( em -> executeUpdate( em, "update CacheItem set quantity = 20 where id = 1" ) );
	}

	@AfterEach
	void tearDown(EntityManagerFactoryScope scope) {
		scope.getEntityManagerFactory().getCache().evictAll();
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void refreshViaFind(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			var item = em.find( Item.class, 1, CacheStoreMode.REFRESH );
			assertEquals( 20, item.quantity );
		} );
		checkCachedQuantity( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void refreshViaQuery(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			var item = em.createQuery( "select i from CacheItem i where i.id = :id", Item.class )
					.setParameter( "id", 1 )
					.setCacheStoreMode( CacheStoreMode.REFRESH )
					.getSingleResult();
			assertEquals( 20, item.quantity );
		} );
		checkCachedQuantity( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void refreshViaFetchOption(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> {
			var graph = em.createEntityGraph( Holder.class );
			graph.addAttributeNode( "item" ).addOption( CacheStoreMode.REFRESH );
			assertEquals( 20, em.find( graph, 1 ).item.quantity );
		} );
		checkCachedQuantity( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void refreshCollectionViaFetchOption(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> executeUpdate( em, "update CacheItemHolder_tags set tag_name = 'new'" ) );
		scope.inTransaction( em -> {
			var graph = em.createEntityGraph( Holder.class );
			graph.addAttributeNode( "tags" ).addOption( CacheStoreMode.REFRESH );
			assertEquals( Set.of( "new" ), em.find( graph, 1 ).tags );
		} );

		var statistics = scope.getEntityManagerFactory().unwrap( SessionFactory.class ).getStatistics();
		statistics.clear();
		scope.inTransaction( em -> assertEquals( Set.of( "new" ), em.find( Holder.class, 1 ).tags ) );
		assertEquals( 1, statistics.getSecondLevelCacheHitCount() );
	}

	@ParameterizedTest
	@EnumSource(value = CacheStoreMode.class, names = { "USE", "REFRESH" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void refreshInCachingTransaction(CacheStoreMode initialMode, EntityManagerFactoryScope scope) {
		scope.getEntityManagerFactory().getCache().evictAll();
		scope.inTransaction( em -> {
			// This transaction caches the entry, then refreshes it.
			assertEquals( 20, em.find( Item.class, 1, initialMode ).quantity );
			em.clear();
			executeUpdate( em, "update CacheItem set quantity = 30 where id = 1" );
			assertEquals( 30, em.find( Item.class, 1, CacheStoreMode.REFRESH ).quantity );
		} );
		checkCachedQuantity( scope, 30 );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	@RequiresDialectFeature(feature = PermitsReadWhileWriteUncommitted.class)
	void refreshDoesNotExposeUncommittedData(boolean bulkHql, EntityManagerFactoryScope scope) {
		var factory = scope.getEntityManagerFactory().unwrap( SessionFactoryImplementor.class );
		var concurrency = factory.getJdbcServices().getJdbcEnvironment().getTransactionConcurrency();
		assumeTrue( concurrency.getReadGuarantees( Operation.READ ).preventsDirtyReads() );
		scope.inTransaction( writer -> {
			var update = "update CacheItem set quantity = 30 where id = 2";
			if ( bulkHql ) {
				assertEquals( 1, writer.unwrap( Session.class ).createMutationQuery( update ).executeUpdate() );
			}
			else {
				executeUpdate( writer, update );
			}
			assertEquals( 30, writer.find( Item.class, 2, CacheStoreMode.REFRESH ).quantity );
			scope.inTransaction( reader -> assertEquals( 10, reader.find( Item.class, 2 ).quantity ) );
			writer.getTransaction().setRollbackOnly();
		} );
		scope.inTransaction( em -> assertEquals( 10, em.find( Item.class, 2 ).quantity ) );
	}

	@ParameterizedTest
	@EnumSource(CacheStoreMode.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void rollbackDiscardsRefresh(CacheStoreMode initialMode, EntityManagerFactoryScope scope) {
		var cache = scope.getEntityManagerFactory().getCache();
		cache.evict( Item.class, 2 );
		scope.inTransaction( em -> {
			assertEquals( 10, em.find( Item.class, 2, initialMode ).quantity );
			em.clear();
			executeUpdate( em, "update CacheItem set quantity = 30 where id = 2" );
			assertEquals( 30, em.find( Item.class, 2, CacheStoreMode.REFRESH ).quantity );
			em.getTransaction().setRollbackOnly();
		} );
		scope.inTransaction( em -> assertEquals( 10, em.find( Item.class, 2 ).quantity ) );
		assertTrue( cache.contains( Item.class, 2 ) );
	}

	@ParameterizedTest
	@EnumSource(value = CacheStoreMode.class, names = { "USE", "REFRESH" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	@RequiresDialectFeature(feature = PermitsWriteAfterReadStatement.class)
	void laterTransactionReadsOlderRow(CacheStoreMode firstMode, EntityManagerFactoryScope scope) {
		scope.getEntityManagerFactory().getCache().evict( Item.class, 1 );
		scope.inEntityManager( first -> {
			var transaction = first.getTransaction();
			transaction.begin();
			try {
				scope.inTransaction( second -> {
					// The first transaction reads last, but caches its value first.
					beforeCachePut( second, () -> {
						scope.inTransaction( writer ->
								executeUpdate( writer, "update CacheItem set quantity = 30 where id = 1" ) );
						assertEquals( 30, first.find( Item.class, 1, firstMode ).quantity );
						transaction.commit();
					} );
					assertEquals( 20, second.find( Item.class, 1, CacheStoreMode.REFRESH ).quantity );
				} );
			}
			finally {
				if ( transaction.isActive() ) {
					transaction.rollback();
				}
			}
		} );
		checkCachedQuantity( scope, 30 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	@RequiresDialectFeature(feature = PermitsWriteAfterReadStatement.class)
	void overlappingRefreshesDoNotPublishStaleState(EntityManagerFactoryScope scope) {
		scope.inTransaction( first -> {
			assertEquals( 20, first.find( Item.class, 1, CacheStoreMode.REFRESH ).quantity );
			scope.inTransaction( writer -> executeUpdate( writer, "update CacheItem set quantity = 30 where id = 1" ) );
			scope.inTransaction( second ->
					assertEquals( 30, second.find( Item.class, 1, CacheStoreMode.REFRESH ).quantity ) );
		} );
		scope.inTransaction( em -> assertEquals( 30, em.find( Item.class, 1 ).quantity ) );
		checkCachedQuantity( scope, 30 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void olderTransactionCannotOverwriteNewerRefresh(EntityManagerFactoryScope scope) {
		var statistics = scope.getEntityManagerFactory().unwrap( SessionFactory.class ).getStatistics();
		scope.inTransaction( older -> {
			scope.inTransaction( newer -> newer.find( Item.class, 1, CacheStoreMode.REFRESH ) );
			statistics.clear();
			older.find( Item.class, 1, CacheStoreMode.REFRESH );
			assertEquals( 0, statistics.getSecondLevelCachePutCount() );
		} );
		checkCachedQuantity( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21492")
	void refreshPreservesSoftLock(EntityManagerFactoryScope scope) {
		var statistics = scope.getEntityManagerFactory().unwrap( SessionFactory.class ).getStatistics();
		scope.inTransaction( em -> {
			em.find( Item.class, 1 ).quantity = 30;
			em.flush();
			em.clear();

			// The update holds a soft lock until commit.
			statistics.clear();
			assertEquals( 30, em.find( Item.class, 1, CacheStoreMode.REFRESH ).quantity );
			assertEquals( 0, statistics.getSecondLevelCachePutCount() );
		} );
	}

	private static void beforeCachePut(EntityManager reader, Runnable action) {
		// Run the competing transactions after the SQL read, just before putFromLoad().
		reader.unwrap( Session.class ).addEventListeners( new SessionEventListener() {
			@Override
			public void cachePutStart() {
				action.run();
			}
		} );
	}

	private static void checkCachedQuantity(EntityManagerFactoryScope scope) {
		checkCachedQuantity( scope, 20 );
	}

	private static void checkCachedQuantity(EntityManagerFactoryScope scope, int quantity) {
		var statistics = scope.getEntityManagerFactory().unwrap( SessionFactory.class ).getStatistics();
		statistics.clear();
		scope.inTransaction( em -> assertEquals( quantity, em.find( Item.class, 1 ).quantity ) );
		assertEquals( 1, statistics.getSecondLevelCacheHitCount() );
	}

	private static void executeUpdate(EntityManager em, String sql) {
		em.runWithConnection( (Connection connection) -> {
			try ( var statement = connection.prepareStatement( sql ) ) {
				assertEquals( 1, statement.executeUpdate() );
			}
		} );
	}

	@Entity(name = "CacheItem")
	@Cacheable
	static class Item {
		@Id
		Integer id;
		int quantity;
	}

	@Entity(name = "CacheItemHolder")
	static class Holder {
		@Id
		Integer id;
		@ManyToOne(fetch = FetchType.LAZY)
		Item item;
		@ElementCollection
		@CollectionTable(name = "CacheItemHolder_tags")
		@Column(name = "tag_name")
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
		Set<String> tags = new HashSet<>();
	}
}
