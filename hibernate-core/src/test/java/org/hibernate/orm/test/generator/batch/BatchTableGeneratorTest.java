package org.hibernate.orm.test.generator.batch;

import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.TableGenerator;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Verifies that `TableGenerator` takes part in batch id generation.
@DomainModel(annotatedClasses = BatchTableGeneratorTest.TableEntity.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.GENERATE_STATISTICS, value = "true"))
@SessionFactory
class BatchTableGeneratorTest {

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20737")
	void insertMultipleReadsGeneratorTableOnce(SessionFactoryScope scope) {
		final var entities = List.of( new TableEntity(), new TableEntity(), new TableEntity() );
		// the first access also initializes the segment row
		scope.inStatelessTransaction( session -> session.insertMultiple( List.of( new TableEntity() ) ) );
		// the generator table is accessed on an isolated connection, which the statement inspector does not see,
		// so count prepared statements: one select and one update for all ids instead of one pair per id
		final var statistics = scope.getSessionFactory().getStatistics();
		statistics.clear();
		scope.inStatelessTransaction( session -> session.insertMultiple( entities ) );
		assertThat( statistics.getPrepareStatementCount() ).isLessThanOrEqualTo( 2 + entities.size() );
		assertThat( entities ).extracting( e -> e.id ).doesNotContainNull().doesNotHaveDuplicates();
	}

	@Entity(name = "TableEntity")
	static class TableEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.TABLE, generator = "batch_table_gen")
		@TableGenerator(name = "batch_table_gen", table = "batch_id_table", allocationSize = 1)
		Long id;
		String name;
	}
}
