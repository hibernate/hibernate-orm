package org.hibernate.temporal;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Temporal;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// A failed write aborts the transaction on CockroachDB. A subsequent attempt
/// to delete the log rows would report 25P02 instead of the constraint failure.
@RequiresDialect(CockroachDialect.class)
@AuditedTest
@SessionFactory
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"))
@DomainModel(annotatedClasses = {
		BulkMutationLogCleanupTest.AuditedItem.class,
		BulkMutationLogCleanupTest.TemporalItem.class
})
class BulkMutationLogCleanupTest {
	@Audited
	@Entity(name = "AuditedItem")
	static class AuditedItem {
		@Id
		long id = 1L;
		String name = "original";
	}

	@Temporal
	@Entity(name = "TemporalItem")
	static class TemporalItem {
		@Id
		long id = 1L;
		String name = "original";
	}

	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new AuditedItem() );
			session.persist( new TemporalItem() );
		} );
		scope.inSession( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				statement.execute( "alter table AuditedItem_AUD add constraint audit_name check (name <> 'invalid')" );
				statement.execute( "alter table TemporalItem_history add constraint history_name check (name <> 'invalid')" );
			}
		} ) );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				statement.execute( "alter table AuditedItem_AUD drop constraint audit_name" );
				statement.execute( "alter table TemporalItem_history drop constraint history_name" );
			}
		} ) );
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void auditFailure(SessionFactoryScope scope) {
		assertConstraintFailure( scope, "update AuditedItem set name = 'invalid'" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void historyFailure(SessionFactoryScope scope) {
		assertConstraintFailure( scope, "update TemporalItem set name = 'invalid'" );
	}

	private static void assertConstraintFailure(SessionFactoryScope scope, String hql) {
		final var failure = assertThrows(
				ConstraintViolationException.class,
				() -> scope.inTransaction( session -> assertEquals( 1, session.createMutationQuery( hql ).executeUpdate() ) )
		);
		assertEquals( "23514", failure.getSQLState() );
	}
}
