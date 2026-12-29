package org.hibernate.orm.test.action.queue;

import org.hibernate.cfg.FlushSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Table;

import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.JOINED;
import static org.assertj.core.api.Assertions.assertThat;

/// The update which completes a broken cycle restricts the root table `cycle_vehicle`, so it must use the key column of
/// that table, `id`, and not the renamed key column `car_id` of the subclass table.
@ServiceRegistry(settings = {
		@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "graph"),
		@Setting(name = FlushSettings.ORDER_BY_UNIQUE_KEY, value = "true")
})
@DomainModel(annotatedClasses = {
		JoinedSubclassRenamedKeyCycleTest.Vehicle.class,
		JoinedSubclassRenamedKeyCycleTest.Car.class,
		JoinedSubclassRenamedKeyCycleTest.Owner.class
})
@SessionFactory
public class JoinedSubclassRenamedKeyCycleTest {

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21553")
	void insertsSubclassWithForeignKeyInRootTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = new Owner( 1L );
			session.persist( owner );
			session.persist( new Car( 2L, "A", owner ) );
		} );

		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select c.owner.id from Car c where c.id = 2", Long.class )
					.getSingleResult() ).isEqualTo( 1L );
			assertThat( session.find( Owner.class, 1L ).favorite ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21553")
	void insertsInstancesWhichReferenceEachOther(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Owner owner = new Owner( 1L );
			final Car car = new Car( 2L, "A", owner );
			owner.favorite = car;
			session.persist( owner );
			session.persist( car );
		} );

		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select c.owner.id from Car c where c.id = 2", Long.class )
					.getSingleResult() ).isEqualTo( 1L );
			assertThat( session.createSelectionQuery( "select o.favorite.id from Owner o where o.id = 1", Long.class )
					.getSingleResult() ).isEqualTo( 2L );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21553")
	void swapsUniqueValuesInRootTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Car( 1L, "A", null ) );
			session.persist( new Car( 2L, "B", null ) );
		} );

		scope.inTransaction( session -> {
			session.find( Car.class, 1L ).plate = "B";
			session.find( Car.class, 2L ).plate = "A";
		} );

		scope.inTransaction( session -> {
			assertThat( session.find( Car.class, 1L ).plate ).isEqualTo( "B" );
			assertThat( session.find( Car.class, 2L ).plate ).isEqualTo( "A" );
		} );
	}

	@Entity(name = "Vehicle")
	@Table(name = "cycle_vehicle")
	@Inheritance(strategy = JOINED)
	static class Vehicle {
		@Id
		Long id;

		@Column(unique = true)
		String plate;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "owner_id")
		Owner owner;
	}

	@Entity(name = "Car")
	@Table(name = "cycle_car")
	@PrimaryKeyJoinColumn(name = "car_id")
	static class Car extends Vehicle {
		int seats;

		Car() {
		}

		Car(Long id, String plate, Owner owner) {
			this.id = id;
			this.plate = plate;
			this.owner = owner;
		}
	}

	@Entity(name = "Owner")
	@Table(name = "cycle_owner")
	static class Owner {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "favorite_id")
		Car favorite;

		Owner() {
		}

		Owner(Long id) {
			this.id = id;
		}
	}
}
