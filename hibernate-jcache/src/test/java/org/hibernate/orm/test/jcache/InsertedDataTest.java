package org.hibernate.orm.test.jcache;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.cache.spi.access.SoftLock;
import org.hibernate.cache.spi.support.DomainDataRegionTemplate;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.testing.orm.junit.ExtraAssertions;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.testing.transaction.TransactionUtil2.inTransaction;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for handling of data just inserted during a transaction being read from the database
 * and placed into cache.  Initially these cases went through putFromRead which causes problems because it
 * loses the context of that data having just been read.
 *
 * @author Steve Ebersole
 */
public class InsertedDataTest {

	private StandardServiceRegistry serviceRegistry;
	private SessionFactoryImplementor sessionFactory;

	@BeforeEach
	public void acquireResources() {
		serviceRegistry = TestHelper.getStandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.CACHE_REGION_PREFIX, "" )
				.applySetting( AvailableSettings.GENERATE_STATISTICS, "true" )
				.build();

		final Metadata metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources()
						.addManagedClass( CacheableItem.class )
						.addManagedClass( CacheableEmbeddedIdItem.class )
		);
		TestHelper.createRegions( metadata, true, false );

		sessionFactory = SessionFactoryUtil.buildSessionFactory( metadata );
	}

	@AfterEach
	public void releaseResources() {
		inTransaction(
				sessionFactory,
				s -> {
					s.createMutationQuery( "delete CacheableItem" ).execute();
					s.createMutationQuery( "delete from CacheableEmbeddedIdItem" ).execute();
				}
		);
		if ( sessionFactory != null ) {
			sessionFactory.close();
		}
	}

	public SessionFactoryImplementor sessionFactory() {
		return sessionFactory;
	}

	@Test
	public void testInsert() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
				}
		);

		assertTrue( sessionFactory().getCache().containsEntity( CacheableItem.class, 1L ) );

	}

	@Test
	public void testInsert2() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableEmbeddedIdItem item = new CacheableEmbeddedIdItem( new PK( 2l ), "data" );
					s.persist( item );
				}
		);

		assertTrue( sessionFactory().getCache().containsEntity( CacheableEmbeddedIdItem.class, new PK( 2l ) ) );
	}

	@Test
	public void testInsertWithRollback() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
					s.flush();
					s.getTransaction().markRollbackOnly();
				}
		);

		assertFalse( sessionFactory().getCache().containsEntity( CacheableItem.class, 1L ) );
	}

	@Test
	public void testInsertThenUpdate() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
					s.flush();
					item.setName( "new data" );
				}
		);

		assertTrue( sessionFactory().getCache().containsEntity( CacheableItem.class, 1L ) );

	}

	@Test
	public void testInsertThenUpdateThenRollback() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
					s.flush();
					item.setName( "new data" );
					s.getTransaction().markRollbackOnly();
				}
		);

		assertFalse( sessionFactory().getCache().containsEntity( CacheableItem.class, 1L ) );
	}

	@Test
	public void testInsertWithRefresh() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
					s.flush();
					s.refresh( item );
				}
		);

		assertTrue( hasCacheEntry( 1L ) );

	}

	/**
	 * Whether the cache holds an entry for the item, which may be a soft lock
	 * rather than data, unlike {@link org.hibernate.Cache#containsEntity}.
	 */
	private boolean hasCacheEntry(Long id) {
		final var region = (DomainDataRegionTemplate) sessionFactory().getCache().getRegion( "item" );
		final Object key = region.getEffectiveKeysFactory().createEntityKey(
				id,
				sessionFactory().getMappingMetamodel().getEntityDescriptor( CacheableItem.class ),
				sessionFactory(),
				null
		);
		return region.getCacheStorageAccess().contains( key );
	}

	@Test
	public void testInsertWithRefreshThenRollback() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
					s.flush();
					s.refresh( item );
					s.getTransaction().markRollbackOnly();
				}
		);


		inTransaction(
				sessionFactory,
				s -> {
					final DomainDataRegionTemplate region = (DomainDataRegionTemplate) sessionFactory().getCache().getRegion( "item" );
					final Object fromCache = region.getCacheStorageAccess().getFromCache(
							region.getEffectiveKeysFactory().createEntityKey(
									1L,
									sessionFactory().getMappingMetamodel().getEntityDescriptor( CacheableItem.class ),
									sessionFactory(),
									null
							),
							s
					);
					assertNotNull( fromCache );
					ExtraAssertions.assertTyping( SoftLock.class, fromCache );
				}
		);

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = s.find( CacheableItem.class, 1L );
					assertNull( item, "it should be null" );
				}
		);
	}

	@Test
	public void testInsertWithClear() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
					s.flush();
					s.clear();
				}
		);

		assertTrue( sessionFactory().getCache().containsEntity( CacheableItem.class, 1L ) );
	}

	@Test
	public void testInsertWithClear2() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableEmbeddedIdItem item = new CacheableEmbeddedIdItem( new PK( 2l ), "data" );
					s.persist( item );
					s.flush();
					s.clear();
				}
		);

		assertTrue( sessionFactory().getCache().containsEntity( CacheableEmbeddedIdItem.class, new PK( 2l ) ) );
	}

	@Test
	public void testInsertWithClearThenRollback() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableItem item = new CacheableItem( "data" );
					s.persist( item );
					s.flush();
					s.clear();
					s.find( CacheableItem.class, item.getId() );
					s.getTransaction().markRollbackOnly();
				}
		);

		assertFalse( sessionFactory().getCache().containsEntity( CacheableItem.class, 1L ) );

		inTransaction(
				sessionFactory,
				s -> {
					final CacheableItem item = s.find( CacheableItem.class, 1L );
					assertNull( item, "it should be null" );
				}
		);
	}

	@Test
	public void testInsertWithClearThenRollback2() {
		sessionFactory().getCache().evictEntityData();
		sessionFactory().getStatistics().clear();

		inTransaction(
				sessionFactory,
				s -> {
					CacheableEmbeddedIdItem item = new CacheableEmbeddedIdItem( new PK( 2l ), "data" );
					s.persist( item );
					s.flush();
					s.clear();
					s.find( CacheableEmbeddedIdItem.class, item.getId() );
					s.getTransaction().markRollbackOnly();
				}
		);

		assertFalse( sessionFactory().getCache().containsEntity( CacheableEmbeddedIdItem.class, new PK( 2l ) ) );

		inTransaction(
				sessionFactory,
				s -> {
					final CacheableEmbeddedIdItem item = s.find( CacheableEmbeddedIdItem.class, new PK( 2l ) );
					assertNull( item, "it should be null" );
				}
		);
	}

	@Entity(name = "CacheableItem")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "item")
	public static class CacheableItem {
		private Long id;
		private String name;

		public CacheableItem() {
		}

		public CacheableItem(String name) {
			this.name = name;
		}

		@Id
		@GeneratedValue(generator = "increment")
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "CacheableEmbeddedIdItem")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "item")
	public static class CacheableEmbeddedIdItem {
		private PK id;
		private String name;

		public CacheableEmbeddedIdItem() {
		}

		public CacheableEmbeddedIdItem(PK id,String name) {
			this.id = id;
			this.name = name;
		}

		@EmbeddedId
		public PK getId() {
			return id;
		}

		public void setId(PK id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Embeddable
	public static class PK implements Serializable {
		private Long id;

		public PK() {
		}

		public PK(Long id) {
			this.id = id;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		@Override
		public boolean equals(Object o) {
			if ( this == o ) {
				return true;
			}
			if ( o == null || getClass() != o.getClass() ) {
				return false;
			}
			PK pk = (PK) o;
			return Objects.equals( id, pk.id );
		}

		@Override
		public int hashCode() {
			return Objects.hash( id );
		}
	}
}
