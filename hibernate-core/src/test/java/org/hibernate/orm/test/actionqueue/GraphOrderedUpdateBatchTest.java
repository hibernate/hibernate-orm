package org.hibernate.orm.test.actionqueue;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.BatchSettings;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;

import org.hibernate.testing.jdbc.ConnectionProviderDelegate;
import org.hibernate.testing.jdbc.JdbcSpies;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = { GraphOrderedUpdateBatchTest.Account.class, GraphOrderedUpdateBatchTest.UniqueAccount.class, GraphOrderedUpdateBatchTest.VersionedAccount.class, GraphOrderedUpdateBatchTest.CompositeAccount.class })
@ServiceRegistry(settings = {
		@Setting(name = BatchSettings.ORDER_UPDATES, value = "true"),
		@Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "5"),
		@Setting(name = "hibernate.flush.queue.type", value = "graph"),
		@Setting(name = AvailableSettings.CONNECTION_PROVIDER, value = "org.hibernate.orm.test.actionqueue.GraphOrderedUpdateBatchTest$RecordingConnectionProvider")
})
@SessionFactory(useCollectingStatementObserver = true)
class GraphOrderedUpdateBatchTest {
	@Test
	void contiguousShapesBatchWithoutLeapfrogging(SessionFactoryScope scope) {
		seed( scope, 1L );
		final var recorder = recorder( scope );
		scope.inTransaction( session -> {
			session.find( Account.class, 4L ).first = "changed";
			session.find( Account.class, 3L ).second = "changed";
			session.find( Account.class, 1L ).first = "changed";
			session.find( Account.class, 2L ).first = "changed";
			recorder.start();
			try {
				session.flush();
			}
			finally {
				recorder.finish();
			}
		} );
		assertEquals( List.of( List.of( 1L, 2L ), List.of( 3L ), List.of( 4L ) ), recorder.executed );
	}

	@Test
	void homogeneousBatchStillOrdersIdentifiers(SessionFactoryScope scope) {
		seed( scope, 11L );
		final var recorder = recorder( scope );
		scope.inTransaction( session -> {
			for ( long id : new long[] { 14L, 12L, 13L, 11L } ) {
				session.find( Account.class, id ).first = "changed";
			}
			recorder.start();
			try {
				session.flush();
			}
			finally {
				recorder.finish();
			}
		} );
		assertEquals( List.of( List.of( 11L, 12L, 13L, 14L ) ), recorder.executed );
	}

