package org.hibernate.orm.test.any;

import java.util.HashSet;
import java.util.Set;

import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code @OneToMany(mappedBy)} pointing back to an {@link Any} must load the
 * elements of an owner that is an instance of a subclass, whose discriminator
 * value differs from that of the class declaring the collection.
 * <p>
 * Based on the reproducer by Vincent Bouthinon.
 */
@DomainModel(
		annotatedClasses = {
				OneToManyWithAnyAndSubClassTest.Animal.class,
				OneToManyWithAnyAndSubClassTest.Dog.class,
				OneToManyWithAnyAndSubClassTest.Cat.class,
				OneToManyWithAnyAndSubClassTest.Characteristic.class,
				OneToManyWithAnyAndSubClassTest.Vehicle.class,
				OneToManyWithAnyAndSubClassTest.Car.class,
				OneToManyWithAnyAndSubClassTest.Feature.class,
				OneToManyWithAnyAndSubClassTest.Account.class,
				OneToManyWithAnyAndSubClassTest.CheckingAccount.class,
				OneToManyWithAnyAndSubClassTest.SavingsAccount.class,
				OneToManyWithAnyAndSubClassTest.Note.class
		}
)
@SessionFactory
@JiraKey("HHH-20257")
public class OneToManyWithAnyAndSubClassTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testImplicitDiscriminator(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Animal animal = new Animal( 1L );
			final Dog dog = new Dog( 2L );
			final Cat cat = new Cat( 3L );
			session.persist( animal );
			session.persist( dog );
			session.persist( cat );
			session.persist( new Characteristic( 1L, "old", animal ) );
			session.persist( new Characteristic( 2L, "friendly", dog ) );
			session.persist( new Characteristic( 3L, "loyal", dog ) );
		} );

		scope.inTransaction( session -> {
			assertThat( session.find( Dog.class, 2L ).characteristics )
					.extracting( c -> c.description )
					.containsExactlyInAnyOrder( "friendly", "loyal" );
			assertThat( session.find( Cat.class, 3L ).characteristics ).isEmpty();
			assertThat( session.find( Animal.class, 1L ).characteristics )
					.extracting( c -> c.description )
					.containsExactly( "old" );
		} );
	}

	@Test
	public void testExplicitDiscriminatorValues(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Vehicle vehicle = new Vehicle( 1L );
			final Car car = new Car( 2L );
			session.persist( vehicle );
			session.persist( car );
			session.persist( new Feature( 1L, "wheels", vehicle ) );
			session.persist( new Feature( 2L, "doors", car ) );
		} );

		scope.inTransaction( session -> {
			assertThat( session.find( Car.class, 2L ).features )
					.extracting( f -> f.name )
					.containsExactly( "doors" );
			assertThat( session.find( Vehicle.class, 1L ).features )
					.extracting( f -> f.name )
					.containsExactly( "wheels" );
		} );
	}

	@Test
	public void testAbstractOwnerWithValuesOnlyOnSubclasses(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final CheckingAccount checking = new CheckingAccount( 1L );
			final SavingsAccount savings = new SavingsAccount( 2L );
			session.persist( checking );
			session.persist( savings );
			session.persist( new Note( 1L, "overdrawn", checking ) );
			session.persist( new Note( 2L, "interest", savings ) );
			session.persist( new Note( 3L, "closed", savings ) );
		} );

		scope.inTransaction( session -> {
			assertThat( session.find( CheckingAccount.class, 1L ).notes )
					.extracting( n -> n.text )
					.containsExactly( "overdrawn" );
			assertThat( session.find( SavingsAccount.class, 2L ).notes )
					.extracting( n -> n.text )
					.containsExactlyInAnyOrder( "interest", "closed" );
		} );
	}

	@Entity(name = "Animal")
	@Table(name = "T_ANIMAL")
	public static class Animal {
		@Id
		Long id;

		@OneToMany(fetch = FetchType.EAGER, mappedBy = "target")
		Set<Characteristic> characteristics = new HashSet<>();

		public Animal() {
		}

		public Animal(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Dog")
	public static class Dog extends Animal {
		public Dog() {
		}

		public Dog(Long id) {
			super( id );
		}
	}

	@Entity(name = "Cat")
	public static class Cat extends Animal {
		public Cat() {
		}

		public Cat(Long id) {
			super( id );
		}
	}

	@Entity(name = "Characteristic")
	@Table(name = "T_CHARACTERISTIC")
	public static class Characteristic {
		@Id
		Long id;

		String description;

		@Any(fetch = FetchType.LAZY)
		@AnyKeyJavaClass(Long.class)
		@JoinColumn(name = "TARGET_ID")
		@Column(name = "TARGET_ROLE", length = 80)
		Animal target;

		public Characteristic() {
		}

		public Characteristic(Long id, String description, Animal target) {
			this.id = id;
			this.description = description;
			this.target = target;
		}
	}

	@Entity(name = "Vehicle")
	@Table(name = "T_VEHICLE")
	public static class Vehicle {
		@Id
		Long id;

		@OneToMany(mappedBy = "target")
		Set<Feature> features = new HashSet<>();

		public Vehicle() {
		}

		public Vehicle(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Car")
	public static class Car extends Vehicle {
		public Car() {
		}

		public Car(Long id) {
			super( id );
		}
	}

	@Entity(name = "Feature")
	@Table(name = "T_FEATURE")
	public static class Feature {
		@Id
		Long id;

		String name;

		@Any(fetch = FetchType.LAZY)
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(entity = Vehicle.class, discriminator = "V")
		@AnyDiscriminatorValue(entity = Car.class, discriminator = "C")
		@JoinColumn(name = "TARGET_ID")
		@Column(name = "TARGET_ROLE")
		Vehicle target;

		public Feature() {
		}

		public Feature(Long id, String name, Vehicle target) {
			this.id = id;
			this.name = name;
			this.target = target;
		}
	}

	@Entity(name = "Account")
	@Table(name = "T_ACCOUNT")
	public abstract static class Account {
		@Id
		Long id;

		@OneToMany(mappedBy = "target")
		Set<Note> notes = new HashSet<>();

		public Account() {
		}

		public Account(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "CheckingAccount")
	public static class CheckingAccount extends Account {
		public CheckingAccount() {
		}

		public CheckingAccount(Long id) {
			super( id );
		}
	}

	@Entity(name = "SavingsAccount")
	public static class SavingsAccount extends Account {
		public SavingsAccount() {
		}

		public SavingsAccount(Long id) {
			super( id );
		}
	}

	@Entity(name = "Note")
	@Table(name = "T_NOTE")
	public static class Note {
		@Id
		Long id;

		String text;

		@Any(fetch = FetchType.LAZY)
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(entity = CheckingAccount.class, discriminator = "C")
		@AnyDiscriminatorValue(entity = SavingsAccount.class, discriminator = "S")
		@JoinColumn(name = "TARGET_ID")
		@Column(name = "TARGET_ROLE")
		Account target;

		public Note() {
		}

		public Note(Long id, String text, Account target) {
			this.id = id;
			this.text = text;
			this.target = target;
		}
	}
}
