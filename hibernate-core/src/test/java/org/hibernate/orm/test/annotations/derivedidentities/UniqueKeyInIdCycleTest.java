package org.hibernate.orm.test.annotations.derivedidentities;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.Interceptor;
import org.hibernate.Session;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.TemporalEntityKey;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/// The favorite worker's identifier refers back to the boss by unique key.
/// An update to the boss must leave the favorite's foreign key intact.
@DomainModel(annotatedClasses = {
		UniqueKeyInIdCycleTest.Boss.class,
		UniqueKeyInIdCycleTest.Manager.class,
		UniqueKeyInIdCycleTest.Worker.class,
		UniqueKeyInIdCycleTest.Team.class,
		UniqueKeyInIdCycleTest.Assignment.class,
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
			worker.labels.add( "blue" );
			session.persist( worker );
			final var team = new Team();
			team.boss = boss;
			team.teamNumber = 1;
			team.members.add( worker );
			session.persist( team );
			final var assignment = new Assignment();
			assignment.id = new AssignmentId( worker.id, 1 );
			session.persist( assignment );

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

	private static Interceptor replaceBossCode() {
		return new Interceptor() {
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
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void interceptorReplacesCode(SessionFactoryScope scope) {
		scope.inTransaction(
				factory -> factory.withOptions().interceptor( replaceBossCode() ).openSession(),
				session -> {
					session.setDefaultReadOnly( true );
					final var boss = session.find( Boss.class, 1 );
					assertThat( boss.code ).isEqualTo( "ZZ" );
					assertThat( boss.codeAssignments ).isOne();
					final var favorite = boss.favorite;
					assertThat( favorite.id.boss() ).isSameAs( boss );

					// Detach must remove the worker under the key used to load it.
					session.detach( favorite );
					final var reference = new Boss();
					reference.code = "BC";
					final var reloaded = session.find( Worker.class, new WorkerId( reference, "W1" ) );
					assertThat( reloaded ).isNotNull().isNotSameAs( favorite );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void interceptorReplacesCodeAcrossCollectionRows(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.find( Boss.class, 1 ).favorite.labels.add( "red" ) );
		scope.inTransaction(
				factory -> factory.withOptions().interceptor( replaceBossCode() ).openSession(),
				session -> {
					session.setDefaultReadOnly( true );
					final var observer = scope.getCollectingStatementObserver();
					observer.clear();
					final var worker = session.createSelectionQuery(
							"from Worker w join fetch w.id.boss join fetch w.labels",
							Worker.class
					).getSingleResult();
					final var boss = worker.id.boss();
					assertThat( boss.code ).isEqualTo( "ZZ" );
					assertThat( boss.codeAssignments ).isOne();
					assertThat( boss.favorite ).isSameAs( worker );
					assertThat( worker.labels ).containsExactlyInAnyOrder( "blue", "red" );

					// Both rows still identify the worker and its collection by the original code.
					final var reference = new Boss();
					reference.code = "BC";
					final var id = new WorkerId( reference, "W1" );
					assertThat( session.find( Worker.class, id ) ).isSameAs( worker );
					final var labels = session.getFactory().getMappingMetamodel()
							.getCollectionDescriptor( Worker.class.getName() + ".labels" );
					final var key = session.generateCollectionKey( labels, id );
					assertThat( session.getPersistenceContextInternal().getCollection( key ) ).isSameAs( worker.labels );
					observer.assertQueries().hasSize( 1 );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void twoWorkersShareBossWhoseCodeChangesAfterLoad(SessionFactoryScope scope) {
		final var manager = new Manager();
		manager.id = 2;
		manager.code = "xy";
		scope.inTransaction( session -> {
			session.persist( manager );
			for ( var code : new String[] { "W1", "W2" } ) {
				final var worker = new Worker();
				worker.id = new WorkerId( manager, code );
				session.persist( worker );
			}
		} );

		scope.inTransaction( session -> {
			session.setDefaultReadOnly( true );
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var workers = session.createSelectionQuery(
					"from Worker w join fetch w.id.boss b where b.id = 2 order by w.id.workerCode",
					Worker.class
			).getResultList();
			assertThat( workers ).hasSize( 2 );
			final var boss = workers.get( 0 ).id.boss();
			assertThat( boss.code ).isEqualTo( "XY" );
			assertThat( workers.get( 1 ).id.boss() ).isSameAs( boss );

			// The detached manager still has the code stored in both foreign keys.
			final var labels = session.getFactory().getMappingMetamodel()
					.getCollectionDescriptor( Worker.class.getName() + ".labels" );
			for ( var worker : workers ) {
				final var id = new WorkerId( manager, worker.id.workerCode() );
				assertThat( session.find( Worker.class, id ) ).isSameAs( worker );
				final var key = session.generateCollectionKey( labels, id );
				assertThat( session.getPersistenceContextInternal().getCollection( key ) ).isSameAs( worker.labels );
			}
			observer.assertQueries().hasSize( 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void sameIdentifierByCodeAndManagedBoss(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var boss = session.find( Boss.class, 1 );
			final var reference = new Boss();
			reference.code = "BC";
			final var context = session.getPersistenceContextInternal();
			final var entry = context.getEntry( boss.favorite );
			final var persister = entry.getPersister();
			final var stored = context.getEntityHolder( entry.getEntityKey() ).getEntityKey();
			final var byCode = session.generateEntityKey( new WorkerId( reference, "W1" ), persister );
			final var byBoss = session.generateEntityKey( new WorkerId( boss, "W1" ), persister );
			assertThat( byCode ).isEqualTo( stored ).hasSameHashCodeAs( stored );
			assertThat( stored ).isEqualTo( byBoss ).hasSameHashCodeAs( byBoss );
			assertThat( byCode ).isEqualTo( byBoss );
			assertThat( context.getEntity( byCode ) ).isSameAs( boss.favorite );
			final var labels = session.getFactory().getMappingMetamodel()
					.getCollectionDescriptor( Worker.class.getName() + ".labels" );
			final var collectionKey = session.generateCollectionKey( labels, byCode.getIdentifier() );
			assertThat( context.getCollection( collectionKey ) ).isSameAs( boss.favorite.labels );
			assertThat( Hibernate.isInitialized( boss.favorite.labels ) ).isFalse();
			final var other = new Boss();
			other.code = "ZZ";
			assertThat( session.generateEntityKey( new WorkerId( other, "W1" ), persister ) )
					.isNotEqualTo( byBoss );
		} );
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
	void reuseBossProxyAcrossIdentifiers(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var boss = session.getReference( Boss.class, 1 );
			final var row = session.createSelectionQuery(
					"""
					select w, a, t
					from Worker w join fetch w.id.boss, Assignment a, Team t
					where a.id.worker = w.id and t.boss = w.id.boss
					""",
					Object[].class
			).getSingleResult();
			final var worker = (Worker) row[0];
			final var assignment = (Assignment) row[1];
			final var team = (Team) row[2];
			assertThat( worker.id.boss() ).isSameAs( boss );
			assertThat( assignment.id.worker().boss() ).isSameAs( boss );
			assertThat( team.boss ).isSameAs( boss );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void uniqueKeyLookupPreservesSuperclassProxy(SessionFactoryScope scope) {
		createSecondBoss( scope, new Manager() );
		scope.inTransaction( session -> {
			final var boss = session.getReference( Boss.class, 0 );
			Hibernate.initialize( boss );
			final var worker = session.createSelectionQuery(
					"from Worker w join fetch w.id.boss b where b.id = 0",
					Worker.class
			).getSingleResult();
			assertThat( worker.id.boss() ).isSameAs( boss );
			session.detach( worker );

			assertThat( reloadBossByCode( session ) ).isSameAs( boss );
			assertThat( session.find( Boss.class, 0 ) ).isSameAs( boss );
		} );
	}

	private static Manager narrowBossProxy(Session session, Boss boss) {
		final var worker = session.createSelectionQuery(
				"from Worker w join fetch w.id.boss b where b.id = 0",
				Worker.class
		).getSingleResult();
		assertThat( worker.id.boss() ).isSameAs( boss );
		// Looking up the concrete type removes the superclass proxy from its holder.
		final var manager = session.find( Manager.class, 0 );
		assertThat( manager ).isSameAs( Hibernate.unproxy( boss ) );
		session.detach( worker );
		return manager;
	}

	private static Boss reloadBossByCode(Session session) {
		final var worker = session.createSelectionQuery(
				"from Worker w where w.id.boss.id = 0",
				Worker.class
		).getSingleResult();
		return worker.id.boss();
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void readOnlyAfterNarrowingBossProxy(boolean readOnly, SessionFactoryScope scope) {
		createSecondBoss( scope, new Manager() );
		scope.inTransaction( session -> {
			session.setDefaultReadOnly( readOnly );
			final var boss = session.getReference( Boss.class, 0 );
			session.setDefaultReadOnly( false );
			final var manager = narrowBossProxy( session, boss );

			// If the lookup returns the old proxy, its flag makes setReadOnly() a no-op.
			session.setReadOnly( manager, !readOnly );
			final var reloadedBoss = reloadBossByCode( session );
			session.setReadOnly( reloadedBoss, readOnly );
			manager.note = "changed";
			session.flush();

			final var note = session.createNativeQuery(
					"select note from cycle_boss where id = 0",
					String.class
			).getSingleResult();
			assertThat( note ).isEqualTo( readOnly ? null : "changed" );
			assertThat( reloadedBoss ).isSameAs( manager );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void detachAfterNarrowingBossProxy(SessionFactoryScope scope) {
		createSecondBoss( scope, new Manager() );
		scope.inTransaction( session -> {
			final var boss = session.getReference( Boss.class, 0 );
			final var manager = narrowBossProxy( session, boss );
			session.detach( manager );
			manager.note = "detached";

			final var reloadedBoss = reloadBossByCode( session );
			assertThat( session.contains( reloadedBoss ) ).isTrue();
			assertThat( Hibernate.unproxy( reloadedBoss, Boss.class ).note ).isNull();
		} );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void reloadAfterDetachingBossProxy(boolean initializeBeforeJoin, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var boss = session.getReference( Boss.class, 1 );
			if ( initializeBeforeJoin ) {
				Hibernate.initialize( boss );
			}
			final var worker = session.createSelectionQuery(
					"from Worker w join fetch w.id.boss",
					Worker.class
			).getSingleResult();
			assertThat( worker.id.boss() ).isSameAs( boss );
			session.detach( worker );
			session.detach( boss );
			Hibernate.unproxy( boss, Boss.class ).note = "detached";

			// The secondary select by code must not reuse the detached proxy.
			final var reloaded = session.createSelectionQuery( "from Worker", Worker.class ).getSingleResult();
			final var reloadedBoss = reloaded.id.boss();
			assertThat( reloadedBoss ).isNotSameAs( boss );
			assertThat( session.contains( reloadedBoss ) ).isTrue();
			assertThat( Hibernate.unproxy( reloadedBoss, Boss.class ).note ).isNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchWorkerCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var worker = session.createSelectionQuery(
					"from Worker w join fetch w.id.boss join fetch w.labels",
					Worker.class
			).getSingleResult();
			assertThat( Hibernate.isInitialized( worker.labels ) ).isTrue();
			assertThat( worker.labels ).containsExactly( "blue" );
			assertThat( worker.id.boss().favorite ).isSameAs( worker );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void eagerCollectionWithIdClass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var team = session.createSelectionQuery(
					"from Team t join fetch t.boss",
					Team.class
			).getSingleResult();
			assertThat( Hibernate.isInitialized( team.members ) ).isTrue();
			assertThat( team.members ).containsExactly( team.boss.favorite );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void scrollWorkersWithLazyCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery(
					"from Worker w join fetch w.id.boss",
					Worker.class
			);
			try ( var rows = query.scroll() ) {
				assertThat( rows.next() ).isTrue();
				final var worker = rows.get();
				assertThat( Hibernate.isInitialized( worker.labels ) ).isFalse();
				assertThat( worker.id.boss().favorite ).isSameAs( worker );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void refreshBossReference(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var reference = session.getReference( Boss.class, 1 );
			session.refresh( reference );
			final var boss = Hibernate.unproxy( reference, Boss.class );
			assertThat( boss.favorite.labels ).containsExactly( "blue" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void statelessLoadWithWorkerCollection(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			final var boss = session.get( Boss.class, 1 );
			assertThat( boss.favorite ).isNotNull();
			session.fetch( boss.favorite.labels );
			assertThat( boss.favorite.labels ).containsExactly( "blue" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchUniqueKeyInNestedEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var assignment = session.createSelectionQuery(
					"from Assignment a join fetch a.id.worker.boss b join fetch b.favorite",
					Assignment.class
			).getSingleResult();
			final var boss = assignment.id.worker().boss();
			assertThat( boss.favorite.id.boss() ).isSameAs( boss );
			final var reference = new Boss();
			reference.code = "BC";
			final var id = new AssignmentId( new WorkerId( reference, "W1" ), 1 );
			assertThat( session.find( Assignment.class, id ) ).isSameAs( assignment );
			observer.assertQueries().hasSize( 1 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void bindUniqueKeyInNestedEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var assignment = session.createSelectionQuery(
					"from Assignment a join fetch a.id.worker.boss",
					Assignment.class
			).getSingleResult();
			final var boss = assignment.id.worker().boss();
			// The secondary select for the favorite needs the code before setCode() runs.
			assertThat( boss.favorite ).isNotNull();
			assertThat( boss.favorite.id.boss() ).isSameAs( boss );
			assertThat( boss.codeAssignments ).isOne();
			boss.note = "updated";
		} );
		scope.inTransaction( session -> {
			final var row = session.createNativeQuery(
					"select note, fav_code, fav_worker from cycle_boss",
					Object[].class
			).getSingleResult();
			assertThat( row ).containsExactly( "updated", "BC", "W1" );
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

	private static void createSecondBoss(SessionFactoryScope scope, Boss other) {
		scope.inTransaction( session -> {
			other.id = 0;
			other.code = "XX";
			session.persist( other );
			final var worker = new Worker();
			worker.id = new WorkerId( other, "W1" );
			worker.labels.add( "green" );
			session.persist( worker );
			session.flush();
			other.favorite = worker;
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void entityKeyWithPersister(SessionFactoryScope scope) {
		final var mappings = scope.getSessionFactory().getMappingMetamodel();
		final var boss = mappings.getEntityDescriptor( Boss.class );
		final var manager = mappings.getEntityDescriptor( Manager.class );
		final var other = mappings.getEntityDescriptor( RegionalBoss.class );
		final var key = new EntityKey( 1, boss );
		assertThat( key.withPersister( boss ) ).isSameAs( key );
		final var subclassKey = key.withPersister( manager );
		assertThat( subclassKey ).isEqualTo( key ).hasSameHashCodeAs( key );
		assertThat( subclassKey.getPersister() ).isSameAs( manager );
		assertThat( subclassKey.withPersister( boss ).getPersister() ).isSameAs( boss );
		assertThatIllegalArgumentException().isThrownBy( () -> key.withPersister( other ) );

		final var historical = new TemporalEntityKey( 1, boss, 42L );
		final var historicalSubclass = historical.withPersister( manager );
		assertThat( historicalSubclass ).isEqualTo( historical ).hasSameHashCodeAs( historical );
		assertThat( historicalSubclass.getPersister() ).isSameAs( manager );
		assertThat( historicalSubclass.getChangesetId() ).isEqualTo( 42L );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void uniqueKeyDeclaredOnSuperclass(SessionFactoryScope scope) {
		createSecondBoss( scope, new Manager() );
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			final var boss = session.find( Boss.class, 0 );
			assertThat( boss ).isInstanceOf( Manager.class );
			assertThat( boss.favorite.id.boss() ).isSameAs( boss );
			observer.assertQueries().hasSize( 1 );
		} );
		scope.inTransaction( session -> {
			final var worker = session.createSelectionQuery(
					"from Worker w join fetch w.id.boss b where b.id = 0",
					Worker.class
			).getSingleResult();
			assertThat( worker.id.boss() ).isInstanceOf( Manager.class );
			assertThat( worker.id.boss().favorite ).isSameAs( worker );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void sameWorkerCodeForDifferentBosses(SessionFactoryScope scope) {
		createSecondBoss( scope, new Boss() );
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
			assertThat( Hibernate.isInitialized( first.favorite.labels ) ).isFalse();
			assertThat( first.favorite.labels ).containsExactly( "green" );
			assertThat( second.favorite.labels ).containsExactly( "blue" );
			second.favorite.labels.add( "red" );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( Boss.class, 0 ).favorite.labels ).containsExactly( "green" );
			assertThat( session.find( Boss.class, 1 ).favorite.labels ).containsExactlyInAnyOrder( "blue", "red" );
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

	@Entity(name = "Manager")
	static class Manager extends Boss {
		@PostLoad
		void normalizeCode() {
			code = code.toUpperCase( Locale.ROOT );
		}
	}

	@Entity(name = "Worker")
	static class Worker {
		@EmbeddedId
		WorkerId id;

		@ElementCollection
		Set<String> labels = new HashSet<>();
	}

	@Embeddable
	record WorkerId(
			@ManyToOne @JoinColumn(name = "boss_code", referencedColumnName = "code") Boss boss,
			@Column(name = "worker_code", length = 8) String workerCode
	) {}

	@Entity(name = "Team")
	@IdClass(TeamId.class)
	static class Team {
		@Id
		@ManyToOne
		@JoinColumn(name = "boss_code", referencedColumnName = "code")
		Boss boss;

		@Id
		int teamNumber;

		@OneToMany(fetch = FetchType.EAGER)
		Set<Worker> members = new HashSet<>();
	}

	record TeamId(Boss boss, int teamNumber) {}

	@Entity(name = "Assignment")
	static class Assignment {
		@EmbeddedId
		AssignmentId id;
	}

	@Embeddable
	record AssignmentId(@Embedded WorkerId worker, int assignmentNumber) {}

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
