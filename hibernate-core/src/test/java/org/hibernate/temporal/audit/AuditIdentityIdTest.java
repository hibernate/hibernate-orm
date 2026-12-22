package org.hibernate.temporal.audit;

import java.util.List;
import java.util.Locale;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.SecondaryRow;
import org.hibernate.audit.AuditEntry;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.ModificationType;

import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.dialect.generated.spi.GeneratedValuesSupport.Capability.BULK_INSERT_RETURNING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;


@AuditedTest
@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = { AuditIdentityIdTest.IdentityEntity.class, AuditIdentityIdTest.Owner.class })
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsIdentityColumns.class)
@JiraKey("HHH-21060")
class AuditIdentityIdTest {

	@Audited
	@Entity(name = "IdentityEntity")
	static class IdentityEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
		String name;
	}

	@Audited
	@Entity(name = "IdentityOwner")
	@SecondaryTable(name = "OwnerDetails")
	@SecondaryRow(table = "OwnerDetails", optional = false)
	static class Owner {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
		String name;
		@Column(table = "OwnerDetails")
		String detail;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void secondaryTableUsesTheIdOfItsOwnRootRow(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 2 );
			assertEquals( 2, session.createMutationQuery(
					"insert into IdentityOwner (name, detail) values ('first', 'one'), ('second', 'two')"
			).executeUpdate() );
		} );
		final var owners = scope.fromSession( session ->
				session.createQuery( "from IdentityOwner order by name", Owner.class ).list() );
		assertThat( owners ).extracting( owner -> owner.name ).containsExactly( "first", "second" );
		assertThat( owners ).extracting( owner -> owner.detail ).containsExactly( "one", "two" );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			for ( var owner : owners ) {
				final var history = log.getHistory( Owner.class, owner.id );
				assertThat( history ).singleElement().satisfies( entry -> {
					assertEquals( ModificationType.ADD, entry.modificationType() );
					assertEquals( owner.name, entry.entity().name );
					assertEquals( owner.detail, entry.entity().detail );
				} );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertWithIdentity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			final var insert = session.createMutationQuery( "insert into IdentityEntity (name) values (:name)" );
			observer.clear();
			assertEquals( 1, insert.setParameter( "name", "new" ).executeUpdate() );
			observer.assertQueries().noneMatch( sql -> sql.toLowerCase( Locale.ROOT ).contains( "insert into hte_" ) );
		} );
		final var id = scope.fromSession( session ->
				session.createSelectionQuery( "select id from IdentityEntity where name = 'new'", Long.class )
						.getSingleResult() );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var history = log.getHistory( IdentityEntity.class, id );
			assertEquals( 1, history.size() );
			assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
			assertEquals( "new", history.get( 0 ).entity().name );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtomicInsertLogging.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertValuesReturningKeys(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertEquals( 2, session.createMutationQuery(
					"insert into IdentityEntity (name) values ('first'), ('second')"
			).executeUpdate() );
			observer.assertQueries().filteredOn( sql -> !sql.startsWith( "create " ) )
					.singleElement().asString()
					.containsIgnoringCase( "HTC_" );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtomicInsertLogging.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertSelectReturningKeys(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		insertCopies( scope, () -> observer.assertQueries().filteredOn( sql -> !sql.startsWith( "create " ) )
				.singleElement().asString()
				.containsIgnoringCase( "HTC_" )
				.doesNotContainIgnoringCase( "insert into HTE_" ) );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtomicInsertLogging.class, reverse = true)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void insertSelectWithGeneratedKeys(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		final var factory = scope.getSessionFactory();
		final var dialect = factory.getJdbcServices().getDialect();
		final boolean bulk = dialect.getGeneratedValuesSupport().supports( BULK_INSERT_RETURNING )
				|| dialect.getIdentityColumnSupport().supportsBulkInsertGeneratedKeys()
						&& factory.getSessionFactoryOptions().isGetGeneratedKeysEnabled();
		insertCopies( scope, () -> {
			observer.assertQueries().noneMatch( sql -> sql.startsWith( "update " ) );
			observer.assertStatements()
					.filteredOn( entry -> entry.sql().startsWith( "insert " )
							&& entry.sql().toLowerCase( Locale.ROOT ).contains( "htc_" ) )
					.extracting( entry -> entry.batchPosition() )
					.containsExactly( 1, 2, 3, 4, 1, 2, 3, 4, 1, 2 );
			if ( bulk ) {
				observer.assertQueries().noneMatch( sql -> sql.toLowerCase( Locale.ROOT ).contains( "insert into hte_" ) );
				observer.assertQueries().filteredOn( sql -> sql.startsWith( "insert into IdentityEntity" ) )
						.hasSize( 1 );
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void repeatedValuesWithoutStaging(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		final var hql = "insert into IdentityEntity (name) values (:first), (:second)";
		for ( var prefix : List.of( "a", "b" ) ) {
			scope.inTransaction( session -> {
				session.setJdbcBatchSize( 2 );
				observer.clear();
				assertEquals( 2, session.createMutationQuery( hql )
						.setParameter( "first", prefix + "1" )
						.setParameter( "second", prefix + "2" )
						.executeUpdate() );
				observer.assertQueries().noneMatch( sql -> sql.toLowerCase( Locale.ROOT ).contains( "insert into hte_" ) );
			} );
		}
		final var entities = scope.fromSession( session ->
				session.createQuery( "from IdentityEntity order by name", IdentityEntity.class ).list() );
		assertThat( entities ).extracting( entity -> entity.name ).containsExactly( "a1", "a2", "b1", "b2" );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			for ( var entity : entities ) {
				final var history = log.getHistory( IdentityEntity.class, entity.id );
				assertThat( history ).singleElement().satisfies( entry -> {
					assertEquals( ModificationType.ADD, entry.modificationType() );
					assertEquals( entity.name, entry.entity().name );
				} );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void emptySourceDoesNotLogKeys(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery(
					"insert into IdentityEntity (name) select name from IdentityEntity"
			);
			assertEquals( 0, insert.executeUpdate() );
			observer.clear();
		} );
		observer.assertQueries().noneMatch( sql -> sql.toLowerCase( Locale.ROOT ).contains( "identityentity_aud" ) );
	}

	private static void insertCopies(SessionFactoryScope scope, Runnable checkStatements) {
		scope.inTransaction( session -> {
			for ( int i = 0; i < 10; i++ ) {
				final var entity = new IdentityEntity();
				entity.name = "original";
				session.persist( entity );
			}
		} );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( 4 );
			observer.clear();
			final var insert = session.createMutationQuery(
					"insert into IdentityEntity (name) select 'copy' from IdentityEntity"
			);
			assertEquals( 10, insert.executeUpdate() );
			checkStatements.run();
		} );
		final var ids = scope.fromSession( session -> session
				.createSelectionQuery( "select id from IdentityEntity where name = 'copy'", Long.class )
				.getResultList() );
		assertEquals( 10, ids.size() );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			for ( var id : ids ) {
				final var history = log.getHistory( IdentityEntity.class, id );
				assertEquals( 1, history.size() );
				assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
				assertEquals( "copy", history.get( 0 ).entity().name );
			}
		}
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void testPersistUpdateDelete(SessionFactoryScope scope) {
		final var entity = new IdentityEntity();
		entity.name = "original";
		scope.getSessionFactory().inTransaction( session -> session.persist( entity ) );
		assertNotNull( entity.id );
		scope.getSessionFactory().inTransaction(
				session -> session.find( IdentityEntity.class, entity.id ).name = "updated"
		);
		scope.getSessionFactory().inTransaction(
				session -> session.remove( session.find( IdentityEntity.class, entity.id ) )
		);

		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var changesets = auditLog.getChangesets( IdentityEntity.class, entity.id );
			assertEquals( 3, changesets.size() );
			assertEquals( "original", findAt( scope, changesets.get( 0 ), entity.id ).name );
			assertEquals( "updated", findAt( scope, changesets.get( 1 ), entity.id ).name );
			assertNull( findAt( scope, changesets.get( 2 ), entity.id ) );
			assertEquals(
					List.of( ModificationType.ADD, ModificationType.MOD, ModificationType.DEL ),
					auditLog.getHistory( IdentityEntity.class, entity.id ).stream()
							.map( AuditEntry::modificationType )
							.toList()
			);
		}
	}

	/**
	 * An insert and an update of the same entity in one transaction
	 * are merged into a single {@code ADD} row with the final state.
	 */
	@Test
	void testAddModMerge(SessionFactoryScope scope) {
		final var entity = new IdentityEntity();
		entity.name = "before";
		scope.getSessionFactory().inTransaction( session -> {
			session.persist( entity );
			session.flush();
			entity.name = "after";
		} );

		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var history = auditLog.getHistory( IdentityEntity.class, entity.id );
			assertEquals( 1, history.size() );
			assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
			assertEquals( "after", history.get( 0 ).entity().name );
		}
	}

	/**
	 * An insert and a delete of the same entity in one transaction
	 * cancel out, leaving no audit row.
	 */
	@Test
	void testAddDeleteCancellation(SessionFactoryScope scope) {
		final var entity = new IdentityEntity();
		entity.name = "ephemeral";
		scope.getSessionFactory().inTransaction( session -> {
			session.persist( entity );
			session.flush();
			session.remove( entity );
		} );

		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( 0, auditLog.getChangesets( IdentityEntity.class, entity.id ).size() );
		}
	}

	private static IdentityEntity findAt(SessionFactoryScope scope, Object changeset, Long id) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).open()) {
			return session.find( IdentityEntity.class, id );
		}
	}
}
