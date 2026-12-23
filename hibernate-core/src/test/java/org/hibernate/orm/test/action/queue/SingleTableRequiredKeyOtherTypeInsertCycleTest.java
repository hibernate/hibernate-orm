package org.hibernate.orm.test.action.queue;

import java.util.UUID;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// As [SingleTableRequiredKeyInsertCycleTest], but with a required `File.generatedBy`: only the checks of `ParserJob`
/// and `ArchiveParserJob` require `check_job.file_id`, so the cycle is still broken there for a `GenerationJob` and a
/// `ZipParserJob`, two levels below `ParserJob`, whose rows no check covers.
@JiraKey("HHH-21336")
@DomainModel(annotatedClasses = {
		SingleTableRequiredKeyOtherTypeInsertCycleTest.File.class,
		SingleTableRequiredKeyOtherTypeInsertCycleTest.Job.class,
		SingleTableRequiredKeyOtherTypeInsertCycleTest.GenerationJob.class,
		SingleTableRequiredKeyOtherTypeInsertCycleTest.ParserJob.class,
		SingleTableRequiredKeyOtherTypeInsertCycleTest.ArchiveParserJob.class,
		SingleTableRequiredKeyOtherTypeInsertCycleTest.ZipParserJob.class
})
@SessionFactory
public class SingleTableRequiredKeyOtherTypeInsertCycleTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}



	@Test
	void insertsAGenerationJobItsFileAndAZipParserJobInOneFlush(SessionFactoryScope scope) {
		final UUID jobId = UUID.randomUUID();
		final UUID fileId = UUID.randomUUID();

		scope.inTransaction( session -> {
			final GenerationJob job = new GenerationJob( jobId );
			final File file = new File( fileId, job );
			session.persist( job );
			session.persist( file );
			session.persist( new ZipParserJob( UUID.randomUUID(), file ) );
		} );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select j.file.id from ZipParserJob j", UUID.class ).getSingleResult()
		).isEqualTo( fileId ) );
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@JiraKey("HHH-21365")
	void insertsAGenerationJobAndAParserJob(SessionFactoryScope scope, boolean referencesExistingFile) {
		final UUID existingJobId = UUID.randomUUID();
		final UUID existingFileId = UUID.randomUUID();
		final UUID newJobId = UUID.randomUUID();
		final UUID newFileId = UUID.randomUUID();
		final UUID parserId = UUID.randomUUID();
		final UUID parserFileId = referencesExistingFile ? existingFileId : newFileId;

		scope.inTransaction( session -> {
			final var existingJob = new GenerationJob( existingJobId );
			session.persist( existingJob );
			session.flush();
			session.persist( new File( existingFileId, existingJob ) );
		} );

		scope.inTransaction( session -> {
			final var newJob = new GenerationJob( newJobId );
			session.persist( newJob );
			session.persist( new File( newFileId, newJob ) );
			session.persist( new ParserJob( parserId, session.getReference( File.class, parserFileId ) ) );
		} );

		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select j.file.id from ParserJob j where j.id = :id", UUID.class
			).setParameter( "id", parserId ).getSingleResult() ).isEqualTo( parserFileId );
			assertThat( session.createSelectionQuery(
					"select f.generatedBy.id from File f where f.id = :id", UUID.class
			).setParameter( "id", newFileId ).getSingleResult() ).isEqualTo( newJobId );
			assertThat( session.createSelectionQuery(
					"select f.generatedBy.id from File f where f.id = :id", UUID.class
			).setParameter( "id", existingFileId ).getSingleResult() ).isEqualTo( existingJobId );
		} );
	}

	@Entity(name = "File")
	@Table(name = "check_file")
	static class File {
		@Id
		UUID id;

		@ManyToOne(fetch = LAZY, optional = false)
		@JoinColumn(name = "generated_by_job_id")
		Job generatedBy;

		File() {
		}

		File(UUID id, Job generatedBy) {
			this.id = id;
			this.generatedBy = generatedBy;
		}
	}

	@Entity(name = "Job")
	@Table(name = "check_job")
	@Inheritance(strategy = SINGLE_TABLE)
	static class Job {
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
		@ManyToOne(fetch = LAZY, optional = false)
		@JoinColumn(name = "file_id")
		File file;

		ParserJob() {
		}

		ParserJob(UUID id, File file) {
			super( id );
			this.file = file;
		}
	}

	@Entity(name = "ArchiveParserJob")
	static class ArchiveParserJob extends ParserJob {
		ArchiveParserJob() {
		}

		ArchiveParserJob(UUID id, File file) {
			super( id, file );
		}
	}

	@Entity(name = "ZipParserJob")
	static class ZipParserJob extends ArchiveParserJob {
		ZipParserJob() {
		}

		ZipParserJob(UUID id, File file) {
			super( id, file );
		}
	}
}
