package org.hibernate.orm.test.action.queue;

import java.util.HashSet;
import java.util.Set;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.CascadeType.REMOVE;
import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// The tables form the cycle `job -> file -> snapshot -> job`, but the deleted rows form the chain
/// parser job -> file -> snapshot -> generation job, which only one delete order satisfies.
@JiraKey("HHH-21332")
@DomainModel(annotatedClasses = {
		DeleteTableCycleTest.Snapshot.class,
		DeleteTableCycleTest.File.class,
		DeleteTableCycleTest.Job.class,
		DeleteTableCycleTest.GenerationJob.class,
		DeleteTableCycleTest.ParserJob.class
})
@SessionFactory
public class DeleteTableCycleTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void deletesASnapshotWithItsFileAndJobsInOneFlush(SessionFactoryScope scope) {
		final UUID snapshotId = UUID.randomUUID();

		scope.inTransaction( session -> {
			final Snapshot snapshot = new Snapshot( snapshotId, new GenerationJob( UUID.randomUUID() ) );
			final File file = new File( UUID.randomUUID(), snapshot );
			snapshot.files.add( file );
			file.parserJob = new ParserJob( UUID.randomUUID(), file );
			session.persist( snapshot.generationJob );
			session.persist( snapshot );
			session.persist( file );
			session.persist( file.parserJob );
		} );

		scope.inTransaction( session -> session.remove( session.find( Snapshot.class, snapshotId ) ) );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select count(*) from Job", Long.class ).getSingleResult()
		).isZero() );
	}

	@Entity(name = "Snapshot")
	@Table(name = "cycle_snapshot")
	static class Snapshot {
		@Id
		UUID id;

		@OneToOne(cascade = REMOVE, orphanRemoval = true, fetch = LAZY)
		@JoinColumn(name = "job_id", unique = true)
		GenerationJob generationJob;

		@OneToMany(mappedBy = "snapshot", cascade = REMOVE, orphanRemoval = true)
		Set<File> files = new HashSet<>();

		Snapshot() {
		}

		Snapshot(UUID id, GenerationJob generationJob) {
			this.id = id;
			this.generationJob = generationJob;
		}
	}

	@Entity(name = "File")
	@Table(name = "cycle_file")
	static class File {
		@Id
		UUID id;

		@ManyToOne(optional = false)
		@JoinColumn(name = "snapshot_id")
		Snapshot snapshot;

		@OneToOne(mappedBy = "file", cascade = REMOVE, orphanRemoval = true, fetch = LAZY)
		ParserJob parserJob;

		File() {
		}

		File(UUID id, Snapshot snapshot) {
			this.id = id;
			this.snapshot = snapshot;
		}
	}

	@Entity(name = "Job")
	@Table(name = "cycle_job")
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
		@OneToOne(fetch = LAZY)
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
