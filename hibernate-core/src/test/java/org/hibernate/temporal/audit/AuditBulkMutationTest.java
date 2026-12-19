package org.hibernate.temporal.audit;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.SecondaryTable;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditEntry;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.ModificationType;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hibernate.audit.ModificationType.ADD;
import static org.hibernate.audit.ModificationType.DEL;
import static org.hibernate.audit.ModificationType.MOD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/// Audit logging of HQL update and delete statements.
@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditBulkMutationTest.Thing.class,
		AuditBulkMutationTest.Base.class,
		AuditBulkMutationTest.Sub.class,
		AuditBulkMutationTest.Shape.class,
		AuditBulkMutationTest.Circle.class,
		AuditBulkMutationTest.Located.class
})
class AuditBulkMutationTest {

	@Audited
	@Entity(name = "Thing")
	static class Thing {
		@Id
		long id;
		String name;
		@Audited.Excluded
		String note;

		Thing() {
		}

		Thing(long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Audited
	@Entity(name = "Base")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Base {
		@Id
		long id;
		String name;
	}

	@Entity(name = "Sub")
	static class Sub extends Base {
		String extra;
	}

	@Audited
	@Entity(name = "Shape")
	static class Shape {
		@Id
		long id;
		String name;
	}

	@Entity(name = "Circle")
	static class Circle extends Shape {
		int radius;
	}

	@Audited
	@Entity(name = "Located")
	@SecondaryTable(name = "Location")
	static class Located {
		@Id
		long id;
		String name;
		@Column(table = "Location")
		String city;
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	private static void createThings(SessionFactoryScope scope, long... ids) {
		scope.inTransaction( session -> {
			for ( long id : ids ) {
				session.persist( new Thing( id, "a" ) );
			}
		} );
	}

	private static <T> List<AuditEntry<T>> history(SessionFactoryScope scope, Class<T> type, long id) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			return auditLog.getHistory( type, id );
		}
	}

	private static List<ModificationType> types(List<? extends AuditEntry<?>> history) {
		return history.stream().map( AuditEntry::modificationType ).toList();
	}

	private static List<String> thingNames(List<AuditEntry<Thing>> history) {
		return history.stream().map( entry -> entry.entity().name ).toList();
	}

