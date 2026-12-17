package org.hibernate.orm.test.action.queue;

import java.util.UUID;

import org.hibernate.action.queue.internal.constraint.ForeignKey;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// `ParserJob.file` is required, but as `ParserJob` is a single-table subtype, `check_job.file_id` is exported
/// nullable, with a check constraint requiring it for parser jobs. The insert cycle between `check_file` and
/// `check_job` must be broken at the nullable `check_file.generated_by_job_id` instead. Every foreign key over the
/// column, that of the optional `ExportJob.file` included, requires it for the rows of `ParserJob` and `ArchiveParserJob`,
/// whose check also covers the properties of its direct superclass.
@JiraKey("HHH-21336")
@DomainModel(annotatedClasses = {
		SingleTableRequiredKeyInsertCycleTest.File.class,
		SingleTableRequiredKeyInsertCycleTest.Job.class,
		SingleTableRequiredKeyInsertCycleTest.ParserJob.class,
		SingleTableRequiredKeyInsertCycleTest.ArchiveParserJob.class,
		SingleTableRequiredKeyInsertCycleTest.ExportJob.class
})
@SessionFactory
public class SingleTableRequiredKeyInsertCycleTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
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

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsTableCheck.class)
	void requiresTheKeyForTheRowsTheCheckCovers(SessionFactoryScope scope) {
		final var foreignKeys = scope.getSessionFactory().getMappingMetamodel().getConstraintModel()
				.getOutboundForeignKeysForTable( "check_job" ).stream()
				.filter( foreignKey -> foreignKey.keyColumns().getSelectable( 0 ).getSelectionExpression()
						.equalsIgnoreCase( "file_id" ) )
				.map( ForeignKey::requiredKeyEntityNames )
				.toList();
		assertThat( foreignKeys ).hasSize( 2 ).allSatisfy( entityNames -> assertThat( entityNames )
				.containsExactlyInAnyOrder( ParserJob.class.getName(), ArchiveParserJob.class.getName() ) );
	}

	@Entity(name = "File")
	@Table(name = "check_file")
	static class File {
		@Id
		UUID id;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "generated_by_job_id")
		Job generatedBy;

		File() {
		}

		File(UUID id) {
			this.id = id;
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

	@Entity(name = "ExportJob")
	static class ExportJob extends Job {
		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "file_id")
		File file;
	}

	@Entity(name = "ArchiveParserJob")
	static class ArchiveParserJob extends ParserJob {
		ArchiveParserJob() {
		}
	}
}
