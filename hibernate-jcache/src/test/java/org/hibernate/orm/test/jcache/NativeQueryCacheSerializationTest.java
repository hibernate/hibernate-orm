package org.hibernate.orm.test.jcache;

import java.util.List;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Tuple;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.CacheLayout;
import org.hibernate.annotations.QueryCacheLayout;
import org.hibernate.cache.jcache.internal.JCacheRegionFactory;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.DialectFeatureChecks.SupportsTypedArrays;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		NativeQueryCacheSerializationTest.Commune.class,
		NativeQueryCacheSerializationTest.Converted.class,
		NativeQueryCacheSerializationTest.Place.class
})
@SessionFactory(generateStatistics = true)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.USE_QUERY_CACHE, value = "true"),
		@Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = AvailableSettings.QUERY_CACHE_LAYOUT, value = "FULL"),
		@Setting(name = AvailableSettings.CACHE_REGION_FACTORY, value = "jcache")
})
class NativeQueryCacheSerializationTest {
	private static final String REGION = "serialized";

	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		final var factory = (JCacheRegionFactory) scope.getSessionFactory().getCache().getRegionFactory();
		// Preconfigure a store-by-value region. Automatically created regions may store by reference.
		TestHelper.createCache( factory.getCacheManager(), REGION );
		scope.inTransaction( session -> {
			final var commune = new Commune();
			commune.id = 1L;
			commune.names = List.of( "Paris", "Lyon" );
			session.persist( commune );
			final var converted = new Converted();
			converted.id = 1L;
			converted.code = 123;
			session.persist( converted );
			final var place = new Place();
			place.id = 1L;
			place.name = "Paris";
			session.persist( place );
		} );
	}

	@BeforeEach
	void clearStatistics(SessionFactoryScope scope) {
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20400")
	@RequiresDialectFeature(feature = SupportsTypedArrays.class)
	void entityWithBasicList(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			final var result = execute( scope, "select c.* from Commune c", Commune.class );
			assertThat( result.names ).containsExactly( "Paris", "Lyon" );
		}
		assertCacheStatistics( scope, 1, 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20400")
	void entityWithConverter(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			final var result = execute( scope, "select c.* from Converted c", Converted.class );
			assertThat( result.code ).isEqualTo( 123 );
		}
		assertCacheStatistics( scope, 1, 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20400")
	void shallowEntityThenTuple(SessionFactoryScope scope) {
		final var sql = "select s.id, s.name from Place s";
		assertThat( execute( scope, sql, Place.class ).name ).isEqualTo( "Paris" );
		assertThat( execute( scope, sql, Place.class ).name ).isEqualTo( "Paris" );
		assertCacheStatistics( scope, 1, 1 );
		// The cached row only contains the identifier.
		assertThat( execute( scope, sql, Tuple.class ).get( 1 ) ).isEqualTo( "Paris" );
		assertCacheStatistics( scope, 1, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20400")
	void convertedAttributeThenTuple(SessionFactoryScope scope) {
		final var sql = "select c.id, c.code from Converted c";
		assertThat( execute( scope, sql, Converted.class ).code ).isEqualTo( 123 );
		assertThat( execute( scope, sql, Tuple.class ).get( 1 ) ).isEqualTo( "code123" );
		assertCacheStatistics( scope, 1, 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20400")
	void differentScalarTypes(SessionFactoryScope scope) {
		final var sql = "select s.id from Place s";
		assertThat( execute( scope, sql, Integer.class ) ).isEqualTo( 1 );
		assertThat( execute( scope, sql, Long.class ) ).isEqualTo( 1L );
		assertThat( execute( scope, sql, Long.class ) ).isEqualTo( 1L );
		assertCacheStatistics( scope, 1, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20400")
	@RequiresDialectFeature(feature = SupportsTypedArrays.class)
	void basicListThenArray(SessionFactoryScope scope) {
		final var sql = "select c.id, c.names from Commune c";
		assertThat( execute( scope, sql, Commune.class ).names ).containsExactly( "Paris", "Lyon" );
		for ( int i = 0; i < 2; i++ ) {
			assertThat( execute( scope, sql, Tuple.class ).get( 1 ) ).isEqualTo( new String[] { "Paris", "Lyon" } );
		}
		assertCacheStatistics( scope, 1, 2 );
	}

	private static void assertCacheStatistics(SessionFactoryScope scope, int hits, int misses) {
		final var stats = scope.getSessionFactory().getStatistics();
		assertThat( stats.getQueryCacheHitCount() ).isEqualTo( hits );
		assertThat( stats.getQueryCacheMissCount() ).isEqualTo( misses );
		assertThat( stats.getPrepareStatementCount() ).isEqualTo( misses );
	}

	private static <T> T execute(SessionFactoryScope scope, String sql, Class<T> type) {
		return scope.fromSession( session -> session.createNativeQuery( sql, type )
				.setCacheable( true )
				.setCacheRegion( REGION )
				.getSingleResult() );
	}

	@Entity(name = "Commune")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	static class Commune {
		@Id
		Long id;
		List<String> names;
	}

	@Entity(name = "Converted")
	static class Converted {
		@Id
		Long id;
		@Convert(converter = CodeConverter.class)
		Integer code;
	}

	@Converter
	public static class CodeConverter implements AttributeConverter<Integer, String> {
		@Override
		public String convertToDatabaseColumn(Integer code) {
			return code == null ? null : "code" + code;
		}

		@Override
		public Integer convertToEntityAttribute(String code) {
			return code == null ? null : Integer.valueOf( code.substring( 4 ) );
		}
	}

	@Entity(name = "Place")
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	@QueryCacheLayout(layout = CacheLayout.SHALLOW)
	static class Place {
		@Id
		Long id;
		String name;
	}
}