	@Test
	void uniqueSlotDependencyTakesPrecedenceOverIdentifierOrder(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new UniqueAccount( 1L, "first" ) );
			session.persist( new UniqueAccount( 2L, "second" ) );
		} );
		scope.inTransaction( session -> {
			session.find( UniqueAccount.class, 1L ).code = "second";
			session.find( UniqueAccount.class, 2L ).code = "third";
			session.flush();
		} );
		scope.inTransaction( session -> {
			assertEquals( "second", session.find( UniqueAccount.class, 1L ).code );
			assertEquals( "third", session.find( UniqueAccount.class, 2L ).code );
		} );
	}

	@Test
	void versionedSecondaryRowsAreUpdatedInsertedAndDeleted(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new VersionedAccount( 1L, "original", "old detail" ) );
			session.persist( new VersionedAccount( 2L, "original", null ) );
			session.persist( new VersionedAccount( 3L, "original", "other detail" ) );
		} );
		scope.inTransaction( session -> {
			final var third = session.find( VersionedAccount.class, 3L );
			third.name = "new";
			third.detail = "updated detail";
			final var first = session.find( VersionedAccount.class, 1L );
			first.name = "new";
			first.detail = null;
			final var second = session.find( VersionedAccount.class, 2L );
			second.name = "new";
			second.detail = "inserted detail";
			session.flush();
		} );
		scope.inTransaction( session -> {
			assertNull( session.find( VersionedAccount.class, 1L ).detail );
			assertEquals( "inserted detail", session.find( VersionedAccount.class, 2L ).detail );
			assertEquals( "updated detail", session.find( VersionedAccount.class, 3L ).detail );
			for ( long id = 1; id <= 3; id++ ) {
				final var account = session.find( VersionedAccount.class, id );
				assertEquals( "new", account.name );
				assertEquals( 1, account.version );
			}
		} );
	}

	@Test
	void entityNamesAndCompositeIdentifiersDetermineOrder(SessionFactoryScope scope) {
		final var low = new CompositeId( 1L, 1L );
		final var middle = new CompositeId( 1L, 2L );
		final var high = new CompositeId( 2L, 1L );
		scope.inTransaction( session -> {
			for ( var id : List.of( low, middle, high ) ) {
				final var account = new CompositeAccount();
				account.id = id;
				session.persist( account );
			}
			session.persist( new UniqueAccount( 21L, "old code" ) );
		} );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.find( UniqueAccount.class, 21L ).code = "new code";
			session.find( CompositeAccount.class, high ).third = "changed";
			session.find( CompositeAccount.class, low ).first = "changed";
			session.find( CompositeAccount.class, middle ).second = "changed";
			observer.clear();
			session.flush();
		} );
		final var sql = observer.getSqlQueries().stream().map( s -> s.toLowerCase( Locale.ROOT ) ).toList();
		assertEquals( 4, sql.size(), sql.toString() );
		assertTrue( sql.get( 0 ).contains( "name_first" ), sql.toString() );
		assertTrue( sql.get( 1 ).contains( "name_second" ), sql.toString() );
		assertTrue( sql.get( 2 ).contains( "name_third" ), sql.toString() );
		assertTrue( sql.get( 3 ).contains( "graph_unique_account" ), sql.toString() );
	}

	private static RecordingConnectionProvider recorder(SessionFactoryScope scope) {
		return (RecordingConnectionProvider) scope.getSessionFactory().getServiceRegistry().getService( ConnectionProvider.class );
	}

	private static void seed(SessionFactoryScope scope, long start) {
		scope.inTransaction( session -> {
			for ( long id = start; id < start + 4; id++ ) {
				final Account account = new Account();
				account.id = id;
				session.persist( account );
			}
		} );
	}

	@Entity(name = "GraphBatchAccount")
	@Table(name = "graph_batch_account")
	@DynamicUpdate
	public static class Account {
		@Id
		Long id;
		@Column(name = "name_first")
		String first;
		@Column(name = "name_second")
		String second;
	}

	@Entity(name = "GraphUniqueAccount")
	@Table(name = "graph_unique_account")
	public static class UniqueAccount {
		@Id
		Long id;
		@Column(name = "unique_code", unique = true)
		String code;

		public UniqueAccount() {
		}

		UniqueAccount(Long id, String code) {
			this.id = id;
			this.code = code;
		}
	}

	@Entity(name = "GraphVersionedAccount")
	@Table(name = "graph_versioned_account")
	@SecondaryTable(name = "graph_versioned_detail")
	@DynamicUpdate
	public static class VersionedAccount {
		@Id
		Long id;
		@Version
		int version;
		String name;
		@Column(table = "graph_versioned_detail")
		String detail;

		public VersionedAccount() {
		}

		VersionedAccount(Long id, String name, String detail) {
			this.id = id;
			this.name = name;
			this.detail = detail;
		}
	}

	@Embeddable
	public record CompositeId(Long groupId, Long itemId) implements Serializable {
	}

	@Entity(name = "GraphCompositeAccount")
	@Table(name = "graph_composite_account")
	@DynamicUpdate
	public static class CompositeAccount {
		@EmbeddedId
		CompositeId id;
		@Column(name = "name_first")
		String first;
		@Column(name = "name_second")
		String second;
		@Column(name = "name_third")
		String third;
	}

	public static class RecordingConnectionProvider extends ConnectionProviderDelegate {
		private final Map<Object, Long> ids = new IdentityHashMap<>();
		private final Map<Object, List<Long>> pending = new IdentityHashMap<>();
		private final List<List<Long>> executed = new ArrayList<>();
		private boolean recording;
		private final JdbcSpies.SpyContext spyContext = new JdbcSpies.SpyContext().registerCallback( (spy, method, args, result) -> {
			if ( !recording ) {
				return;
			}
			final String methodName = method.getName();
			if ( methodName.equals( "prepareStatement" ) && args[0] instanceof String sql
					&& sql.toLowerCase( Locale.ROOT ).startsWith( "update graph_batch_account" ) ) {
				pending.put( result, new ArrayList<>() );
			}
			else if ( pending.containsKey( spy ) ) {
				if ( methodName.startsWith( "set" ) && args != null && args.length >= 2
						&& Integer.valueOf( 2 ).equals( args[0] ) && args[1] instanceof Number id ) {
					ids.put( spy, id.longValue() );
				}
				else if ( methodName.equals( "addBatch" ) ) {
					pending.get( spy ).add( ids.get( spy ) );
				}
				else if ( methodName.equals( "executeBatch" ) || methodName.equals( "executeLargeBatch" ) ) {
					executed.add( List.copyOf( pending.get( spy ) ) );
					pending.get( spy ).clear();
				}
				else if ( methodName.equals( "executeUpdate" ) || methodName.equals( "executeLargeUpdate" ) ) {
					executed.add( List.of( ids.get( spy ) ) );
				}
			}
		} );

		@Override
		@Nonnull
		public Connection getConnection() throws SQLException {
			return JdbcSpies.spy( super.getConnection(), spyContext );
		}

		@Override
		public void closeConnection(@Nonnull Connection connection) throws SQLException {
			super.closeConnection( spyContext.getSpiedInstance( connection ) );
		}

		void start() {
			ids.clear();
			pending.clear();
			executed.clear();
			spyContext.clear();
			recording = true;
		}

		void finish() {
			recording = false;
		}
	}
}
