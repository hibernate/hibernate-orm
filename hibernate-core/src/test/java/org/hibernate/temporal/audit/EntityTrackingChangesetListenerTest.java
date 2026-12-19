package org.hibernate.temporal.audit;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Changelog;
import org.hibernate.audit.EntityTrackingChangesetListener;
import org.hibernate.audit.ModificationType;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Tests {@link EntityTrackingChangesetListener}: per-entity-change callbacks.
 */
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		EntityTrackingChangesetListenerTest.TrackedEntity.class,
		EntityTrackingChangesetListenerTest.CollectionOwner.class,
		EntityTrackingChangesetListenerTest.TrackingRevisionInfo.class
})
class EntityTrackingChangesetListenerTest {

	@BeforeEach
	void clearTracker() {
		TrackingListener.changes.clear();
	}

	@Test
	void testEntityChangedCallback(SessionFactoryScope scope) {
		// REV 1: insert
		scope.getSessionFactory().inTransaction( session -> {
			var entity = new TrackedEntity();
			entity.id = 1L;
			entity.name = "Created";
			session.persist( entity );
		} );

		assertEquals( 1, TrackingListener.changes.size() );
		var change = TrackingListener.changes.get( 0 );
		assertEquals( TrackedEntity.class, change.entityClass );
		assertEquals( 1L, change.entityId );
		assertEquals( ModificationType.ADD, change.modificationType );
		assertNotNull( change.changesetEntity );

		TrackingListener.changes.clear();

		// REV 2: update
		scope.getSessionFactory().inTransaction( session ->
				session.find( TrackedEntity.class, 1L ).name = "Updated"
		);

		assertEquals( 1, TrackingListener.changes.size() );
		change = TrackingListener.changes.get( 0 );
		assertEquals( 1L, change.entityId );
		assertEquals( ModificationType.MOD, change.modificationType );

		TrackingListener.changes.clear();

		// REV 3: delete
		scope.getSessionFactory().inTransaction( session ->
				session.remove( session.find( TrackedEntity.class, 1L ) )
		);

		assertEquals( 1, TrackingListener.changes.size() );
		change = TrackingListener.changes.get( 0 );
		assertEquals( 1L, change.entityId );
		assertEquals( ModificationType.DEL, change.modificationType );
	}

	@Test
	void testMultipleEntitiesInOneTransaction(SessionFactoryScope scope) {
		scope.getSessionFactory().inTransaction( session -> {
			var e1 = new TrackedEntity();
			e1.id = 10L;
			e1.name = "First";
			session.persist( e1 );
			var e2 = new TrackedEntity();
			e2.id = 11L;
			e2.name = "Second";
			session.persist( e2 );
		} );

		assertEquals( 2, TrackingListener.changes.size() );
		// Both should have the same changeset entity
		assertEquals( TrackingListener.changes.get( 0 ).changesetEntity,
				TrackingListener.changes.get( 1 ).changesetEntity );
	}

