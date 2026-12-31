package org.hibernate.orm.test.action.queue;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-21354")
@RequiresDialect(H2Dialect.class)
@ServiceRegistry(settings = {
		@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "graph"),
		@Setting(name = FlushSettings.ORDER_BY_UNIQUE_KEY, value = "true")
})
@DomainModel(annotatedClasses = {
		SingleTableCompositeUniqueNullSwapTest.Job.class,
		SingleTableCompositeUniqueNullSwapTest.ParserJob.class,
		SingleTableCompositeUniqueNullSwapTest.OtherJob.class,
		SingleTableCompositeUniqueNullSwapTest.JobFile.class
})
@SessionFactory
class SingleTableCompositeUniqueNullSwapTest {
	@Test
	void transfersNonNullCodeBetweenJobsSharingARequiredFile(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final JobFile file = new JobFile( 1 );
			session.persist( file );
			session.persist( new ParserJob( 1, file, 1 ) );
			session.persist( new ParserJob( 2, file, null ) );
		} );

		scope.inTransaction( session -> {
			final ParserJob first = session.find( ParserJob.class, 1 );
			final ParserJob second = session.find( ParserJob.class, 2 );
			first.code = null;
			second.code = 1;
			session.flush();
		} );

		scope.inTransaction( session -> {
			final ParserJob first = session.find( ParserJob.class, 1 );
			final ParserJob second = session.find( ParserJob.class, 2 );
			assertThat( first.code ).isNull();
			assertThat( second.code ).isEqualTo( 1 );
			assertThat( first.file.id ).isEqualTo( 1 );
			assertThat( second.file.id ).isEqualTo( 1 );
		} );
	}

	@Test
	void allowsTwoUpdatesWithDifferentShapesToAcquireNullCodes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final JobFile file = new JobFile( 2 );
			session.persist( file );
			session.persist( new ParserJob( 3, file, 3 ) );
			session.persist( new ParserJob( 4, file, 4 ) );
		} );
		scope.inTransaction( session -> {
			final ParserJob first = session.find( ParserJob.class, 3 );
			final ParserJob second = session.find( ParserJob.class, 4 );
			first.code = null;
			second.code = null;
			// Produce a different UPDATE shape for the second row.
			second.label = "changed";
			session.flush();
		} );
		scope.inTransaction( session -> {
			final ParserJob first = session.find( ParserJob.class, 3 );
			final ParserJob second = session.find( ParserJob.class, 4 );
			assertThat( first.code ).isNull();
			assertThat( second.code ).isNull();
			assertThat( first.file.id ).isEqualTo( 2 );
			assertThat( second.file.id ).isEqualTo( 2 );
			assertThat( second.label ).isEqualTo( "changed" );
		} );
	}

	@Entity(name = "CompositeSwapJob")
	@Table(name = "composite_swap_job", uniqueConstraints = @UniqueConstraint(columnNames = { "file_id", "code" }))
	@Inheritance(strategy = SINGLE_TABLE)
	static class Job {
		@Id
		Integer id;

		Job() {
		}

		Job(Integer id) {
			this.id = id;
		}
	}

	@DynamicUpdate
	@Entity(name = "CompositeSwapParserJob")
	static class ParserJob extends Job {
		@ManyToOne(optional = false)
		@JoinColumn(name = "file_id")
		JobFile file;

		@Column(name = "code")
		Integer code;

		String label;

		ParserJob() {
		}

		ParserJob(Integer id, JobFile file, Integer code) {
			super( id );
			this.file = file;
			this.code = code;
		}
	}

	@Entity(name = "CompositeSwapOtherJob")
	static class OtherJob extends Job {
	}

	@Entity(name = "CompositeSwapFile")
	@Table(name = "composite_swap_file")
	static class JobFile {
		@Id
		Integer id;

		JobFile() {
		}

		JobFile(Integer id) {
			this.id = id;
		}
	}
}
