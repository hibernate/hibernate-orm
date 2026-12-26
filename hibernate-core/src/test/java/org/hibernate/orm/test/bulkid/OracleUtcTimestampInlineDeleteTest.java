package org.hibernate.orm.test.bulkid;

import java.time.Instant;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;

import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.engine.jdbc.connections.internal.DriverManagerConnectionProvider;
import org.hibernate.query.sqm.mutation.internal.inline.InlineMutationStrategy;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SettingConfiguration;
import org.hibernate.type.descriptor.jdbc.TimestampUtcAsJdbcTimestampJdbcType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.InheritanceType.JOINED;
import static org.hibernate.cfg.AvailableSettings.CONNECTION_PROVIDER;
import static org.hibernate.cfg.AvailableSettings.QUERY_MULTI_TABLE_MUTATION_STRATEGY;
import static org.junit.jupiter.api.Assertions.assertEquals;

@RequiresDialect(OracleDialect.class)
@ServiceRegistry(settingConfigurations = @SettingConfiguration(configurer = OracleUtcTimestampInlineDeleteTest.Settings.class))
@DomainModel(annotatedClasses = {
		OracleUtcTimestampInlineDeleteTest.Event.class,
		OracleUtcTimestampInlineDeleteTest.SpecialEvent.class
})
@SessionFactory
class OracleUtcTimestampInlineDeleteTest {
	public static class Settings implements SettingConfiguration.Configurer {
		@Override
		public void applySettings(Map<String, Object> settings) {
			settings.put( QUERY_MULTI_TABLE_MUTATION_STRATEGY, InlineMutationStrategy.class.getName() );
			settings.put( CONNECTION_PROVIDER, DriverManagerConnectionProvider.class );
			settings.put( DriverManagerConnectionProvider.INIT_SQL, "alter session set time_zone = '-05:00'" );
		}
	}

	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var event = new SpecialEvent();
			event.id = Instant.parse( "2021-03-14T11:00:00Z" );
			session.persist( event );
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21199")
	void deleteByPlainTimestampId(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertEquals( "-05:00", session.createNativeQuery( "select sessiontimezone from dual", String.class )
					.getSingleResult() );
			assertEquals( 1, session.createMutationQuery( "delete from Event" ).executeUpdate() );
			final long remaining = session.createSelectionQuery( "select count(e) from Event e", Long.class )
					.getSingleResult();
			assertEquals( 0L, remaining );
		} );
	}

	@Entity(name = "Event")
	@Inheritance(strategy = JOINED)
	static class Event {
		@Id
		@JdbcType(TimestampUtcAsJdbcTimestampJdbcType.class)
		@Column(columnDefinition = "timestamp(6)")
		Instant id;
	}

	@Entity(name = "SpecialEvent")
	static class SpecialEvent extends Event {
	}
}
