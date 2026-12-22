package org.hibernate.temporal;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.Version;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.Temporal;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.hibernate.cfg.StateManagementSettings.USE_SERVER_TRANSACTION_TIMESTAMPS;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;
import static org.hibernate.testing.orm.junit.DialectContext.awaitServerTimestampTick;
import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// HQL mutation statements maintain the history of temporal entities.
/// The tests run once for each temporal table strategy.
@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
@SkipForDialect(dialectClass = MariaDBDialect.class, majorVersion = 10, minorVersion = 11, versionMatchMode = VersionMatchMode.OLDER, reason = "See https://jira.mariadb.org/browse/MDEV-39230")
abstract class AbstractTemporalBulkMutationTest {
	private Instant before;

	@BeforeEach
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 1, "a", "n" ) );
			session.persist( new Thing( 2, "b", "n" ) );
			final var holder = new Holder( 1 );
			holder.tags.add( "x" );
			holder.tags.add( "y" );
			session.persist( holder );
			session.persist( new Dog( 1, "rex" ) );
		} );
		final var settings = scope.getSessionFactory().getProperties();
		if ( getBoolean( USE_SERVER_TRANSACTION_TIMESTAMPS, settings ) ) {
			// the row timestamps come from the database clock
			before = awaitServerTimestampTick( scope );
			awaitServerTimestampTick( scope );
		}
		else {
			awaitTimestampTick();
			before = Instant.now();
			awaitTimestampTick();
		}
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Temporal
	@Entity(name = "TemporalBook")
	static class Book {
		@Id
		@Column(name = "code")
		@ColumnTransformer(read = "code - 10", write = "? + 10")
		int id;
		String name;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void transformedIdentifier(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "insert into TemporalBook (id,name) values (1,'first'), (3,'third')" )
					.executeUpdate();
			session.find( Book.class, 1 ).name = "edited";
			session.find( Book.class, 3 ).name = "revised";
			final var book = new Book();
			book.id = 2;
			book.name = "second";
			session.persist( book );
		} );
		final var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Book.class );
		final var table = persister.getTemporalMapping().getTableName();
		scope.inSession( session -> {
			assertEquals( List.of( 11, 12, 13 ), session.createNativeQuery(
					"select code from " + table + " order by code",
					Integer.class
			).list() );
			assertEquals( List.of( "edited", "second", "revised" ), session.createNativeQuery(
					"select name from " + table + " order by code",
					String.class
			).list() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void insertValuesThenSessionUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery( "insert into Thing (id, name) values (3, 'c')" );
			assertEquals( 1, insert.executeUpdate() );
			session.find( Thing.class, 3 ).name = "final";
		} );
		assertEquals( "final", currentName( scope, 3 ) );
		assertNull( nameBefore( scope, 3 ) );
		assertEquals( List.of( "final" ), insertedNames( scope ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void insertVersionedSubclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery( "insert into Dog (id, name) values (2, 'a'), (3, 'b')" );
			assertEquals( 2, insert.executeUpdate() );
		} );
		scope.inSession( session -> {
			assertEquals( 0, session.find( Dog.class, 2 ).version );
			assertEquals( "b", session.find( Dog.class, 3 ).name );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void insertWithConflict(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery(
					"insert into Thing (id, name) values (1, 'changed') on conflict(id) do update set name = excluded.name"
			);
			observer.clear();
			assertThrows( IllegalArgumentException.class, insert::executeUpdate );
			observer.assertQueries().isEmpty();
		} );
		assertEquals( "a", currentName( scope, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void insertSelect(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery( "insert into Thing (id, name) select id + 2, name from Thing" );
			assertEquals( 2, insert.executeUpdate() );
			observer.clear();
		} );
		observer.assertQueries().noneMatch( sql -> sql.startsWith( "update " ) );
		assertEquals( List.of( "a", "b" ), insertedNames( scope ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void insertAndSessionUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "insert into Thing (id, name) values (3, 'c')" ).executeUpdate();
			session.find( Thing.class, 1 ).name = "changed";
		} );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( List.of( "changed", "b", "c" ), openRevisionNames( scope ) );
	}

	private List<String> insertedNames(SessionFactoryScope scope) {
		final var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Thing.class );
		final var table = persister.getTemporalMapping().getTableName();
		return scope.fromSession( session -> session.createNativeQuery(
				"select name from " + table + " where id > 2 and effective is not null order by id",
				String.class
		).getResultList() );
	}

	@Test
	void update(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "update Thing set name = 'z' where id = 1" ).executeUpdate() ) );
		assertEquals( "z", currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", currentName( scope, 2 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateAfterRollback(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		scope.inSession( outer -> outer.doWork( connection -> {
			final var builder = factory.withOptions().connection( connection );
			try ( var session = builder.openSession() ) {
				final var tx = session.beginTransaction();
				try {
					final var delete = session.createMutationQuery( "delete from Thing where id = 1" );
					assertEquals( 1, delete.executeUpdate() );
				}
				finally {
					tx.rollback();
				}
			}
			try ( var session = builder.openSession() ) {
				session.inTransaction( tx -> {
					final var update = session.createMutationQuery( "update Thing set name = 'z' where id = 2" );
					assertEquals( 1, update.executeUpdate() );
				} );
			}
		} ) );

		assertEquals( "a", currentName( scope, 1 ) );
		assertEquals( "z", currentName( scope, 2 ) );
		final var persister = factory.getMappingMetamodel().getEntityDescriptor( Thing.class );
		final var table = persister.getTemporalMapping().getTableName();
		final var revisions = scope.fromSession( session -> session.createNativeQuery(
				"select name from " + table + " order by id, effective",
				String.class
		).getResultList() );
		assertEquals( List.of( "a", "b", "z" ), revisions );
	}

	@Test
	void updateAll(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 2,
				session.createMutationQuery( "update Thing set name = name || '!'" ).executeUpdate() ) );
		assertEquals( "a!", currentName( scope, 1 ) );
		assertEquals( "b!", currentName( scope, 2 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", nameBefore( scope, 2 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void delete(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			assertEquals( 1, session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate() );
			observer.clear();
		} );
		observer.assertQueries().noneMatch( sql -> sql.startsWith( "insert " ) );
		assertNull( currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", currentName( scope, 2 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void deleteAndUpdateInOneTransaction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate();
			session.find( Thing.class, 2 ).name = "changed";
		} );
		assertNull( currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", nameBefore( scope, 2 ) );
		assertEquals( List.of( "changed" ), openRevisionNames( scope ) );
	}

	private static List<String> openRevisionNames(SessionFactoryScope scope) {
		final var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Thing.class );
		final var table = persister.getTemporalMapping().getTableName();
		return scope.fromSession( session -> session.createNativeQuery(
				"select name from " + table + " where superseded is null order by id",
				String.class
		).getResultList() );
	}

	@Test
	void updateTwice(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'y' where id = 1" ).executeUpdate();
			session.createMutationQuery( "update Thing set name = 'z' where id = 1" ).executeUpdate();
		} );
		assertEquals( "z", currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
	}

	@Test
	void updateThenDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'z' where id = 1" ).executeUpdate();
			session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate();
		} );
		assertNull( currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
	}

	@Test
	void persistThenUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 3, "c", "n" ) );
			session.flush();
			session.createMutationQuery( "update Thing set name = 'z' where id = 3" ).executeUpdate();
		} );
		assertEquals( "z", currentName( scope, 3 ) );
		assertNull( nameBefore( scope, 3 ) );
	}

	@Test
	void persistThenDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 3, "c", "n" ) );
			session.flush();
			session.createMutationQuery( "delete from Thing where id = 3" ).executeUpdate();
		} );
		assertNull( currentName( scope, 3 ) );
		assertNull( nameBefore( scope, 3 ) );
	}

	@Test
	void sessionUpdateThenUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.find( Thing.class, 1 ).name = "y";
			session.flush();
			session.createMutationQuery( "update Thing set name = 'z' where id = 1" ).executeUpdate();
		} );
		assertEquals( "z", currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void updateThenSessionUpdate(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'x' where id = 1" ).executeUpdate();
			final var thing = session.find( Thing.class, 1 );
			thing.name = "y";
			session.flush();

			// The first flush already established that this revision belongs to this transaction.
			observer.clear();
			thing.name = "z";
			session.flush();
			observer.assertQueries().singleElement().asString().containsIgnoringCase( "update " );
		} );
		assertEquals( "z", currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateThenManagedUpdatesAndDeletes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 3, "c", "n" ) );
			session.persist( new Thing( 4, "d", "n" ) );
		} );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'bulk' where id in (1, 3)" ).executeUpdate();
			final var things = session.createQuery( "from Thing order by id", Thing.class ).list();
			things.get( 0 ).name = "first";
			things.get( 1 ).name = "second";
			session.remove( things.get( 2 ) );
			session.remove( things.get( 3 ) );

			// Check open revisions together, including rows the bulk update did not touch.
			observer.clear();
			session.flush();
			observer.assertQueries().filteredOn( sql -> sql.startsWith( "select " ) ).hasSizeLessThanOrEqualTo( 1 );
		} );
		assertEquals( List.of( "first", "second" ), openRevisionNames( scope ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", nameBefore( scope, 2 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateAfterCheckingAnotherRevision(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'x' where id = 1" ).executeUpdate();
			final var first = session.find( Thing.class, 1 );
			final var second = session.find( Thing.class, 2 );
			first.name = "first";
			session.flush();

			// The second entity had no revision in the current changeset at the first flush.
			session.createMutationQuery( "update Thing set name = 'y' where id = 2" ).executeUpdate();
			second.name = "second";
		} );
		assertEquals( List.of( "first", "second" ), openRevisionNames( scope ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", nameBefore( scope, 2 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateThenUpdateExcludedAttribute(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'x' where id = 1" ).executeUpdate();
			final var other = session.find( Thing.class, 2 );

			// An excluded attribute is always updated in place, regardless of the revision.
			observer.clear();
			other.note = "m";
			session.flush();
			observer.assertQueries().singleElement().asString().containsIgnoringCase( "update " );
		} );
		scope.inSession( session -> assertEquals( "m", session.find( Thing.class, 2 ).note ) );
	}

	@Test
	void updateThenSessionRemove(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'y' where id = 1" ).executeUpdate();
			session.remove( session.find( Thing.class, 1 ) );
		} );
		assertNull( currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
	}

	@Test
	void sessionRemoveThenPersistThenUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.remove( session.find( Thing.class, 1 ) );
			session.flush();
			session.persist( new Thing( 1, "c", "n" ) );
			session.flush();
			session.createMutationQuery( "update Thing set name = 'z' where id = 1" ).executeUpdate();
		} );
		assertEquals( "z", currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void updateExcludedAttribute(SessionFactoryScope scope) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set note = 'm' where id = 1" ).executeUpdate();
			observer.clear();
		} );
		observer.assertQueries().noneMatch( sql -> sql.startsWith( "insert " ) );
		final var options = scope.getSessionFactory().getSessionFactoryOptions();
		if ( options.getTemporalTableStrategy() == TemporalTableStrategy.HISTORY_TABLE ) {
			observer.assertQueries().filteredOn( sql -> sql.startsWith( "update " ) ).hasSize( 1 );
		}
		scope.inTransaction( session -> assertEquals( "m", session.find( Thing.class, 1 ).note ) );
		// the current revision was updated in place
		try ( var session = scope.getSessionFactory().withOptions().asOf( before ).open() ) {
			final var thing = session.find( Thing.class, 1 );
			assertEquals( "a", thing.name );
			assertEquals( "m", thing.note );
		}
	}

	@Test
	void deleteOwnerOfCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "delete from Holder" ).executeUpdate() ) );
		scope.inTransaction( session -> assertNull( session.find( Holder.class, 1 ) ) );
		try ( var session = scope.getSessionFactory().withOptions().asOf( before ).open() ) {
			assertEquals( Set.of( "x", "y" ), session.find( Holder.class, 1 ).tags );
		}
	}

	@Test
	void sessionUpdateOfCollectionThenDeleteOwner(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var holder = session.find( Holder.class, 1 );
			holder.tags.remove( "x" );
			holder.tags.add( "z" );
			session.flush();
			session.createMutationQuery( "delete from Holder" ).executeUpdate();
		} );
		scope.inTransaction( session -> assertNull( session.find( Holder.class, 1 ) ) );
		try ( var session = scope.getSessionFactory().withOptions().asOf( before ).open() ) {
			assertEquals( Set.of( "x", "y" ), session.find( Holder.class, 1 ).tags );
		}
	}

	@Test
	void updateSubclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "update Dog set name = 'max'" ).executeUpdate() ) );
		scope.inTransaction( session -> assertEquals( "max", session.find( Dog.class, 1 ).name ) );
		try ( var session = scope.getSessionFactory().withOptions().asOf( before ).open() ) {
			assertEquals( "rex", session.find( Dog.class, 1 ).name );
		}
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"update Animal set name = 'max' | 1",
			"update versioned Animal set name = 'max' | 1",
			"update Animal set name = 'max', version = version + 2 | 2"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateVersionedEntity(String hql, int version, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1, session.createMutationQuery( hql ).executeUpdate() ) );
		assertRevision( scope, "max", version );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21510")
	void bulkUpdateTwiceWithExplicitVersion(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		if ( factory.getSessionFactoryOptions().getTemporalTableStrategy() == TemporalTableStrategy.SINGLE_TABLE ) {
			assumeTrue(
					new DialectFeatureChecks.SupportsPrimaryKeyUpdate().apply( factory.getJdbcServices().getDialect() ),
					"The second update changes the version in the primary key of the current revision"
			);
		}
		scope.inTransaction( session -> {
			final var query = session.createMutationQuery(
					"update Animal set name = name || :suffix, version = version + 2 where id = :id"
			).setParameter( "id", 1 );
			assertEquals( 1, query.setParameter( "suffix", "a" ).executeUpdate() );
			assertEquals( 1, query.setParameter( "suffix", "b" ).executeUpdate() );
		} );
		assertRevision( scope, "rexab", 4 );
	}

	private void assertRevision(SessionFactoryScope scope, String name, int version) {
		scope.inSession( session -> {
			final var dog = session.find( Dog.class, 1 );
			assertEquals( name, dog.name );
			assertEquals( version, dog.version );
		} );
		try (var session = scope.getSessionFactory().withOptions().asOf( before ).open()) {
			final var original = session.find( Dog.class, 1 );
			assertEquals( "rex", original.name );
			assertEquals( 0, original.version );
		}
	}

	@Test
	void deleteSubclass(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "delete from Animal" ).executeUpdate() ) );
		scope.inTransaction( session -> assertNull( session.find( Dog.class, 1 ) ) );
		try ( var session = scope.getSessionFactory().withOptions().asOf( before ).open() ) {
			assertNotNull( session.find( Dog.class, 1 ) );
		}
	}

	private static String currentName(SessionFactoryScope scope, int id) {
		return scope.fromTransaction( session -> {
			final var thing = session.find( Thing.class, id );
			return thing == null ? null : thing.name;
		} );
	}

	private String nameBefore(SessionFactoryScope scope, int id) {
		try ( var session = scope.getSessionFactory().withOptions().asOf( before ).open() ) {
			final var thing = session.find( Thing.class, id );
			return thing == null ? null : thing.name;
		}
	}

	@Temporal
	@Entity(name = "Thing")
	static class Thing {
		@Id
		Integer id;
		String name;
		@Temporal.Excluded
		String note;

		Thing() {
		}

		Thing(Integer id, String name, String note) {
			this.id = id;
			this.name = name;
			this.note = note;
		}
	}

	@Temporal
	@Entity(name = "Holder")
	static class Holder {
		@Id
		Integer id;
		@Temporal
		@ElementCollection
		Set<String> tags = new HashSet<>();

		Holder() {
		}

		Holder(Integer id) {
			this.id = id;
		}
	}

	@Temporal
	@Entity(name = "Animal")
	@Inheritance(strategy = SINGLE_TABLE)
	static class Animal {
		@Id
		Integer id;
		@Version
		Integer version;
		String name;

		Animal() {
		}

		Animal(Integer id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Dog")
	@DiscriminatorValue("dog")
	static class Dog extends Animal {
		Dog() {
		}

		Dog(Integer id, String name) {
			super( id, name );
		}
	}
}
