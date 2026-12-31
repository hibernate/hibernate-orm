package org.hibernate.temporal.audit;

import java.util.Arrays;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.OneToOne;

import org.hibernate.Session;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.audit.AuditLog;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;

import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.junit.jupiter.api.Assertions.assertEquals;

@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditInverseJoinTableRestrictionTest.Desk.class,
		AuditInverseJoinTableRestrictionTest.BigDesk.class,
		AuditInverseJoinTableRestrictionTest.Clerk.class
})
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
@ServiceRegistry(settings = @Setting(name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.TemporalInsertUpdateOrderingTest$Changesets"))
class AuditInverseJoinTableRestrictionTest {

	@BeforeClassTemplate
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 3; id++ ) {
				final var desk = id == 2 ? new Desk() : new BigDesk();
				desk.id = id;
				session.persist( desk );
				if ( id < 3 ) {
					final var clerk = new Clerk();
					clerk.id = 10 + id;
					clerk.desk = desk;
					session.persist( clerk );
				}
			}
		} );
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseKeyIgnoresLoadByKeyFilter(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			session.enableFilter( "visibleClerks" );
			assertEquals( List.of( 1, 2, 3 ), desksWithoutVisibleClerk( session ) );
			assertInverseKey( session, 1, 11 );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inverseKeyIgnoresSqlRestriction(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			assertEquals( List.of( 2, 3 ), desksWithoutVisibleClerk( session ) );
			assertInverseKey( session, 2, 12 );
			assertEquals(
					Arrays.asList( 12, null ),
					session.createSelectionQuery(
							"select fk(d.clerk) from Desk d left join d.clerk c where c.id is null order by d.id",
							Integer.class
					).getResultList()
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void inheritedInverseKey(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			assertEquals(
					List.of( 1 ),
					session.createSelectionQuery( "select d.id from BigDesk d where fk(d.clerk) = 11", Integer.class )
							.getResultList()
			);
			assertEquals(
					List.of( 3 ),
					session.createSelectionQuery( "select d.id from BigDesk d where fk(d.clerk) is null", Integer.class )
							.getResultList()
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void groupByInverseKey(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			assertEquals(
					List.of( 1, 2, 3 ),
					session.createSelectionQuery(
							"select min(d.id) from Desk d group by fk(d.clerk) order by min(d.id)",
							Integer.class
					).getResultList()
			);
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21532")
	void orderByDistinctInverseKey(SessionFactoryScope scope) {
		try ( var session = allChangesets( scope ) ) {
			assertEquals(
					List.of( 0, 11, 12 ),
					session.createSelectionQuery(
							"""
							select distinct coalesce(fk(d.clerk), 0)
							from Desk d
							order by coalesce(fk(d.clerk), 0)
							""",
							Integer.class
					).getResultList()
			);
		}
	}

	private static Session allChangesets(SessionFactoryScope scope) {
		return scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession();
	}

	private static List<Integer> desksWithoutVisibleClerk(Session session) {
		return session.createSelectionQuery( "select d.id from Desk d where d.clerk is null order by d.id", Integer.class )
				.getResultList();
	}

	private static void assertInverseKey(Session session, int desk, int clerk) {
		assertEquals(
				Arrays.asList( 11, 12, null ),
				session.createSelectionQuery( "select fk(d.clerk) from Desk d order by d.id", Integer.class )
						.getResultList()
		);
		assertEquals(
				List.of( desk ),
				session.createSelectionQuery( "select d.id from Desk d where fk(d.clerk) = :id", Integer.class )
						.setParameter( "id", clerk )
						.getResultList()
		);
		assertEquals(
				List.of( 3 ),
				session.createSelectionQuery( "select d.id from Desk d where fk(d.clerk) is null", Integer.class )
						.getResultList()
		);
	}

	@Entity(name = "Desk")
	@Audited
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Desk {
		@Id int id;
		@OneToOne(mappedBy = "desk")
		Clerk clerk;
	}

	@Entity(name = "BigDesk")
	@Audited
	static class BigDesk extends Desk {
		int width;
	}

	@Entity(name = "Clerk")
	@Audited
	@FilterDef(name = "visibleClerks", applyToLoadByKey = true)
	@Filter(name = "visibleClerks", condition = "id <> 11")
	@SQLRestriction("id <> 12")
	static class Clerk {
		@Id int id;
		@OneToOne
		@JoinTable(name = "desk_clerk",
				joinColumns = @JoinColumn(name = "clerk_id"),
				inverseJoinColumns = @JoinColumn(name = "desk_id"))
		Desk desk;
	}
}
