package org.hibernate.orm.test.logging;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.CacheMode;
import org.hibernate.cache.internal.QueryResultsCacheLogging;
import org.hibernate.cfg.AvailableSettings;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cache.internal.QueryResultsCacheLogging.QUERY_RESULTS_CACHE_LOGGER;

/// Verifies the reason reported when a read of the query results cache is
/// skipped, and that no skip is reported when the cache is read.
///
/// @author Steve Ebersole
@ServiceRegistry(
		settings = {
				@Setting(name = AvailableSettings.USE_SECOND_LEVEL_CACHE, value = "true"),
				@Setting(name = AvailableSettings.USE_QUERY_CACHE, value = "true")
		}
)
@DomainModel(annotatedClasses = QueryResultsCacheLoggingTests.Gizmo.class)
@SessionFactory
public class QueryResultsCacheLoggingTests {
	private static final String SKIP_PREFIX = "ORM733101: Skipping query results cache read: ";

	private final List<String> messages = new ArrayList<>();
	private Level previousLevel;

	@BeforeEach
	public void listen() {
		messages.clear();
		previousLevel = LogManager.getLogger( QueryResultsCacheLogging.NAME ).getLevel();
		Configurator.setLevel( QueryResultsCacheLogging.NAME, Level.TRACE );
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> messages.add( renderedMessage ),
				QUERY_RESULTS_CACHE_LOGGER
		);
	}

	@AfterEach
	public void release() {
		LogInspectionHelper.clearAllListeners( QUERY_RESULTS_CACHE_LOGGER );
		Configurator.setLevel( QueryResultsCacheLogging.NAME, previousLevel );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void queryWithoutResultCachingReportsItsReason(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createQuery( "from Gizmo", Gizmo.class ).list() );

		assertThat( skips() ).containsExactly(
				SKIP_PREFIX + "result caching not enabled for this query (cache mode NORMAL)"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void cacheModeWithoutReadsReportsItsReason(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createQuery( "from Gizmo", Gizmo.class )
				.setCacheable( true )
				.setCacheMode( CacheMode.PUT )
				.list() );

		assertThat( skips() ).containsExactly(
				SKIP_PREFIX + "cache mode disallows reads (cache mode PUT)"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void cacheReadReportsNoSkip(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createQuery( "from Gizmo", Gizmo.class )
				.setCacheable( true )
				.list() );

		assertThat( skips() ).isEmpty();
		assertThat( messages ).isNotEmpty();
	}

	private List<String> skips() {
		return messages.stream().filter( message -> message.startsWith( SKIP_PREFIX ) ).toList();
	}

	@Entity(name = "Gizmo")
	@Table(name = "gizmos")
	public static class Gizmo {
		@Id
		private Integer id;
		private String name;
	}
}
