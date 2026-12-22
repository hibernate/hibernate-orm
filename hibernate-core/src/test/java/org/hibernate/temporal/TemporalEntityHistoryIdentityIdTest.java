package org.hibernate.temporal;

import org.hibernate.annotations.Temporal;
import org.hibernate.Session;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SessionFactory
@DomainModel(annotatedClasses = TemporalEntityHistoryIdentityIdTest.IdentityTemporalEntity.class)
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"))
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsIdentityColumns.class)
@JiraKey("HHH-21060")
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
class TemporalEntityHistoryIdentityIdTest {

	@Temporal(rowStart = "effective_from", rowEnd = "effective_to")
	@Entity(name = "IdentityTemporalEntity")
	static class IdentityTemporalEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
		String text;
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkInsertWithIdentity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 0 );
			assertEquals( 2, session.createMutationQuery(
					"insert into IdentityTemporalEntity (text) values ('first'), ('second')"
			).executeUpdate() );
			assertEquals( 2, session.createMutationQuery(
					"insert into IdentityTemporalEntity (text) select text from IdentityTemporalEntity"
			).executeUpdate() );
		} );
		scope.inSession( session -> {
			final var rows = session.createNativeQuery(
					"select h.text from IdentityTemporalEntity_history h join IdentityTemporalEntity t on h.id=t.id"
							+ " where h.text=t.text order by h.text",
					String.class
			).list();
			assertEquals( List.of( "first", "first", "second", "second" ), rows );
		} );
	}

	@Test
	void testPersistWithIdentityId(SessionFactoryScope scope) {
		final var entity = new IdentityTemporalEntity();
		entity.text = "hello";
		scope.getSessionFactory().inTransaction( session -> session.persist( entity ) );
		assertNotNull( entity.id );

		awaitTimestampTick();
		final var instant = Instant.now();
		awaitTimestampTick();
		scope.getSessionFactory().inTransaction(
				session -> session.find( IdentityTemporalEntity.class, entity.id ).text = "goodbye"
		);

		scope.getSessionFactory().inTransaction(
				session -> assertEquals( "goodbye", session.find( IdentityTemporalEntity.class, entity.id ).text )
		);
		try (var session = scope.getSessionFactory().withOptions().asOf( instant ).open()) {
			session.inTransaction(
					tx -> assertEquals( "hello", session.find( IdentityTemporalEntity.class, entity.id ).text,
							() -> "History at " + instant + ": " + historyRows( session, entity.id ) )
			);
		}
	}

	private static String historyRows(Session session, Long id) {
		// Read the physical table directly: an as-of query would apply the
		// very interval predicate whose result we are trying to diagnose.
		return session.doReturningWork( connection -> {
			try ( var statement = connection.prepareStatement(
					"select text, effective_from, effective_to from IdentityTemporalEntity_history"
							+ " where id=? order by effective_from" ) ) {
				statement.setLong( 1, id );
				try ( var results = statement.executeQuery() ) {
					final var rows = new ArrayList<String>();
					while ( results.next() ) {
						rows.add( results.getString( 1 ) + " [" + results.getString( 2 )
								+ ", " + results.getString( 3 ) + ")" );
					}
					return rows.toString();
				}
			}
		} );
	}
}
