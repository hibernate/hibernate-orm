package org.hibernate.temporal;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Version;

import org.hibernate.Session;
import org.hibernate.annotations.Temporal;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.InheritanceType.JOINED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.Hibernate.isInitialized;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		JoinedInheritanceHistoryTest.Vehicle.class,
		JoinedInheritanceHistoryTest.Car.class,
		JoinedInheritanceHistoryTest.Truck.class,
		JoinedInheritanceHistoryTest.Garage.class
})
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class JoinedInheritanceHistoryTest {
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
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
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void bulkUpdate(SessionFactoryScope scope) {
		checkVersionedBulkUpdate( scope );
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
		checkBulkMutations( scope );
	}


	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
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

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE")
	})
	void historyTableBulkMutations(SessionFactoryScope scope) {
		checkBulkMutations( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void historyTableThreeLevels(SessionFactoryScope scope) {
		checkThreeLevels( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
			@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void historyTableThreeLevelsLegacy(SessionFactoryScope scope) {
		checkThreeLevels( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void singleTableBulkUpdate(SessionFactoryScope scope) {
		checkVersionedBulkUpdate( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void singleTableThreeLevels(SessionFactoryScope scope) {
		checkThreeLevels( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE"),
			@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void singleTableThreeLevelsLegacy(SessionFactoryScope scope) {
		checkThreeLevels( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21517")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void historyTableCollectionJoins(SessionFactoryScope scope) {
		checkCollectionJoins( scope );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21511")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21524")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	@SessionFactory
	@ServiceRegistry(settings = {
			@Setting(name = CHANGESET_ID_SUPPLIER, value = InstantChangesets.NAME),
			@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "SINGLE_TABLE")
	})
	@DomainModel(annotatedClasses = { Document.class, Report.class, AnnualReport.class, Publisher.class })
	void singleTableCollectionJoins(SessionFactoryScope scope) {
		checkCollectionJoins( scope );
	}

	private void checkCollectionJoins(SessionFactoryScope scope) {
		final var inserted = scope.fromTransaction( session -> {
			final var publisher = new Publisher();
			publisher.id = 1;
			session.persist( publisher );
			final var other = new Publisher();
			other.id = 2;
			session.persist( other );
			final var report = new AnnualReport();
			report.id = 1;
			report.publisher = publisher;
			report.title = "Annual";
			report.distributor = other;
			report.sponsor = other;
			report.sections = 2;
			report.pages = 5;
			session.persist( report );
			publisher.scores.put( report, 10 );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		scope.inTransaction( session -> {
			final var report = session.find( AnnualReport.class, 1 );
			report.sections = 3;
			report.pages = 6;
		} );

		scope.inSession( session -> assertCollectionJoins( session, 3, 6 ) );
		try ( var session = scope.getSessionFactory().withOptions().asOf( inserted ).open() ) {
			assertCollectionJoins( session, 2, 5 );
		}
	}

	private void assertCollectionJoins(Session session, int sections, int pages) {
		final var leaf = "select r.sections from Publisher p join p.reports r";
		final var middle = "select r.pages from Publisher p join p.reports r where r.sections = :sections";
		final var correlated = "select p.id from Publisher p where exists "
				+ "(select 1 from p.reports r where r.sections = :sections)";
		assertEquals( sections, session.createSelectionQuery( leaf, Integer.class ).getSingleResult() );
		assertThat( session.createSelectionQuery( middle, Integer.class )
				.setParameter( "sections", sections )
				.getSingleResult() ).isEqualTo( pages );
		assertThat( session.createSelectionQuery( correlated, Integer.class )
				.setParameter( "sections", sections )
				.list() ).containsExactly( 1 );

		final var byPages = "select key(r) from Publisher p join p.reportsByPages r";
		final var byDistributor = "select key(r).id from Publisher p join p.reportsByDistributor r";
		assertEquals( pages, session.createSelectionQuery( byPages, Integer.class ).getSingleResult() );
		assertEquals( 2, session.createSelectionQuery( byDistributor, Integer.class ).getSingleResult() );

		final var distributed = "select r.sections from Publisher p join p.distributedReports r";
		final var sponsored = "select r.sections from Publisher p join p.sponsoredReports r";
		final var sizes = "select size(p.sponsoredReports) from Publisher p order by p.id";
		final var nonempty = "select p.id from Publisher p where p.sponsoredReports is not empty";
		final var member = "select p.id from Publisher p, AnnualReport r where r member of p.sponsoredReports";
		assertEquals( sections, session.createSelectionQuery( distributed, Integer.class ).getSingleResult() );
		assertEquals( sections, session.createSelectionQuery( sponsored, Integer.class ).getSingleResult() );
		assertThat( session.createSelectionQuery( sizes, Integer.class ).list() ).containsExactly( 0, 1 );
		assertThat( session.createSelectionQuery( nonempty, Integer.class ).list() ).containsExactly( 2 );
		assertThat( session.createSelectionQuery( member, Integer.class ).list() ).containsExactly( 2 );

		final var key = "select key(s).sections from Publisher p join p.scores s";
		assertEquals( sections, session.createSelectionQuery( key, Integer.class ).getSingleResult() );

		final var fetch = "select p from Publisher p left join fetch p.scores order by p.id";
		final var publishers = session.createSelectionQuery( fetch, Publisher.class ).list();
		assertThat( publishers ).hasSize( 2 );
		final var scores = publishers.get( 0 ).scores;
		assertTrue( isInitialized( scores ) );
		assertThat( scores ).hasSize( 1 );
		assertScore( scores.entrySet().iterator().next(), sections, pages );
		assertThat( publishers.get( 1 ).scores ).isEmpty();

		session.clear();
		final var entry = "select entry(s) from Publisher p join p.scores s";
		assertScore( session.createSelectionQuery( entry, Map.Entry.class ).getSingleResult(), sections, pages );
	}

	private void assertScore(Map.Entry<?, ?> entry, int sections, int pages) {
		final var report = assertInstanceOf( AnnualReport.class, entry.getKey() );
		assertEquals( "Annual", report.title );
		assertEquals( pages, report.pages );
		assertEquals( sections, report.sections );
		assertEquals( 10, entry.getValue() );
	}

	private void checkBulkMutations(SessionFactoryScope scope) {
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
	private Instant insertAnnualReport(SessionFactoryScope scope) {
		return scope.fromTransaction( session -> {
			final var report = new AnnualReport();
			report.id = 1;
			report.title = "first";
			report.pages = 5;
			report.remark = "before";
			report.sections = 2;
			session.persist( report );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
	}

	private void checkVersionedBulkUpdate(SessionFactoryScope scope) {
		final var inserted = insertAnnualReport( scope );
		final var updated = scope.fromTransaction( session -> {
			assertEquals( 1, session.createMutationQuery( "update Report set pages = 6" ).executeUpdate() );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		final var versioned = scope.fromTransaction( session -> {
			final var hql = "update versioned AnnualReport set sections = 3 where sections = 2";
			assertEquals( 1, session.createMutationQuery( hql ).executeUpdate() );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		assertAnnualReport( scope, inserted, 0, "first", 5, 2 );
		assertAnnualReport( scope, updated, 1, "first", 6, 2 );
		assertAnnualReport( scope, versioned, 2, "first", 6, 3 );
	}

	private void checkThreeLevels(SessionFactoryScope scope) {
		final var inserted = insertAnnualReport( scope );
		final int version = scope.fromTransaction( session -> {
			final var report = session.find( AnnualReport.class, 1 );
			report.remark = "after";
			session.flush();
			return report.version;
		} );
		// Changing an excluded attribute updates the existing revision.
		try ( var session = scope.getSessionFactory().withOptions().asOf( inserted ).open() ) {
			assertEquals( "after", session.find( AnnualReport.class, 1 ).remark );
		}

		final var changedSubclasses = scope.fromTransaction( session -> {
			final var report = session.find( AnnualReport.class, 1 );
			report.pages = 6;
			session.flush();
			report.sections = 3;
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		final var changedRoot = scope.fromTransaction( session -> {
			session.find( Document.class, 1 ).title = "second";
			return (Instant) session.getCurrentChangesetIdentifier();
		} );
		final var deleted = scope.fromTransaction( session -> {
			session.remove( session.find( Report.class, 1 ) );
			return (Instant) session.getCurrentChangesetIdentifier();
		} );

		assertAnnualReport( scope, inserted, version, "first", 5, 2 );
		assertAnnualReport( scope, changedSubclasses, version + 2, "first", 6, 3 );
		assertAnnualReport( scope, changedRoot, version + 3, "second", 6, 3 );
		try ( var session = scope.getSessionFactory().withOptions().asOf( deleted ).open() ) {
			assertNull( session.find( Document.class, 1 ) );
		}
	}

	private void assertAnnualReport(
			SessionFactoryScope scope,
			Instant instant,
			int version,
			String title,
			int pages,
			int sections
	) {
		for ( var type : List.of( Document.class, Report.class, AnnualReport.class ) ) {
			try ( var session = scope.getSessionFactory().withOptions().asOf( instant ).open() ) {
				final var report = assertInstanceOf( AnnualReport.class, session.find( type, 1 ) );
				assertEquals( version, report.version );
				assertEquals( title, report.title );
				assertEquals( pages, report.pages );
				assertEquals( sections, report.sections );
			}
		}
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
		String title;
		@ManyToOne Publisher distributor;
	}

	@Entity(name = "Report")
	static class Report extends Document {
		int pages;
		@Temporal.Excluded String remark;
		@ManyToOne Publisher sponsor;
	}

	@Entity(name = "AnnualReport")
	static class AnnualReport extends Report {
		int sections;
		@ManyToOne Publisher publisher;
	}

	@Entity(name = "Publisher")
	static class Publisher {
		@Id Integer id;
		@ElementCollection
		@MapKeyJoinColumn(name = "report_id")
		Map<AnnualReport, Integer> scores = new HashMap<>();
		@OneToMany(mappedBy = "publisher")
		List<AnnualReport> reports;
		@OneToMany(mappedBy = "publisher")
		@MapKey(name = "pages")
		Map<Integer, AnnualReport> reportsByPages;
		@OneToMany(mappedBy = "publisher")
		@MapKey(name = "distributor")
		Map<Publisher, AnnualReport> reportsByDistributor;
		@OneToMany(mappedBy = "distributor")
		List<AnnualReport> distributedReports;
		@OneToMany(mappedBy = "sponsor")
		List<AnnualReport> sponsoredReports;
	}
}
