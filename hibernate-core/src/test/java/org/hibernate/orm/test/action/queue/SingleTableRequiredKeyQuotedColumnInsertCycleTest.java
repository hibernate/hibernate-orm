package org.hibernate.orm.test.action.queue;

import org.hibernate.community.dialect.CUBRIDDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// The check constraint of `ParserJob` requires the quoted `"ref_id"` of `ParserJob.externalRef`, while the optional
/// `ParserJob.file` is a key on the distinct quoted `"REF_ID"`: the insert cycle is still broken there.
@JiraKey("HHH-21336")
@SkipForDialect(dialectClass = MySQLDialect.class, matchSubTypes = true, reason = "Column names are case-insensitive")
@SkipForDialect(dialectClass = SpannerDialect.class, reason = "Column names are case-insensitive")
@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class, reason = "Column names are case-insensitive")
@SkipForDialect(dialectClass = CUBRIDDialect.class, reason = "Column names are case-insensitive")
@DomainModel(annotatedClasses = {
		SingleTableRequiredKeyQuotedColumnInsertCycleTest.File.class,
		SingleTableRequiredKeyQuotedColumnInsertCycleTest.Job.class,
		SingleTableRequiredKeyQuotedColumnInsertCycleTest.ParserJob.class
})
@SessionFactory
public class SingleTableRequiredKeyQuotedColumnInsertCycleTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void insertsAParserJobAndTheFileItGeneratesInOneFlush(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final ParserJob job = new ParserJob();
			job.id = 1L;
			job.externalRef = 7L;
			final File file = new File();
			file.id = 2L;
			file.generatedBy = job;
			job.file = file;
			session.persist( job );
			session.persist( file );
		} );

		scope.inTransaction( session -> {
			final ParserJob job = session.find( ParserJob.class, 1L );
			assertThat( job.file.id ).isEqualTo( 2L );
			assertThat( job.externalRef ).isEqualTo( 7L );
		} );
	}

	@Entity(name = "File")
	@Table(name = "check_file")
	static class File {
		@Id
		Long id;

		@ManyToOne(optional = false)
		@JoinColumn(name = "generated_by_job_id")
		Job generatedBy;
	}

	@Entity(name = "Job")
	@Table(name = "check_job")
	@Inheritance(strategy = SINGLE_TABLE)
	abstract static class Job {
		@Id
		Long id;
	}

	@Entity(name = "ParserJob")
	static class ParserJob extends Job {
		@Basic(optional = false)
		@Column(name = "`ref_id`")
		Long externalRef;

		@ManyToOne
		@JoinColumn(name = "`REF_ID`")
		File file;
	}
}
