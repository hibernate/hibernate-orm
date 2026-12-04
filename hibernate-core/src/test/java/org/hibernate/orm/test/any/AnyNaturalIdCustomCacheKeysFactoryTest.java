package org.hibernate.orm.test.any;

import java.util.concurrent.atomic.AtomicInteger;

import org.hibernate.cache.internal.DefaultCacheKeysFactory;
import org.hibernate.cache.spi.CacheKeysFactory;
import org.hibernate.cache.spi.support.NaturalIdNonStrictReadWriteAccess;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;

import org.hibernate.testing.cache.CachingRegionFactory;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A custom {@link CacheKeysFactory} creates the natural-ID cache key of a reattached entity
 * from its database snapshot, when the natural ID is an embeddable holding an {@code @Any}.
 * Uses {@code nonstrict-read-write}, whose natural-ID access inherits the snapshot key from
 * {@link org.hibernate.cache.spi.support.AbstractNaturalIdDataAccess}.
 */
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = AvailableSettings.DEFAULT_CACHE_CONCURRENCY_STRATEGY, value = "nonstrict-read-write"),
		@Setting(name = AvailableSettings.CACHE_REGION_FACTORY,
				value = "org.hibernate.orm.test.any.AnyNaturalIdCustomCacheKeysFactoryTest$CustomRegionFactory")
})
@DomainModel(
		annotatedClasses = {
				AnyNaturalIdCacheTest.Person.class,
				AnyNaturalIdCacheTest.Owner.class
		}
)
@SessionFactory
@JiraKey("HHH-21328")
public class AnyNaturalIdCustomCacheKeysFactoryTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testRemoveDetachedEntityWithAnyInMutableNaturalId(SessionFactoryScope scope) {
		final AnyNaturalIdCacheTest.Owner detached = scope.fromTransaction( session -> {
			final AnyNaturalIdCacheTest.Person person = new AnyNaturalIdCacheTest.Person( 1L );
			session.persist( person );
			final AnyNaturalIdCacheTest.Owner owner = new AnyNaturalIdCacheTest.Owner( 1L );
			owner.key = new AnyNaturalIdCacheTest.OwnerKey();
			owner.key.code = "a";
			owner.key.target = person;
			session.persist( owner );
			return owner;
		} );

		final EntityPersister persister = scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( AnyNaturalIdCacheTest.Owner.class );
		assertThat( persister.requireNaturalIdMapping().getCacheAccess() )
				.isInstanceOf( NaturalIdNonStrictReadWriteAccess.class );

		final AnyNaturalIdCacheTest.OwnerKey keyInDatabase = new AnyNaturalIdCacheTest.OwnerKey();
		keyInDatabase.code = "a";
		keyInDatabase.target = detached.key.target;
		// nonstrict-read-write caches the natural id when the entity is loaded, not when it is inserted
		scope.inTransaction( session -> session.find( AnyNaturalIdCacheTest.Owner.class, 1L ) );
		scope.inTransaction( session -> assertThat( cachedId( session, persister, keyInDatabase ) ).isEqualTo( 1L ) );

		// the natural id changes while the entity is detached
		final AnyNaturalIdCacheTest.OwnerKey changedKey = new AnyNaturalIdCacheTest.OwnerKey();
		changedKey.code = "b";
		changedKey.target = detached.key.target;
		detached.key = changedKey;

		CustomCacheKeysFactory.SNAPSHOT_KEYS.set( 0 );
		scope.inTransaction( session -> session.remove( detached ) );

		assertThat( CustomCacheKeysFactory.SNAPSHOT_KEYS.get() ).isPositive();
		scope.inTransaction( session -> {
			assertThat( session.find( AnyNaturalIdCacheTest.Owner.class, 1L ) ).isNull();
			assertThat( cachedId( session, persister, keyInDatabase ) ).isNull();
		} );
	}

	private static Object cachedId(
			SharedSessionContractImplementor session,
			EntityPersister persister,
			AnyNaturalIdCacheTest.OwnerKey naturalId) {
		final var cacheAccess = persister.requireNaturalIdMapping().getCacheAccess();
		return cacheAccess.get( session, cacheAccess.generateCacheKey( naturalId, persister, session ) );
	}

	public static class CustomRegionFactory extends CachingRegionFactory {
		public CustomRegionFactory() {
			super( new CustomCacheKeysFactory() );
		}
	}

	public static class CustomCacheKeysFactory implements CacheKeysFactory {
		static final AtomicInteger SNAPSHOT_KEYS = new AtomicInteger();

		@Override
		public Object createCollectionKey(
				Object id,
				CollectionPersister persister,
				SessionFactoryImplementor factory,
				String tenantIdentifier) {
			return DefaultCacheKeysFactory.INSTANCE.createCollectionKey( id, persister, factory, tenantIdentifier );
		}

		@Override
		public Object createEntityKey(
				Object id,
				EntityPersister persister,
				SessionFactoryImplementor factory,
				String tenantIdentifier) {
			return DefaultCacheKeysFactory.INSTANCE.createEntityKey( id, persister, factory, tenantIdentifier );
		}

		@Override
		public Object createNaturalIdKey(
				Object naturalIdValues,
				EntityPersister persister,
				SharedSessionContractImplementor session) {
			return DefaultCacheKeysFactory.staticCreateNaturalIdKey( naturalIdValues, persister, session );
		}

		@Override
		public Object createNaturalIdKeyFromSnapshot(
				Object naturalIdSnapshot,
				EntityPersister persister,
				SharedSessionContractImplementor session) {
			SNAPSHOT_KEYS.incrementAndGet();
			return DefaultCacheKeysFactory.staticCreateNaturalIdKeyFromSnapshot( naturalIdSnapshot, persister, session );
		}

		@Override
		public Object getEntityId(Object cacheKey) {
			return DefaultCacheKeysFactory.INSTANCE.getEntityId( cacheKey );
		}

		@Override
		public Object getCollectionId(Object cacheKey) {
			return DefaultCacheKeysFactory.INSTANCE.getCollectionId( cacheKey );
		}

		@Override
		public Object getNaturalIdValues(Object cacheKey) {
			return DefaultCacheKeysFactory.INSTANCE.getNaturalIdValues( cacheKey );
		}
	}
}
