package org.hibernate.orm.test.actionqueue;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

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

@DomainModel(annotatedClasses = { GraphOrderedUpdateBatchTest.Account.class, GraphOrderedUpdateBatchTest.UniqueAccount.class })
@ServiceRegistry(settings = {
		@Setting(name = BatchSettings.ORDER_UPDATES, value = "true"),
		@Setting(name = BatchSettings.STATEMENT_BATCH_SIZE, value = "5"),
		@Setting(name = "hibernate.flush.queue.type", value = "graph"),
		@Setting(name = AvailableSettings.CONNECTION_PROVIDER, value = "org.hibernate.orm.test.actionqueue.GraphOrderedUpdateBatchTest$RecordingConnectionProvider")
})
@SessionFactory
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
