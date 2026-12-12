package org.hibernate.orm.test.generator.batch;

import java.util.Date;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Batch generated timestamps of a mutable type such as `java.util.Date` must not
/// be shared between entities or embeddables.
@DomainModel(annotatedClasses = BatchTimestampMutableValueTest.TimestampEntity.class)
@SessionFactory
class BatchTimestampMutableValueTest {

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20737")
	void mutableTimestampsAreNotShared(SessionFactoryScope scope) {
		final var first = new TimestampEntity();
		final var second = new TimestampEntity();
		scope.inTransaction( session -> {
			session.persist( first );
			session.persist( second );
		} );
		assertThat( first.created ).isNotNull().isNotSameAs( second.created );
		assertThat( first.embedded.created ).isNotNull().isNotSameAs( second.embedded.created );
		assertThat( first.embedded.created ).isNotSameAs( first.created );
	}

	@Entity(name = "TimestampEntity")
	static class TimestampEntity {
		@Id
		@GeneratedValue
		Long id;
		String name;
		@CreationTimestamp
		Date created;
		@Embedded
		Stamp embedded = new Stamp();
	}

	@Embeddable
	static class Stamp {
		@CreationTimestamp
		@Column(name = "stamp_created")
		Date created;
	}
}
