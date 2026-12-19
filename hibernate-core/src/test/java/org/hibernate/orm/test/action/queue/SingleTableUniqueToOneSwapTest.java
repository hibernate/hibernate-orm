package org.hibernate.orm.test.action.queue;

import org.hibernate.action.queue.internal.plan.UnbreakableUniqueCycleException;
import org.hibernate.cfg.FlushSettings;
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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@JiraKey("HHH-21354")
@ServiceRegistry(settings = {
		@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "graph"),
		@Setting(name = FlushSettings.ORDER_BY_UNIQUE_KEY, value = "true")
})
@DomainModel(annotatedClasses = {
		SingleTableUniqueToOneSwapTest.Job.class,
		SingleTableUniqueToOneSwapTest.ParserJob.class,
		SingleTableUniqueToOneSwapTest.OtherJob.class,
		SingleTableUniqueToOneSwapTest.RequiredParserJob.class,
		SingleTableUniqueToOneSwapTest.JobFile.class
})
@SessionFactory
class SingleTableUniqueToOneSwapTest {

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void swapsFilesBetweenParserJobs(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final JobFile first = new JobFile( 1 );
			final JobFile second = new JobFile( 2 );
			session.persist( first );
			session.persist( second );
			session.persist( new ParserJob( 1, first ) );
			session.persist( new ParserJob( 2, second ) );
			session.persist( new OtherJob( 3 ) );
		} );

		scope.inTransaction( session -> {
			final ParserJob first = session.find( ParserJob.class, 1 );
			final ParserJob second = session.find( ParserJob.class, 2 );
			final JobFile file = first.file;
			first.file = second.file;
			second.file = file;
			session.flush();
		} );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery(
						"select j.file.id from ParserJob j order by j.id",
						Integer.class
				).getResultList()
		).containsExactly( 2, 1 ) );
	}

	@Test
	void rejectsARequiredSwapBeforeAttemptingToNullItsKey(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final JobFile first = new JobFile( 1 );
			final JobFile second = new JobFile( 2 );
			session.persist( first );
			session.persist( second );
			session.persist( new RequiredParserJob( 1, first ) );
			session.persist( new RequiredParserJob( 2, second ) );
		} );

		assertThatThrownBy( () -> scope.inTransaction( session -> {
			final RequiredParserJob first = session.find( RequiredParserJob.class, 1 );
			final RequiredParserJob second = session.find( RequiredParserJob.class, 2 );
			final JobFile file = first.file;
			first.file = second.file;
			second.file = file;
			session.flush();
		} ) ).isInstanceOf( UnbreakableUniqueCycleException.class );
	}

	@Entity(name = "Job")
	@Table(name = "swap_job")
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

	@Entity(name = "ParserJob")
	static class ParserJob extends Job {
		@OneToOne
		@JoinColumn(name = "file_id")
		JobFile file;

		ParserJob() {
		}

		ParserJob(Integer id, JobFile file) {
			super( id );
			this.file = file;
		}
	}

	@Entity(name = "OtherJob")
	static class OtherJob extends Job {
		OtherJob() {
		}

		OtherJob(Integer id) {
			super( id );
		}
	}

	@Entity(name = "RequiredParserJob")
	static class RequiredParserJob extends Job {
		@OneToOne(optional = false)
		@JoinColumn(name = "required_file_id")
		JobFile file;

		RequiredParserJob() {
		}

		RequiredParserJob(Integer id, JobFile file) {
			super( id );
			this.file = file;
		}
	}

	@Entity(name = "JobFile")
	@Table(name = "swap_file")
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
