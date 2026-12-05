package org.hibernate.temporal.bitemporal;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.hibernate.cfg.CacheSettings.USE_QUERY_CACHE;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// The business time of a session is a value bound to the statement by the
/// session, and not by the query, so the query result cache must be told of
/// it: a result read at one business time is not the result at another.
@DomainModel(annotatedClasses = BitemporalQueryCacheTest.Tariff.class)
@SessionFactory(generateStatistics = true)
@ServiceRegistry(settings = {
		@Setting(name = USE_QUERY_CACHE, value = "true"),
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"),
		@Setting(name = FLUSH_QUEUE_TYPE, value = "graph")
})
class BitemporalQueryCacheTest {
	private static final Instant Y2020_START = Instant.parse( "2020-01-01T00:00:00Z" );
	private static final Instant Y2020 = Instant.parse( "2020-06-01T00:00:00Z" );
	private static final Instant Y2021_START = Instant.parse( "2021-01-01T00:00:00Z" );
	private static final Instant Y2021 = Instant.parse( "2021-06-01T00:00:00Z" );

	private static final String HQL = "select t.name from Tariff t where t.id = :id";

	@BeforeAll
	static void createTariffs(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Tariff( 1L, 1, Y2020_START, Y2021_START, "2020" ) ) );
		scope.inTransaction( session -> session.persist( new Tariff( 1L, 2, Y2021_START, null, "2021" ) ) );
	}

	@AfterAll
	static void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21367")
	void queryCacheRespectsBusinessTime(SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		assertEquals( "2020", cachedName( scope, Y2020 ) );
		assertEquals( "2021", cachedName( scope, Y2021 ) );
		final long hits = statistics.getQueryCacheHitCount();
		assertEquals( "2020", cachedName( scope, Y2020 ) );
		assertEquals( "2021", cachedName( scope, Y2021 ) );
		assertEquals( hits + 2, statistics.getQueryCacheHitCount() );
	}

	/// The current business time moves on without any write to the table,
	/// so a result read at the current business time is never reused.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21367")
	void currentBusinessTimeIsNotCached(SessionFactoryScope scope) {
		final var statistics = scope.getSessionFactory().getStatistics();
		assertEquals( "2021", cachedName( scope, null ) );
		final long hits = statistics.getQueryCacheHitCount();
		assertEquals( "2021", cachedName( scope, null ) );
		assertEquals( hits, statistics.getQueryCacheHitCount() );
	}

	private static String cachedName(SessionFactoryScope scope, Instant businessTime) {
		try ( var session = scope.getSessionFactory().createEntityManager( new BusinessTime( businessTime ) ) ) {
			return session.createSelectionQuery( HQL, String.class )
					.setParameter( "id", 1L )
					.setCacheable( true )
					.getSingleResult();
		}
	}

	@Entity(name = "Tariff")
	@Table(name = "bitemporal_cache_tariff")
	@Bitemporal
	static class Tariff {
		@Id
		Long id;
		@Version
		int version;
		@Bitemporal.Version
		int businessVersion;
		@Bitemporal.Effective
		Instant validFrom;
		@Bitemporal.Superseded
		Instant validTo;
		String name;

		Tariff() {
		}

		Tariff(Long id, int businessVersion, Instant validFrom, Instant validTo, String name) {
			this.id = id;
			this.businessVersion = businessVersion;
			this.validFrom = validFrom;
			this.validTo = validTo;
			this.name = name;
		}
	}
}