	@Test
	void update(SessionFactoryScope scope) {
		createThings( scope, 1, 2 );
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "update Thing set name = 'b' where id = 1" ).executeUpdate() ) );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "b" ), thingNames( history ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 2 ) ) );
	}

	@Test
	void delete(SessionFactoryScope scope) {
		createThings( scope, 1, 2 );
		scope.inTransaction( session -> assertEquals( 1,
				session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate() ) );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, DEL ), types( history ) );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 2 ) ) );
	}

	@Test
	void statelessUpdate(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inStatelessTransaction( session -> session
				.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate() );
		assertEquals( List.of( "a", "b" ), thingNames( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	void excludedAttributeOnly(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Thing set note = 'n'" ).executeUpdate() );
		assertEquals( List.of( ADD ), types( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	void twoUpdatesInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
			session.createMutationQuery( "update Thing set name = 'c'" ).executeUpdate();
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "c" ), thingNames( history ) );
	}

	@Test
	void updateThenDeleteInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
			session.createMutationQuery( "delete from Thing" ).executeUpdate();
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, DEL ), types( history ) );
		assertEquals( List.of( "a", "a" ), thingNames( history ) );
	}

	@Test
	void persistThenUpdateInOneTransaction(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Thing( 1, "a" ) );
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD ), types( history ) );
		assertEquals( List.of( "b" ), thingNames( history ) );
	}

	@Test
	void persistThenDeleteInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 2 );
		scope.inTransaction( session -> {
			session.persist( new Thing( 1, "a" ) );
			session.createMutationQuery( "delete from Thing where id = 1" ).executeUpdate();
		} );
		assertEquals( List.of(), types( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	void sessionChangeThenDeleteInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.find( Thing.class, 1L ).name = "b";
			session.flush();
			session.createMutationQuery( "delete from Thing" ).executeUpdate();
		} );
		assertEquals( List.of( ADD, DEL ), types( history( scope, Thing.class, 1 ) ) );
	}

	@Test
	void deleteThenPersistInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "delete from Thing" ).executeUpdate();
			session.persist( new Thing( 1, "b" ) );
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "b" ), thingNames( history ) );
	}

	@Test
	void updateThenSessionChangeInOneTransaction(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate();
			session.find( Thing.class, 1L ).name = "c";
		} );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( List.of( "a", "c" ), thingNames( history ) );
	}

	@Test
	void joinedUpdateAndDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 3; id++ ) {
				final var sub = new Sub();
				sub.id = id;
				sub.name = "a";
				sub.extra = "x";
				session.persist( sub );
			}
			final var base = new Base();
			base.id = 4;
			base.name = "a";
			session.persist( base );
		} );
		scope.inTransaction( session -> {
			session.createMutationQuery( "update Sub set extra = 'y' where id = 1" ).executeUpdate();
			session.createMutationQuery( "update Base set name = 'b' where id in (2, 4)" ).executeUpdate();
			session.createMutationQuery( "delete from Base where id = 3" ).executeUpdate();
		} );
		final var history1 = history( scope, Base.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history1 ) );
		assertEquals( "y", ( (Sub) history1.get( 1 ).entity() ).extra );
		final var history2 = history( scope, Base.class, 2 );
		assertEquals( List.of( ADD, MOD ), types( history2 ) );
		assertEquals( "b", history2.get( 1 ).entity().name );
		assertEquals( "x", ( (Sub) history2.get( 1 ).entity() ).extra );
		assertEquals( List.of( ADD, DEL ), types( history( scope, Base.class, 3 ) ) );
		final var history4 = history( scope, Base.class, 4 );
		assertEquals( List.of( ADD, MOD ), types( history4 ) );
		assertEquals( "b", history4.get( 1 ).entity().name );
	}

	@Test
	void singleTableSubclassUpdate(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var circle = new Circle();
			circle.id = 1;
			circle.name = "a";
			circle.radius = 1;
			session.persist( circle );
			final var shape = new Shape();
			shape.id = 2;
			shape.name = "a";
			session.persist( shape );
		} );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Circle set radius = 2" ).executeUpdate() );
		final var history = history( scope, Shape.class, 1 );
		assertEquals( List.of( ADD, MOD ), types( history ) );
		assertEquals( 2, ( (Circle) history.get( 1 ).entity() ).radius );
		assertEquals( List.of( ADD ), types( history( scope, Shape.class, 2 ) ) );
	}

	@Test
	void historyAcrossBulkChangesets(SessionFactoryScope scope) {
		createThings( scope, 1 );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Thing set name = 'b'" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Thing set name = 'c'" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "delete from Thing" ).executeUpdate() );
		final var history = history( scope, Thing.class, 1 );
		assertEquals( List.of( ADD, MOD, MOD, DEL ), types( history ) );
		assertEquals( List.of( "a", "b", "c", "c" ), thingNames( history ) );
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( "b", auditLog.find( Thing.class, 1L, history.get( 1 ).changeset() ).name );
			assertEquals( "c", auditLog.find( Thing.class, 1L, history.get( 2 ).changeset() ).name );
		}
	}

	@Test
	void secondaryTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var withCity = new Located();
			withCity.id = 1;
			withCity.name = "a";
			withCity.city = "Paris";
			session.persist( withCity );
			final var withoutCity = new Located();
			withoutCity.id = 2;
			withoutCity.name = "a";
			session.persist( withoutCity );
		} );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Located set name = 'b'" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "update Located set city = 'Rome' where id = 2" ).executeUpdate() );
		scope.inTransaction( session -> session
				.createMutationQuery( "delete from Located where id = 1" ).executeUpdate() );
		final var history1 = history( scope, Located.class, 1 );
		assertEquals( List.of( ADD, MOD, DEL ), types( history1 ) );
		assertEquals( "b", history1.get( 1 ).entity().name );
		assertEquals( "Paris", history1.get( 1 ).entity().city );
		final var history2 = history( scope, Located.class, 2 );
		assertEquals( List.of( ADD, MOD, MOD ), types( history2 ) );
		assertEquals( "b", history2.get( 1 ).entity().name );
		assertNull( history2.get( 1 ).entity().city );
		assertEquals( "Rome", history2.get( 2 ).entity().city );
	}
}
