package org.hibernate.orm.test.logging;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.action.queue.internal.decompose.DecompositionLogging;
import org.hibernate.event.internal.DirtyCheckingLogging;
import org.hibernate.event.internal.FlushEntityLogging;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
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
import static org.hibernate.action.queue.internal.decompose.DecompositionLogging.DECOMPOSITION_LOGGER;
import static org.hibernate.event.internal.DirtyCheckingLogging.DIRTY_CHECKING_LOGGER;
import static org.hibernate.event.internal.FlushEntityLogging.FLUSH_ENTITY_LOGGER;

/// Verifies which category reports the dirty properties of an entity, the
/// decision to update it and the decomposition of an insert.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = FlushLoggingTests.Widget.class)
@SessionFactory
public class FlushLoggingTests {
	private final List<String> dirtyCheckingMessages = new ArrayList<>();
	private final List<String> flushEntityMessages = new ArrayList<>();
	private final List<String> decompositionMessages = new ArrayList<>();
	private Level previousDirtyCheckingLevel;
	private Level previousFlushEntityLevel;
	private Level previousDecompositionLevel;

	@BeforeEach
	public void listen() {
		previousDirtyCheckingLevel = LogManager.getLogger( DirtyCheckingLogging.NAME ).getLevel();
		previousFlushEntityLevel = LogManager.getLogger( FlushEntityLogging.NAME ).getLevel();
		previousDecompositionLevel = LogManager.getLogger( DecompositionLogging.NAME ).getLevel();
		Configurator.setLevel( DirtyCheckingLogging.NAME, Level.TRACE );
		Configurator.setLevel( FlushEntityLogging.NAME, Level.TRACE );
		Configurator.setLevel( DecompositionLogging.NAME, Level.TRACE );
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> dirtyCheckingMessages.add( renderedMessage ),
				DIRTY_CHECKING_LOGGER
		);
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> flushEntityMessages.add( renderedMessage ),
				FLUSH_ENTITY_LOGGER
		);
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> decompositionMessages.add( renderedMessage ),
				DECOMPOSITION_LOGGER
		);
	}

	@AfterEach
	public void release(SessionFactoryScope scope) {
		LogInspectionHelper.clearAllListeners( DIRTY_CHECKING_LOGGER );
		LogInspectionHelper.clearAllListeners( FLUSH_ENTITY_LOGGER );
		LogInspectionHelper.clearAllListeners( DECOMPOSITION_LOGGER );
		Configurator.setLevel( DirtyCheckingLogging.NAME, previousDirtyCheckingLevel );
		Configurator.setLevel( FlushEntityLogging.NAME, previousFlushEntityLevel );
		Configurator.setLevel( DecompositionLogging.NAME, previousDecompositionLevel );
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void dirtyPropertiesAndUpdateDecisionAreReported(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Widget( 1, "first", "note" ) ) );
		dirtyCheckingMessages.clear();
		flushEntityMessages.clear();

		scope.inTransaction( session -> {
			final var widget = session.find( Widget.class, 1 );
			widget.name = "changed";
			widget.note = "changed too";
		} );

		assertThat( dirtyCheckingMessages )
				.filteredOn( message -> message.startsWith( "ORM610002: Found dirty properties" ) )
				.singleElement()
				.satisfies( message -> assertThat( message ).contains( Widget.class.getName() ).contains( "[name, note]" ) );
		assertThat( flushEntityMessages )
				.filteredOn( message -> message.startsWith( "Scheduling update for entity " ) )
				.singleElement()
				.satisfies( message -> assertThat( message ).contains( Widget.class.getName() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void insertDecompositionNamesTheEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Widget( 2, "second", "note" ) ) );

		assertThat( decompositionMessages ).containsOnlyOnce(
				"Decomposing insert for " + Widget.class.getName() + " with no unresolved dependencies"
		);
	}

	@Entity(name = "Widget")
	@Table(name = "widgets")
	public static class Widget {
		@Id
		private Integer id;
		private String name;
		private String note;

		public Widget() {
		}

		public Widget(Integer id, String name, String note) {
			this.id = id;
			this.name = name;
			this.note = note;
		}
	}
}
