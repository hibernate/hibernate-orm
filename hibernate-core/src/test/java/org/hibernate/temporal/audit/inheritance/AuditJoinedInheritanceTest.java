package org.hibernate.temporal.audit.inheritance;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.SharedSessionContract;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests @Audited with JOINED inheritance.
 * Each table in the hierarchy has its own audit table with per-table
 * temporal predicates.
 */
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditJoinedInheritanceTest.Vehicle.class,
		AuditJoinedInheritanceTest.Car.class,
		AuditJoinedInheritanceTest.SportsCar.class,
		AuditJoinedInheritanceTest.Truck.class,
		AuditJoinedInheritanceTest.Driver.class,
		AuditJoinedInheritanceTest.Team.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.inheritance.AuditJoinedInheritanceTest$TxIdSupplier"))
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuditJoinedInheritanceTest {
	private static int currentTxId;

	public static class TxIdSupplier implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++currentTxId;
		}

	}

	// Shared lifecycle of the sports car, truck and team
	private int revCreate;    // SportsCar(1) + Truck(2) + Team(3)
	private int revUpdate;    // update SportsCar name + seatCount
	private int revTruckUpd;  // update Truck name
	private int revDelete;    // delete SportsCar(1)

	// Deep hierarchy: Car(30) + SportsCar(31), update
	private int revDeepCreate; // Car(30) + SportsCar(31)
	private int revDeepUpdate; // update SportsCar(31)

	// ToOne association: SportsCar(40) + Driver(41), update car
	private int revToOneCreate; // SportsCar(40) + Driver(41)
	private int revToOneUpdate; // update SportsCar(40) name

	// ManyToMany association: SportsCar(50) + Truck(51) + Team(52), update car
	private int revM2mCreate; // SportsCar(50) + Truck(51) + Team(52)
	private int revM2mUpdate; // update SportsCar(50) name

	@BeforeClassTemplate
	void initData(SessionFactoryScope scope) {
		currentTxId = 0;
		final var sf = scope.getSessionFactory();

		// --- Shared lifecycle (IDs 1-3) ---

		sf.inTransaction( session -> {
			final var team = new Team( 3L, "Road" );
			final var car = new SportsCar( 1L, "Sedan", 5, 200 );
			car.team = team;
			team.cars.add( car );
			session.persist( team );
			session.persist( car );
			session.persist( new Truck( 2L, "Hauler", 10.5 ) );
		} );
		revCreate = currentTxId;

		sf.inTransaction( session -> {
			var car = session.find( SportsCar.class, 1L );
			car.name = "Sports Car";
			car.seatCount = 2;
		} );
		revUpdate = currentTxId;

		sf.inTransaction( session -> session.find( Truck.class, 2L ).name = "Big Hauler" );
		revTruckUpd = currentTxId;

		sf.inTransaction( session -> session.remove( session.find( SportsCar.class, 1L ) ) );
		revDelete = currentTxId;

		// --- Deep hierarchy (IDs 30-31) ---

		sf.inTransaction( session -> {
			session.persist( new Car( 30L, "Plain Car", 4 ) );
			session.persist( new SportsCar( 31L, "Ferrari", 2, 600 ) );
		} );
		revDeepCreate = currentTxId;

		sf.inTransaction( session -> {
			var sc = session.find( SportsCar.class, 31L );
			sc.name = "Lamborghini";
			sc.horsepower = 700;
		} );
		revDeepUpdate = currentTxId;

		// --- ToOne association (IDs 40-41) ---

		sf.inTransaction( session -> {
			var car = new SportsCar( 40L, "Ferrari", 2, 600 );
			session.persist( car );
			session.persist( new Driver( 41L, "Lewis", car ) );
		} );
		revToOneCreate = currentTxId;

		sf.inTransaction( session -> session.find( SportsCar.class, 40L ).name = "Lamborghini" );
		revToOneUpdate = currentTxId;

		// --- ManyToMany association (IDs 50-52) ---

		sf.inTransaction( session -> {
			var car = new SportsCar( 50L, "Ferrari", 2, 600 );
			var truck = new Truck( 51L, "Hauler", 10.5 );
			session.persist( car );
			session.persist( truck );
			var team = new Team( 52L, "Racing" );
			team.vehicles.add( car );
			team.vehicles.add( truck );
			session.persist( team );
		} );
		revM2mCreate = currentTxId;

		sf.inTransaction( session -> session.find( SportsCar.class, 50L ).name = "Lamborghini" );
		revM2mUpdate = currentTxId;
	}

	@Test
	@Order(1)
	void testWriteSide(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertThat( auditLog.getChangesets( SportsCar.class, 1L ) ).hasSize( 3 );
			assertThat( auditLog.getChangesets( Truck.class, 2L ) ).hasSize( 2 );
		}
	}

	@Test
	@Order(2)
	void testPointInTimeRead(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();

		// At revCreate: original values
		try (var s = sf.withOptions().atChangeset( revCreate ).openSession()) {
			var car = s.find( SportsCar.class, 1L );
			assertThat( car ).isNotNull();
			assertThat( car.name ).isEqualTo( "Sedan" );
			assertThat( car.seatCount ).isEqualTo( 5 );

			var truck = s.find( Truck.class, 2L );
			assertThat( truck ).isNotNull();
			assertThat( truck.name ).isEqualTo( "Hauler" );
			assertThat( truck.payload ).isEqualTo( 10.5 );
		}

		// At revUpdate: car updated, truck unchanged. Polymorphic lookups
		try (var s = sf.withOptions().atChangeset( revUpdate ).openSession()) {
			var car = s.find( SportsCar.class, 1L );
			assertThat( car ).isNotNull();
			assertThat( car.name ).isEqualTo( "Sports Car" );
			assertThat( car.seatCount ).isEqualTo( 2 );

			assertThat( s.find( Car.class, 1L ) ).isNotNull().extracting( v -> v.name )
					.isEqualTo( "Sports Car" );
			assertThat( s.find( Vehicle.class, 1L ) ).isNotNull().extracting( v -> v.name )
					.isEqualTo( "Sports Car" );

			assertThat( s.find( Truck.class, 2L ) ).isNotNull()
					.extracting( v -> v.name ).isEqualTo( "Hauler" );
		}

		// At revTruckUpd: truck name updated
		try (var s = sf.withOptions().atChangeset( revTruckUpd ).openSession()) {
			var truck = s.find( Truck.class, 2L );
			assertThat( truck ).isNotNull();
			assertThat( truck.name ).isEqualTo( "Big Hauler" );
			assertThat( truck.payload ).isEqualTo( 10.5 );
		}

		// At revDelete: car deleted
		try (var s = sf.withOptions().atChangeset( revDelete ).openSession()) {
			assertThat( s.find( SportsCar.class, 1L ) ).isNull();
			assertThat( s.find( Truck.class, 2L ) ).isNotNull();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testFindIncludingDeletions(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			for ( var type : List.of( SportsCar.class, Car.class, Vehicle.class ) ) {
				assertThat( auditLog.find( type, 1L, revDelete ) ).isNull();
				assertThat( auditLog.find( type, 1L, revDelete, true ) )
						.isInstanceOfSatisfying( SportsCar.class, car -> {
							assertThat( car.name ).isEqualTo( "Sports Car" );
							assertThat( car.seatCount ).isEqualTo( 2 );
						} );
			}
		}
	}

	@Test
	@Order(3)
	void testGetHistory(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SportsCar.class, 1L );
			assertThat( history ).hasSize( 3 );
			assertThat( history.get( 0 ).entity().name ).isEqualTo( "Sedan" );
			assertThat( history.get( 0 ).entity().seatCount ).isEqualTo( 5 );
			assertThat( history.get( 1 ).entity().name ).isEqualTo( "Sports Car" );
			assertThat( history.get( 1 ).entity().seatCount ).isEqualTo( 2 );
			assertThat( history.get( 2 ).entity() ).isNotNull();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21552")
	void findSubclassByIdOfSiblingInstance(SessionFactoryScope scope) {
		try ( var auditLog = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final Object found = auditLog.find( Car.class, 2L, revCreate );
			assertThat( found ).isNull();
			final Object foundIncludingDeletions = auditLog.find( Car.class, 2L, revCreate, true );
			assertThat( foundIncludingDeletions ).isNull();
			assertThat( auditLog.find( Truck.class, 2L, revCreate ) ).isExactlyInstanceOf( Truck.class );
			assertThat( auditLog.find( Car.class, 1L, revCreate ) ).isExactlyInstanceOf( SportsCar.class );
		}
	}

	@Test
	@Order(4)
	void testDeepHierarchy(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();

		try (var auditLog = AuditLogFactory.create( sf )) {
			assertThat( auditLog.getChangesets( Car.class, 30L ) ).hasSize( 1 );
			assertThat( auditLog.getChangesets( SportsCar.class, 31L ) ).hasSize( 2 );
		}

		try (var s = sf.withOptions().atChangeset( revDeepCreate ).openSession()) {
			assertThat( s.find( Car.class, 31L ) ).isNotNull()
					.extracting( v -> v.name ).isEqualTo( "Ferrari" );
		}

		try (var s = sf.withOptions().atChangeset( revDeepUpdate ).openSession()) {
			assertThat( s.find( Car.class, 31L ) ).isNotNull()
					.extracting( v -> v.name ).isEqualTo( "Lamborghini" );
		}

		try (var auditLog = AuditLogFactory.create( sf )) {
			var history = auditLog.getHistory( SportsCar.class, 31L );
			assertThat( history ).hasSize( 2 );
			assertThat( history.get( 0 ).entity().name ).isEqualTo( "Ferrari" );
			assertThat( history.get( 0 ).entity().horsepower ).isEqualTo( 600 );
			assertThat( history.get( 1 ).entity().name ).isEqualTo( "Lamborghini" );
		}
	}

	@Test
	@Order(5)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void testToOneAssociation(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();

		try (var s = sf.withOptions().atChangeset( revToOneCreate ).openSession()) {
			var driver = s.find( Driver.class, 41L );
			assertThat( driver ).isNotNull();
			assertThat( driver.vehicle ).isNotNull();
			assertThat( driver.vehicle.name ).isEqualTo( "Ferrari" );
		}

		try (var s = sf.withOptions().atChangeset( revToOneUpdate ).openSession()) {
			var driver = s.find( Driver.class, 41L );
			assertThat( driver ).isNotNull();
			assertThat( driver.vehicle.name ).isEqualTo( "Lamborghini" );
		}
	}

	@Test
	@Order(6)
	void testManyToManyAssociation(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();

		try (var s = sf.withOptions().atChangeset( revM2mCreate ).openSession()) {
			var team = s.find( Team.class, 52L );
			assertThat( team ).isNotNull();
			assertThat( team.vehicles ).extracting( v -> v.name )
					.containsExactlyInAnyOrder( "Ferrari", "Hauler" );
		}

		try (var s = sf.withOptions().atChangeset( revM2mUpdate ).openSession()) {
			var team = s.find( Team.class, 52L );
			assertThat( team ).isNotNull();
			assertThat( team.vehicles ).extracting( v -> v.name )
					.containsExactlyInAnyOrder( "Hauler", "Lamborghini" );
		}
	}

	@Test
	@Order(7)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21544")
	void subclassProjections(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();
		final var ids = "select c.id from SportsCar c";
		final var power = "select c.horsepower from SportsCar c";
		final var count = "select count(c) from SportsCar c";
		try ( var session = sf.withOptions().atChangeset( revUpdate ).openSession() ) {
			assertThat( session.createSelectionQuery( ids, Long.class ).getResultList() ).containsExactly( 1L );
			assertThat( session.createSelectionQuery( power, Integer.class ).getResultList() ).containsExactly( 200 );
			assertThat( session.createSelectionQuery( count, Long.class ).getSingleResult() ).isEqualTo( 1L );
		}
		try ( var session = sf.withOptions().atChangeset( revDelete ).openSession() ) {
			assertThat( session.createSelectionQuery( ids, Long.class ).getResultList() ).isEmpty();
			assertThat( session.createSelectionQuery( power, Integer.class ).getResultList() ).isEmpty();
			assertThat( session.createSelectionQuery( count, Long.class ).getSingleResult() ).isZero();
		}
	}

	@Test
	@Order(8)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21544")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void joinsToSubclass(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();
		final var inner = "select c.id from Team t join t.cars c";
		final var left = "select c.id from Team t left join t.cars c";
		final var explicit = "select c.id from Team t left join SportsCar c on c.team = t";
		try ( var session = sf.withOptions().atChangeset( revUpdate ).openSession() ) {
			assertThat( session.createSelectionQuery( inner, Long.class ).getResultList() ).containsExactly( 1L );
			assertThat( session.createSelectionQuery( left, Long.class ).getSingleResult() ).isEqualTo( 1L );
			assertThat( session.createSelectionQuery( explicit, Long.class ).getSingleResult() ).isEqualTo( 1L );
		}
		try ( var session = sf.withOptions().atChangeset( revDelete ).openSession() ) {
			assertThat( session.createSelectionQuery( inner, Long.class ).getResultList() ).isEmpty();
			assertThat( session.createSelectionQuery( left, Long.class ).getSingleResult() ).isNull();
			assertThat( session.createSelectionQuery( explicit, Long.class ).getSingleResult() ).isNull();
		}
	}

	@Test
	@Order(9)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21544")
	void oneToManySize(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();
		final var size = "select size(t.cars) from Team t";
		try ( var session = sf.withOptions().atChangeset( revUpdate ).openSession() ) {
			assertThat( session.createSelectionQuery( size, Integer.class ).getSingleResult() ).isEqualTo( 1 );
		}
		try ( var session = sf.withOptions().atChangeset( revDelete ).openSession() ) {
			assertThat( session.createSelectionQuery( size, Integer.class ).getSingleResult() ).isZero();
		}
	}

	// ---- Entity classes ----

	@Audited
	@Entity(name = "Vehicle")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Vehicle {
		@Id
		long id;
		String name;

		Vehicle() {
		}

		Vehicle(long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Car")
	static class Car extends Vehicle {
		int seatCount;

		Car() {
		}

		Car(long id, String name, int seatCount) {
			super( id, name );
			this.seatCount = seatCount;
		}
	}

	@Entity(name = "SportsCar")
	static class SportsCar extends Car {
		int horsepower;
		@ManyToOne(fetch = FetchType.LAZY)
		Team team;

		SportsCar() {
		}

		SportsCar(long id, String name, int seatCount, int horsepower) {
			super( id, name, seatCount );
			this.horsepower = horsepower;
		}
	}

	@Entity(name = "Truck")
	static class Truck extends Vehicle {
		double payload;

		Truck() {
		}

		Truck(long id, String name, double payload) {
			super( id, name );
			this.payload = payload;
		}
	}

	@Audited
	@Entity(name = "Driver")
	static class Driver {
		@Id
		long id;
		String driverName;
		@ManyToOne
		Vehicle vehicle;

		Driver() {
		}

		Driver(long id, String driverName, Vehicle vehicle) {
			this.id = id;
			this.driverName = driverName;
			this.vehicle = vehicle;
		}
	}

	@Audited
	@Entity(name = "Team")
	static class Team {
		@Id
		long id;
		String teamName;
		@ManyToMany
		List<Vehicle> vehicles = new ArrayList<>();
		@OneToMany(mappedBy = "team")
		List<SportsCar> cars = new ArrayList<>();

		Team() {
		}

		Team(long id, String teamName) {
			this.id = id;
			this.teamName = teamName;
		}
	}
}
