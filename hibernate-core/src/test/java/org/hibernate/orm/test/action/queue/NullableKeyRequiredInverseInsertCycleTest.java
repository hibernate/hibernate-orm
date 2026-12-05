package org.hibernate.orm.test.action.queue;

import java.util.UUID;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// The nullable foreign key `flight.conversion_job_id` makes the insert cycle between `flight` and `job`
/// breakable, even though the inverse side of the association is `optional = false`.
@JiraKey("HHH-21327")
@DomainModel(annotatedClasses = {
		NullableKeyRequiredInverseInsertCycleTest.Flight.class,
		NullableKeyRequiredInverseInsertCycleTest.Job.class,
		NullableKeyRequiredInverseInsertCycleTest.ConversionJob.class,
		NullableKeyRequiredInverseInsertCycleTest.SnapshotJob.class
})
// job.flight_id stays nullable, as only SnapshotJob requires it
@SessionFactory(exportSchema = false)
@RequiresDialect(H2Dialect.class)
public class NullableKeyRequiredInverseInsertCycleTest {

	@BeforeEach
	void createSchema(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery(
					"create table job (dtype varchar(31) not null, id uuid primary key, flight_id uuid)"
			).executeUpdate();
			session.createNativeMutationQuery(
					"create table flight (id uuid primary key, conversion_job_id uuid unique references job)"
			).executeUpdate();
			session.createNativeMutationQuery( "alter table job add foreign key (flight_id) references flight" )
					.executeUpdate();
		} );
	}

	@AfterEach
	void dropSchema(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( "drop table flight cascade" ).executeUpdate();
			session.createNativeMutationQuery( "drop table job cascade" ).executeUpdate();
		} );
	}

	@Test
	void insertsAFlightWithItsConversionAndSnapshotJobsInOneFlush(SessionFactoryScope scope) {
		final UUID flightId = UUID.randomUUID();
		final UUID jobId = UUID.randomUUID();

		scope.inTransaction( session -> {
			final Flight flight = new Flight( flightId );
			final ConversionJob job = new ConversionJob( jobId, flight );
			flight.conversionJob = job;
			session.persist( flight );
			session.persist( job );
			session.persist( new SnapshotJob( UUID.randomUUID(), flight ) );
		} );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select f.conversionJob.id from Flight f where f.id = :id", UUID.class )
						.setParameter( "id", flightId )
						.getSingleResult()
		).isEqualTo( jobId ) );
	}

	@Entity(name = "Flight")
	@Table(name = "flight")
	static class Flight {
		@Id
		UUID id;

		@OneToOne
		@JoinColumn(name = "conversion_job_id")
		ConversionJob conversionJob;

		Flight() {
		}

		Flight(UUID id) {
			this.id = id;
		}
	}

	@Entity(name = "Job")
	@Table(name = "job")
	@Inheritance(strategy = SINGLE_TABLE)
	abstract static class Job {
		@Id
		UUID id;

		Job() {
		}

		Job(UUID id) {
			this.id = id;
		}
	}

	@Entity(name = "ConversionJob")
	static class ConversionJob extends Job {
		@OneToOne(mappedBy = "conversionJob", optional = false)
		Flight flight;

		ConversionJob() {
		}

		ConversionJob(UUID id, Flight flight) {
			super( id );
			this.flight = flight;
		}
	}

	/// Its required `job.flight_id` cannot be nulled, so the cycle must be broken at `flight.conversion_job_id`.
	@Entity(name = "SnapshotJob")
	static class SnapshotJob extends Job {
		@ManyToOne(optional = false)
		@JoinColumn(name = "flight_id", nullable = false)
		Flight flight;

		SnapshotJob() {
		}

		SnapshotJob(UUID id, Flight flight) {
			super( id );
			this.flight = flight;
		}
	}
}
