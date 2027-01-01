package org.hibernate.orm.test.inheritance.discriminator;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.annotations.DiscriminatorOptions;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		JoinedInheritanceForceDiscriminatorMultiLevelTest.Animal.class,
		JoinedInheritanceForceDiscriminatorMultiLevelTest.Mammal.class,
		JoinedInheritanceForceDiscriminatorMultiLevelTest.Dog.class,
		JoinedInheritanceForceDiscriminatorMultiLevelTest.Puppy.class,
		JoinedInheritanceForceDiscriminatorMultiLevelTest.Cat.class,
		JoinedInheritanceForceDiscriminatorMultiLevelTest.Kennel.class,
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21554")
public class JoinedInheritanceForceDiscriminatorMultiLevelTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var kennel = new Kennel( 1L );
			session.persist( kennel );
			session.persist( new Kennel( 2L ) );
			session.persist( new Dog( 1L, "Rex", 4, 30, kennel ) );
			session.persist( new Puppy( 2L, "Bit", 3, 5, 8, kennel ) );
			session.persist( new Cat( 3L, "Tom", 4, 9, kennel ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void secondLevelElements(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var mammals = session.find( Kennel.class, 1L ).mammals;
			assertThat( mammals ).extracting( m -> m.name ).containsExactlyInAnyOrder( "Rex", "Bit", "Tom" );
			assertThat( mammals ).extracting( m -> m.legs ).containsExactlyInAnyOrder( 4, 3, 4 );
			for ( var mammal : mammals ) {
				if ( mammal instanceof Puppy puppy ) {
					assertThat( puppy.weight ).isEqualTo( 5 );
					assertThat( puppy.weeks ).isEqualTo( 8 );
				}
				else if ( mammal instanceof Cat cat ) {
					assertThat( cat.lives ).isEqualTo( 9 );
				}
			}
		} );
	}

	@Test
	public void thirdLevelElements(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var dogs = session.find( Kennel.class, 1L ).dogs;
			assertThat( dogs ).extracting( d -> d.name ).containsExactlyInAnyOrder( "Rex", "Bit" );
			assertThat( dogs ).extracting( d -> d.legs ).containsExactlyInAnyOrder( 4, 3 );
			assertThat( dogs ).extracting( d -> d.weight ).containsExactlyInAnyOrder( 30, 5 );
		} );
	}

	@Test
	public void fourthLevelElements(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var puppies = session.find( Kennel.class, 1L ).puppies;
			assertThat( puppies ).hasSize( 1 );
			final var puppy = puppies.iterator().next();
			assertThat( puppy.name ).isEqualTo( "Bit" );
			assertThat( puppy.legs ).isEqualTo( 3 );
			assertThat( puppy.weight ).isEqualTo( 5 );
			assertThat( puppy.weeks ).isEqualTo( 8 );
		} );
	}

	@Test
	public void emptyCollections(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var kennel = session.find( Kennel.class, 2L );
			assertThat( kennel.mammals ).isEmpty();
			assertThat( kennel.dogs ).isEmpty();
			assertThat( kennel.puppies ).isEmpty();
		} );
	}

	@Test
	public void subselectFetch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setSubselectFetchingEnabled( true );
			final List<Kennel> kennels = session.createSelectionQuery( "from Kennel order by id", Kennel.class ).getResultList();
			Hibernate.initialize( kennels.get( 0 ).dogs );
			assertThat( kennels.get( 0 ).dogs ).extracting( d -> d.legs ).containsExactlyInAnyOrder( 4, 3 );
			assertThat( Hibernate.isInitialized( kennels.get( 1 ).dogs ) ).isTrue();
			assertThat( kennels.get( 1 ).dogs ).isEmpty();
		} );
	}

	@Entity(name = "Animal")
	@Inheritance(strategy = InheritanceType.JOINED)
	@DiscriminatorColumn(name = "kind")
	@DiscriminatorOptions(force = true)
	public static class Animal {
		@Id
		Long id;
		String name;

		Animal() {
		}

		Animal(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Mammal")
	public static class Mammal extends Animal {
		int legs;
		@ManyToOne(fetch = FetchType.LAZY)
		Kennel kennel;

		Mammal() {
		}

		Mammal(Long id, String name, int legs, Kennel kennel) {
			super( id, name );
			this.legs = legs;
			this.kennel = kennel;
		}
	}

	@Entity(name = "Dog")
	public static class Dog extends Mammal {
		int weight;
		@ManyToOne(fetch = FetchType.LAZY)
		Kennel dogKennel;

		Dog() {
		}

		Dog(Long id, String name, int legs, int weight, Kennel kennel) {
			super( id, name, legs, kennel );
			this.weight = weight;
			this.dogKennel = kennel;
		}
	}

	@Entity(name = "Puppy")
	public static class Puppy extends Dog {
		int weeks;
		@ManyToOne(fetch = FetchType.LAZY)
		Kennel puppyKennel;

		Puppy() {
		}

		Puppy(Long id, String name, int legs, int weight, int weeks, Kennel kennel) {
			super( id, name, legs, weight, kennel );
			this.weeks = weeks;
			this.puppyKennel = kennel;
		}
	}

	@Entity(name = "Cat")
	public static class Cat extends Mammal {
		int lives;

		Cat() {
		}

		Cat(Long id, String name, int legs, int lives, Kennel kennel) {
			super( id, name, legs, kennel );
			this.lives = lives;
		}
	}

	@Entity(name = "Kennel")
	public static class Kennel {
		@Id
		Long id;
		@OneToMany(mappedBy = "kennel")
		Set<Mammal> mammals = new HashSet<>();
		@OneToMany(mappedBy = "dogKennel")
		Set<Dog> dogs = new HashSet<>();
		@OneToMany(mappedBy = "puppyKennel")
		Set<Puppy> puppies = new HashSet<>();

		Kennel() {
		}

		Kennel(Long id) {
			this.id = id;
		}
	}
}
