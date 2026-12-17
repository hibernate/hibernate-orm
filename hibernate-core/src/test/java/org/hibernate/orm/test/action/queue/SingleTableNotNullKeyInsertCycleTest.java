package org.hibernate.orm.test.action.queue;

import org.hibernate.cfg.SchemaToolingSettings;
import org.hibernate.cfg.ValidationSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;

import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// `ParserJob.file` is `@NotNull`, which Bean Validation applies after the single-table check constraint is built, so
/// `check_job.file_id` stays nullable without a check: the insert cycle is still broken there.
@JiraKey("HHH-21336")
@ServiceRegistry(settings = {
		@Setting(name = ValidationSettings.JAKARTA_VALIDATION_MODE, value = "AUTO"),
		@Setting(name = SchemaToolingSettings.APPLY_VALIDATION_CONSTRAINTS, value = "REQUIRED")
})
@DomainModel(annotatedClasses = {
		SingleTableNotNullKeyInsertCycleTest.File.class,
		SingleTableNotNullKeyInsertCycleTest.Job.class,
		SingleTableNotNullKeyInsertCycleTest.ParserJob.class
})
@SessionFactory
public class SingleTableNotNullKeyInsertCycleTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void insertsAJobItsFileAndAParserJobInOneFlush(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Job job = new Job( 1L );
			final File file = new File( 2L, job );
			session.persist( job );
			session.persist( file );
			session.persist( new ParserJob( 3L, file ) );
		} );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select j.file.id from ParserJob j", Long.class ).getSingleResult()
		).isEqualTo( 2L ) );
	}

	@Entity(name = "File")
	@Table(name = "check_file")
	static class File {
		@Id
		Long id;

		@ManyToOne(fetch = LAZY, optional = false)
		@JoinColumn(name = "generated_by_job_id")
		Job generatedBy;

		File() {
		}

		File(Long id, Job generatedBy) {
			this.id = id;
			this.generatedBy = generatedBy;
		}
	}

	@Entity(name = "Job")
	@Table(name = "check_job")
	@Inheritance(strategy = SINGLE_TABLE)
	static class Job {
		@Id
		Long id;

		Job() {
		}

		Job(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "ParserJob")
	static class ParserJob extends Job {
		@NotNull
		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "file_id")
		File file;

		ParserJob() {
		}

		ParserJob(Long id, File file) {
			super( id );
			this.file = file;
		}
	}
}
