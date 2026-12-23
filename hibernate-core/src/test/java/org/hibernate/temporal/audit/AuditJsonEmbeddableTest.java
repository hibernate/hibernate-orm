package org.hibernate.temporal.audit;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.SqlTypes;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJsonAggregate.class)
@DomainModel(annotatedClasses = { AuditJsonEmbeddableTest.Event.class, DefaultChangelog.class })
@SessionFactory
class AuditJsonEmbeddableTest {
	private Object creation;

	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		creation = scope.fromTransaction( session -> {
			var event = new Event();
			event.id = 1;
			event.payload = new Payload( "first", 42 );
			session.persist( event );
			return session.getCurrentChangesetIdentifier();
		} );
		scope.inTransaction( session -> session.find( Event.class, 1 ).payload = new Payload( "second", 57 ) );
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void readHistoricalPayload(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( creation ).openSession() ) {
			assertEquals( new Payload( "first", 42 ), session.find( Event.class, 1 ).payload );
		}
	}

	@Entity(name = "Event")
	@Audited
	static class Event {
		@Id
		int id;
		@JdbcTypeCode(SqlTypes.JSON)
		Payload payload;
	}

	@Embeddable
	record Payload(String kind, int amount) {
	}
}
