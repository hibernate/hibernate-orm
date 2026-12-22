package org.hibernate.orm.test.logging;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.Hibernate;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.NaturalId;
import org.hibernate.engine.jdbc.internal.JdbcLogging;
import org.hibernate.loader.ast.internal.MultiKeyLoadLogging;
import org.hibernate.proxy.ProxyLogging;
import org.hibernate.resource.jdbc.internal.LogicalConnectionLogging;
import org.hibernate.sql.model.internal.MutationLogging;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.logger.LogLevelContext;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger.Level;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.loader.ast.internal.MultiKeyLoadLogging.MULTI_KEY_LOAD_LOGGER;
import static org.hibernate.proxy.ProxyLogging.PROXY_LOGGER;
import static org.hibernate.resource.jdbc.internal.LogicalConnectionLogging.LOGICAL_CONNECTION_LOGGER;
import static org.hibernate.sql.model.internal.MutationLogging.MUTATION_LOGGER;
import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;

/// The test logger intercepts calls before backend filtering, so a TRACE call
/// made at DEBUG also reveals that its arguments were evaluated.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = TraceGuardTests.Item.class)
@SessionFactory
class TraceGuardTests {
	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1 ) );
			session.persist( new Item( 2 ) );
		} );
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void statementCompletionUsesTheLogicalConnectionLevel(SessionFactoryScope scope) {
		try ( var jdbc = LogLevelContext.withLevel( JdbcLogging.NAME, DEBUG ) ) {
			final Runnable load = () -> scope.inTransaction( session -> session.find( Item.class, new ItemId( 1, 1 ) ) );
			assertTraceGuard( LogicalConnectionLogging.NAME, LOGICAL_CONNECTION_LOGGER, load, "Statement execution complete" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void proxyInitialization(SessionFactoryScope scope) {
		assertTraceGuard(
				ProxyLogging.NAME,
				PROXY_LOGGER,
				() -> scope.inTransaction( session ->
						Hibernate.initialize( session.getReference( Item.class, new ItemId( 1, 1 ) ) ) ),
				"Initializing proxy:"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void collectionBatchLoading(SessionFactoryScope scope) {
		assertTraceGuard(
				MultiKeyLoadLogging.NAME,
				MULTI_KEY_LOAD_LOGGER,
				() -> scope.inTransaction( session -> {
					final var first = session.find( Item.class, new ItemId( 1, 1 ) );
					session.find( Item.class, new ItemId( 1, 2 ) );
					Hibernate.initialize( first.tags );
				} ),
				"Collection keys to initialize",
				"Processing collection batch fetch chunk",
				"Finishing collection batch fetch chunk"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void generatedValues(SessionFactoryScope scope) {
		assertTraceGuard(
				MutationLogging.NAME,
				MUTATION_LOGGER,
				() -> scope.inTransaction( session -> {
					session.persist( new Item( 3 ) );
					session.flush();
					session.getTransaction().markRollbackOnly();
				} ),
				"Extracted generated values"
		);
	}

	private static void assertTraceGuard(
			String category,
			BasicLogger logger,
			Runnable action,
			String... prefixes
	) {
		final var debug = traceCalls( category, logger, DEBUG, action );
		final var trace = traceCalls( category, logger, TRACE, action );
		for ( var prefix : prefixes ) {
			assertThat( debug ).noneMatch( message -> message.startsWith( prefix ) );
			assertThat( trace ).anyMatch( message -> message.startsWith( prefix ) );
		}
	}

	private static List<String> traceCalls(
			String category,
			BasicLogger logger,
			Level level,
			Runnable action
	) {
		final var messages = new ArrayList<String>();
		try ( var context = LogLevelContext.withLevel( category, level ) ) {
			LogInspectionHelper.registerListener( (severity, message, cause) -> {
				if ( severity == TRACE ) {
					messages.add( message );
				}
			}, logger );
			action.run();
		}
		finally {
			LogInspectionHelper.clearAllListeners( logger );
		}
		return messages;
	}

	// A composite key selects the IN-predicate loader even on dialects supporting arrays.
	@Embeddable
	record ItemId(int groupId, int itemId) {
	}

	@Entity(name = "TraceItem")
	static class Item {
		@EmbeddedId
		ItemId id;
		@NaturalId
		String code;
		@Generated
		@ColumnDefault("1")
		Integer revision;
		@ElementCollection
		@BatchSize(size = 2)
		List<String> tags = new ArrayList<>();

		Item() {
		}

		Item(int number) {
			id = new ItemId( 1, number );
			code = "item-" + number;
		}
	}
}
