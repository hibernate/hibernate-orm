package org.hibernate.orm.test.query.hql;

import java.time.OffsetDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@RequiresDialect(HSQLDialect.class)
@DomainModel(annotatedClasses = HSQLDBOffsetDateTimeLiteralTest.Event.class)
@ServiceRegistry(settings = @Setting(name = JdbcSettings.JDBC_TIME_ZONE, value = "America/New_York"))
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21199")
class HSQLDBOffsetDateTimeLiteralTest {
	@Test
	void compareOffsetLiteral(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var event = new Event();
			event.id = 1;
			event.occurredAt = OffsetDateTime.parse( "2021-03-14T11:00Z" );
			session.persist( event );
			var matches = session.createSelectionQuery(
					"select count(e) from Event e where e.occurredAt = {2021-03-14 11:00:00 +00:00}", Long.class );
			assertEquals( 1L, matches.getSingleResult() );
			assertEquals( 1L, session.createSelectionQuery(
					"select count(e) from Event e where e.occurredAt = {2021-03-14 16:30:00 +05:30}", Long.class )
					.getSingleResult() );
		} );
	}

	@Entity(name = "Event")
	static class Event {
		@Id
		int id;
		OffsetDateTime occurredAt;
	}
}
