package org.hibernate.orm.test.agent.client;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.SessionFactory;
import org.hibernate.bytecode.enhance.spi.EnhancementException;
import org.hibernate.engine.internal.ManagedTypeHelper;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.orm.test.agent.support.IsolatedLoader;
import org.hibernate.orm.test.agent.support.Scenario;
import org.hibernate.orm.test.agentclient.OutsideWriter;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.agent.support.AgentTestSupport.run;

/// Tests client enhancement by the Java agent, which was started with
/// `client=true;exclude=org.hibernate.orm.test.agentclient`. No package is
/// included, so every class this JVM loads, Hibernate's own among them, is
/// considered for client enhancement.
///
/// An entity with dirty tracking does not notice a write to one of its fields
/// made directly by another class, unless that class has client enhancement.
///
/// @author Steve Ebersole
public class ClientEnhancementTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void clientLoadedAfterItsTarget() throws Exception {
		final var loader = new IsolatedLoader( ClientEnhancementTests.class );
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( loader.load( Target.class ) );
		loader.load( Writer.class );

		assertThat( run( loader, WriterScenario.class, Target.class ) ).isEqualTo( "name: changed" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void clientLoadedBeforeItsTarget() throws Exception {
		final var loader = new IsolatedLoader( ClientEnhancementTests.class );
		loader.load( Writer.class );
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( loader.load( Target.class ) );

		assertThat( run( loader, WriterScenario.class, Target.class ) ).isEqualTo( "name: changed" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classOfAnExcludedPackageIsNotRewritten() throws Exception {
		final var loader = new IsolatedLoader( ClientEnhancementTests.class ).define( OutsideWriter.class );
		loader.load( Target.class );
		loader.load( OutsideWriter.class );

		// the entity never learns of the write, so it is not flushed
		assertThat( run( loader, OutsideWriterScenario.class, Target.class ) ).isEqualTo( "name: initial" );
	}

	/// Its own methods access its own fields, which have no generated accessors:
	/// client enhancement of the class itself could only fail.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void classTheEnhancerDeclinesIsNotGivenClientEnhancement() throws Exception {
		final var loader = new IsolatedLoader( ClientEnhancementTests.class );
		assertThat( SelfDirtinessTracker.class ).isAssignableFrom( loader.load( OddHolder.class ) );
		assertThat( ManagedTypeHelper.isManagedType( loader.load( OddPart.class ) ) ).isFalse();

		assertThat( run( loader, OddScenario.class, OddHolder.class ) ).isEqualTo( "started" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void clientOfClassTheEnhancerDeclinesFailsBoot() throws Exception {
		final var loader = new IsolatedLoader( ClientEnhancementTests.class );
		// defined as it is; the failure of the agent is not visible here
		loader.load( OddWriter.class );

		assertThatThrownBy( () -> run( loader, OddScenario.class, OddHolder.class ) )
				.isInstanceOf( EnhancementException.class )
				.hasMessageContaining( "[" + OddWriter.class.getName() + "]" )
				.satisfies( failure -> {
					assertThat( failure.getCause() ).hasRootCauseMessage(
							"Client enhancement requires a compatible enhanced target for "
									+ OddPart.class.getName() + ".city" );
					assertThat( failure.getSuppressed() ).isEmpty();
				} );
	}

	public static class WriterScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var target = new Target();
				target.id = 1L;
				target.name = "initial";
				session.persist( target );
			} );
			factory.inTransaction( session -> Writer.rename( session.find( Target.class, 1L ), "changed" ) );
			return "name: " + factory.fromTransaction( session -> Writer.nameOf( session.find( Target.class, 1L ) ) );
		}
	}

	public static class OutsideWriterScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var target = new Target();
				target.id = 1L;
				target.name = "initial";
				session.persist( target );
			} );
			factory.inTransaction( session -> OutsideWriter.rename( session.find( Target.class, 1L ), "changed" ) );
			return "name: " + factory.fromTransaction( session -> Writer.nameOf( session.find( Target.class, 1L ) ) );
		}
	}

	public static class OddScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			return "started";
		}
	}

	/// Reads and writes a persistent field of another class directly.
	public static class Writer {
		public static void rename(Target target, String name) {
			target.name = name;
		}

		public static String nameOf(Target target) {
			return target.name;
		}
	}

	@Entity(name = "Target")
	public static class Target {
		@Id
		public Long id;
		public String name;
	}

	public static class OddWriter {
		public static void move(OddPart part, String city) {
			part.city = city;
		}
	}

	/// An embeddable which the enhancer declines: `getTown()` has no field
	/// named `town`. A direct write to its field cannot be rewritten.
	@Embeddable
	public static class OddPart {
		public String city;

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

	@Entity(name = "OddHolder")
	public static class OddHolder {
		@Id
		public Long id;
		@Embedded
		public OddPart part;
	}
}
