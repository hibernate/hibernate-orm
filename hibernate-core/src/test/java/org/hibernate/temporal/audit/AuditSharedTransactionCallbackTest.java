package org.hibernate.temporal.audit;

import java.util.List;
import java.util.function.Consumer;

import org.hibernate.Session;
import org.hibernate.SharedSessionContract;
import org.hibernate.audit.AuditEntry;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.ModificationType;
import org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.CollectionOwner;
import org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.EntityChange;
import org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.TrackedEntity;
import org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.TrackingRevisionInfo;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.TrackingListener.changes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = { TrackedEntity.class, CollectionOwner.class, TrackingRevisionInfo.class })
@JiraKey("HHH-21261")
class AuditSharedTransactionCallbackTest {

	@BeforeEach
	void clearTracker() {
		changes.clear();
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		changes.clear();
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void callbacksAfterRollbackAndOwnerReuse(boolean statelessOwner, SessionFactoryScope scope) {
		try (var owner = statelessOwner
				? scope.getSessionFactory().openStatelessSession()
				: scope.getSessionFactory().openSession()) {
			completeSharedTransaction( owner, false, child -> {
				var entity = new TrackedEntity();
				entity.id = 1L;
				entity.name = "original";
				child.persist( entity );
			} );
			var firstChangelog = assertCallback( TrackedEntity.class, 1L, ModificationType.ADD );
			changes.clear();

			completeSharedTransaction( owner, true, child -> {
				var discarded = new TrackedEntity();
				discarded.id = 3L;
				discarded.name = "discarded";
				child.persist( discarded );
			} );
			assertEquals( List.of(), changes );

			completeSharedTransaction( owner, false,
					child -> child.find( TrackedEntity.class, 1L ).name = "updated" );
			var secondChangelog = assertCallback( TrackedEntity.class, 1L, ModificationType.MOD );
			assertNotSame( firstChangelog, secondChangelog );
			assertNotEquals( firstChangelog.id, secondChangelog.id );
			changes.clear();

			completeSharedTransaction( owner, false,
					child -> child.remove( child.find( TrackedEntity.class, 1L ) ) );
			var thirdChangelog = assertCallback( TrackedEntity.class, 1L, ModificationType.DEL );
			assertNotSame( secondChangelog, thirdChangelog );
			assertNotEquals( secondChangelog.id, thirdChangelog.id );
		}
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( List.of(), auditLog.getHistory( TrackedEntity.class, 3L ) );
			var history = auditLog.getHistory( TrackedEntity.class, 1L );
			assertEquals( List.of( ModificationType.ADD, ModificationType.MOD, ModificationType.DEL ),
					history.stream().map( AuditEntry::modificationType ).toList() );
			assertEquals( "original", history.get( 0 ).entity().name );
			assertEquals( "updated", history.get( 1 ).entity().name );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void collectionCallbacksWithStatelessOwner(boolean closeBeforeCommit, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var entity = new CollectionOwner();
			entity.id = 2L;
			entity.tags.add( "original" );
			session.persist( entity );
		} );
		try (var owner = scope.getSessionFactory().openStatelessSession()) {
			for (var type : List.of( ModificationType.MOD, ModificationType.DEL )) {
				changes.clear();
				var transaction = owner.beginTransaction();
				try (var child = owner.sessionWithOptions().connection().openSession()) {
					var entity = child.find( CollectionOwner.class, 2L );
					if ( type == ModificationType.MOD ) {
						entity.tags.add( "added" );
					}
					else {
						child.remove( entity );
					}
					if ( closeBeforeCommit ) {
						child.flush();
						child.close();
					}
					transaction.commit();
				}
				assertCallback( CollectionOwner.class, 2L, type );
			}
		}
	}

	private static void completeSharedTransaction(
			SharedSessionContract owner, boolean rollback, Consumer<Session> action) {
		var transaction = owner.beginTransaction();
		try (var child = owner.sessionWithOptions().connection().openSession()) {
			action.accept( child );
			child.flush();
		}
		if ( rollback ) {
			transaction.rollback();
		}
		else {
			transaction.commit();
		}
	}

	private static TrackingRevisionInfo assertCallback(Class<?> entityClass, long id, ModificationType type) {
		assertEquals( List.of( type ), changes.stream().map( EntityChange::modificationType ).toList() );
		var change = changes.get( 0 );
		assertEquals( entityClass, change.entityClass() );
		assertEquals( id, change.entityId() );
		return assertInstanceOf( TrackingRevisionInfo.class, change.changesetEntity() );
	}
}
