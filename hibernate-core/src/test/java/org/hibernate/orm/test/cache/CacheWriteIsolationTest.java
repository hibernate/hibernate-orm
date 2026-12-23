package org.hibernate.orm.test.cache;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.CacheMode;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.cache.cfg.spi.DomainDataRegionBuildingContext;
import org.hibernate.cache.cfg.spi.DomainDataRegionConfig;
import org.hibernate.cache.internal.DefaultCacheKeysFactory;
import org.hibernate.cache.spi.DomainDataRegion;
import org.hibernate.cache.spi.support.DomainDataRegionImpl;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.dialect.lock.spi.Operation;
import org.hibernate.testing.cache.CachingRegionFactory;
import org.hibernate.testing.cache.MapStorageAccessImpl;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.PermitsReadWhileWriteUncommitted;
import org.hibernate.testing.orm.junit.PermitsWriteAfterReadStatement;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// Writes which do not go through an entity in a stateful session
/// must not let another transaction read or store stale or uncommitted
/// state in a `READ_WRITE` cache.
@DomainModel(annotatedClasses = {
		CacheWriteIsolationTest.Item.class,
		CacheWriteIsolationTest.NamedItem.class,
		CacheWriteIsolationTest.SharedRegionItem.class,
		CacheWriteIsolationTest.OtherSharedRegionItem.class
})
@SessionFactory
@ServiceRegistry(settings = {
		@Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = CacheSettings.CACHE_REGION_FACTORY,
				value = "org.hibernate.orm.test.cache.CacheWriteIsolationTest$EvictionHookRegionFactory")
})
class CacheWriteIsolationTest {
	private static final String UPDATE = "update CachedItem set quantity = 20 where id = 1";

