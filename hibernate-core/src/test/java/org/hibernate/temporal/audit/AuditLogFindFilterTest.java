package org.hibernate.temporal.audit;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.TenantId;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/// A filter which hides an entity applies whether or not deletions are requested.
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditLogFindFilterTest.Document.class,
		AuditLogFindFilterTest.Note.class
})
@ServiceRegistry(settings = {
		@Setting(name = CHANGESET_ID_SUPPLIER,
				value = "org.hibernate.temporal.audit.AuditLogFindFilterTest$ChangesetIds"),
		@Setting(name = MULTI_TENANT_RLS_ENABLED, value = "false")
})
class AuditLogFindFilterTest {
	public static class ChangesetIds implements ChangesetIdentifierSupplier<Integer> {
		private int changeset;

		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++changeset;
		}
	}

	private static SessionImplementor openSession(SessionFactoryScope scope, String tenant) {
		return scope.getSessionFactory().withOptions().tenantIdentifier( (Object) tenant ).openSession();
	}

	@BeforeClassTemplate
	void createHistory(SessionFactoryScope scope) {
		try (var session = openSession( scope, "mine" )) {
			// Create everything at changeset 1.
			scope.inTransaction( session, s -> {
				s.persist( new Document( 1, "live" ) );
				s.persist( new Document( 2, "deleted" ) );
				s.persist( new Note( 1, "hidden" ) );
				s.persist( new Note( 2, "hidden" ) );
				s.persist( new Note( 3, "shown" ) );
			} );
			// Delete one document, one hidden note, and the visible note at 2.
			scope.inTransaction( session, s -> {
				s.remove( s.find( Document.class, 2 ) );
				s.remove( s.find( Note.class, 3 ) );
				s.disableFilter( "shownNotes" );
				s.remove( s.find( Note.class, 2 ) );
			} );
		}
	}

	@AfterClassTemplate
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testTenant(SessionFactoryScope scope) {
		try (var session = openSession( scope, "mine" );
				var log = AuditLogFactory.create( session )) {
			assertEquals( "live", log.find( Document.class, 1, 2, true ).title );
			assertNull( log.find( Document.class, 2, 2 ) );
			assertEquals( "deleted", log.find( Document.class, 2, 2, true ).title );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testOtherTenant(SessionFactoryScope scope) {
		try (var session = openSession( scope, "yours" );
				var log = AuditLogFactory.create( session )) {
			for ( int id = 1; id <= 2; id++ ) {
				for ( int changeset = 1; changeset <= 2; changeset++ ) {
					assertNull( log.find( Document.class, id, changeset ) );
					assertNull( log.find( Document.class, id, changeset, true ) );
				}
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testAutoEnabledFilter(SessionFactoryScope scope) {
		try (var session = openSession( scope, "mine" );
				var log = AuditLogFactory.create( session )) {
			for ( int id = 1; id <= 2; id++ ) {
				assertNull( log.find( Note.class, id, 2 ) );
				assertNull( log.find( Note.class, id, 2, true ) );
			}
			assertNull( log.find( Note.class, 3, 2 ) );
			assertNotNull( log.find( Note.class, 3, 2, true ) );
		}
	}

	@Audited
	@Entity(name = "FilteredDocument")
	@Table(name = "filtered_documents")
	static class Document {
		@Id
		int id;
		@TenantId
		String tenant;
		String title;

		Document() {
		}

		Document(int id, String title) {
			this.id = id;
			this.title = title;
		}
	}

	@Audited
	@Entity(name = "FilteredNote")
	@Table(name = "filtered_notes")
	@FilterDef(name = "shownNotes", autoEnabled = true, applyToLoadByKey = true)
	@Filter(name = "shownNotes", condition = "title <> 'hidden'")
	static class Note {
		@Id
		int id;
		String title;

		Note() {
		}

		Note(int id, String title) {
			this.id = id;
			this.title = title;
		}
	}
}
