package org.hibernate.temporal.audit.inheritance;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrimaryKeyJoinColumn;

import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.DiscriminatorOptions;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.criteria.JoinType.LEFT;
import static org.hibernate.audit.AuditLog.ALL_CHANGESETS;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.assertj.core.api.Assertions.assertThat;

@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditForcedDiscriminatorTest.Vehicle.class,
		AuditForcedDiscriminatorTest.Car.class,
		AuditForcedDiscriminatorTest.Garage.class
})
@ServiceRegistry(settings = @Setting(
		name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.TemporalInsertUpdateOrderingTest$Changesets"
))
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuditForcedDiscriminatorTest {
	@BeforeClassTemplate
	void createHistory(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// The root table also holds rows that must never count as cars.
			final var vehicle = new Vehicle();
			vehicle.id = 3L;
			session.persist( vehicle );
			for ( int id = 1; id <= 2; id++ ) {
				final var garage = new Garage();
				garage.id = (long) id;
				final var car = new Car();
				car.id = (long) id;
				car.name = "Car " + id;
				car.mileage = 42;
				car.horsepower = id * 100;
				car.homeGarage = garage;
				car.garage = garage;
				garage.cars.add( car );
				session.persist( garage );
				session.persist( car );
				garage.featured = car;
			}
		} );
		scope.inTransaction( session -> session.remove( session.find( Car.class, 1L ) ) );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void excludedInheritedAttributeAtDeletion(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.find( Car.class, 2L ).mileage ).isEqualTo( 42 ) );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var snapshot = log.find( Car.class, 1L, 1 );
			assertThat( snapshot.name ).isEqualTo( "Car 1" );
			assertThat( snapshot.mileage ).isZero();
			assertThat( log.find( Car.class, 1L, 2 ) ).isNull();
			final var deleted = log.find( Car.class, 1L, 2, true );
			assertThat( deleted.name ).isEqualTo( "Car 1" );
			assertThat( deleted.horsepower ).isEqualTo( 100 );
			assertThat( deleted.mileage ).isZero();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21545")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void eagerAny(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( 1 ).openSession() ) {
			final var garage = session.find( Garage.class, 1L );
			assertThat( garage.featured ).isInstanceOf( Car.class );
			assertThat( garage.featured.id ).isEqualTo( 1L );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21545")
	void subclassProjections(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		try ( var session = factory.withOptions().atChangeset( 1 ).openSession() ) {
			assertThat( session.createSelectionQuery( "select count(c) from Car c", Long.class ).getSingleResult() )
					.isEqualTo( 2L );
		}
		try ( var session = factory.withOptions().atChangeset( 2 ).openSession() ) {
			assertThat( session.createSelectionQuery( "select c.id from Car c", Long.class ).getResultList() )
					.containsExactly( 2L );
			assertThat( session.createSelectionQuery( "select c.name from Car c", String.class ).getResultList() )
					.containsExactly( "Car 2" );
			assertThat( session.createSelectionQuery( "select c.horsepower from Car c", Integer.class ).getResultList() )
					.containsExactly( 200 );
			assertThat( session.createSelectionQuery( "select count(c) from Car c", Long.class ).getSingleResult() )
					.isEqualTo( 1L );
			assertThat( session.createSelectionQuery( "select count(*) from Car", Long.class ).getSingleResult() )
					.isEqualTo( 1L );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21545")
	void changesetIdWithInheritedAttribute(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var hql = "select c.name, changesetId(c) from Car c";
		try ( var session = factory.withOptions().atChangeset( 2 ).openSession() ) {
			assertThat( session.createSelectionQuery( hql, Object[].class ).getSingleResult() )
					.containsExactly( "Car 2", 1 );
		}
		try ( var session = factory.withOptions().atChangeset( ALL_CHANGESETS ).openSession() ) {
			assertThat( session.createSelectionQuery( hql, Object[].class ).getResultList() )
					.containsExactlyInAnyOrder(
							new Object[] { "Car 1", 1 },
							new Object[] { "Car 1", 2 },
							new Object[] { "Car 2", 1 }
					);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void correlatedSubclassAtEachRevision(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var builder = factory.getCriteriaBuilder();
		final var query = builder.createQuery( String.class );
		final var car = query.from( Car.class );
		final var count = query.subquery( Long.class );
		final var garage = count.correlate( car ).join( "homeGarage", LEFT );
		count.select( builder.count( garage ) );
		query.select( car.get( "name" ) ).where( builder.equal( count, 1L ) );
		try ( var session = factory.withOptions().atChangeset( ALL_CHANGESETS ).openSession() ) {
			// Both revisions of Car 1 must match just their own row in the subquery.
			assertThat( session.createSelectionQuery( query ).getResultList() )
					.containsExactlyInAnyOrder( "Car 1", "Car 1", "Car 2" );
		}
		scope.inSession( session -> assertThat( session.createSelectionQuery( query ).getResultList() )
				.containsExactly( "Car 2" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21545")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void inheritedAssociationAtEachRevision(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( ALL_CHANGESETS ).openSession() ) {
			final var hql = "select g.id from Car c join c.homeGarage g";
			assertThat( session.createSelectionQuery( hql, Long.class ).getResultList() )
					.containsExactlyInAnyOrder( 1L, 1L, 2L );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21545")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void associationAtEachRevision(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( ALL_CHANGESETS ).openSession() ) {
			final var hql = "select g.id from Car c join c.garage g order by c.id";
			assertThat( session.createSelectionQuery( hql, Long.class ).getResultList() ).containsExactly( 1L, 1L, 2L );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21546")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void collectionJoin(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var hql = "select c.id from Garage g left join g.cars c order by g.id";
		try ( var session = factory.withOptions().atChangeset( 1 ).openSession() ) {
			assertThat( session.createSelectionQuery( hql, Long.class ).getResultList() ).containsExactly( 1L, 2L );
		}
		try ( var session = factory.withOptions().atChangeset( 2 ).openSession() ) {
			assertThat( session.createSelectionQuery( hql, Long.class ).getResultList() ).containsExactly( null, 2L );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21546")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void entityJoin(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var hql = "select c.horsepower from Garage g left join Car c on c.garage = g order by g.id";
		try ( var session = factory.withOptions().atChangeset( 1 ).openSession() ) {
			assertThat( session.createSelectionQuery( hql, Integer.class ).getResultList() ).containsExactly( 100, 200 );
		}
		try ( var session = factory.withOptions().atChangeset( 2 ).openSession() ) {
			assertThat( session.createSelectionQuery( hql, Integer.class ).getResultList() ).containsExactly( null, 200 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21552")
	void findSubclassByIdOfSuperclassInstance(SessionFactoryScope scope) {
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final Object found = log.find( Car.class, 3L, 1 );
			assertThat( found ).isNull();
			final Object foundIncludingDeletions = log.find( Car.class, 3L, 1, true );
			assertThat( foundIncludingDeletions ).isNull();
			assertThat( log.find( Vehicle.class, 3L, 1 ) ).isExactlyInstanceOf( Vehicle.class );
			assertThat( log.find( Vehicle.class, 1L, 1 ) ).isExactlyInstanceOf( Car.class );
		}
	}

	@Entity(name = "Vehicle")
	@Audited
	@Inheritance(strategy = InheritanceType.JOINED)
	@DiscriminatorColumn(name = "kind")
	@DiscriminatorOptions(force = true)
	static class Vehicle {
		@Id Long id;
		String name;
		@Audited.Excluded
		int mileage;
		@ManyToOne(fetch = LAZY)
		Garage homeGarage;
	}

	@Entity(name = "Car")
	@Audited
	@PrimaryKeyJoinColumn(name = "car_id")
	static class Car extends Vehicle {
		int horsepower;
		@ManyToOne(fetch = LAZY)
		Garage garage;
	}

	@Entity(name = "Garage")
	@Audited
	static class Garage {
		@Id Long id;
		@OneToMany(mappedBy = "garage")
		List<Car> cars = new ArrayList<>();
		@Any
		@AnyKeyJavaClass(Long.class)
		@JoinColumn(name = "featured_id")
		@Column(name = "featured_type")
		@AnyDiscriminatorValue(discriminator = "Car", entity = Car.class)
		Vehicle featured;
	}
}
