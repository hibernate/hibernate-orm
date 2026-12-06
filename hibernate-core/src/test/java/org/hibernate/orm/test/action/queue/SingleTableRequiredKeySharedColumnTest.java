package org.hibernate.orm.test.action.queue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.hibernate.action.queue.internal.constraint.ForeignKey;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

/// `check_job.file_id` is inserted by the optional `Job.fileId` and read by the `File.jobs` collection, while the
/// required `ParserJob.file` maps it read-only: both foreign keys over it require it for the rows of `ParserJob` only,
/// and the optional `ParserJob.source` requires nothing.
@JiraKey("HHH-21336")
@DomainModel(annotatedClasses = {
		SingleTableRequiredKeySharedColumnTest.File.class,
		SingleTableRequiredKeySharedColumnTest.Job.class,
		SingleTableRequiredKeySharedColumnTest.ParserJob.class
})
@SessionFactory
public class SingleTableRequiredKeySharedColumnTest {

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsTableCheck.class)
	void requiresTheKeyForParserJobRowsOnly(SessionFactoryScope scope) {
		assertThat( requiredKeyEntityNames( scope, "file_id" ) ).hasSize( 2 ).allSatisfy( entityNames ->
				assertThat( entityNames ).containsExactly( ParserJob.class.getName() ) );
		assertThat( requiredKeyEntityNames( scope, "source_file_id" ) ).singleElement()
				.satisfies( entityNames -> assertThat( entityNames ).isEmpty() );
	}

	private static List<Set<String>> requiredKeyEntityNames(SessionFactoryScope scope, String keyColumn) {
		return scope.getSessionFactory().getMappingMetamodel().getConstraintModel()
				.getOutboundForeignKeysForTable( "check_job" ).stream()
				.filter( foreignKey -> foreignKey.keyColumns().getSelectable( 0 ).getSelectionExpression()
						.equalsIgnoreCase( keyColumn ) )
				.map( ForeignKey::requiredKeyEntityNames )
				.toList();
	}

	@Entity(name = "File")
	@Table(name = "check_file")
	static class File {
		@Id
		UUID id;

		@OneToMany
		@JoinColumn(name = "file_id", insertable = false, updatable = false)
		Set<Job> jobs = new HashSet<>();
	}

	@Entity(name = "Job")
	@Table(name = "check_job")
	@Inheritance(strategy = SINGLE_TABLE)
	static class Job {
		@Id
		UUID id;

		@Column(name = "file_id")
		UUID fileId;
	}

	@Entity(name = "ParserJob")
	static class ParserJob extends Job {
		@ManyToOne(fetch = LAZY, optional = false)
		@JoinColumn(name = "file_id", insertable = false, updatable = false)
		File file;

		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "source_file_id")
		File source;
	}
}
