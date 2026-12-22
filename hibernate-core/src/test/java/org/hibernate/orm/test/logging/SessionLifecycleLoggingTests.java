package org.hibernate.orm.test.logging;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.event.internal.LifecycleLogging;
import org.hibernate.event.internal.RefreshLogging;
import org.hibernate.internal.SessionLogging;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.event.internal.LifecycleLogging.LIFECYCLE_LOGGER;
import static org.hibernate.event.internal.RefreshLogging.REFRESH_LOGGER;
import static org.hibernate.internal.SessionLogging.SESSION_LOGGER;

/// Verifies which category reports opening a session, refreshing through a
/// stateless session and the transient-or-detached decision.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = SessionLifecycleLoggingTests.Gadget.class)
@SessionFactory
public class SessionLifecycleLoggingTests {
	private final List<String> sessionMessages = new ArrayList<>();
	private final List<String> refreshMessages = new ArrayList<>();
	private final List<String> lifecycleMessages = new ArrayList<>();
	private Level previousSessionLevel;
	private Level previousRefreshLevel;
	private Level previousLifecycleLevel;

	@BeforeAll
	public void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Gadget( 1, "first" ) ) );
	}

	@AfterAll
	public void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@BeforeEach
	public void listen() {
		previousSessionLevel = LogManager.getLogger( SessionLogging.NAME ).getLevel();
		previousRefreshLevel = LogManager.getLogger( RefreshLogging.NAME ).getLevel();
		previousLifecycleLevel = LogManager.getLogger( LifecycleLogging.NAME ).getLevel();
		Configurator.setLevel( SessionLogging.NAME, Level.DEBUG );
		Configurator.setLevel( RefreshLogging.NAME, Level.TRACE );
		Configurator.setLevel( LifecycleLogging.NAME, Level.TRACE );
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> sessionMessages.add( renderedMessage ),
				SESSION_LOGGER
		);
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> refreshMessages.add( renderedMessage ),
				REFRESH_LOGGER
		);
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> lifecycleMessages.add( renderedMessage ),
				LIFECYCLE_LOGGER
		);
	}

	@AfterEach
	public void release() {
		LogInspectionHelper.clearAllListeners( SESSION_LOGGER );
		LogInspectionHelper.clearAllListeners( REFRESH_LOGGER );
		LogInspectionHelper.clearAllListeners( LIFECYCLE_LOGGER );
		Configurator.setLevel( SessionLogging.NAME, previousSessionLevel );
		Configurator.setLevel( RefreshLogging.NAME, previousRefreshLevel );
		Configurator.setLevel( LifecycleLogging.NAME, previousLifecycleLevel );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void openingSessionsIsReportedOnSession(SessionFactoryScope scope) {
		scope.inSession( session -> {
		} );
		scope.inStatelessSession( session -> {
		} );

		assertThat( sessionMessages ).contains(
				"Opening session [tenant=null]",
				"Opening stateless session [tenant=null]"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void statelessRefreshIsReportedOnRefresh(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			final var gadget = session.get( Gadget.class, 1 );
			refreshMessages.clear();
			session.refresh( gadget );
		} );

		assertThat( refreshMessages ).hasSize( 1 );
		assertThat( refreshMessages.get( 0 ) )
				.startsWith( "Refreshing " )
				.endsWith( " in a stateless session" )
				.contains( Gadget.class.getName() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void unsavedValueDecisionIsReportedOnLifecycle(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.merge( new Gadget( 1, "merged" ) ) );

		assertThat( lifecycleMessages )
				.anySatisfy( message -> assertThat( message ).startsWith( "Identifier unsaved-value" ) );
	}

	@Entity(name = "Gadget")
	@Table(name = "gadgets")
	public static class Gadget {
		@Id
		private Integer id;
		private String name;

		public Gadget() {
		}

		public Gadget(Integer id, String name) {
			this.id = id;
			this.name = name;
		}
	}
}
