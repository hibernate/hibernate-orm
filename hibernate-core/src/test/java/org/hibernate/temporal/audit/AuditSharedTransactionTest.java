package org.hibernate.temporal.audit;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import org.hibernate.FlushMode;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditEntry;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.ModificationType;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Audited changes made by a session which shares the transaction of the session
 * that opened it are written when that transaction completes.
 */
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = { AuditSharedTransactionTest.SharedEntity.class, AuditSharedTransactionTest.IdentityEntity.class, AuditSharedTransactionTest.PlainEntity.class })
@JiraKey("HHH-21261")
class AuditSharedTransactionTest {

	@Audited
	@Entity(name = "SharedEntity")
	static class SharedEntity {
		@Id
		Long id;
		String name;
		@ElementCollection
		Set<String> tags = new HashSet<>();
	}

	@Test
	void testChangesInLaterTransactions(SessionFactoryScope scope) {
		scope.inTransaction( parent -> {
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				final var entity = new SharedEntity();
				entity.id = 1L;
				entity.name = "original";
				child.persist( entity );
				child.flush();
			}
		} );
		scope.inTransaction( parent -> {
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.find( SharedEntity.class, 1L ).name = "updated";
				child.flush();
			}
		} );
		scope.inTransaction( parent -> {
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.remove( child.find( SharedEntity.class, 1L ) );
				child.flush();
			}
		} );

		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals(
					List.of( ModificationType.ADD, ModificationType.MOD, ModificationType.DEL ),
					auditLog.getHistory( SharedEntity.class, 1L ).stream()
							.map( AuditEntry::modificationType )
							.toList()
			);
		}
	}

	/**
	 * The insert and the update are merged into a single {@code ADD} row.
	 */
	@Test
	void testChangesInSameTransaction(SessionFactoryScope scope) {
		scope.inTransaction( parent -> {
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				final var entity = new SharedEntity();
				entity.id = 2L;
				entity.name = "before";
				child.persist( entity );
				child.flush();
				entity.name = "after";
				child.flush();
			}
		} );

		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var history = auditLog.getHistory( SharedEntity.class, 2L );
			assertEquals( 1, history.size() );
			assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
			assertEquals( "after", history.get( 0 ).entity().name );
		}
	}

	@Test
	void parentAndChildUpdateSameEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var entity = new SharedEntity();
			entity.id = 3L;
			entity.name = "original";
			session.persist( entity );
		} );
		scope.inTransaction( parent -> {
			parent.find( SharedEntity.class, 3L ).name = "parent";
			parent.flush();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.find( SharedEntity.class, 3L ).name = "child";
				child.flush();
			}
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 3L );
			assertEquals( List.of( ModificationType.ADD, ModificationType.MOD ),
					history.stream().map( AuditEntry::modificationType ).toList() );
			assertEquals( "child", history.get( 1 ).entity().name );
		}
	}

	@Test
	void childFirstFlushesAtCommit(SessionFactoryScope scope) {
		scope.inSession( parent -> {
			parent.setHibernateFlushMode( FlushMode.MANUAL );
			var transaction = parent.beginTransaction();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.setHibernateFlushMode( FlushMode.AUTO );
				var entity = new SharedEntity();
				entity.id = 4L;
				entity.name = "child";
				child.persist( entity );
				transaction.commit();
			}
		} );
		scope.inTransaction( session -> assertEquals( "child", session.find( SharedEntity.class, 4L ).name ) );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 4L );
			assertEquals( 1, history.size() );
			assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
			assertEquals( "child", history.get( 0 ).entity().name );
		}
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Audited
	@Entity(name = "SharedIdentityEntity")
	static class IdentityEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
		String name;
	}

	@Test
	void allSessionsFlushBeforeAuditIsWritten(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var entity = new SharedEntity();
			entity.id = 5L;
			entity.name = "initial";
			session.persist( entity );
		} );
		scope.inSession( parent -> {
			var tx = parent.beginTransaction();
			try (var first = parent.sessionWithOptions().connection().openSession();
				var second = first.sessionWithOptions().connection().openSession()) {
				parent.find( SharedEntity.class, 5L ).name = "parent";
				first.find( SharedEntity.class, 5L ).name = "first";
				second.find( SharedEntity.class, 5L ).name = "second";
				tx.commit();
			}
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 5L );
			assertEquals( 2, history.size() );
			assertEquals( "second", history.get( 1 ).entity().name );
		}
	}

	@Test
	void rollbackAndReuseSharedSessions(SessionFactoryScope scope) {
		scope.inSession( parent -> {
			var tx = parent.beginTransaction();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				var discarded = new SharedEntity();
				discarded.id = 6L;
				discarded.name = "discarded";
				child.persist( discarded );
				child.flush();
				tx.rollback();
				tx = parent.beginTransaction();
				var kept = new SharedEntity();
				kept.id = 7L;
				kept.name = "kept";
				child.persist( kept );
				child.flush();
				tx.commit();
				// the changeset id is a timestamp, so give the next
				// transaction a distinct one even on Sybase (1/300 s)
				awaitTimestampTick();
				tx = parent.beginTransaction();
				child.find( SharedEntity.class, 7L ).name = "later";
				child.flush();
				tx.commit();
			}
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( List.of(), auditLog.getHistory( SharedEntity.class, 6L ) );
			assertEquals( List.of( "kept", "later" ), auditLog.getHistory( SharedEntity.class, 7L )
					.stream().map( entry -> entry.entity().name ).toList() );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void rolledBackDeletionDoesNotAffectLaterChanges(boolean statelessOwner, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var entity = new SharedEntity();
			entity.id = 17L;
			entity.name = "original";
			entity.tags.add( "original" );
			session.persist( entity );
		} );
		try (var parent = statelessOwner
				? scope.getSessionFactory().openStatelessSession()
				: scope.getSessionFactory().openSession()) {
			var tx = parent.beginTransaction();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.remove( child.find( SharedEntity.class, 17L ) );
				child.flush();
				tx.rollback();
				tx = parent.beginTransaction();
				var entity = child.find( SharedEntity.class, 17L );
				entity.name = "updated";
				entity.tags.add( "updated" );
				child.flush();
				tx.commit();
			}
		}
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 17L );
			assertEquals( List.of( ModificationType.ADD, ModificationType.MOD ),
					history.stream().map( AuditEntry::modificationType ).toList() );
			assertEquals( "updated", history.get( 1 ).entity().name );
			assertEquals( Set.of( "original", "updated" ), history.get( 1 ).entity().tags );
		}
	}

	@Test
	void statefulAndStatelessChangesMerge(SessionFactoryScope scope) {
		scope.inTransaction( parent -> {
			var entity = new SharedEntity();
			entity.id = 8L;
			entity.name = "parent";
			parent.persist( entity );
			parent.flush();
			try (var child = parent.statelessWithOptions().connection().open()) {
				var copy = child.get( SharedEntity.class, 8L );
				copy.name = "child";
				child.update( copy );
			}
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 8L );
			assertEquals( 1, history.size() );
			assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
			assertEquals( "child", history.get( 0 ).entity().name );
		}
	}

	@Test
	void identityInsertInChildMergesWithParentUpdate(SessionFactoryScope scope) {
		var id = scope.fromTransaction( parent -> {
			Long key;
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				var entity = new IdentityEntity();
				entity.name = "child";
				child.persist( entity );
				child.flush();
				key = entity.id;
			}
			parent.find( IdentityEntity.class, key ).name = "parent";
			return key;
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( IdentityEntity.class, id );
			assertEquals( 1, history.size() );
			assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
			assertEquals( "parent", history.get( 0 ).entity().name );
		}
	}

	@Test
	void collectionChangesUseFirstSnapshotAndLastSession(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var entity = new SharedEntity();
			entity.id = 9L;
			entity.tags.add( "initial" );
			session.persist( entity );
		} );
		scope.inTransaction( parent -> {
			parent.find( SharedEntity.class, 9L ).tags.add( "parent" );
			parent.flush();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				var entity = child.find( SharedEntity.class, 9L );
				entity.tags.remove( "initial" );
				entity.tags.add( "child" );
				child.flush();
			}
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 9L );
			assertEquals( 2, history.size() );
			assertEquals( Set.of( "initial" ), history.get( 0 ).entity().tags );
			assertEquals( Set.of( "parent", "child" ), history.get( 1 ).entity().tags );
		}
	}

	@Test
	void insertAndDeleteAcrossSessionsCancel(SessionFactoryScope scope) {
		scope.inTransaction( parent -> {
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				var entity = new SharedEntity();
				entity.id = 11L;
				entity.name = "temporary";
				child.persist( entity );
				child.flush();
			}
			parent.remove( parent.find( SharedEntity.class, 11L ) );
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( List.of(), auditLog.getHistory( SharedEntity.class, 11L ) );
		}
	}

	@Test
	void failedChildFlushRollsBackTheTransaction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var entity = new SharedEntity();
			entity.id = 12L;
			entity.name = "original";
			session.persist( entity );
		} );
		scope.inSession( parent -> {
			parent.setHibernateFlushMode( FlushMode.MANUAL );
			var tx = parent.beginTransaction();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.setHibernateFlushMode( FlushMode.AUTO );
				var duplicate = new SharedEntity();
				duplicate.id = 12L;
				duplicate.name = "duplicate";
				child.persist( duplicate );
				assertThrows( RuntimeException.class, tx::commit );
				if ( tx.isActive() ) {
					tx.rollback();
				}
			}
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 12L );
			assertEquals( 1, history.size() );
			assertEquals( "original", history.get( 0 ).entity().name );
		}
	}

	@Entity(name = "PlainEntity")
	static class PlainEntity {
		@Id Long id;
		String name;
	}

	@Test
	void completionCallbacksRunBeforeChildFlush(SessionFactoryScope scope) {
		scope.inSession( parent -> {
			parent.setHibernateFlushMode( FlushMode.MANUAL );
			var tx = parent.beginTransaction();
			var events = new java.util.ArrayList<String>();
			try (var child = parent.sessionWithOptions().connection().interceptor( new org.hibernate.Interceptor() {
				@Override
				public void beforeTransactionCompletion(@Nonnull org.hibernate.Transaction transaction) {
					events.add( "child" );
				}
			} ).openSession()) {
				child.setHibernateFlushMode( FlushMode.AUTO );
				var audited = new SharedEntity();
				audited.id = 20L;
				audited.name = "initial";
				var plain = new PlainEntity();
				plain.id = 20L;
				plain.name = "initial";
				child.persist( audited );
				child.persist( plain );
				parent.getActionQueue().registerCallback( completingSession -> {
					events.add( "parent" );
					assertEquals( 0L, rowCount( parent, "SharedEntity" ) );
					audited.name = "callback";
					plain.name = "callback";
				} );
				tx.registerSynchronization( new jakarta.transaction.Synchronization() {
					@Override
					public void beforeCompletion() {
						events.add( "synchronization" );
						assertEquals( 0L, rowCount( parent, "PlainEntity" ) );
						assertEquals( "callback", audited.name );
						audited.name = "synchronization";
						plain.name = "synchronization";
					}
					@Override
					public void afterCompletion(int status) {
					}
				} );
				tx.commit();
			}
			assertEquals( List.of( "parent", "synchronization", "child" ), events );
		} );
		scope.inTransaction( session -> {
			assertEquals( "synchronization", session.find( PlainEntity.class, 20L ).name );
			assertEquals( "synchronization", session.find( SharedEntity.class, 20L ).name );
		} );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( SharedEntity.class, 20L );
			assertEquals( 1, history.size() );
			assertEquals( "synchronization", history.get( 0 ).entity().name );
		}
	}

	private static long rowCount(org.hibernate.Session session, String table) {
		return session.doReturningWork( connection -> {
			try (var statement = connection.createStatement();
				var result = statement.executeQuery( "select count(*) from " + table )) {
				result.next();
				return result.getLong( 1 );
			}
		} );
	}

	@Test
	void revisionWriteFailureRollsBackCurrentRows(SessionFactoryScope scope) {
		var auditStatements = new java.util.concurrent.atomic.AtomicInteger();
		try (var parent = scope.getSessionFactory().withOptions().statementInspector( (org.hibernate.resource.jdbc.spi.StatementInspector) sql -> {
			if ( sql.toLowerCase(java.util.Locale.ROOT).startsWith( "insert into sharedentity_aud" ) ) {
				auditStatements.incrementAndGet();
				throw new IllegalStateException( "audit write failed" );
			}
			return sql;
		} ).openSession()) {
			var tx = parent.beginTransaction();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				var entity = new SharedEntity();
				entity.id = 21L;
				entity.name = "must roll back";
				child.persist( entity );
				child.flush();
				assertEquals( 0, auditStatements.get() );
				assertThrows( RuntimeException.class, tx::commit );
				if ( tx.isActive() ) {
					tx.rollback();
				}
			}
		}
		assertEquals( 1, auditStatements.get() );
		scope.inTransaction( session -> assertEquals( 0L, rowCount( session, "SharedEntity" ) ) );
	}

	@Test
	void synchronizationFailureDoesNotWriteRevisions(SessionFactoryScope scope) {
		var auditStatements = new java.util.concurrent.atomic.AtomicInteger();
		try (var parent = scope.getSessionFactory().withOptions().statementInspector( (org.hibernate.resource.jdbc.spi.StatementInspector) sql -> {
			if ( sql.toLowerCase(java.util.Locale.ROOT).startsWith( "insert into sharedentity_aud" ) ) {
				auditStatements.incrementAndGet();
			}
			return sql;
		} ).openSession()) {
			var tx = parent.beginTransaction();
			var entity = new SharedEntity();
			entity.id = 22L;
			entity.name = "must roll back";
			parent.persist( entity );
			tx.registerSynchronization( new jakarta.transaction.Synchronization() {
				@Override
				public void beforeCompletion() {
					throw new IllegalStateException( "synchronization failed" );
				}
				@Override
				public void afterCompletion(int status) {
				}
			} );
			assertThrows( RuntimeException.class, tx::commit );
			if ( tx.isActive() ) {
				tx.rollback();
			}
		}
		assertEquals( 0, auditStatements.get() );
		scope.inTransaction( session -> assertEquals( 0L, rowCount( session, "SharedEntity" ) ) );
	}
}
