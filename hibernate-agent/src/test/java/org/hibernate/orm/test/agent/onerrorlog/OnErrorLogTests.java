package org.hibernate.orm.test.agent.onerrorlog;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.SessionFactory;
import org.hibernate.bytecode.enhance.InconsistentEnhancementException;
import org.hibernate.bytecode.enhance.internal.BytecodeEnhancementLogging;
import org.hibernate.engine.spi.Managed;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.orm.test.agent.support.IsolatedLoader;
import org.hibernate.orm.test.agent.support.Scenario;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.agent.support.AgentTestSupport.run;

/// Tests the Java agent started with `onError=log`.
///
/// @author Steve Ebersole
@MessageKeyInspection(
		messageKey = "HHH90009041",
		logger = @Logger(loggerName = BytecodeEnhancementLogging.LOGGER_NAME)
)
public class OnErrorLogTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void failedClassIsUsedWithoutEnhancement(MessageKeyWatcher warning) throws Exception {
		// The enhancer has to read the class of an embedded value, and cannot.
		final var loader = new IsolatedLoader( OnErrorLogTests.class ).hideResourceOf( Part.class );
		final var holder = loader.load( Holder.class );

		assertThat( Managed.class.isAssignableFrom( holder ) ).isFalse();

		warning.reset();
		assertThat( run( loader, HolderScenario.class, Holder.class ) ).isEqualTo( "in place: changed" );
		assertThat( warning.getTriggeredMessages() )
				.singleElement()
				.satisfies( message -> assertThat( message ).contains( "[" + Holder.class.getName() + "]" ) );
	}

	/// Going on without enhancement is safe only if no class of the same
	/// hierarchy tracks its changes: those made through the other class would
	/// not be written. The startup check refuses that, whatever `onError` says.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void failedClassOfAnEnhancedHierarchyIsRefused(MessageKeyWatcher warning) throws Exception {
		final var loader = new IsolatedLoader( OnErrorLogTests.class ).hideResourceOf( Part.class );

		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( loader.load( Vehicle.class ) );

		warning.reset();
		assertThatThrownBy( () -> run( loader, HolderScenario.class, Vehicle.class, Car.class ) )
				.isInstanceOf( InconsistentEnhancementException.class )
				.hasMessageContaining( "'" + Car.class.getName() + "' is not enhanced" )
				.hasMessageContaining( "'" + Vehicle.class.getName() + "'" );
		// the cause is logged before the check refuses its consequence
		assertThat( warning.getTriggeredMessages() )
				.singleElement()
				.satisfies( message -> assertThat( message ).contains( "[" + Car.class.getName() + "]" ) );
	}

	public static class HolderScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var holder = new Holder();
				holder.setId( 1L );
				final var part = new Part();
				part.setCity( "initial" );
				holder.setPart( part );
				session.persist( holder );
			} );
			factory.inTransaction( session -> session.find( Holder.class, 1L ).getPart().setCity( "changed" ) );
			return "in place: " + factory.fromTransaction( session -> session.find( Holder.class, 1L ).getPart().getCity() );
		}
	}

	@Embeddable
	public static class Part {
		private String city;

		public String getCity() {
			return city;
		}

		public void setCity(String city) {
			this.city = city;
		}
	}

	@Entity(name = "Holder")
	public static class Holder {
		@Id
		private Long id;
		@Embedded
		private Part part;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public Part getPart() {
			return part;
		}

		public void setPart(Part part) {
			this.part = part;
		}
	}

	@Entity(name = "Vehicle")
	public static class Vehicle {
		@Id
		private Long id;
		private String plate;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getPlate() {
			return plate;
		}

		public void setPlate(String plate) {
			this.plate = plate;
		}
	}

	@Entity(name = "Car")
	public static class Car extends Vehicle {
		@Embedded
		private Part part;

		public Part getPart() {
			return part;
		}

		public void setPart(Part part) {
			this.part = part;
		}
	}
}
