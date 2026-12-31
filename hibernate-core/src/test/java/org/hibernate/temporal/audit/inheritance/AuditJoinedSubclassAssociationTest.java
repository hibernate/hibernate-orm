package org.hibernate.temporal.audit.inheritance;

import java.util.Arrays;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;

import org.hibernate.Session;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLog;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditJoinedSubclassAssociationTest.Person.class,
		AuditJoinedSubclassAssociationTest.Clerk.class,
		AuditJoinedSubclassAssociationTest.Desk.class,
		AuditJoinedSubclassAssociationTest.Assignment.class
})
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
@ServiceRegistry(settings = @Setting(name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.TemporalInsertUpdateOrderingTest$Changesets"))
class AuditJoinedSubclassAssociationTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var desk = new Desk();
			desk.id = 1;
			desk.name = "occupied";
			session.persist( desk );
			final var clerk = new Clerk();
			clerk.id = 11;
			clerk.desk = desk;
			session.persist( clerk );
			final var assignment = new Assignment();
			assignment.id = 21;
			assignment.clerk = clerk;
			session.persist( assignment );
		} );
		scope.inTransaction( session -> {
			session.remove( session.find( Assignment.class, 21 ) );
			final var clerk = session.find( Clerk.class, 11 );
			clerk.desk.name = "vacant";
			clerk.desk.clerk = null;
			session.remove( clerk );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void inverseJoin(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			assertEquals(
					Arrays.asList( 11, null ),
					session.createSelectionQuery(
							"select c.id from Desk d left join d.clerk c order by changesetId(d)",
							Integer.class
					).getResultList()
			);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "d.clerk is null", "fk(d.clerk) is null" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void vacantDesk(String predicate, SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			assertEquals(
					List.of( "vacant" ),
					session.createSelectionQuery( "select d.name from Desk d where " + predicate, String.class )
							.getResultList()
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void inverseFetch(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			final var desks = session.createSelectionQuery(
					"from Desk d left join fetch d.clerk order by changesetId(d)",
					Desk.class
			).getResultList();
			assertEquals( 2, desks.size() );
			assertEquals( 11, desks.get( 0 ).clerk.id );
			assertNull( desks.get( 1 ).clerk );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void manyToOne(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			// The deletion row still records the key, but the target no longer exists.
			assertEquals(
					Arrays.asList( 11, null ),
					session.createSelectionQuery(
							"""
							select c.id from Assignment a left join a.clerk c
							where fk(a.clerk) = 11 order by changesetId(a)
							""",
							Integer.class
					).getResultList()
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void rootIncludesDeletion(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			assertEquals(
					List.of( 11, 11 ),
					session.createSelectionQuery( "select c.id from Clerk c", Integer.class ).getResultList()
			);
		}
	}

	private static Session allChangesets(SessionFactoryScope scope) {
		return scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession();
	}

	@Entity(name = "Person")
	@Audited
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Person {
		@Id int id;
		String name;
	}

	@Entity(name = "Clerk")
	@Audited
	static class Clerk extends Person {
		int grade;
		@OneToOne
		@JoinTable(name = "desk_clerk",
				joinColumns = @JoinColumn(name = "clerk_id"),
				inverseJoinColumns = @JoinColumn(name = "desk_id"))
		Desk desk;
	}

	@Entity(name = "Desk")
	@Audited
	static class Desk {
		@Id int id;
		String name;
		@OneToOne(mappedBy = "desk")
		Clerk clerk;
	}

	@Entity(name = "Assignment")
	@Audited
	static class Assignment {
		@Id int id;
		@ManyToOne
		Clerk clerk;
	}
}
