package org.hibernate.orm.test.agent;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Persistence;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.cfg.Configuration;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.bytecode.enhance.internal.agent.AgentEnhancementReport;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.JdbcSettings.STATEMENT_INSPECTOR;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_AUTO;

/// Tests that an entity enhanced by the Java agent behaves as an enhanced
/// entity under each way of starting Hibernate in Java SE. The JVM running
/// these tests was started with the agent and no arguments; the entity is
/// loaded by the class loader of the tests, as an application's would be.
///
/// @author Steve Ebersole
public class BootstrapTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void nativeBootstrap() {
		final var statements = new Statements();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( HBM2DDL_AUTO, "create-drop" )
				.applySetting( STATEMENT_INSPECTOR, statements )
				.build();
				var factory = new Configuration().addAnnotatedClass( Book.class ).buildSessionFactory( registry ) ) {
			verify( factory, statements );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void persistenceConfiguration() {
		final var statements = new Statements();
		try ( var factory = new HibernatePersistenceConfiguration( "agent-configuration" )
				.managedClass( Book.class )
				.property( HBM2DDL_AUTO, "create-drop" )
				.property( STATEMENT_INSPECTOR, statements )
				.createEntityManagerFactory() ) {
			verify( factory.unwrap( SessionFactory.class ), statements );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void persistenceXml() {
		final var statements = new Statements();
		try ( var factory = Persistence.createEntityManagerFactory(
				"agent-test",
				Map.of( HBM2DDL_AUTO, "create-drop", STATEMENT_INSPECTOR, statements )
		) ) {
			verify( factory.unwrap( SessionFactory.class ), statements );
		}
	}

	/// Tooling such as schema export builds a model from mappings alone,
	/// without the classes they name. The report on what the agent did has
	/// nothing to say about a class which cannot be loaded.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void mappingOfClassesWhichCannotBeLoaded() {
		// loading an entity class has the agent act, so that there is a report to make
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( Book.class );
		assertThat( AgentEnhancementReport.isAgentActive() ).isTrue();

		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var sources = new MappingSources();
			sources.addMappingResource( "org/hibernate/orm/test/agent/unloadable-entity.orm.xml" );
			final var metadata = MetadataBuildingHelper.buildMetadata( registry, sources );

			// as schema export does
			metadata.validate();

			assertThat( metadata.getEntityBindings() ).hasSize( 1 );
		}
	}

	private static void verify(SessionFactory factory, Statements statements) {
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( Book.class );

		factory.inTransaction( session -> {
			final var book = new Book();
			book.setId( 1L );
			book.setTitle( "initial" );
			book.setSummary( "a summary" );
			session.persist( book );
		} );

		factory.inTransaction( session -> {
			final var book = session.find( Book.class, 1L );
			// lazy loading of a basic attribute exists only with enhancement
			assertThat( Hibernate.isPropertyInitialized( book, "summary" ) ).isFalse();
			assertThat( book.getSummary() ).isEqualTo( "a summary" );
			assertThat( Hibernate.isPropertyInitialized( book, "summary" ) ).isTrue();
		} );

		statements.sql.clear();
		factory.inTransaction( session -> session.find( Book.class, 1L ).setTitle( "changed" ) );
		assertThat( statements.sql )
				.filteredOn( sql -> sql.startsWith( "update" ) )
				.singleElement()
				.satisfies( sql -> assertThat( sql ).contains( "title" ).doesNotContain( "summary" ) );

		final String title = factory.fromTransaction( session -> session.find( Book.class, 1L ).getTitle() );
		assertThat( title ).isEqualTo( "changed" );
	}

	public static class Statements implements StatementInspector {
		final List<String> sql = new CopyOnWriteArrayList<>();

		@Override
		public String inspect(String statement) {
			sql.add( statement.toLowerCase( Locale.ROOT ) );
			return statement;
		}
	}

	@Entity(name = "Book")
	@DynamicUpdate
	public static class Book {
		@Id
		private Long id;
		private String title;
		@Basic(fetch = FetchType.LAZY)
		private String summary;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getTitle() {
			return title;
		}

		public void setTitle(String title) {
			this.title = title;
		}

		public String getSummary() {
			return summary;
		}

		public void setSummary(String summary) {
			this.summary = summary;
		}
	}
}
