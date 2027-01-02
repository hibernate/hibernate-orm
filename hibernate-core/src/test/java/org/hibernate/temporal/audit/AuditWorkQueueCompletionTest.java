package org.hibernate.temporal.audit;

import org.hibernate.audit.ModificationType;
import org.hibernate.audit.spi.AuditWorkQueue;
import org.hibernate.audit.spi.CollectionAuditWriter;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.EntityAuditSupport;
import org.hibernate.service.spi.ServiceRegistryImplementor;
import org.hibernate.type.Type;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/// Rollback must discard deferred audit work even when audit execution
/// never began; later transactions must start with no pending work.
///
/// @author Steve Ebersole
class AuditWorkQueueCompletionTest {
	@Jira("https://hibernate.atlassian.net/browse/HHH-21564")
	@ParameterizedTest
	@CsvSource({"false,rollback", "true,rollback", "false,commit", "true,commit", "false,failure", "true,failure"})
	void completionReleasesPendingWork(boolean collectionFirst, String completion) {
		var session = mock( SharedSessionContractImplementor.class );
		var factory = mock( SessionFactoryImplementor.class );
		when( session.getFactory() ).thenReturn( factory );
		when( factory.getServiceRegistry() ).thenReturn( mock( ServiceRegistryImplementor.class ) );
		var queue = new AuditWorkQueue();
		var entity = mock( EntityAuditSupport.class );
		var collection = mock( CollectionAuditWriter.class );
		var key = mock( EntityKey.class );
		var persister = mock( CollectionPersister.class );
		when( persister.getRole() ).thenReturn( "audit.values" );
		when( persister.getKeyType() ).thenReturn( mock( Type.class ) );
		when( persister.getOwnerEntityPersister() ).thenReturn( mock( EntityPersister.class ) );
		var values = mock( PersistentCollection.class );
		Runnable enqueueEntity = () -> queue.enqueue( key, ModificationType.ADD, entity );
		Runnable enqueueCollection = () -> queue.enqueueCollection( persister, values, 1, collection, session );
		if ( collectionFirst ) { enqueueCollection.run(); enqueueEntity.run(); }
		else { enqueueEntity.run(); enqueueCollection.run(); }
		if ( completion.equals( "failure" ) ) {
			doThrow( new IllegalStateException( "audit writer failed" ) ).when( entity )
					.writeModification( any(), any(), any() );
			assertThatThrownBy( () -> queue.writeAuditRows( session ) ).hasMessageContaining( "audit writer failed" );
		}
		else if ( completion.equals( "commit" ) ) queue.writeAuditRows( session );
		else {
			queue.clear();
			queue.clear(); // Repeated cleanup cannot restore discarded work.
			verifyNoInteractions( entity, collection );
		}
		var next = mock( EntityAuditSupport.class );
		queue.enqueue( mock( EntityKey.class ), ModificationType.ADD, next );
		queue.writeAuditRows( session );
		verify( next, times( 1 ) ).writeModification( any(), any(), any() );
		verify( entity, times( completion.equals( "rollback" ) ? 0 : 1 ) ).writeModification( any(), any(), any() );
		verify( collection, times( completion.equals( "rollback" ) ? 0 : 1 ) )
				.writeCollectionAuditRows( any(), any(), eq( false ), any() );
	}
}
