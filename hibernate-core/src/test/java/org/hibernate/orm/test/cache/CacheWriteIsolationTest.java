package org.hibernate.orm.test.cache;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Writes which do not go through an entity in a stateful session
/// must not let another transaction read or store stale or uncommitted
/// state in a `READ_WRITE` cache.
@DomainModel(annotatedClasses = { CacheWriteIsolationTest.Item.class, CacheWriteIsolationTest.NamedItem.class })
@SessionFactory
@ServiceRegistry(settings = @Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
class CacheWriteIsolationTest {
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

	private static void checkResolvesToSecondItem(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var found = session.bySimpleNaturalId( NamedItem.class ).load( "a" );
			assertNotNull( found );
			assertEquals( 2, found.id );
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
