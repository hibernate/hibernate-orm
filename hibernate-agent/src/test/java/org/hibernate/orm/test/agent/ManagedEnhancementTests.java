package org.hibernate.orm.test.agent;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.SessionFactory;
import org.hibernate.bytecode.enhance.VersionMismatchException;
import org.hibernate.bytecode.enhance.internal.BytecodeEnhancementLogging;
import org.hibernate.bytecode.enhance.internal.agent.AgentEnhancement;
import org.hibernate.bytecode.enhance.spi.EnhancementException;
import org.hibernate.engine.spi.CompositeTracker;
import org.hibernate.engine.spi.Managed;
import org.hibernate.engine.spi.ManagedComposite;
import org.hibernate.engine.spi.ManagedEntity;
import org.hibernate.engine.spi.ManagedMappedSuperclass;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.orm.test.agent.support.IsolatedLoader;
import org.hibernate.orm.test.agent.support.Scenario;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.LoggingInspections;
import org.hibernate.testing.orm.junit.LoggingInspectionsScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.agent.support.AgentTestSupport.bytesEnhancedByAnotherVersion;
import static org.hibernate.orm.test.agent.support.AgentTestSupport.bytesOf;
import static org.hibernate.orm.test.agent.support.AgentTestSupport.enhancedBytesOf;
import static org.hibernate.orm.test.agent.support.AgentTestSupport.run;

/// Tests managed-class enhancement by the Java agent. The JVM running these
/// tests was started with the agent and no arguments.
///
/// Each test defines the classes of a small model in a class loader of its
/// own, in an order it chooses, as an application would load them.
///
/// @author Steve Ebersole
@LoggingInspections(messages = {
		@LoggingInspections.Message(
				messageKey = "HHH90009042",
				loggers = @Logger(loggerName = BytecodeEnhancementLogging.LOGGER_NAME)
		),
		@LoggingInspections.Message(
				messageKey = "HHH90009043",
				loggers = @Logger(loggerName = BytecodeEnhancementLogging.LOGGER_NAME)
		),
		@LoggingInspections.Message(
				messageKey = "HHH90009044",
				loggers = @Logger(loggerName = BytecodeEnhancementLogging.LOGGER_NAME)
		)
})
public class ManagedEnhancementTests {
	private static final String DECLINED = "HHH90009042";
	private static final String NOT_ENHANCED = "HHH90009043";
	private static final String UNKNOWN_ARGUMENT = "HHH90009044";

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void superclassLoadedBeforeSubclass() throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
		final var base = loader.load( Base.class );
		final var address = loader.load( Address.class );
		final var person = loader.load( Person.class );

		assertEnhancedHierarchy( base, address, person );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void subclassLoadedBeforeSuperclass() throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
		// defining the entity makes the JVM load its superclass
		final var person = loader.load( Person.class );
		final var address = loader.load( Address.class );
		final var base = loader.load( Base.class );

