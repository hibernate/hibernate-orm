package org.hibernate.temporal.audit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DialectContext;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Historical reads use the requested instant even when the database timestamps changesets.
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditServerTimestampTest.Parent.class,
		AuditServerTimestampTest.Child.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.USE_SERVER_TRANSACTION_TIMESTAMPS, value = "true"))
class AuditServerTimestampTest {
	private Instant beforeUpdate;
	private Instant beforeRemoval;

	@BeforeClassTemplate
	void initData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new Parent();
			parent.name = "original";
			final var child = new Child();
			child.parent = parent;
			session.persist( parent );
			session.persist( child );
		} );
		beforeUpdate = DialectContext.awaitServerTimestampTick( scope );
		scope.inTransaction( session -> session.find( Parent.class, 1 ).name = "updated" );
		beforeRemoval = DialectContext.awaitServerTimestampTick( scope );
		scope.inTransaction( session -> session.remove( session.find( Child.class, 1 ) ) );
	}

	@AfterClassTemplate
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testSessionAtChangeset(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		try (var session = factory.withOptions().atChangeset( beforeUpdate ).openSession()) {
			assertEquals( "original", session.find( Parent.class, 1 ).name );
		}
		try (var session = factory.withOptions().atChangeset( beforeRemoval ).openSession()) {
			assertEquals( "updated", session.find( Parent.class, 1 ).name );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void testSessionAsOf(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		try (var session = factory.withOptions().asOf( beforeUpdate ).openSession()) {
			assertEquals( "original", session.find( Child.class, 1 ).parent.name );
			assertEquals( 1, session.find( Parent.class, 1 ).children.size() );
		}
		try (var session = factory.withOptions().asOf( beforeRemoval ).openSession()) {
			assertEquals( "updated", session.find( Child.class, 1 ).parent.name );
			assertEquals( 1, session.find( Parent.class, 1 ).children.size() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void testAuditLogFind(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertEquals( "original", auditLog.find( Child.class, 1, (Object) beforeUpdate ).parent.name );
			assertEquals( "updated", auditLog.find( Child.class, 1, (Object) beforeRemoval ).parent.name );
			assertEquals( 1, auditLog.find( Parent.class, 1, (Object) beforeRemoval ).children.size() );
		}
	}

	@Audited
	@Entity(name = "ServerTimestampParent")
	static class Parent {
		@Id
		int id = 1;
		String name;
		@OneToMany(mappedBy = "parent")
		List<Child> children = new ArrayList<>();
	}

	@Audited
	@Entity(name = "ServerTimestampChild")
	static class Child {
		@Id
		int id = 1;
		@ManyToOne
		Parent parent;
	}
}
