package org.hibernate.orm.test.mapping.generics;

import java.io.Serial;
import java.io.Serializable;

import jakarta.persistence.Basic;
import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.NaturalId;
import org.hibernate.annotations.NaturalIdCache;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.cfg.MappingSettings;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Verifies domain mutability independently of the shared JDBC representation.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20641")
@DomainModel(annotatedClasses = {
		SharedGenericMutableCacheTest.Root.class,
		SharedGenericMutableCacheTest.MutableEntity.class,
		SharedGenericMutableCacheTest.NumberEntity.class
})
@ServiceRegistry(settings = {
		// Domain mutability is tested with the inherited Serializable storage codec.
		@Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow"),
		@Setting(name = CacheSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
		@Setting(name = CacheSettings.USE_QUERY_CACHE, value = "true")
})
@SessionFactory(generateStatistics = true)
class SharedGenericMutableCacheTest {
	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var mutable = new MutableEntity();
			mutable.id = 1L;
			mutable.payload = new Payload( "original" );
			session.persist( mutable );
			final var number = new NumberEntity();
			number.id = 2L;
			number.payload = 42;
			session.persist( number );
		} );
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.getSessionFactory().getStatistics().clear();
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
		scope.getSessionFactory().getCache().evictAllRegions();
	}

	@Test
	void inPlaceMutationAndEntityCache(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( MutableEntity.class, 1L ).payload.label = "changed" );
		scope.inTransaction( session -> assertThat( session.find( MutableEntity.class, 1L ).payload.label )
				.isEqualTo( "changed" ) );
		assertThat( scope.getSessionFactory().getStatistics().getSecondLevelCacheHitCount() ).isPositive();
		scope.getSessionFactory().getCache().evictAllRegions();
		scope.inTransaction( session -> assertThat( session.find( MutableEntity.class, 1L ).payload.label )
				.isEqualTo( "changed" ) );
		assertThat( scope.getSessionFactory().getStatistics().getEntityUpdateCount() ).isEqualTo( 1L );
	}

	@Test
	void naturalIdCacheRetainsTheSpecializedDomain(SessionFactoryScope scope) {
		for ( int i = 0; i < 2; i++ ) {
			scope.inTransaction( session -> {
				assertThat( session.bySimpleNaturalId( MutableEntity.class )
						.load( new Payload( "original" ) ).id ).isEqualTo( 1L );
				assertThat( session.bySimpleNaturalId( NumberEntity.class ).load( 42 ).id ).isEqualTo( 2L );
			} );
		}
		assertThat( scope.getSessionFactory().getStatistics().getNaturalIdCacheHitCount() ).isPositive();
		assertThat( scope.getSessionFactory().getStatistics().getEntityUpdateCount() ).isZero();
	}

	@Test
	void rootScalarQueryCacheUsesIndependentMutableValues(SessionFactoryScope scope) {
		final var first = readPayload( scope );
		final var second = readPayload( scope );
		assertThat( second ).isNotSameAs( first );
		first.label = "outside the session";
		assertThat( second.label ).isEqualTo( "original" );
		assertThat( readPayload( scope ).label ).isEqualTo( "original" );
		assertThat( scope.getSessionFactory().getStatistics().getQueryCacheHitCount() ).isPositive();
	}

	private static Payload readPayload(SessionFactoryScope scope) {
		return scope.fromTransaction( session -> (Payload) session.createSelectionQuery(
				"select e.payload from MutableGenericRoot e where e.id = :id",
				Serializable.class
		).setParameter( "id", 1L ).setCacheable( true ).getSingleResult() );
	}

	@Entity(name = "MutableGenericRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
	@NaturalIdCache
	abstract static class Root<T extends Serializable> {
		@Id
		Long id;
		@Basic
		@NaturalId(mutable = true)
		T payload;
	}

	@Entity(name = "MutableGenericEntity")
	static class MutableEntity extends Root<Payload> {
	}

	@Entity(name = "MutableGenericNumber")
	static class NumberEntity extends Root<Integer> {
	}

	static class Payload implements Serializable {
		@Serial
		private static final long serialVersionUID = 1L;
		String label;

		Payload(String label) {
			this.label = label;
		}
	}
}