		assertEnhancedHierarchy( base, address, person );
	}

	private static void assertEnhancedHierarchy(Class<?> base, Class<?> address, Class<?> person) {
		assertThat( ManagedMappedSuperclass.class ).isAssignableFrom( base );
		assertThat( ManagedComposite.class ).isAssignableFrom( address );
		assertThat( CompositeTracker.class ).isAssignableFrom( address );
		assertThat( ManagedEntity.class ).isAssignableFrom( person );
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( person );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void embeddableWithoutAnnotationLoadedAfterItsOwner() throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
		final var site = loader.load( Site.class );
		final var location = loader.load( Location.class );

		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( site );
		assertThat( CompositeTracker.class ).isAssignableFrom( location );
		assertThat( run( loader, SiteScenario.class, Site.class ) )
				.isEqualTo( "in place: changed; replaced: replaced" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void embeddableWithoutAnnotationLoadedBeforeItsOwner(LoggingInspectionsScope logging) throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
		// nothing says yet that this class holds persistent state
		final var location = loader.load( Location.class );
		final var site = loader.load( Site.class );

		assertThat( Managed.class.isAssignableFrom( location ) ).isFalse();
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( site );

		logging.resetWatchers();
		// the owner compares the value with the loaded state (HHH-19344)
		assertThat( run( loader, SiteScenario.class, Site.class ) )
				.isEqualTo( "in place: changed; replaced: replaced" );
		assertThat( logging.getWatcher( NOT_ENHANCED, BytecodeEnhancementLogging.LOGGER_NAME ).getTriggeredMessages() )
				.anyMatch( message -> message.contains( Location.class.getName() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classTheEnhancerDeclines(LoggingInspectionsScope logging) throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
		final var part = loader.load( OddPart.class );
		final var owner = loader.load( OddOwner.class );

		assertThat( Managed.class.isAssignableFrom( part ) ).isFalse();
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( owner );

		logging.resetWatchers();
		assertThat( run( loader, OddScenario.class, OddOwner.class ) ).isEqualTo( "in place: changed" );
		assertThat( logging.getWatcher( DECLINED, BytecodeEnhancementLogging.LOGGER_NAME ).getTriggeredMessages() )
				.anyMatch( message -> message.contains( OddPart.class.getName() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classEnhancedAtBuildTimeByTheRunningVersion(LoggingInspectionsScope logging) throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class )
				.replace( Plain.class, enhancedBytesOf( Plain.class ) );
		final var plain = loader.load( Plain.class );

		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( plain );

		logging.resetWatchers();
		assertThat( run( loader, PlainScenario.class, Plain.class ) ).isEqualTo( "name: changed" );
		assertThat( logging.getWatcher( DECLINED, BytecodeEnhancementLogging.LOGGER_NAME ).getTriggeredMessages() )
				.noneMatch( message -> message.contains( Plain.class.getName() ) );
		assertThat( logging.getWatcher( NOT_ENHANCED, BytecodeEnhancementLogging.LOGGER_NAME ).getTriggeredMessages() )
				.noneMatch( message -> message.contains( Plain.class.getName() ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classEnhancedByAnotherVersionFailsBoot() throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class )
				.replace( Plain.class, bytesEnhancedByAnotherVersion( Plain.class ) );
		// the JVM defines the class as it is; the failure of the agent is not visible here
		loader.load( Plain.class );

		assertThatThrownBy( () -> run( loader, PlainScenario.class, Plain.class ) )
				.isInstanceOf( EnhancementException.class )
				.hasMessageContaining( "[" + Plain.class.getName() + "]" )
				.hasMessageContaining( "onError=log" )
				.hasCauseInstanceOf( VersionMismatchException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void everyFailedClassIsReportedInOrderOfClassName() throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class )
				.replace( Plain.class, bytesEnhancedByAnotherVersion( Plain.class ) )
				.replace( Another.class, bytesEnhancedByAnotherVersion( Another.class ) );
		loader.load( Plain.class );
		loader.load( Another.class );

		assertThatThrownBy( () -> run( loader, PlainScenario.class, Plain.class, Another.class ) )
				.isInstanceOf( EnhancementException.class )
				.hasMessageContaining( "[" + Another.class.getName() + ", " + Plain.class.getName() + "]" )
				.satisfies( failure -> {
					assertThat( failure.getCause() )
							.isInstanceOf( VersionMismatchException.class )
							.hasMessageContaining( Another.class.getName() );
					assertThat( failure.getSuppressed() ).hasSize( 1 );
					assertThat( failure.getSuppressed()[0] )
							.isInstanceOf( VersionMismatchException.class )
							.hasMessageContaining( Plain.class.getName() );
				} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classesOfOneLoaderLoadedByTwoThreadsAtOnce() throws Exception {
		final var executor = Executors.newFixedThreadPool( 2 );
		try {
			for ( int i = 0; i < 25; i++ ) {
				// a new loader each time, so that both threads meet a loader the agent has not seen
				final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
				final var barrier = new CyclicBarrier( 2 );
				final var first = executor.submit( () -> {
					barrier.await( 10, TimeUnit.SECONDS );
					return loader.load( Plain.class );
				} );
				final var second = executor.submit( () -> {
					barrier.await( 10, TimeUnit.SECONDS );
					return loader.load( Another.class );
				} );
				assertThat( SelfDirtinessTracker.class ).isAssignableFrom( first.get( 30, TimeUnit.SECONDS ) );
				assertThat( SelfDirtinessTracker.class ).isAssignableFrom( second.get( 30, TimeUnit.SECONDS ) );
			}
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classLoaderIsNotKeptAlive() throws Exception {
		final var reference = loadAndForget();
		for ( int i = 0; i < 100 && reference.get() != null; i++ ) {
			System.gc();
			Thread.sleep( 50 );
		}
		assertThat( reference.get() ).as( "class loader used with the agent" ).isNull();
	}

	private static WeakReference<ClassLoader> loadAndForget() throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( loader.load( Person.class ) );
		assertThat( run( loader, PlainScenario.class, Plain.class ) ).isEqualTo( "name: changed" );
		return new WeakReference<>( loader );
	}

	/// An agent newer than the Hibernate it finds may pass an argument that Hibernate does not know.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void argumentUnknownToThisVersionIsIgnored(LoggingInspectionsScope logging) throws Exception {
		final var loader = new IsolatedLoader( ManagedEnhancementTests.class );
		logging.resetWatchers();
		final var enhancement = AgentEnhancement.create( loader, Map.of( "fromTheFuture", "value" ) );

		assertThat( logging.getWatcher( UNKNOWN_ARGUMENT, BytecodeEnhancementLogging.LOGGER_NAME ).getTriggeredMessages() )
				.singleElement()
				.satisfies( message -> assertThat( message ).contains( "[fromTheFuture]" ) );
		assertThat( enhancement.apply( Plain.class.getName().replace( '.', '/' ), bytesOf( Plain.class ) ) ).isNotNull();
	}

	public static class SiteScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var site = new Site();
				site.setId( 1L );
				final var location = new Location();
				location.setCity( "initial" );
				site.setLocation( location );
				session.persist( site );
			} );
			factory.inTransaction( session -> session.find( Site.class, 1L ).getLocation().setCity( "changed" ) );
			final String inPlace = factory.fromTransaction( session -> session.find( Site.class, 1L ).getLocation().getCity() );
			factory.inTransaction( session -> {
				final var location = new Location();
				location.setCity( "replaced" );
				session.find( Site.class, 1L ).setLocation( location );
			} );
			final String replaced = factory.fromTransaction( session -> session.find( Site.class, 1L ).getLocation().getCity() );
			return "in place: " + inPlace + "; replaced: " + replaced;
		}
	}

	public static class OddScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var owner = new OddOwner();
				owner.setId( 1L );
				final var part = new OddPart();
				part.setCity( "initial" );
				owner.setPart( part );
				session.persist( owner );
			} );
			factory.inTransaction( session -> session.find( OddOwner.class, 1L ).getPart().setCity( "changed" ) );
			return "in place: " + factory.fromTransaction( session -> session.find( OddOwner.class, 1L ).getPart().getCity() );
		}
	}

	public static class PlainScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var plain = new Plain();
				plain.setId( 1L );
				plain.setName( "initial" );
				session.persist( plain );
			} );
			factory.inTransaction( session -> session.find( Plain.class, 1L ).setName( "changed" ) );
			return "name: " + factory.fromTransaction( session -> session.find( Plain.class, 1L ).getName() );
		}
	}

	@MappedSuperclass
	public static class Base {
		@Id
		private Long id;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	public static class Address {
		private String city;

		public String getCity() {
			return city;
		}

		public void setCity(String city) {
			this.city = city;
		}
	}

	@Entity(name = "Person")
	public static class Person extends Base {
		private String name;
		@Embedded
		private Address home;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public Address getHome() {
			return home;
		}

		public void setHome(Address home) {
			this.home = home;
		}
	}

	/// Used as an embedded value, but not annotated as embeddable.
	public static class Location {
		private String city;

		public String getCity() {
			return city;
		}

		public void setCity(String city) {
			this.city = city;
		}
	}

	@Entity(name = "Site")
	public static class Site {
		@Id
		private Long id;
		@Embedded
		private Location location;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public Location getLocation() {
			return location;
		}

		public void setLocation(Location location) {
			this.location = location;
		}
	}

	/// An embeddable which the enhancer declines: `getTown()` has no field
	/// named `town`, and the enhancer cannot know that the class is used
	/// with field access.
	@Embeddable
	public static class OddPart {
		private String city;

		public String getCity() {
			return city;
		}

		public void setCity(String city) {
			this.city = city;
		}

		public String getTown() {
			return city;
		}
	}

	@Entity(name = "OddOwner")
	public static class OddOwner {
		@Id
		private Long id;
		@Embedded
		private OddPart part;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public OddPart getPart() {
			return part;
		}

		public void setPart(OddPart part) {
			this.part = part;
		}
	}

	@Entity(name = "Plain")
	public static class Plain {
		@Id
		private Long id;
		private String name;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Another")
	public static class Another {
		@Id
		private Long id;
		private String name;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}
}
