package org.hibernate.orm.test.annotations.derivedidentities;

import java.util.Arrays;

import org.hibernate.Hibernate;
import org.hibernate.Interceptor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import static org.assertj.core.api.Assertions.assertThat;

/// The favorite worker's identifier refers back to the boss by unique key.
/// An update to the boss must leave the favorite's foreign key intact.
@DomainModel(annotatedClasses = {
		UniqueKeyInIdCycleTest.Boss.class,
		UniqueKeyInIdCycleTest.Worker.class,
		UniqueKeyInIdCycleTest.RegionalBoss.class,
		UniqueKeyInIdCycleTest.RegionalWorker.class
})
@SessionFactory(useCollectingStatementObserver = true)
class UniqueKeyInIdCycleTest {
	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var boss = new Boss();
			boss.id = 1;
			boss.code = "BC";
			session.persist( boss );
			final var worker = new Worker();
			worker.id = new WorkerId( boss, "W1" );
			session.persist( worker );

			final var regionalBoss = new RegionalBoss();
			regionalBoss.id = 1;
			regionalBoss.code = "BC";
			regionalBoss.region = "NW";
			session.persist( regionalBoss );
			final var regionalWorker = new RegionalWorker();
			regionalWorker.id = new RegionalWorkerId( regionalBoss, "W2" );
			session.persist( regionalWorker );

