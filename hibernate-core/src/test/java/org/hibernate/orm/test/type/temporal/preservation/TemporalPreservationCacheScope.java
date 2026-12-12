package org.hibernate.orm.test.type.temporal.preservation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import jakarta.persistence.Entity;

import org.hibernate.cache.spi.DomainDataRegion;
import org.hibernate.cache.spi.support.DomainDataRegionTemplate;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.testing.jdbc.SQLStatementInspector;

import static org.assertj.core.api.Assertions.assertThat;

/// Per-case factories and phase-local SQL/region/storage observations.
/// No shared test cache defaults or production access strategies are changed.
///
/// @author Steve Ebersole
final class TemporalPreservationCacheScope implements AutoCloseable {
	final TemporalPreservationCacheRegionFactory cache;
	final TemporalPreservationTestScope orm;
	final SessionFactoryImplementor factory;
	final SQLStatementInspector sql;
	private final Properties evidence = new Properties();
	private final Path report;
	private String phase = "bootstrap";
	private int phaseNumber;

	TemporalPreservationCacheScope(TemporalPreservationCacheRegionFactory.Mode mode, Class<?>... types) {
		cache = new TemporalPreservationCacheRegionFactory( mode );
		var token = UUID.randomUUID().toString();
		orm = new TemporalPreservationTestScope(
				Map.of(
						"hibernate.cache.use_second_level_cache", true,
						"hibernate.cache.region.factory_class", cache,
						"hibernate.cache.region_prefix", "tp_pc_" + token,
						"hibernate.cache.use_query_cache", false,
						"hibernate.cache.use_reference_entries", false,
						"hibernate.cache.use_minimal_puts", false,
						"hibernate.generate_statistics", true
				),
				types
		);
		factory = orm.factory;
		sql = orm.sql;
		report = TemporalPreservationTestFiles.report( "cache", mode.name() + "-" + types[0].getSimpleName() + ".properties" );
		var options = factory.getSessionFactoryOptions();
		assertThat( options.isTemporalPreservationEnabled() ).isTrue();
		assertThat( options.isSecondLevelCacheEnabled() ).isTrue();
		assertThat( options.isQueryCacheEnabled() ).isFalse();
		assertThat( options.isDirectReferenceCacheEntriesEnabled() ).isFalse();
		assertThat( factory.getStatistics().isStatisticsEnabled() ).isTrue();
		for ( var type : types ) {
			if ( type.isAnnotationPresent( Entity.class ) ) {
				assertThat( factory.getMappingMetamodel().getEntityDescriptor( type ).canUseReferenceCacheEntries() ).isFalse();
			}
		}
		TemporalPreservationProcessSupport.mappings( orm.metadata, evidence );
		evidence.setProperty( "mode", mode.name() );
		evidence.setProperty( "jdk", Runtime.version().toString() );
		evidence.setProperty( "dialect", factory.getJdbcServices().getDialect().toString() );
		factory.inSession( session -> session.doWork( connection -> {
			var metadata = connection.getMetaData();
			evidence.setProperty( "database", metadata.getDatabaseProductName() + " " + metadata.getDatabaseProductVersion() );
			evidence.setProperty( "driver", metadata.getDriverName() + " " + metadata.getDriverVersion() );
		} ) );
	}

	void measure(String name) {
		record();
		phase = ++phaseNumber + "-" + name;
		sql.clear();
		factory.getStatistics().clear();
		cache.measure();
	}

	DomainDataRegion entityRegion(Class<?> type) {
		return factory.getMappingMetamodel().getEntityDescriptor( type ).getCacheAccessStrategy().getRegion();
	}

	DomainDataRegion collectionRegion(String role) {
		return factory.getMappingMetamodel().getCollectionDescriptor( role ).getCacheAccessStrategy().getRegion();
	}

	TemporalPreservationCacheRegionFactory.SerializedStorage storage(DomainDataRegion region) {
		return (TemporalPreservationCacheRegionFactory.SerializedStorage)
				((DomainDataRegionTemplate) region).getCacheStorageAccess();
	}

	long selects(String table) {
		return sql.getSqlQueries().stream().map( value -> value.toLowerCase( Locale.ROOT ) )
				.filter( value -> value.startsWith( "select " ) && value.contains( table ) ).count();
	}

	long mutations(String table) {
		return sql.getSqlQueries().stream().map( value -> value.toLowerCase( Locale.ROOT ) )
				.filter( value -> (value.startsWith( "insert " ) || value.startsWith( "update " ) || value.startsWith( "delete " ))
						&& value.contains( table ) ).count();
	}

	void hit(DomainDataRegion region, String table) {
		assertThat( factory.getStatistics().getDomainDataRegionStatistics( region.getName() ).getHitCount() ).isEqualTo( 1 );
		assertThat( selects( table ) ).isZero();
		if ( cache.mode == TemporalPreservationCacheRegionFactory.Mode.SERIALIZED ) {
			assertThat( storage( region ).events ).anyMatch( event -> event.operation().equals( "get" ) && event.readable() );
		}
	}

	void populated(DomainDataRegion region, String table) {
		var stats = factory.getStatistics().getDomainDataRegionStatistics( region.getName() );
		assertThat( stats.getMissCount() ).isEqualTo( 1 );
		assertThat( stats.getPutCount() ).isPositive();
		assertThat( selects( table ) ).isEqualTo( 1 );
		published( region );
	}

	void published(DomainDataRegion region) {
		if ( cache.mode == TemporalPreservationCacheRegionFactory.Mode.SERIALIZED ) {
			assertThat( storage( region ).events ).anyMatch( event -> event.operation().equals( "put" ) && event.readable() );
		}
	}

	void noMutation() {
		assertThat( sql.getSqlQueries() ).noneMatch( value -> value.startsWith( "update " ) || value.startsWith( "insert " ) || value.startsWith( "delete " ) );
	}

	private void record() {
		var stats = factory.getStatistics();
		assertThat( stats.getQueryCacheHitCount() ).isZero();
		assertThat( stats.getQueryCachePutCount() ).isZero();
		evidence.setProperty( phase + ".sql", sql.getSqlQueries().toString() );
		for ( var region : stats.getSecondLevelCacheRegionNames() ) {
			var counters = stats.getDomainDataRegionStatistics( region );
			evidence.setProperty( phase + "." + region, "hits=" + counters.getHitCount()
					+ " misses=" + counters.getMissCount() + " puts=" + counters.getPutCount() );
		}
		cache.stores.forEach( (name, store) -> evidence.setProperty( phase + ".storage." + name, store.events.toString() ) );
	}

	@Override
	public void close() {
		try {
			record();
			Files.createDirectories( report.getParent() );
			try ( var writer = Files.newBufferedWriter( report ) ) {
				evidence.store( writer, "Temporal preservation cache evidence" );
			}
		}
		catch (IOException failure) {
			throw new UncheckedIOException( failure );
		}
		finally {
			orm.close();
		}
	}
}
