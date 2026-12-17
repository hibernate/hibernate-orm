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

import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// The required foreign key `job.file_id` must not be broken by a temporary null, even though the inverse side
/// of the association is optional: the insert cycle between `file` and `job` must be broken at the nullable
/// `file.generated_by_job_id` instead.
@JiraKey("HHH-21327")
@DomainModel(annotatedClasses = {
		RequiredKeyOptionalInverseInsertCycleTest.File.class,
		RequiredKeyOptionalInverseInsertCycleTest.Job.class,
		RequiredKeyOptionalInverseInsertCycleTest.ParserJob.class
})
// job.file_id stays nullable in the single table, and a check constraint requires it for parser jobs
@SessionFactory(exportSchema = false)
@RequiresDialect(H2Dialect.class)
public class RequiredKeyOptionalInverseInsertCycleTest {

	@BeforeEach
	void createSchema(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery(
					"create table job (dtype varchar(31) not null, id uuid primary key, file_id uuid,"
							+ " check (dtype <> 'ParserJob' or file_id is not null))"
			).executeUpdate();
			session.createNativeMutationQuery(
					"create table file (id uuid primary key, generated_by_job_id uuid references job)"
			).executeUpdate();
			session.createNativeMutationQuery( "alter table job add foreign key (file_id) references file" )
					.executeUpdate();
		} );
	}

	@AfterEach
	void dropSchema(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( "drop table file cascade" ).executeUpdate();
			session.createNativeMutationQuery( "drop table job cascade" ).executeUpdate();
		} );
	}

	@Test
	void insertsAFileAndItsParserJobInOneFlush(SessionFactoryScope scope) {
		final UUID fileId = UUID.randomUUID();
		final UUID jobId = UUID.randomUUID();

		scope.inTransaction( session -> {
			final File file = new File( fileId );
			session.persist( file );
			session.persist( new ParserJob( jobId, file ) );
		} );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select j.file.id from ParserJob j where j.id = :id", UUID.class )
						.setParameter( "id", jobId )
						.getSingleResult()
		).isEqualTo( fileId ) );
	}

	@Entity(name = "File")
	@Table(name = "file")
	static class File {
		@Id
		UUID id;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "generated_by_job_id")
		Job generatedBy;

		@OneToOne(mappedBy = "file", fetch = LAZY)
		ParserJob parserJob;

		File() {
		}

		File(UUID id) {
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

	@Entity(name = "ParserJob")
	static class ParserJob extends Job {
		@OneToOne(fetch = LAZY, optional = false)
		@JoinColumn(name = "file_id", nullable = false)
		File file;

		ParserJob() {
		}

		ParserJob(UUID id, File file) {
			super( id );
			this.file = file;
		}
	}
}
