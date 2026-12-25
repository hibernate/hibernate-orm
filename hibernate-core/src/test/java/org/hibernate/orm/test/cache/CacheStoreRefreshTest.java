package org.hibernate.orm.test.cache;

import java.sql.Connection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CacheRetrieveMode;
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
import jakarta.persistence.Version;

import org.hibernate.FindMultipleOption.OrderingMode;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Jpa(
		annotatedClasses = {
				CacheStoreRefreshTest.Item.class,
				CacheStoreRefreshTest.Holder.class,
				CacheStoreRefreshTest.VersionedItem.class,
				CacheStoreRefreshTest.NonstrictItem.class
		},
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
			var unreferenced = new Item();
			unreferenced.id = 2;
			unreferenced.quantity = 10;
			em.persist( unreferenced );
			var versioned = new VersionedItem();
			versioned.id = 1;
			em.persist( versioned );
			var nonstrict = new NonstrictItem();
			nonstrict.id = 1;
			em.persist( nonstrict );
		} );
		scope.getEntityManagerFactory().getCache().evictAll();
		scope.inTransaction( em -> {
			var item = em.find( Item.class, 1, CacheStoreMode.REFRESH );
			assertEquals( 10, item.quantity );
			assertEquals( Set.of( "old" ), em.find( Holder.class, 1 ).tags );
			assertEquals( 10, em.find( Item.class, 2, CacheStoreMode.REFRESH ).quantity );
			assertEquals( 0, em.find( VersionedItem.class, 1 ).revision );
			em.find( NonstrictItem.class, 1, CacheStoreMode.REFRESH );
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
		scope.inTransaction( em -> executeUpdate( em, "update CacheItemHolder_tags set tag_name = 'new' where 1=1" ) );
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

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	void refreshEvictsDeletedRow(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> executeUpdate( em, "delete from CacheItem where id = 2" ) );
		scope.inTransaction( em -> assertNull( em.find( Item.class, 2, CacheStoreMode.REFRESH ) ) );
		checkEvictedAndUnlocked( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	void refreshEvictsDeletedRowOutsideTransaction(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> executeUpdate( em, "delete from CacheItem where id = 2" ) );
		scope.inEntityManager( em -> assertNull( em.find( Item.class, 2, CacheStoreMode.REFRESH ) ) );
		checkEvictedAndUnlocked( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	void refreshEvictsDeletedRowViaFindMultiple(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> executeUpdate( em, "delete from CacheItem where id = 2" ) );
		scope.inTransaction( em -> assertEquals( singletonList( null ),
				em.findMultiple( Item.class, List.of( 2 ), CacheStoreMode.REFRESH ) ) );
		checkEvictedAndUnlocked( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	void refreshEvictsDeletedRowViaUnorderedFindMultiple(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> executeUpdate( em, "delete from CacheItem where id = 2" ) );
		scope.inTransaction( em -> assertEquals( List.of(),
				em.findMultiple( Item.class, List.of( 2 ), CacheStoreMode.REFRESH, OrderingMode.UNORDERED ) ) );
		checkEvictedAndUnlocked( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	void refreshEvictsDeletedRowWithNonstrictReadWrite(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> executeUpdate( em, "delete from NonstrictCacheItem where id = 1" ) );
		scope.inTransaction( em -> assertNull( em.find( NonstrictItem.class, 1, CacheStoreMode.REFRESH ) ) );
		scope.inTransaction( em -> assertNull( em.find( NonstrictItem.class, 1 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	@RequiresDialectFeature(feature = PermitsWriteAfterReadStatement.class)
	void missingRowBlocksDelayedPutIntoEmptyCache(EntityManagerFactoryScope scope) {
		scope.getEntityManagerFactory().getCache().evict( Item.class, 2 );
		scope.inTransaction( reader -> {
			beforeCachePut( reader, () -> {
				scope.inTransaction( writer -> executeUpdate( writer, "delete from CacheItem where id = 2" ) );
				scope.inTransaction( em -> assertNull( em.find( Item.class, 2, CacheStoreMode.REFRESH ) ) );
			} );
			assertNotNull( reader.find( Item.class, 2 ) );
		} );
		checkEvictedAndUnlocked( scope );
	}

	@ParameterizedTest
	@CsvSource({ "false, false", "true, false", "false, true" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	@RequiresDialectFeature(feature = PermitsWriteAfterReadStatement.class)
	void missingRowBlocksDelayedPutOfHigherVersion(
			boolean evict,
			boolean reinsertBeforePut,
			EntityManagerFactoryScope scope
	) {
		var cache = scope.getEntityManagerFactory().getCache();
		if ( evict ) {
			cache.evict( VersionedItem.class, 1 );
		}
		scope.inTransaction( em -> executeUpdate( em, "update VersionedCacheItem set revision = 1 where id = 1" ) );
		scope.inTransaction( reader -> {
			beforeCachePut( reader, () -> {
				scope.inTransaction( writer -> executeUpdate( writer, "delete from VersionedCacheItem where id = 1" ) );
				scope.inTransaction( em -> assertNull( em.find( VersionedItem.class, 1, CacheStoreMode.REFRESH ) ) );
				if ( reinsertBeforePut ) {
					reinsertVersionedItem( scope );
				}
			} );
			assertEquals( 1, reader.find( VersionedItem.class, 1, CacheRetrieveMode.BYPASS ).revision );
		} );
		if ( !reinsertBeforePut ) {
			scope.inTransaction( em -> assertNull( em.find( VersionedItem.class, 1 ) ) );
			reinsertVersionedItem( scope );
		}
		scope.inTransaction( em -> assertEquals( 0, em.find( VersionedItem.class, 1 ).revision ) );
	}

	private static void reinsertVersionedItem(EntityManagerFactoryScope scope) {
		// A new row with the same id may start again at version zero.
		scope.inTransaction( em -> executeUpdate( em, "insert into VersionedCacheItem (id, revision) values (1, 0)" ) );
		scope.inTransaction( em -> assertEquals( 0, em.find( VersionedItem.class, 1 ).revision ) );
		assertTrue( scope.getEntityManagerFactory().getCache().contains( VersionedItem.class, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	@RequiresDialectFeature(feature = PermitsWriteAfterReadStatement.class)
	void nonstrictInvalidatesDelayedPutAtCompletion(EntityManagerFactoryScope scope) {
		scope.getEntityManagerFactory().getCache().evict( NonstrictItem.class, 1 );
		scope.inTransaction( refresh -> {
			scope.inTransaction( reader -> {
				beforeCachePut( reader, () -> {
					scope.inTransaction( writer ->
							executeUpdate( writer, "delete from NonstrictCacheItem where id = 1" ) );
					assertNull( refresh.find( NonstrictItem.class, 1, CacheStoreMode.REFRESH ) );
				} );
				assertNotNull( reader.find( NonstrictItem.class, 1 ) );
			} );
		} );
		scope.inTransaction( em -> assertNull( em.find( NonstrictItem.class, 1 ) ) );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21494")
	void statelessFindMultipleRefreshesAndEvicts(boolean bypass, EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> executeUpdate( em, "delete from CacheItem where id = 2" ) );
		scope.getEntityManagerFactory().unwrap( SessionFactory.class ).inStatelessTransaction( session -> {
			var previous = session.getCacheMode();
			var ids = List.of( 1, 2 );
			var results = bypass
					? session.findMultiple( Item.class, ids, CacheRetrieveMode.BYPASS, CacheStoreMode.REFRESH )
					: session.findMultiple( Item.class, ids, CacheStoreMode.REFRESH );
			assertEquals( 20, results.get( 0 ).quantity );
			assertNull( results.get( 1 ) );
			assertEquals( previous, session.getCacheMode() );
		} );
		checkCachedQuantity( scope );
		checkEvictedAndUnlocked( scope );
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

	private static void checkEvictedAndUnlocked(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> assertNull( em.find( Item.class, 2 ) ) );

		// A row inserted later is cached again, so the entry is no longer locked.
		scope.inTransaction( em -> executeUpdate( em, "insert into CacheItem (id, quantity) values (2, 40)" ) );
		var statistics = scope.getEntityManagerFactory().unwrap( SessionFactory.class ).getStatistics();
		statistics.clear();
		scope.inTransaction( em -> assertEquals( 40, em.find( Item.class, 2 ).quantity ) );
		assertEquals( 1, statistics.getSecondLevelCachePutCount() );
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

	@Entity(name = "VersionedCacheItem")
	@Cacheable
	static class VersionedItem {
		@Id
		Integer id;
		@Version
		int revision;
	}

	@Entity(name = "NonstrictCacheItem")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.NONSTRICT_READ_WRITE)
	static class NonstrictItem {
		@Id
		Integer id;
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
