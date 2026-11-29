package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;

import org.hibernate.Session;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Changelog;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.EntityTrackingChangesetListener;
import org.hibernate.audit.ModificationType;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AuditedTest
@DomainModel(annotatedClasses = {AuditCallbackOrderingTest.Item.class, AuditCallbackOrderingTest.Revision.class})
@SessionFactory
@JiraKey("HHH-21261")
class AuditCallbackOrderingTest {
	private static final ThreadLocal<Runnable> onEntityChanged = new ThreadLocal<>();

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		onEntityChanged.remove();
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(ints = {0, 5})
	void entityAuditRowsAreWrittenBeforeCallbacks(int batchSize, SessionFactoryScope scope) {
		var observedCounts = new ArrayList<Long>();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( batchSize );
			onEntityChanged.set( () -> observedCounts.add( count( session, "CallbackOrderingItem_AUD" ) ) );
			session.persist( item( 1 ) );
			session.persist( item( 2 ) );
		} );
		assertEquals( List.of( 2L, 2L ), observedCounts );
	}

	@ParameterizedTest
	@ValueSource(ints = {0, 5})
	void sharedSessionCollectionAuditRowsAreWrittenBeforeCallbacks(int batchSize, SessionFactoryScope scope) {
		var entityCounts = new ArrayList<Long>();
		var collectionCounts = new ArrayList<Long>();
		scope.inTransaction( parent -> {
			parent.setJdbcBatchSize( batchSize );
			onEntityChanged.set( () -> {
				entityCounts.add( count( parent, "CallbackOrderingItem_AUD" ) );
				collectionCounts.add( count( parent, "CallbackOrderingItem_tags_AUD" ) );
			} );
			parent.persist( itemWithTag( 1 ) );
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				child.persist( itemWithTag( 2 ) );
				child.flush();
			}
		} );
		assertEquals( List.of( 2L, 2L ), entityCounts );
		assertEquals( List.of( 2L, 2L ), collectionCounts );
	}

	@ParameterizedTest
	@ValueSource(strings = {"CallbackOrderingItem_AUD", "CallbackOrderingItem_tags_AUD"})
	void failedAuditWriteDoesNotNotifyListeners(String auditTable, SessionFactoryScope scope) {
		var notifications = new AtomicInteger();
		var rejectedAuditWrite = new AtomicBoolean();
		try (var parent = scope.getSessionFactory().withOptions().statementInspector( (StatementInspector) sql -> {
			if ( sql.toLowerCase( Locale.ROOT ).startsWith( "insert into " + auditTable.toLowerCase( Locale.ROOT ) ) ) {
				rejectedAuditWrite.set( true );
				throw new IllegalStateException( "audit write failed" );
			}
			return sql;
		} ).openSession()) {
			parent.setJdbcBatchSize( 5 );
			onEntityChanged.set( notifications::incrementAndGet );
			var transaction = parent.beginTransaction();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				parent.persist( itemWithTag( 1 ) );
				child.persist( itemWithTag( 2 ) );
				child.flush();
				assertThrows( RuntimeException.class, transaction::commit );
				if ( transaction.isActive() ) {
					transaction.rollback();
				}
			}
		}
		assertTrue( rejectedAuditWrite.get() );
		assertEquals( 0, notifications.get() );
		assertRolledBack( scope );
	}

	@Test
	void callbackCanReadAuditHistory(SessionFactoryScope scope) {
		var observedTags = new ArrayList<Set<String>>();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 5 );
			onEntityChanged.set( () -> {
				try (var auditLog = AuditLogFactory.create( session )) {
					for ( var entry : auditLog.getHistory( Item.class, 1L ) ) {
						observedTags.add( new HashSet<>( entry.entity().tags ) );
					}
				}
			} );
			session.persist( itemWithTag( 1 ) );
		} );
		assertEquals( List.of( Set.of( "tag" ) ), observedTags );
	}

	@Test
	void listenerFailureRollsBackAuditRows(SessionFactoryScope scope) {
		scope.inSession( parent -> {
			parent.setJdbcBatchSize( 5 );
			onEntityChanged.set( () -> {
				throw new IllegalStateException( "listener failed" );
			} );
			var transaction = parent.beginTransaction();
			try (var child = parent.sessionWithOptions().connection().openSession()) {
				parent.persist( itemWithTag( 1 ) );
				child.persist( itemWithTag( 2 ) );
				child.flush();
				assertThrows( RuntimeException.class, transaction::commit );
				if ( transaction.isActive() ) {
					transaction.rollback();
				}
			}
		} );
		assertRolledBack( scope );
	}

	private static void assertRolledBack(SessionFactoryScope scope) {
		onEntityChanged.remove();
		scope.inTransaction( session -> {
			assertEquals( 0L, count( session, "CallbackOrderingItem" ) );
			assertEquals( 0L, count( session, "CallbackOrderingItem_AUD" ) );
			assertEquals( 0L, count( session, "CallbackOrderingItem_tags_AUD" ) );
			assertEquals( 0L, count( session, "CallbackOrderingRevision" ) );
		} );
	}

	private static long count(Session session, String table) {
		// Direct JDBC verifies completed writes without triggering an automatic session flush.
		return session.doReturningWork( connection -> {
			try (var statement = connection.createStatement();
				var rows = statement.executeQuery( "select count(*) from " + table )) {
				rows.next();
				return rows.getLong( 1 );
			}
		} );
	}

	private static Item item(long id) {
		var item = new Item();
		item.id = id;
		return item;
	}

	private static Item itemWithTag(long id) {
		var item = item( id );
		item.tags.add( "tag" );
		return item;
	}

	public static class TrackingListener implements EntityTrackingChangesetListener {
		@Override
		public void newChangeset(Object changelog) {
		}

		@Override
		public void entityChanged(Class<?> entityClass, Object entityId, ModificationType modificationType, Object changelog) {
			final var callback = onEntityChanged.get();
			if ( callback != null ) {
				callback.run();
			}
		}
	}

	@Audited
	@Entity(name = "CallbackOrderingItem")
	static class Item {
		@Id long id;
		@ElementCollection Set<String> tags = new HashSet<>();
	}

	@Changelog(listener = TrackingListener.class)
	@Entity(name = "CallbackOrderingRevision")
	static class Revision {
		@Id @GeneratedValue @Changelog.ChangesetId long id;
		@Changelog.Timestamp long timestamp;
	}
}
