package org.hibernate.temporal;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;

import org.hibernate.annotations.Temporal;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.hibernate.cfg.StateManagementSettings.USE_SERVER_TRANSACTION_TIMESTAMPS;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;
import static org.hibernate.testing.orm.junit.DialectContext.awaitServerTimestampTick;
import static org.hibernate.testing.orm.junit.DialectContext.awaitTimestampTick;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/// HQL update and delete statements maintain the history of temporal entities.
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

	@Test
	void update(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "update Thing set name = 'z' where id = 1" ).executeUpdate() ) );
		assertEquals( "z", currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", currentName( scope, 2 ) );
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
	void delete(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate() ) );
		assertNull( currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
		assertEquals( "b", currentName( scope, 2 ) );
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
	void updateThenSessionUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'y' where id = 1" ).executeUpdate();
			session.find( Thing.class, 1 ).name = "z";
		} );
		assertEquals( "z", currentName( scope, 1 ) );
		assertEquals( "a", nameBefore( scope, 1 ) );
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
	void updateExcludedAttribute(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery( "update Thing set note = 'm' where id = 1" )
				.executeUpdate() );
		scope.inTransaction( session -> assertEquals( "m", session.find( Thing.class, 1 ).note ) );
		// the current revision was updated in place
		try ( var session = scope.getSessionFactory().withOptions().asOf( before ).open() ) {
			assertEquals( "a", session.find( Thing.class, 1 ).name );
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
