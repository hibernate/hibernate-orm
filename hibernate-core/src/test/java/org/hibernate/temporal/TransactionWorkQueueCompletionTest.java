package org.hibernate.temporal;

import java.util.List;

import org.hibernate.HibernateException;
import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.mutation.EntityAuditSupport;
import org.hibernate.persister.entity.mutation.HistoryRevisionWriter;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.cfg.JdbcSettings.AUTOCOMMIT;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.cfg.TransactionSettings.ALLOW_UPDATE_OUTSIDE_TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DomainModel(annotatedClasses = TemporalSharedTransactionHistoryTest.Thing.class)
@ServiceRegistry(settings = {
		@Setting(name = AUTOCOMMIT, value = "true"),
		@Setting(name = ALLOW_UPDATE_OUTSIDE_TRANSACTION, value = "true"),
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
		@Setting(name = CHANGESET_ID_SUPPLIER, value = TemporalSharedTransactionHistoryTest.SUPPLIER)
})
@SessionFactory
@JiraKey("HHH-21261")
class TransactionWorkQueueCompletionTest {
	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void historyIsWrittenAtEachFlushOutsideTransaction(SessionFactoryScope scope) {
		scope.inSession( session -> {
			assertFalse( session.isTransactionInProgress() );
			final var thing = new TemporalSharedTransactionHistoryTest.Thing( "original" );
			final var revisions = session.createNativeQuery(
					"select name from shared_thing_history order by effective",
					String.class
			);
			session.persist( thing );
			session.flush();
			assertEquals( List.of( "original" ), revisions.getResultList() );

			thing.name = "updated";
			session.flush();
			assertEquals( List.of( "original", "updated" ), revisions.getResultList() );

			session.remove( thing );
			session.flush();
			assertEquals( 0L, session.createNativeQuery(
					"select count(*) from shared_thing_history where superseded is null",
					Long.class
			).getSingleResult() );
		} );
	}

	@Test
	void historyIsWrittenImmediatelyOutsideTransaction(SessionFactoryScope scope) {
		scope.inStatelessSession( session -> {
			assertFalse( session.isTransactionInProgress() );
			var thing = new TemporalSharedTransactionHistoryTest.Thing( "original" );
			session.insert( thing );
			assertEquals( List.of( "original" ), session.createNativeQuery(
					"select name from shared_thing_history order by effective", String.class ).getResultList() );
			thing.name = "updated";
			session.update( thing );
			assertEquals( List.of( "original", "updated" ), session.createNativeQuery(
					"select name from shared_thing_history order by effective", String.class ).getResultList() );
			session.delete( thing );
			assertEquals( 0L, session.createNativeQuery(
					"select count(*) from shared_thing_history where superseded is null", Long.class ).getSingleResult() );
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void rollbackClearsWorkEvenIfCompletionCallbackFails(boolean stateless, SessionFactoryScope scope) {
		try (var session = (SharedSessionContractImplementor) ( stateless
				? scope.getSessionFactory().openStatelessSession()
				: scope.getSessionFactory().openSession() )) {
			var tx = session.beginTransaction();
			session.getTransactionCompletionCallbacks().registerCallback( (success, completingSession) -> {
				throw new IllegalStateException( "completion failed" );
			} );
			var persister = scope.getSessionFactory().getMappingMetamodel()
					.getEntityDescriptor( TemporalSharedTransactionHistoryTest.Thing.class );
			var auditWriter = mock( EntityAuditSupport.class );
			var historyWriter = mock( HistoryRevisionWriter.class );
			when( historyWriter.getEntityPersister() ).thenReturn( persister );
			var auditQueue = session.getAuditWorkQueue();
			var historyQueue = session.getHistoryWorkQueue();
			auditQueue.enqueue( session.generateEntityKey( 1, persister ), ModificationType.ADD, auditWriter );
			historyQueue.entityInserted( 1, historyWriter, session );
			clearInvocations( historyWriter );

			assertThrows( HibernateException.class, tx::rollback );

			// Neither queue may retain work, even though completion stopped at the failing callback.
			auditQueue.writeAuditRows( session );
			historyQueue.writeRevisions( session );
			verifyNoInteractions( auditWriter, historyWriter );
		}
	}
}
