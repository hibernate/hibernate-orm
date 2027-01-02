package org.hibernate.orm.test.proxy;

import org.hibernate.Hibernate;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.proxy.HibernateProxy;

import org.hibernate.testing.bytecode.enhancement.EnhancementOptions;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Entities of an inheritance hierarchy keep their proxies under bytecode enhancement.
 * Direct calls from initialized proxies reach the enhanced entity, whose dirty tracking
 * still records changes made through the proxy.
 */
@Jira("https://hibernate.atlassian.net/browse/HHH-21402")
@DomainModel(annotatedClasses = {
		DirectProxyMethodCallEnhancedTest.Animal.class,
		DirectProxyMethodCallEnhancedTest.Dog.class
})
@SessionFactory
@BytecodeEnhanced(testEnhancedClasses = {
		DirectProxyMethodCallEnhancedTest.Animal.class,
		DirectProxyMethodCallEnhancedTest.Dog.class
})
@EnhancementOptions(lazyLoading = true, inlineDirtyChecking = true, extendedEnhancement = true)
public class DirectProxyMethodCallEnhancedTest {

	private static final long ANIMAL_ID = 1L;
	private static final long DOG_ID = 2L;
	private static final StackWalker STACK_WALKER = StackWalker.getInstance( RETAIN_CLASS_REFERENCE );

	private static Class<?> lastCaller;

	@BeforeEach
	void createAnimals(SessionFactoryScope scope) {
		lastCaller = null;
		scope.inTransaction( session -> {
			session.persist( new Animal( ANIMAL_ID, "Laika" ) );
			session.persist( new Dog( DOG_ID, "Rex" ) );
		} );
	}

	@AfterEach
	void dropAnimals(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void initializedProxyCallsEnhancedEntityDirectly(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final Animal dog = session.getReference( Animal.class, DOG_ID );
			assertThat( dog ).isInstanceOf( HibernateProxy.class );
			Hibernate.initialize( dog );

			assertThat( dog.describe() ).isEqualTo( "dog Rex" );
			assertThat( lastCaller ).isSameAs( dog.getClass() );
		} );
	}

	@Test
	void changesThroughDirectCallsAreTrackedByEnhancedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Animal animal = session.getReference( Animal.class, ANIMAL_ID );
			Hibernate.initialize( animal );

			animal.rename( "Belka" );

			assertThat( lastCaller ).isSameAs( animal.getClass() );
			final Object entity = Hibernate.unproxy( animal );
			assertThat( ( (SelfDirtinessTracker) entity ).$$_hibernate_getDirtyAttributes() )
					.containsExactly( "name" );
		} );
		scope.inSession( session -> assertThat( session.find( Animal.class, ANIMAL_ID ).getName() )
				.isEqualTo( "Belka" ) );
	}

	private static void recordCaller() {
		lastCaller = STACK_WALKER.walk( frames -> frames.skip( 2 ).findFirst() )
				.orElseThrow()
				.getDeclaringClass();
	}

	@Entity(name = "Animal")
	public static class Animal {
		@Id
		private Long id;
		private String name;

		protected Animal() {
		}

		public Animal(Long id, String name) {
			this.id = id;
			this.name = name;
		}

		public String getName() {
			return name;
		}

		public void rename(String name) {
			recordCaller();
			this.name = name;
		}

		public String describe() {
			recordCaller();
			return "animal " + name;
		}
	}

	@Entity(name = "Dog")
	public static class Dog extends Animal {
		protected Dog() {
		}

		public Dog(Long id, String name) {
			super( id, name );
		}

		@Override
		public String describe() {
			recordCaller();
			return "dog " + getName();
		}
	}
}
