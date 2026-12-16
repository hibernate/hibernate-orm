package org.hibernate.orm.test.cache;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.Interceptor;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.metamodel.RepresentationMode;
import org.hibernate.stat.Statistics;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link Interceptor#instantiate} must be consulted for an entity assembled
 * from the second-level cache, just as it is for one loaded from the database.
 */
@DomainModel(annotatedClasses = InterceptorInstantiateCacheHitTest.CachedEntity.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"))
@SessionFactory(
		generateStatistics = true,
		interceptorClass = InterceptorInstantiateCacheHitTest.InstantiatingInterceptor.class
)
@JiraKey("HHH-21097")
public class InterceptorInstantiateCacheHitTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new CachedEntity( 1L, "name" ) ) );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	public void testDatabaseLoadInstantiatesThroughInterceptor(SessionFactoryScope scope) {
		final Statistics statistics = scope.getSessionFactory().getStatistics();
		scope.inTransaction( session -> {
			final CachedEntity entity = session.find( CachedEntity.class, 1L );
			assertThat( statistics.getSecondLevelCacheHitCount() ).isZero();
			assertThat( entity.getName() ).isEqualTo( "name" );
			assertThat( entity.instantiatedByInterceptor ).isTrue();
		} );
	}

	@Test
	public void testSecondLevelCacheHitInstantiatesThroughInterceptor(SessionFactoryScope scope) {
		final Statistics statistics = scope.getSessionFactory().getStatistics();
		scope.inTransaction( session -> session.find( CachedEntity.class, 1L ) );
		assertThat( scope.getSessionFactory().getCache().containsEntity( CachedEntity.class, 1L ) ).isTrue();
		statistics.clear();

		scope.inTransaction( session -> {
			final CachedEntity entity = session.find( CachedEntity.class, 1L );
			assertThat( statistics.getSecondLevelCacheHitCount() ).isEqualTo( 1 );
			assertThat( entity.getName() ).isEqualTo( "name" );
			assertThat( entity.instantiatedByInterceptor ).isTrue();
		} );
	}

	public static class InstantiatingInterceptor implements Interceptor {
		@Override
		public Object instantiate(
				@Nonnull String entityName,
				@Nonnull RepresentationMode representationMode,
				@Nullable Object id) {
			if ( CachedEntity.class.getName().equals( entityName ) ) {
				final CachedEntity entity = new CachedEntity();
				entity.id = (Long) id;
				entity.instantiatedByInterceptor = true;
				return entity;
			}
			return null;
		}
	}

	@Entity(name = "CachedEntity")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	public static class CachedEntity {
		@Id
		private Long id;

		private String name;

		@Transient
		private boolean instantiatedByInterceptor;

		public CachedEntity() {
		}

		public CachedEntity(Long id, String name) {
			this.id = id;
			this.name = name;
		}

		public String getName() {
			return name;
		}
	}
}
