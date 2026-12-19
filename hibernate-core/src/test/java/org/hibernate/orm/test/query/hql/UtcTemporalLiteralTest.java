package org.hibernate.orm.test.query.hql;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.TimeZone;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = UtcTemporalLiteralTest.Event.class)
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21199")
class UtcTemporalLiteralTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var event = new Event();
			event.id = 1;
			event.occurredAt = OffsetDateTime.parse( "2021-03-14T11:00Z" );
			event.recordedAt = event.occurredAt.toInstant();
			event.startTime = OffsetTime.parse( "11:00Z" );
			session.persist( event );
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void compareOffsetDateTimeLiteral(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions()
				.jdbcTimeZone( TimeZone.getTimeZone( "America/New_York" ) )
				.openSession() ) {
			assertEquals( 1L, session.createSelectionQuery(
					"select count(e) from Event e where e.occurredAt = {2021-03-14 11:00:00 +00:00}",
					Long.class
			).getSingleResult() );
			assertEquals( 1L, session.createSelectionQuery(
					"select count(e) from Event e where e.occurredAt = {2021-03-14 16:30:00 +05:30}",
					Long.class
			).getSingleResult() );
		}
	}

	@Test
	void compareInstantLiteral(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Long.class );
			var event = query.from( Event.class );
			query.select( builder.count( event ) ).where( builder.equal(
					event.get( "recordedAt" ),
					builder.literal( Instant.parse( "2021-03-14T11:00:00Z" ) )
			) );
			assertEquals( 1L, session.createQuery( query ).getSingleResult() );
		} );
	}

	@Test
	void compareOffsetTimeLiteral(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var builder = session.getCriteriaBuilder();
			var query = builder.createQuery( Long.class );
			var event = query.from( Event.class );
			query.select( builder.count( event ) ).where( builder.equal(
					event.get( "startTime" ),
					builder.literal( OffsetTime.parse( "16:30+05:30" ) )
			) );
			assertEquals( 1L, session.createQuery( query ).getSingleResult() );
		} );
	}

	@Entity(name = "Event")
	static class Event {
		@Id
		int id;
		OffsetDateTime occurredAt;
		Instant recordedAt;
		OffsetTime startTime;
	}
}
