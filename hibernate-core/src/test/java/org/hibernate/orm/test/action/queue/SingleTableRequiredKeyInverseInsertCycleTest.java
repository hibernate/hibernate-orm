package org.hibernate.orm.test.action.queue;

import java.util.UUID;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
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

/// As [SingleTableRequiredKeyInsertCycleTest], but the cycle `check_job -> check_file -> check_snapshot -> check_job`
/// must be broken at the nullable `check_snapshot.job_id`, although the inverse `File.parserJob` shares the key of
/// `ParserJob.file`.
@JiraKey("HHH-21336")
@DomainModel(annotatedClasses = {
		SingleTableRequiredKeyInverseInsertCycleTest.Snapshot.class,
		SingleTableRequiredKeyInverseInsertCycleTest.File.class,
		SingleTableRequiredKeyInverseInsertCycleTest.Job.class,
		SingleTableRequiredKeyInverseInsertCycleTest.GenerationJob.class,
		SingleTableRequiredKeyInverseInsertCycleTest.ParserJob.class
})
@SessionFactory
public class SingleTableRequiredKeyInverseInsertCycleTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void insertsASnapshotWithItsFileAndJobsInOneFlush(SessionFactoryScope scope) {
		final UUID parserJobId = UUID.randomUUID();
		final UUID fileId = UUID.randomUUID();

		scope.inTransaction( session -> {
			final Snapshot snapshot = new Snapshot( UUID.randomUUID(), new GenerationJob( UUID.randomUUID() ) );
			final File file = new File( fileId, snapshot );
			file.parserJob = new ParserJob( parserJobId, file );
			session.persist( snapshot.generationJob );
			session.persist( snapshot );
			session.persist( file );
			session.persist( file.parserJob );
		} );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select j.file.id from ParserJob j where j.id = :id", UUID.class )
						.setParameter( "id", parserJobId )
						.getSingleResult()
		).isEqualTo( fileId ) );
	}

	@Entity(name = "Snapshot")
	@Table(name = "check_snapshot")
	static class Snapshot {
		@Id
		UUID id;

		@OneToOne(fetch = LAZY)
		@JoinColumn(name = "job_id")
		GenerationJob generationJob;

		Snapshot() {
		}

		Snapshot(UUID id, GenerationJob generationJob) {
			this.id = id;
			this.generationJob = generationJob;
		}
	}

	@Entity(name = "File")
	@Table(name = "check_file")
	static class File {
		@Id
		UUID id;

		@ManyToOne(optional = false)
		@JoinColumn(name = "snapshot_id")
		Snapshot snapshot;

		@OneToOne(mappedBy = "file", fetch = LAZY)
		ParserJob parserJob;

		File() {
		}

		File(UUID id, Snapshot snapshot) {
			this.id = id;
			this.snapshot = snapshot;
		}
	}

	@Entity(name = "Job")
	@Table(name = "check_job")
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

	@Entity(name = "GenerationJob")
	static class GenerationJob extends Job {
		GenerationJob() {
		}

		GenerationJob(UUID id) {
			super( id );
		}
	}

	@Entity(name = "ParserJob")
	static class ParserJob extends Job {
		@OneToOne(fetch = LAZY, optional = false)
		@JoinColumn(name = "file_id")
		File file;

		ParserJob() {
		}

		ParserJob(UUID id, File file) {
			super( id );
			this.file = file;
		}
	}
}
