package org.hibernate.orm.test.inheritance.discriminator;

import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;

import static org.assertj.core.api.Assertions.assertThat;

/// The discriminator is mapped as a string, but the existing column has a named enum type,
/// to which PostgreSQL does not implicitly convert a `varchar` parameter.
@Jira("https://hibernate.atlassian.net/browse/HHH-21464")
@RequiresDialect(PostgreSQLDialect.class)
@DomainModel(annotatedClasses = {
		NamedEnumDiscriminatorColumnTest.Animal.class,
		NamedEnumDiscriminatorColumnTest.Cat.class,
		NamedEnumDiscriminatorColumnTest.Vehicle.class,
		NamedEnumDiscriminatorColumnTest.Car.class
})
@SessionFactory(exportSchema = false)
class NamedEnumDiscriminatorColumnTest {

	@BeforeAll
	static void createSchema(SessionFactoryScope scope) {
		execute(
				scope,
				"create type discriminator_kind as enum ('CAT', 'CAR')",
				"create table enum_animal (id bigint primary key, kind discriminator_kind not null)",
				"create table enum_vehicle (id bigint primary key, kind discriminator_kind not null)",
				"create table enum_car (id bigint primary key references enum_vehicle)"
		);
	}

	@AfterAll
	static void dropSchema(SessionFactoryScope scope) {
		execute(
				scope,
				"drop table enum_car",
				"drop table enum_vehicle",
				"drop table enum_animal",
				"drop type discriminator_kind"
		);
	}

	@AfterEach
	void deleteRows(SessionFactoryScope scope) {
		execute( scope, "delete from enum_car", "delete from enum_vehicle", "delete from enum_animal" );
	}

	@Test
	void singleTableInsert(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Cat( 1L ) ) );
		scope.inTransaction( session -> assertThat( session.find( Animal.class, 1L ) ).isInstanceOf( Cat.class ) );
	}

	@Test
	void singleTableDelete(SessionFactoryScope scope) {
		execute( scope, "insert into enum_animal (id, kind) values (1, 'CAT')" );
		scope.inTransaction( session -> session.remove( session.find( Animal.class, 1L ) ) );
		scope.inTransaction( session -> assertThat( session.find( Animal.class, 1L ) ).isNull() );
	}

	@Test
	void joinedInsert(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Car( 1L ) ) );
		scope.inTransaction( session -> assertThat( session.find( Vehicle.class, 1L ) ).isInstanceOf( Car.class ) );
	}

	@Test
	void joinedDelete(SessionFactoryScope scope) {
		execute(
				scope,
				"insert into enum_vehicle (id, kind) values (1, 'CAR')",
				"insert into enum_car (id) values (1)"
		);
		scope.inTransaction( session -> session.remove( session.find( Vehicle.class, 1L ) ) );
		scope.inTransaction( session -> assertThat( session.find( Vehicle.class, 1L ) ).isNull() );
	}

	private static void execute(SessionFactoryScope scope, String... statements) {
		scope.inTransaction( session -> {
			for ( var statement : statements ) {
				session.createNativeMutationQuery( statement ).executeUpdate();
			}
		} );
	}

	@Entity(name = "enum_animal")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	@DiscriminatorColumn(name = "kind")
	static abstract class Animal {
		@Id
		Long id;
	}

	@Entity(name = "enum_cat")
	@DiscriminatorValue("CAT")
	static class Cat extends Animal {
		Cat() {
		}

		Cat(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "enum_vehicle")
	@Inheritance(strategy = InheritanceType.JOINED)
	@DiscriminatorColumn(name = "kind")
	static abstract class Vehicle {
		@Id
		Long id;
	}

	@Entity(name = "enum_car")
	@DiscriminatorValue("CAR")
	static class Car extends Vehicle {
		Car() {
		}

		Car(Long id) {
			this.id = id;
		}
	}
}
