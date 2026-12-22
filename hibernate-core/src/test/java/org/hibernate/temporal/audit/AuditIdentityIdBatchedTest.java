package org.hibernate.temporal.audit;

import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.ModificationType;
import org.hibernate.cfg.BatchSettings;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link AuditIdentityIdTest} with JDBC batching enabled, so the audit
 * rows are written through batched statements.
 */
@ServiceRegistry(settings = @Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "5"))
class AuditIdentityIdBatchedTest extends AuditIdentityIdTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void copyDifferentModificationTypesWithSecondaryRows(SessionFactoryScope scope) {
		final var first = new Owner();
		first.name = "first";
		first.detail = "old";
		scope.inTransaction( session -> session.persist( first ) );
		final var second = new Owner();
		second.name = "second";
		second.detail = "new";
		scope.inTransaction( session -> {
			session.find( Owner.class, first.id ).detail = "updated";
			session.flush();
			session.persist( second );
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var updated = log.getHistory( Owner.class, first.id );
			final var created = log.getHistory( Owner.class, second.id );
			assertEquals( 2, updated.size() );
			assertEquals( 1, created.size() );
			assertEquals( ModificationType.MOD, updated.get( 1 ).modificationType() );
			assertEquals( "updated", updated.get( 1 ).entity().detail );
			assertEquals( ModificationType.ADD, created.get( 0 ).modificationType() );
			assertEquals( "new", created.get( 0 ).entity().detail );
		}
	}
}