	@Test
	void testChangelogAccessible(SessionFactoryScope scope) {
		scope.getSessionFactory().inTransaction( session -> {
			var entity = new TrackedEntity();
			entity.id = 20L;
			entity.name = "RevTest";
			session.persist( entity );
		} );

		assertEquals( 1, TrackingListener.changes.size() );
		var revEntity = (TrackingRevisionInfo) TrackingListener.changes.get( 0 ).changesetEntity;
		assertNotNull( revEntity );
		assertEquals( "tracking-user", revEntity.username );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void testCollectionOwnerDeleteCallback(boolean sharedSession, SessionFactoryScope scope) {
		createCollectionOwner( scope, 30L );
		scope.inTransaction( parent -> {
			if ( sharedSession ) {
				try (var child = parent.sessionWithOptions().connection().openSession()) {
					child.remove( child.find( CollectionOwner.class, 30L ) );
					child.flush();
				}
			}
			else {
				parent.remove( parent.find( CollectionOwner.class, 30L ) );
			}
		} );
		assertOwnerChange( 30L, ModificationType.DEL );
	}

	@Test
	void testCollectionOwnerDeleteAfterRollback(SessionFactoryScope scope) {
		createCollectionOwner( scope, 31L );
		scope.inSession( session -> {
			var transaction = session.beginTransaction();
			session.remove( session.find( CollectionOwner.class, 31L ) );
			session.flush();
			transaction.rollback();
			assertEquals( List.of(), TrackingListener.changes );
			session.clear();
			transaction = session.beginTransaction();
			session.remove( session.find( CollectionOwner.class, 31L ) );
			transaction.commit();
		} );
		assertOwnerChange( 31L, ModificationType.DEL );
	}

	@Test
	void testCollectionOwnerInsertAndDeleteDoNotNotify(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owner = new CollectionOwner();
			owner.id = 32L;
			owner.tags.add( "temporary" );
			session.persist( owner );
			session.flush();
			session.remove( owner );
		} );
		assertEquals( List.of(), TrackingListener.changes );
	}

	@Test
	void testCollectionOnlyChangeCallback(SessionFactoryScope scope) {
		createCollectionOwner( scope, 33L );
		scope.inTransaction( session -> session.find( CollectionOwner.class, 33L ).tags.add( "added" ) );
		assertOwnerChange( 33L, ModificationType.MOD );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void testBulkMutationCallbacks(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 40; id <= 42; id++ ) {
				var entity = new TrackedEntity();
				entity.id = id;
				entity.name = "Created";
				session.persist( entity );
			}
		} );
		TrackingListener.changes.clear();
		scope.inTransaction( session -> {
			session.find( TrackedEntity.class, 42L ).name = "Changed";
			session.createMutationQuery( "update TrackedEntity set name = 'Bulk' where id in (40, 41)" )
					.executeUpdate();
			session.createMutationQuery( "delete from TrackedEntity where id = 41" ).executeUpdate();
		} );
		var changes = TrackingListener.changes.stream()
				.sorted( Comparator.comparing( change -> (Long) change.entityId() ) )
				.toList();
		assertEquals( List.of( 40L, 41L, 42L ), changes.stream().map( EntityChange::entityId ).toList() );
		assertEquals(
				List.of( ModificationType.MOD, ModificationType.DEL, ModificationType.MOD ),
				changes.stream().map( EntityChange::modificationType ).toList()
		);
		for ( var change : changes ) {
			assertEquals( TrackedEntity.class, change.entityClass() );
			assertEquals( changes.get( 0 ).changesetEntity(), change.changesetEntity() );
		}
	}

	private void createCollectionOwner(SessionFactoryScope scope, long id) {
		scope.inTransaction( session -> {
			var owner = new CollectionOwner();
			owner.id = id;
			owner.tags.add( "original" );
			session.persist( owner );
		} );
		assertOwnerChange( id, ModificationType.ADD );
		TrackingListener.changes.clear();
	}

	private void assertOwnerChange(long id, ModificationType modification) {
		assertEquals( List.of( modification ), TrackingListener.changes.stream()
				.map( EntityChange::modificationType ).toList() );
		var change = TrackingListener.changes.get( 0 );
		assertEquals( CollectionOwner.class, change.entityClass() );
		assertEquals( id, change.entityId() );
		assertNotNull( change.changesetEntity() );
	}

	// ---- Listener ----

	record EntityChange(
			Class<?> entityClass,
			Object entityId,
			ModificationType modificationType,
			Object changesetEntity) {
	}

	public static class TrackingListener implements EntityTrackingChangesetListener {
		static final List<EntityChange> changes = new ArrayList<>();

		@Override
		public void newChangeset(Object changesetEntity) {
			((TrackingRevisionInfo) changesetEntity).username = "tracking-user";
		}

		@Override
		public void entityChanged(
				Class<?> entityClass,
				Object entityId,
				ModificationType modificationType,
				Object changesetEntity) {
			changes.add( new EntityChange(
					entityClass, entityId,
					modificationType, changesetEntity ) );
		}
	}

	// ---- Entities ----

	@Changelog(listener = TrackingListener.class)
	@Entity(name = "TrackingRevisionInfo")
	@Table(name = "REVINFO")
	static class TrackingRevisionInfo {
		@Id
		@GeneratedValue
		@Changelog.ChangesetId
		@Column(name = "REV")
		int id;

		@Changelog.Timestamp
		@Column(name = "REVTSTMP")
		long timestamp;

		@Column(name = "USERNAME")
		String username;
	}

	@Audited
	@Entity(name = "TrackedEntity")
	static class TrackedEntity {
		@Id
		long id;
		String name;
	}

	@Audited
	@Entity(name = "TrackedCollectionOwner")
	static class CollectionOwner {
		@Id long id;
		@ElementCollection Set<String> tags = new HashSet<>();
	}
}
