package org.hibernate.temporal.audit;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.audit.AuditLog;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.FetchType.LAZY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;

@AuditedTest
@DomainModel(annotatedClasses = { AuditFetchProfilePaginationTest.Parent.class, AuditFetchProfilePaginationTest.Owner.class })
@SessionFactory
@ServiceRegistry(settings = @Setting(name = CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.AuditFetchProfilePaginationTest$ChangesetSupplier"))
@JiraKey("HHH-21314")
class AuditFetchProfilePaginationTest {
	public static class ChangesetSupplier implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return 1;
		}
	}

	@BeforeClassTemplate
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 2; id++ ) {
				var parent = new Parent();
				parent.id = id;
				parent.tags.addAll( Set.of( "one", "two", "three" ) );
				session.persist( parent );
				var owner = new Owner();
				owner.id = id;
				owner.parent = parent;
				session.persist( owner );
			}
		} );
	}

	@AfterAll
	void clean(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void testExcludedCollectionDoesNotSuppressPagination(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( 1 ).openSession() ) {
			session.enableFetchProfile( "tags" );
			var rows = session.createQuery( "from Parent p order by p.id", Parent.class )
					.setMaxResults( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 ).id ).isEqualTo( 1 );
		}
	}

	@Test
	void testCurrentAssociationStillFetchesExcludedCollection(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession() ) {
			session.enableFetchProfile( "tags" );
			var rows = session.createQuery( "from Owner o order by o.id", Owner.class )
					.setMaxResults( 1 ).getResultList();
			assertThat( rows ).hasSize( 1 );
			assertThat( rows.get( 0 ).parent.tags ).containsExactlyInAnyOrder( "one", "two", "three" );
		}
	}

	@Entity(name = "Parent")
	@Audited
	@FetchProfile(name = "tags")
	static class Parent {
		@Id
		int id;

		@ElementCollection
		@Audited.Excluded
		@FetchProfileOverride(profile = "tags")
		Set<String> tags = new HashSet<>();
	}

	@Entity(name = "Owner")
	static class Owner {
		@Id
		int id;

		@ManyToOne(fetch = LAZY)
		@FetchProfileOverride(profile = "tags")
		Parent parent;
	}
}