	/// Runs on the thread which evicts a region, after the eviction.
	private static final ThreadLocal<Runnable> AFTER_EVICTION = new ThreadLocal<>();

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1, 10 ) );
			session.persist( new NamedItem( 1, "a" ) );
		} );
		scope.inTransaction( session -> {
			assertEquals( 10, session.find( Item.class, 1 ).quantity );
			assertNotNull( session.bySimpleNaturalId( NamedItem.class ).load( "a" ) );
		} );
		assertTrue( scope.getSessionFactory().getCache().containsEntity( Item.class, 1 ) );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21495")
	void statelessInsertThenGetDoesNotCacheUncommittedRow(SessionFactoryScope scope) {
		scope.inStatelessSession( session -> {
			session.beginTransaction();
			session.insert( new Item( 2, 20 ) );
			assertEquals( 20, session.get( Item.class, 2 ).quantity );
			assertFalse( scope.getSessionFactory().getCache().containsEntity( Item.class, 2 ) );
			session.getTransaction().rollback();
		} );
		scope.inTransaction( session -> assertNull( session.find( Item.class, 2 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14983")
	void bulkUpdateIsReadByItsOwnTransaction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertEquals( 1, session.createMutationQuery( UPDATE ).executeUpdate() );
			assertEquals( 20, session.find( Item.class, 1 ).quantity );
		} );
		scope.inTransaction( session -> assertEquals( 20, session.find( Item.class, 1 ).quantity ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21496")
	void bulkUpdateDoesNotCacheUncommittedState(SessionFactoryScope scope) {
		final var cache = scope.getSessionFactory().getCache();
		cache.evictEntityData( Item.class, 1 );
		scope.inSession( session -> {
			session.beginTransaction();
			assertEquals( 1, session.createMutationQuery( UPDATE ).executeUpdate() );
			assertEquals( 20, session.find( Item.class, 1 ).quantity );
			assertFalse( cache.containsEntity( Item.class, 1 ) );
			session.getTransaction().rollback();
		} );
		scope.inTransaction( session -> assertEquals( 10, session.find( Item.class, 1 ).quantity ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21496")
	@RequiresDialectFeature(feature = PermitsWriteAfterReadStatement.class)
	void bulkUpdateBlocksDelayedPut(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictEntityData( Item.class, 1 );
		scope.inTransaction( reader -> {
			beforeCachePut( reader, () -> scope.inTransaction( writer ->
					assertEquals( 1, writer.createMutationQuery( UPDATE ).executeUpdate() ) ) );
			assertEquals( 10, reader.find( Item.class, 1 ).quantity );
		} );
		scope.inTransaction( session -> assertEquals( 20, session.find( Item.class, 1 ).quantity ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21496")
	@RequiresDialectFeature(feature = PermitsReadWhileWriteUncommitted.class)
	void statelessBulkUpdateHoldsRegionUntilCompletion(SessionFactoryScope scope) {
		var concurrency = scope.getSessionFactory().getJdbcServices().getJdbcEnvironment().getTransactionConcurrency();
		assumeTrue( concurrency.getReadGuarantees( Operation.READ ).preventsDirtyReads() );
		scope.inStatelessTransaction( writer -> {
			assertEquals( 1, writer.createMutationQuery( UPDATE ).executeUpdate() );
			// the committed state is about to be replaced, so this load must not cache it
			scope.inTransaction( reader -> assertEquals( 10, reader.find( Item.class, 1 ).quantity ) );
		} );
		scope.inTransaction( session -> assertEquals( 20, session.find( Item.class, 1 ).quantity ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21497")
	void statelessUpdateOfNaturalId(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			var item = session.get( NamedItem.class, 1 );
			item.code = "b";
			session.update( item );
		} );
		scope.inTransaction( session -> assertNull( session.bySimpleNaturalId( NamedItem.class ).load( "a" ) ) );
		scope.inTransaction( session -> assertNotNull( session.bySimpleNaturalId( NamedItem.class ).load( "b" ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21497")
	void statelessDeleteThenReuseOfNaturalId(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			session.delete( session.get( NamedItem.class, 1 ) );
			session.insert( new NamedItem( 2, "a" ) );
		} );
		checkResolvesToSecondItem( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21497")
	void removalBlocksDelayedNaturalIdPut(SessionFactoryScope scope) {
		scope.inTransaction( reader -> {
			scope.inTransaction( writer -> writer.remove( writer.find( NamedItem.class, 1 ) ) );
			// A load which read the row before it was removed reaches the cache only now.
			var persister =
					scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( NamedItem.class );
			var cache = persister.getNaturalIdCacheAccessStrategy();
			assertFalse( cache.putFromLoad( reader, cache.generateCacheKey( "a", persister, reader ), 1, null ) );
		} );
		scope.inTransaction( session -> session.persist( new NamedItem( 2, "a" ) ) );
		checkResolvesToSecondItem( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16827")
	void skipRedundantNaturalIdRead(SessionFactoryScope scope) {
		scope.getSessionFactory().getCache().evictNaturalIdData( NamedItem.class );
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( NamedItem.class );
		var cache = persister.getNaturalIdCacheAccessStrategy();
		scope.inTransaction( reader -> {
			// A later transaction populates the region before this reader reaches it.
			scope.inTransaction( writer -> writer.find( NamedItem.class, 1, CacheMode.PUT ) );
			var key = cache.generateCacheKey( "a", persister, reader );
			assertNull( cache.get( reader, key ) );
			assertTrue( cache.contains( reader, key ) );
			reader.addEventListeners( new SessionEventListener() {
				@Override
				public void cacheGetStart() {
					fail( "Populating the cache should not read the natural id resolution" );
				}
			} );
			assertEquals( "a", reader.find( NamedItem.class, 1, CacheMode.PUT ).code );
		} );
		scope.inTransaction( session -> assertEquals( 1, session.bySimpleNaturalId( NamedItem.class ).load( "a" ).id ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16827")
	void recacheNaturalIdAfterRollback(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.find( NamedItem.class, 1 ).code = "b";
			session.flush();
			session.getTransaction().markRollbackOnly();
		} );
		scope.inTransaction( session -> assertEquals( "a", session.find( NamedItem.class, 1, CacheMode.PUT ).code ) );
		scope.inTransaction( session -> {
			var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( NamedItem.class );
			var cache = persister.getNaturalIdCacheAccessStrategy();
			assertEquals( 1, cache.get( session, cache.generateCacheKey( "a", persister, session ) ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16827")
	void refreshReusedNaturalId(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new NamedItem( 2, "b" ) ) );
		scope.inTransaction( session -> {
			// Reassign the natural id without notifying the cache.
			session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.executeUpdate( "update CachedNamedItem set code = 'c' where id = 1" );
					statement.executeUpdate( "update CachedNamedItem set code = 'a' where id = 2" );
				}
			} );
			assertEquals( "a", session.find( NamedItem.class, 2, CacheMode.REFRESH ).code );
		} );
		scope.getSessionFactory().getCache().evictEntityData( NamedItem.class );
		checkResolvesToSecondItem( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21496")
	void sharedRegionStaysLockedWhileEvicted(SessionFactoryScope scope) {
		var factory = scope.getSessionFactory();
		var persister = factory.getMappingMetamodel().getEntityDescriptor( SharedRegionItem.class );
		var cache = persister.getCacheAccessStrategy();
		scope.inTransaction( reader -> {
			// This transaction began before either bulk update completed,
			// so it must not store anything it loaded in the shared region.
			scope.inTransaction( writer ->
					writer.createMutationQuery( "update SharedRegionItem set quantity = 2" ).executeUpdate() );
			var key = cache.generateCacheKey( 1, persister, factory, null );
			var evicted = new CountDownLatch( 1 );
			var putting = new AtomicBoolean();
			var putDone = new AtomicBoolean();
			var readerThread = Thread.currentThread();
			// The other entity's bulk update evicts the shared region when it completes.
			var otherWriter = CompletableFuture.runAsync( () -> {
				AFTER_EVICTION.set( () -> {
					evicted.countDown();
					// Keep the region evicted until the put has happened or is waiting for the lock.
					awaitCondition( () -> putDone.get()
							|| putting.get() && readerThread.getState() == Thread.State.WAITING );
				} );
				try {
					scope.inTransaction( writer ->
							writer.createMutationQuery( "update OtherSharedRegionItem set quantity = 2" )
									.executeUpdate() );
				}
				finally {
					AFTER_EVICTION.remove();
				}
			} );
			try {
				assertTrue( evicted.await( 10, SECONDS ) );
				putting.set( true );
				var put = cache.putFromLoad( reader, key, "stale", null );
				putDone.set( true );
				otherWriter.get( 10, SECONDS );
				assertFalse( put );
			}
			catch (Exception e) {
				throw new RuntimeException( e );
			}
		} );
	}

	private static void awaitCondition(BooleanSupplier condition) {
		var deadline = System.nanoTime() + SECONDS.toNanos( 10 );
		while ( !condition.getAsBoolean() ) {
			if ( System.nanoTime() > deadline ) {
				throw new AssertionError( "Timed out waiting for the competing transaction" );
			}
			Thread.onSpinWait();
		}
	}

	private static void checkResolvesToSecondItem(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var found = session.bySimpleNaturalId( NamedItem.class ).load( "a" );
			assertNotNull( found );
			assertEquals( 2, found.id );
		} );
	}

	private static void beforeCachePut(Session reader, Runnable action) {
		// Run the competing transaction after the SQL read, just before putFromLoad().
		reader.addEventListeners( new SessionEventListener() {
			@Override
			public void cachePutStart() {
				action.run();
			}
		} );
	}

	@Entity(name = "CachedItem")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class Item {
		@Id
		Integer id;
		int quantity;

		Item() {
		}

		Item(Integer id, int quantity) {
			this.id = id;
			this.quantity = quantity;
		}
	}

	@Entity(name = "SharedRegionItem")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "shared")
	static class SharedRegionItem {
		@Id
		Integer id;
		int quantity;
	}

	@Entity(name = "OtherSharedRegionItem")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "shared")
	static class OtherSharedRegionItem {
		@Id
		Integer id;
		int quantity;
	}

	/// Lets a test act while a region is evicted, before a lock is stored in it again.
	public static class EvictionHookRegionFactory extends CachingRegionFactory {
		@Override
		@Nonnull
		public DomainDataRegion buildDomainDataRegion(
				@Nonnull DomainDataRegionConfig regionConfig,
				@Nonnull DomainDataRegionBuildingContext buildingContext) {
			var storage = new MapStorageAccessImpl() {
				@Override
				public void evictData() {
					super.evictData();
					var hook = AFTER_EVICTION.get();
					if ( hook != null ) {
						hook.run();
					}
				}
			};
			return new DomainDataRegionImpl(
					regionConfig,
					this,
					storage,
					DefaultCacheKeysFactory.INSTANCE,
					buildingContext
			);
		}
	}

	@Entity(name = "CachedNamedItem")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	@NaturalIdCache
	static class NamedItem {
		@Id
		Integer id;
		@NaturalId(mutable = true)
		String code;

		NamedItem() {
		}

		NamedItem(Integer id, String code) {
			this.id = id;
			this.code = code;
		}
	}
}
