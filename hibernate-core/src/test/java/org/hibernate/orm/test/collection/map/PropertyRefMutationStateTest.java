package org.hibernate.orm.test.collection.map;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.jdbc.spi.InsertSelectExecution;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PreInsertEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProvider;
import org.hibernate.testing.orm.jdbc.PreparedStatementSpyConnectionProviderSettingProvider;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SettingProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@BytecodeEnhanced(runNotEnhancedAsWell = true)
@DomainModel(annotatedClasses = { PropertyRefMutationStateTest.Target.class,
		PropertyRefMutationStateTest.Owner.class, PropertyRefMutationStateTest.IdentityOwner.class,
		PropertyRefMutationStateTest.Trigger.class })
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.FLUSH_QUEUE_TYPE, value = "graph"),
		@Setting(name = AvailableSettings.GRAPH_DEFER_IDENTITY_INSERTS, value = "true") },
		settingProviders = @SettingProvider(settingName = AvailableSettings.CONNECTION_PROVIDER,
				provider = PreparedStatementSpyConnectionProviderSettingProvider.class))
@SessionFactory(useCollectingStatementInspector = true)
class PropertyRefMutationStateTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 2; id++ ) {
				var target = new Target();
				target.id = id;
				target.code = "KEY" + id;
				session.persist( target );
			}
		} );
	}

	@Test
	void associationClearedByLaterPreInsertListener(SessionFactoryScope scope) {
		associationClearedByLaterPreInsertListener( 0, scope );
	}

	@Test
	void associationClearedByLaterPreInsertListenerWithBatching(SessionFactoryScope scope) {
		associationClearedByLaterPreInsertListener( 50, scope );
	}

	private void associationClearedByLaterPreInsertListener(int batchSize, SessionFactoryScope scope) {
		var first = new Owner();
		first.id = 1;
		var second = new Owner();
		second.id = 2;
		withPreInsertListener( scope, event -> {
			if ( event.getEntity() == second ) {
				first.target = null;
			}
			return false;
		}, () -> scope.inTransaction( session -> {
			session.setJdbcBatchSize( batchSize );
			first.target = session.getReference( Target.class, 1 );
			session.persist( first );
			session.persist( second );
		} ) );
		scope.inSession( session -> assertThat( session.createNativeQuery(
				"select target_code from RefOwner where id=1", String.class ).getSingleResult() ).isNull() );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsIdentityColumns.class)
	void associationClearedBeforeIdentityInsert(SessionFactoryScope scope) {
		var first = new IdentityOwner();
		var second = new IdentityOwner();
		withPreInsertListener( scope, event -> {
			if ( event.getEntity() == second ) {
				first.target = null;
			}
			return false;
		}, () -> scope.inTransaction( session -> {
			first.target = session.getReference( Target.class, 1 );
			session.persist( first );
			session.persist( second );
		} ) );
		assertThat( first.id ).isNotNull();
		scope.inSession( session -> assertThat( session.createNativeQuery(
				"select target_code from IdentityRefOwner where id=:id", String.class )
				.setParameter( "id", first.id ).getSingleResult() ).isNull() );
	}

	@Test
	void associationClearedByPrecedingInsertCallback(SessionFactoryScope scope) {
		associationClearedByPrecedingBatchCallback( 0, scope );
	}

	@Test
	void associationClearedByPrecedingBatchCallback(SessionFactoryScope scope) {
		associationClearedByPrecedingBatchCallback( 50, scope );
	}

	private void associationClearedByPrecedingBatchCallback(int batchSize, SessionFactoryScope scope) {
		var owner = new Owner();
		owner.id = 1;
		var trigger = new Trigger();
		trigger.id = 1;
		var listeners = scope.getSessionFactory().getServiceRegistry()
				.getService( EventListenerRegistry.class ).getEventListenerGroup( EventType.POST_INSERT );
		var previous = new ArrayList<PostInsertEventListener>();
		listeners.listeners().forEach( previous::add );
		listeners.appendListener( new PostInsertEventListener() {
			@Override
			public void onPostInsert(PostInsertEvent event) {
				if ( event.getEntity() == trigger ) {
					owner.target = null;
				}
			}

			@Override
			public boolean requiresPostCommitHandling(EntityPersister persister) {
				return false;
			}
		} );
		try {
			scope.inTransaction( session -> {
				session.setJdbcBatchSize( batchSize );
				owner.target = session.getReference( Target.class, 1 );
				owner.trigger = trigger;
				session.persist( trigger );
				session.persist( owner );
			} );
		}
		finally {
			listeners.clear();
			previous.forEach( listeners::appendListener );
		}
		scope.inSession( session -> assertThat( session.createNativeQuery(
				"select target_code from RefOwner where id=1", String.class ).getSingleResult() ).isNull() );
	}

	@Test
	void repeatedTargetWithUnknownBatchCounts(SessionFactoryScope scope) {
		repeatedTargetWithUnknownBatchCounts( 50, scope );
	}

	@Test
	void repeatedTargetAcrossBatchesWithUnknownCounts(SessionFactoryScope scope) {
		repeatedTargetWithUnknownBatchCounts( 8, scope );
	}

	private void repeatedTargetWithUnknownBatchCounts(int batchSize, SessionFactoryScope scope) {
		assumeTrue( supportsInsertSelectBatch( scope ) );
		var sql = scope.getCollectingStatementInspector();
		try (var counts = new UnknownBatchCounts( scope )) {
			scope.inTransaction( session -> {
				session.setJdbcBatchSize( batchSize );
				var target = session.getReference( Target.class, 1 );
				sql.clear();
				for ( int id = 1; id <= 20; id++ ) {
					var owner = new Owner();
					owner.id = id;
					owner.target = target;
					session.persist( owner );
				}
			} );
			assertThat( counts.rows ).isEqualTo( 20 );
			assertThat( sql.getSqlQueries() ).filteredOn( s -> s.startsWith( "select" ) )
					.hasSize( ( 20 + batchSize - 1 ) / batchSize );
		}
		scope.inSession( session -> assertThat( session.createNativeQuery(
				"select count(*) from RefOwner where target_code='KEY1'", Long.class ).getSingleResult() ).isEqualTo( 20L ) );
	}

	@Test
	void differentTargetsWithUnknownBatchCounts(SessionFactoryScope scope) {
		assumeTrue( supportsInsertSelectBatch( scope ) );
		var sql = scope.getCollectingStatementInspector();
		try (var counts = new UnknownBatchCounts( scope )) {
			scope.inTransaction( session -> {
				session.setJdbcBatchSize( 50 );
				sql.clear();
				for ( int id = 1; id <= 20; id++ ) {
					var owner = new Owner();
					owner.id = id;
					owner.target = session.getReference( Target.class, id % 2 + 1 );
					session.persist( owner );
				}
			} );
			assertThat( counts.rows ).isEqualTo( 20 );
			assertThat( sql.getSqlQueries() ).filteredOn( s -> s.startsWith( "select" ) ).hasSize( 2 );
		}
	}

	@Test
	void repeatedUpdateTargetWithUnknownBatchCounts(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 20; id++ ) {
				var owner = new Owner();
				owner.id = id;
				session.persist( owner );
			}
		} );
		var sql = scope.getCollectingStatementInspector();
		try (var counts = new UnknownBatchCounts( scope )) {
			scope.inTransaction( session -> {
				session.setJdbcBatchSize( 50 );
				var owners = session.createQuery( "from RefOwner", Owner.class ).getResultList();
				var target = session.getReference( Target.class, 1 );
				sql.clear();
				for ( var owner : owners ) {
					owner.target = target;
				}
			} );
			assertThat( counts.rows ).isEqualTo( 20 );
			assertThat( sql.getSqlQueries() ).filteredOn( s -> s.startsWith( "select" ) ).hasSize( 1 );
		}
		scope.inSession( session -> assertThat( session.createNativeQuery(
				"select count(*) from RefOwner where target_code='KEY1'", Long.class ).getSingleResult() ).isEqualTo( 20L ) );
	}

	@Test
	void targetDeletedBetweenBatchesWithUnknownCounts(SessionFactoryScope scope) {
		assumeTrue( supportsInsertSelectBatch( scope ) );
		try (var counts = new UnknownBatchCounts( scope )) {
			assertThrows( EntityNotFoundException.class, () -> scope.inTransaction( session -> {
				session.setJdbcBatchSize( 2 );
				var target = session.getReference( Target.class, 1 );
				for ( int id = 1; id <= 2; id++ ) {
					var owner = new Owner();
					owner.id = id;
					owner.target = target;
					session.persist( owner );
				}
				session.flush();
				assertThat( counts.rows ).isEqualTo( 2 );
				session.createNativeMutationQuery( "delete from RefOwner where 1=1" ).executeUpdate();
				session.createNativeMutationQuery( "delete from RefTarget where id=1" ).executeUpdate();
				for ( int id = 3; id <= 4; id++ ) {
					var owner = new Owner();
					owner.id = id;
					owner.target = target;
					session.persist( owner );
				}
				session.flush();
			} ) );
			assertThat( counts.rows ).isEqualTo( 4 );
		}
	}

	private static boolean supportsInsertSelectBatch(SessionFactoryScope scope) {
		return scope.getSessionFactory().getJdbcServices().getDialect().supports( InsertSelectExecution.BATCH );
	}

	private static void withPreInsertListener(SessionFactoryScope scope, PreInsertEventListener listener, Runnable action) {
		var listeners = scope.getSessionFactory().getServiceRegistry()
				.getService( EventListenerRegistry.class ).getEventListenerGroup( EventType.PRE_INSERT );
		var previous = new ArrayList<PreInsertEventListener>();
		listeners.listeners().forEach( previous::add );
		listeners.appendListener( listener );
		try {
			action.run();
		}
		finally {
			listeners.clear();
			previous.forEach( listeners::appendListener );
		}
	}

	private static class UnknownBatchCounts implements AutoCloseable {
		private boolean active = true;
		private int rows;

		UnknownBatchCounts(SessionFactoryScope scope) {
			var provider = (PreparedStatementSpyConnectionProvider) scope.getSessionFactory()
					.getProperties().get( AvailableSettings.CONNECTION_PROVIDER );
			provider.spyContext.registerCallback( (statement, method, args, result) -> {
				if ( active && method.getName().equals( "executeBatch" )
						&& provider.getPreparedStatementsAndSql().get( statement ).contains( "RefOwner" ) ) {
					var counts = (int[]) result;
					Arrays.fill( counts, Statement.SUCCESS_NO_INFO );
					rows += counts.length;
				}
			} );
		}

		@Override
		public void close() {
			active = false;
		}
	}

	@Entity(name = "RefTarget")
	static class Target {
		@Id
		int id;
		@Column(unique = true, nullable = false)
		String code;
	}

	@Entity(name = "RefOwner")
	static class Owner {
		@Id
		int id;
		@ManyToOne
		@JoinColumn(name = "target_code", referencedColumnName = "code")
		Target target;
		@ManyToOne
		Trigger trigger;
	}

	@Entity(name = "IdentityRefOwner")
	static class IdentityOwner {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
		@ManyToOne
		@JoinColumn(name = "target_code", referencedColumnName = "code")
		Target target;
	}

	@Entity(name = "RefTrigger")
	static class Trigger {
		@Id
		int id;
	}
}
