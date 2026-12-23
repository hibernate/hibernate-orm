package org.hibernate.temporal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Version;

import org.hibernate.Session;
import org.hibernate.annotations.Temporal;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.InheritanceType.JOINED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

@DomainModel(annotatedClasses = {
		JoinedInheritanceHistoryTest.Vehicle.class,
		JoinedInheritanceHistoryTest.Car.class,
		JoinedInheritanceHistoryTest.Truck.class,
		JoinedInheritanceHistoryTest.Garage.class
})
class JoinedInheritanceHistoryTest {
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE")
	})
	void historyTableAssociation(SessionFactoryScope scope) {
		checkAssociationJoins( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE")
	})
	void historyTable(SessionFactoryScope scope) {
		checkRevisions( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
			@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy")
	})
	void historyTableLegacy(SessionFactoryScope scope) {
		checkRevisions( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class })
	void bulkUpdate(SessionFactoryScope scope) {
		final var inserted = scope.fromTransaction( session -> {
			final var report = new Report();
			report.id = 1;
			report.pages = 5;
			session.persist( report );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		final var updated = scope.fromTransaction( session -> {
			assertEquals( 1, session.createMutationQuery( "update Report set pages = 6" ).executeUpdate() );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		try ( var session = scope.getSessionFactory().withOptions().asOf( inserted ).open() ) {
			final var report = session.find( Report.class, 1 );
			assertEquals( 5, report.pages );
			assertEquals( 0, report.version );
		}
		try ( var session = scope.getSessionFactory().withOptions().asOf( updated ).open() ) {
			final var report = session.find( Report.class, 1 );
			assertEquals( 6, report.pages );
			assertEquals( 1, report.version );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	void singleTable(SessionFactoryScope scope) {
		checkRevisions( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"),
			@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy")
	})
	void singleTableLegacy(SessionFactoryScope scope) {
		checkRevisions( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	void singleTableBulkMutations(SessionFactoryScope scope) {
		final var inserted = scope.fromTransaction( session -> {
			final var hql = "insert into Car (id, name, wheels) values (1, 'first', 4)";
			assertEquals( 1, session.createMutationQuery( hql ).executeUpdate() );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		final var changedSubclass = scope.fromTransaction( session -> {
			assertEquals( 1, session.createMutationQuery( "update Car set wheels = 6" ).executeUpdate() );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		final var changedRoot = scope.fromTransaction( session -> {
			assertEquals( 1, session.createMutationQuery( "update Vehicle set name = 'second'" ).executeUpdate() );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		scope.inTransaction( session ->
				assertEquals( 1, session.createMutationQuery( "delete from Vehicle" ).executeUpdate() ) );

		assertRevision( scope, inserted, "first", 4 );
		assertRevision( scope, changedSubclass, "first", 6 );
		assertRevision( scope, changedRoot, "second", 6 );
		scope.inSession( session -> assertNull( session.find( Car.class, 1 ) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	void singleTableAssociation(SessionFactoryScope scope) {
		checkAssociationJoins( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	void bulkUpdateSameColumnInRootAndSubclass(SessionFactoryScope scope) {
		final var inserted = scope.fromTransaction( session -> {
			persistCar( session ).model = "sedan";
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		scope.inTransaction( session -> {
			final var hql = "update Car set name = 'second', model = 'coupe'";
			assertEquals( 1, session.createMutationQuery( hql ).executeUpdate() );
		} );
		scope.inSession( session -> {
			final var car = session.find( Car.class, 1 );
			assertEquals( "second", car.name );
			assertEquals( "coupe", car.model );
		} );
		try ( var session = scope.getSessionFactory().withOptions().asOf( inserted ).open() ) {
			final var car = session.find( Car.class, 1 );
			assertEquals( "first", car.name );
			assertEquals( "sedan", car.model );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	void bulkUpdateSameColumnWithDifferentTypes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var truck = new Truck();
			truck.id = 1;
			truck.size = "small";
			session.persist( truck );
		} );
		scope.inTransaction( session -> {
			final var hql = "update Truck set size = 'large'";
			assertEquals( 1, session.createMutationQuery( hql ).executeUpdate() );
		} );
		scope.inSession( session -> assertEquals( "large", session.find( Truck.class, 1 ).size ) );
	}

	private Car persistCar(Session session) {
		final var car = new Car();
		car.id = 1;
		car.name = "first";
		car.wheels = 4;
		session.persist( car );
		return car;
	}

	private void checkAssociationJoins(SessionFactoryScope scope) {
		final var inserted = scope.fromTransaction( session -> {
			final var garage = new Garage();
			garage.id = 1;
			garage.car = persistCar( session );
			session.persist( garage );
			final var empty = new Garage();
			empty.id = 2;
			session.persist( empty );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		scope.inTransaction( session -> session.find( Car.class, 1 ).wheels = 6 );
		scope.inSession( session -> assertAssociationJoins( session, 6 ) );
		try ( var session = scope.getSessionFactory().withOptions().asOf( inserted ).open() ) {
			assertAssociationJoins( session, 4 );
		}
	}

	private void assertAssociationJoins(Session session, int wheels) {
		final var explicit = "select c.wheels from Garage g join g.car c";
		final var implicit = "select g.car.wheels from Garage g";
		final var left = "select c.wheels from Garage g left join g.car c order by g.id";
		assertEquals( wheels, session.createSelectionQuery( explicit, Integer.class ).getSingleResult() );
		assertEquals( wheels, session.createSelectionQuery( implicit, Integer.class ).getSingleResult() );
		assertThat( session.createSelectionQuery( left, Integer.class ).list() ).containsExactly( wheels, null );
	}

	private void checkRevisions(SessionFactoryScope scope) {
		final var inserted = scope.fromTransaction( session -> {
			persistCar( session );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		assertRevision( scope, inserted, "first", 4 );

		final var changedSubclass = scope.fromTransaction( session -> {
			final var car = session.find( Car.class, 1 );
			car.wheels = 5;
			session.flush();
			car.wheels = 6;
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		final var changedRoot = scope.fromTransaction( session -> {
			session.find( Vehicle.class, 1 ).name = "second";
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		scope.inSession( session -> assertEquals( 6, session.find( Car.class, 1 ).wheels ) );
		final var deleted = scope.fromTransaction( session -> {
			session.remove( session.find( Car.class, 1 ) );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );

		assertRevision( scope, inserted, "first", 4 );
		assertRevision( scope, changedSubclass, "first", 6 );
		assertRevision( scope, changedRoot, "second", 6 );
		try ( var session = scope.getSessionFactory().withOptions().asOf( deleted ).open() ) {
			assertNull( session.find( Vehicle.class, 1 ) );
		}
	}

	private void assertRevision(SessionFactoryScope scope, Instant instant, String name, int wheels) {
		try ( var session = scope.getSessionFactory().withOptions().asOf( instant ).open() ) {
			final var car = session.find( Car.class, 1 );
			assertEquals( name, car.name );
			assertEquals( wheels, car.wheels );
		}
		try ( var session = scope.getSessionFactory().withOptions().asOf( instant ).open() ) {
			final var car = assertInstanceOf( Car.class, session.find( Vehicle.class, 1 ) );
			assertEquals( name, car.name );
			assertEquals( wheels, car.wheels );
		}
	}

	@Temporal
	@Inheritance(strategy = JOINED)
	@Entity(name = "Vehicle")
	static class Vehicle {
		@Id Integer id;
		String name;
	}

	@Entity(name = "Car")
	@PrimaryKeyJoinColumn(name = "vehicle_id")
	@Temporal.HistoryTable(name = "car_versions")
	static class Car extends Vehicle {
		int wheels;
		@Column(name = "name") String model;
		@Column(name = "sz") Integer size;
	}

	@Entity(name = "Truck")
	static class Truck extends Vehicle {
		@Column(name = "sz") String size;
	}

	@Entity(name = "Garage")
	static class Garage {
		@Id Integer id;
		@ManyToOne Car car;
	}

	@Entity(name = "Document")
	@Temporal
	@Inheritance(strategy = JOINED)
	static class Document {
		@Id Integer id;
		@Version int version;
	}

	@Entity(name = "Report")
	static class Report extends Document {
		int pages;
	}
}