			session.flush();
			boss.favorite = worker;
			regionalBoss.favorite = regionalWorker;
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Boss set favorite = null" ).execute();
			session.createMutationQuery( "update RegionalBoss set favorite = null" ).execute();
		} );
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void singleColumnUniqueKey(SessionFactoryScope scope) {
		final var boss = scope.fromTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var loaded = session.find( Boss.class, 1 );
			observer.assertQueries().hasSize( 1 );
			loaded.note = "updated";
			return loaded;
		} );
		scope.inTransaction( session -> {
			final var row = session.createNativeQuery(
					"select note, fav_code, fav_worker from cycle_boss",
					Object[].class
			).getSingleResult();
			assertThat( row ).containsExactly( "updated", "BC", "W1" );
			final var favorite = session.find( Boss.class, 1 ).favorite;
			assertThat( session.find( Worker.class, favorite.id ) ).isSameAs( favorite );
		} );
		assertThat( boss.favorite ).isNotNull();
		assertThat( boss.favorite.id.boss() ).isSameAs( boss );
		assertThat( boss.codeAssignments ).isOne();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void compositeUniqueKey(SessionFactoryScope scope) {
		final var boss = scope.fromTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var loaded = session.find( RegionalBoss.class, 1 );
			observer.assertQueries().hasSize( 1 );
			loaded.note = "updated";
			return loaded;
		} );
		scope.inTransaction( session -> {
			final var row = session.createNativeQuery(
					"select note, fav_code, fav_region, fav_worker from regional_boss",
					Object[].class
			).getSingleResult();
			assertThat( row ).containsExactly( "updated", "BC", "NW", "W2" );
			final var favorite = session.find( RegionalBoss.class, 1 ).favorite;
			assertThat( session.find( RegionalWorker.class, favorite.id ) ).isSameAs( favorite );
		} );
		assertThat( boss.favorite ).isNotNull();
		assertThat( boss.favorite.id.boss() ).isSameAs( boss );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void interceptorSeesUninitializedBoss(SessionFactoryScope scope) {
		final var interceptor = new Interceptor() {
			boolean called;

			@Override
			public boolean onLoad(
					Object entity,
					Object id,
					Object[] state,
					String[] propertyNames,
					Type[] types
			) {
				if ( entity instanceof Boss boss ) {
					called = true;
					assertThat( boss.code ).isNull();
					assertThat( boss.codeAssignments ).isZero();
					final var properties = Arrays.asList( propertyNames );
					assertThat( state[properties.indexOf( "code" )] ).isEqualTo( "BC" );
					assertThat( state[properties.indexOf( "favorite" )] ).isInstanceOf( Worker.class );
				}
				return false;
			}
		};
		scope.inTransaction(
				factory -> factory.withOptions().interceptor( interceptor ).openSession(),
				session -> {
					final var boss = session.find( Boss.class, 1 );
					assertThat( interceptor.called ).isTrue();
					assertThat( boss.code ).isEqualTo( "BC" );
					assertThat( boss.codeAssignments ).isOne();
				}
		);
	}

	private enum FirstLookup {
		BOSS, WORKER, WORKER_REFERENCE, BOSS_REFERENCE
	}

	@ParameterizedTest
	@EnumSource(FirstLookup.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void interceptorReplacesCode(FirstLookup firstLookup, SessionFactoryScope scope) {
		final var interceptor = new Interceptor() {
			@Override
			public boolean onLoad(
					Object entity,
					Object id,
					Object[] state,
					String[] propertyNames,
					Type[] types
			) {
				if ( entity instanceof Boss ) {
					state[Arrays.asList( propertyNames ).indexOf( "code" )] = "ZZ";
					return true;
				}
				return false;
			}
		};
		scope.inTransaction(
				factory -> factory.withOptions().interceptor( interceptor ).openSession(),
				session -> {
					session.setDefaultReadOnly( true );
					final var reference = new Boss();
					reference.code = "BC";
					final var id = new WorkerId( reference, "W1" );
					final var worker = switch ( firstLookup ) {
						case BOSS -> null;
						case WORKER -> session.find( Worker.class, id );
						case WORKER_REFERENCE -> session.getReference( Worker.class, id );
						case BOSS_REFERENCE -> {
							final var proxy = session.getReference( Boss.class, 1 );
							yield session.getReference( Worker.class, new WorkerId( proxy, "W1" ) );
						}
					};
					final var boss = Hibernate.unproxy( session.find( Boss.class, 1 ), Boss.class );
					assertThat( boss.code ).isEqualTo( "ZZ" );
					final var favorite = boss.favorite;
					assertThat( favorite ).isNotNull();
					if ( firstLookup != FirstLookup.BOSS ) {
						assertThat( favorite ).isSameAs( worker );
					}
					final var favoriteId = session.getIdentifier( favorite );
					assertThat( session.find( Worker.class, favoriteId ) ).isSameAs( favorite );
					final var managedId = new WorkerId( boss, "W1" );
					assertThat( session.find( Worker.class, managedId ) ).isSameAs( favorite );
					assertThat( session.find( Worker.class, id ) ).isSameAs( favorite );
					assertThat( boss.codeAssignments ).isOne();

					final var impl = session.unwrap( SessionImplementor.class );
					final var context = impl.getPersistenceContextInternal();
					final var stored = context.getEntry( Hibernate.unproxy( favorite ) ).getEntityKey();
					final var byCode = impl.generateEntityKey( id, stored.getPersister() );
					final var byBoss = impl.generateEntityKey( managedId, stored.getPersister() );
					assertThat( byCode ).isEqualTo( stored );
					assertThat( stored ).isEqualTo( byBoss );
					assertThat( byCode ).isEqualTo( byBoss ).hasSameHashCodeAs( byBoss );
					assertThat( context.getEntity( byBoss ) ).isSameAs( Hibernate.unproxy( favorite ) );
					final var other = new Boss();
					other.code = "ZZ";
					assertThat( impl.generateEntityKey( new WorkerId( other, "W1" ), stored.getPersister() ) )
							.isNotEqualTo( byBoss );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void lookupByCodeAfterLoadingBoss(SessionFactoryScope scope) {
		final var reference = new Boss();
		reference.code = "BC";
		scope.inTransaction( session -> {
			final var boss = session.find( Boss.class, 1 );
			final var worker = session.find( Worker.class, new WorkerId( reference, "W1" ) );
			assertThat( worker ).isNotNull().isSameAs( boss.favorite );
			assertThat( session.find( Worker.class, new WorkerId( reference, "missing" ) ) ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void lookupByCodeBeforeLoadingBoss(SessionFactoryScope scope) {
		final var reference = new Boss();
		reference.code = "BC";
		scope.inTransaction( session -> {
			final var worker = session.find( Worker.class, new WorkerId( reference, "W1" ) );
			assertThat( worker ).isNotNull();
			final var boss = session.find( Boss.class, 1 );
			assertThat( boss.favorite ).isSameAs( worker );
			final var missing = new Boss();
			missing.code = "XX";
			assertThat( session.find( Worker.class, new WorkerId( missing, "W1" ) ) ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchWorkerAndBoss(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var worker = session.createSelectionQuery(
					"from Worker w join fetch w.id.boss",
					Worker.class
			).getSingleResult();
			assertThat( worker.id.boss().favorite ).isSameAs( worker );
			observer.assertQueries().hasSize( 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void lookupByCompositeUniqueKey(SessionFactoryScope scope) {
		final var reference = new RegionalBoss();
		reference.code = "BC";
		reference.region = "NW";
		scope.inTransaction( session -> {
			final var boss = session.find( RegionalBoss.class, 1 );
			final var worker = session.find( RegionalWorker.class, new RegionalWorkerId( reference, "W2" ) );
			assertThat( worker ).isNotNull().isSameAs( boss.favorite );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void lookupByCompositeUniqueKeyBeforeLoadingBoss(SessionFactoryScope scope) {
		final var reference = new RegionalBoss();
		reference.code = "BC";
		reference.region = "NW";
		scope.inTransaction( session -> {
			final var worker = session.find( RegionalWorker.class, new RegionalWorkerId( reference, "W2" ) );
			assertThat( worker ).isNotNull();
			assertThat( session.find( RegionalBoss.class, 1 ).favorite ).isSameAs( worker );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void referenceByCode(SessionFactoryScope scope) {
		final var reference = new Boss();
		reference.code = "BC";
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var worker = session.getReference( Worker.class, new WorkerId( reference, "W1" ) );
			assertThat( Hibernate.isInitialized( worker ) ).isFalse();
			observer.assertStatements().isEmpty();
			Hibernate.initialize( worker );
			assertThat( session.find( Boss.class, 1 ).favorite ).isSameAs( worker );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void referenceByDetachedBossAndCode(SessionFactoryScope scope) {
		final var detached = scope.fromTransaction( session -> session.find( Boss.class, 1 ) );
		scope.inTransaction( session -> {
			final var reference = new Boss();
			reference.code = "BC";
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var byId = session.getReference( Worker.class, new WorkerId( detached, "W1" ) );
			final var byCode = session.getReference( Worker.class, new WorkerId( reference, "W1" ) );
			assertThat( byCode ).isSameAs( byId );
			observer.assertStatements().isEmpty();
			assertThat( session.find( Boss.class, 1 ).favorite ).isSameAs( byId );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void referenceByBossProxyAndCode(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var reference = new Boss();
			reference.code = "BC";
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var proxy = session.getReference( Boss.class, 1 );
			final var byId = session.getReference( Worker.class, new WorkerId( proxy, "W1" ) );
			final var byCode = session.getReference( Worker.class, new WorkerId( reference, "W1" ) );
			assertThat( byCode ).isSameAs( byId );
			assertThat( Hibernate.unproxy( proxy, Boss.class ).favorite ).isSameAs( byId );
			observer.assertQueries().hasSize( 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void sameWorkerCodeForDifferentBosses(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var other = new Boss();
			other.id = 0;
			other.code = "XX";
			session.persist( other );
			final var worker = new Worker();
			worker.id = new WorkerId( other, "W1" );
			session.persist( worker );
			session.flush();
			other.favorite = worker;
		} );
		scope.inTransaction( session -> {
			final var other = session.find( Boss.class, 0 );
			final var reference = new Boss();
			reference.code = "BC";
			final var worker = session.find( Worker.class, new WorkerId( reference, "W1" ) );
			assertThat( worker ).isNotNull().isNotSameAs( other.favorite );
			assertThat( session.find( Boss.class, 1 ).favorite ).isSameAs( worker );
		} );
		// Both bosses are still uninitialized when we resolve the two
		// worker identifiers from the same row.
		scope.inTransaction( session -> {
			final var row = session.createSelectionQuery(
					"""
					select a, b
					from Boss a join fetch a.favorite x join fetch x.id.boss,
						Boss b join fetch b.favorite y join fetch y.id.boss
					where a.id = 0 and b.id = 1
					""",
					Object[].class
			).getSingleResult();
			final var first = (Boss) row[0];
			final var second = (Boss) row[1];
			assertThat( first.favorite ).isNotNull().isNotSameAs( second.favorite );
			assertThat( first.favorite.id.boss() ).isSameAs( first );
			assertThat( second.favorite.id.boss() ).isSameAs( second );
		} );
	}

	@Entity(name = "Boss")
	@Table(name = "cycle_boss")
	static class Boss {
		@Id
		int id;
		String note;
		transient String code;
		transient int codeAssignments;

		@Access(AccessType.PROPERTY)
		@Column(unique = true, length = 8)
		public String getCode() {
			return code;
		}

		public void setCode(String code) {
			this.code = code;
			codeAssignments++;
		}

		@ManyToOne
		@JoinColumn(name = "fav_code", referencedColumnName = "boss_code")
		@JoinColumn(name = "fav_worker", referencedColumnName = "worker_code")
		Worker favorite;
	}

	@Entity(name = "Worker")
	static class Worker {
		@EmbeddedId
		WorkerId id;
	}

	@Embeddable
	record WorkerId(
			@ManyToOne @JoinColumn(name = "boss_code", referencedColumnName = "code") Boss boss,
			@Column(name = "worker_code", length = 8) String workerCode
	) {}

	@Entity(name = "RegionalBoss")
	@Table(name = "regional_boss", uniqueConstraints = @UniqueConstraint(columnNames = { "code", "region" }))
	static class RegionalBoss {
		@Id
		Integer id;
		String note;
		@Column(length = 8)
		String code;
		@Column(length = 8)
		String region;

		@ManyToOne
		@JoinColumn(name = "fav_code", referencedColumnName = "boss_code")
		@JoinColumn(name = "fav_region", referencedColumnName = "boss_region")
		@JoinColumn(name = "fav_worker", referencedColumnName = "worker_code")
		RegionalWorker favorite;
	}

	@Entity(name = "RegionalWorker")
	static class RegionalWorker {
		@EmbeddedId
		RegionalWorkerId id;
	}

	@Embeddable
	record RegionalWorkerId(
			@ManyToOne
			@JoinColumn(name = "boss_code", referencedColumnName = "code")
			@JoinColumn(name = "boss_region", referencedColumnName = "region")
			RegionalBoss boss,
			@Column(name = "worker_code", length = 8) String workerCode
	) {}
}
