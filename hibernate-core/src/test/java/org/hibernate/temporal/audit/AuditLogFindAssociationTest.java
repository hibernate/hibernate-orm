package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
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

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// An inverse association or its target can change without a new audit row for the owner.
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditLogFindAssociationTest.Owner.class,
		AuditLogFindAssociationTest.Child.class,
		AuditLogFindAssociationTest.Detail.class,
		AuditLogFindAssociationTest.Target.class
})
@ServiceRegistry(settings = @Setting(
		name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.AuditLogFindAssociationTest$TxIdSupplier"
))
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
class AuditLogFindAssociationTest {
	private static final int LAST_CHANGESET = 5;

	private static int currentTxId;

	public static class TxIdSupplier implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++currentTxId;
		}
	}

	@BeforeClassTemplate
	void initData(SessionFactoryScope scope) {
		currentTxId = 0;
		// Create both owners and their associations at changeset 1.
		scope.inTransaction( session -> {
			final var lazyTarget = new Target( 1, "lazy" );
			final var eagerTarget = new Target( 2, "eager" );
			final var element = new Target( 3, "element" );
			session.persist( lazyTarget );
			session.persist( eagerTarget );
			session.persist( element );
			for ( int id = 1; id <= 2; id++ ) {
				final var owner = new Owner();
				owner.id = id;
				owner.name = "owner" + id;
				owner.lazyTarget = lazyTarget;
				owner.eagerTarget = eagerTarget;
				owner.elements.add( element );
				session.persist( owner );
			}
			final var child = new Child();
			child.id = 1;
			child.name = "child";
			child.owner = session.find( Owner.class, 1 );
			child.eagerOwner = child.owner;
			session.persist( child );
			final var detail = new Detail();
			detail.id = 1;
			detail.name = "detail";
			detail.owner = child.owner;
			session.persist( detail );
		} );
		// Move the child and detail at 2 without modifying either owner.
		scope.inTransaction( session -> {
			final var owner = session.getReference( Owner.class, 2 );
			final var child = session.find( Child.class, 1 );
			child.owner = owner;
			child.eagerOwner = owner;
			session.find( Detail.class, 1 ).owner = owner;
		} );
		// Rename only the targets at 3.
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 3; id++ ) {
				session.find( Target.class, id ).name += " renamed";
			}
		} );
		// Delete the first owner at 4 and rename its target again at 5.
		scope.inTransaction( session -> session.remove( session.find( Owner.class, 1 ) ) );
		scope.inTransaction( session -> session.find( Target.class, 1 ).name = "lazy again" );
		assertEquals( LAST_CHANGESET, currentTxId );
	}

	@AfterClassTemplate
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testInverseCollections(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var from = auditLog.find( Owner.class, 1, 2 );
			assertTrue( Hibernate.isInitialized( from.eagerChildren ) );
			assertFalse( Hibernate.isInitialized( from.children ) );
			assertEquals( 0, from.eagerChildren.size() );
			assertEquals( 0, from.children.size() );
			assertNull( from.detail );

			final var to = auditLog.find( Owner.class, 2, 2, true );
			assertSame( to, auditLog.find( Owner.class, 2, 2 ) );
			assertEquals( 1, to.eagerChildren.size() );
			assertEquals( 1, to.children.size() );
			assertSame( to, to.children.get( 0 ).owner );
			assertNotNull( to.detail );
			assertSame( to, to.detail.owner );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testToOneTargets(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var owner = auditLog.find( Owner.class, 1, 3 );
			assertTrue( Hibernate.isInitialized( owner.eagerTarget ) );
			assertFalse( Hibernate.isInitialized( owner.lazyTarget ) );
			assertEquals( "eager renamed", owner.eagerTarget.name );
			assertEquals( "lazy renamed", owner.lazyTarget.getName() );
			assertEquals( "element renamed", owner.elements.iterator().next().name );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testAgreesWithSessionAtChangeset(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		try (var auditLog = AuditLogFactory.create( factory )) {
			// Find every snapshot before initializing any of their lazy associations.
			final var found = new ArrayList<Owner>();
			for ( int changeset = 1; changeset <= LAST_CHANGESET; changeset++ ) {
				for ( int id = 1; id <= 2; id++ ) {
					found.add( auditLog.find( Owner.class, id, changeset ) );
				}
			}
			final var snapshots = found.iterator();
			for ( int changeset = 1; changeset <= LAST_CHANGESET; changeset++ ) {
				try (var session = factory.withOptions().atChangeset( changeset ).openSession()) {
					for ( int id = 1; id <= 2; id++ ) {
						assertEquals(
								describe( session.find( Owner.class, id ) ),
								describe( snapshots.next() ),
								"owner " + id + " at changeset " + changeset
						);
					}
				}
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testSnapshotIdentity(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			// Moving the child did not add an audit row for the owner.
			assertEquals( List.of( 1, 4 ), auditLog.getChangesets( Owner.class, 1 ) );
			final var first = auditLog.find( Owner.class, 1, 1 );
			final var second = auditLog.find( Owner.class, 1, 2 );
			assertNotSame( first, second );
			assertSame( first, auditLog.find( Owner.class, 1, 1 ) );
			assertSame( second, auditLog.find( Owner.class, 1, 2 ) );
			assertSame( first, auditLog.getHistory( Owner.class, 1 ).get( 0 ).entity() );
			assertEquals( 1, first.children.size() );
			assertEquals( 0, second.children.size() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void testDeletedOwner(SessionFactoryScope scope) {
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertNull( log.find( Owner.class, 1, 0, true ) );
			assertNull( log.find( Owner.class, 1, 4 ) );
			final var deleted = log.find( Owner.class, 1, 5, true );
			assertNotNull( deleted );
			assertEquals( "owner1", deleted.name );
			assertEquals( "lazy renamed", deleted.lazyTarget.getName() );
			assertSame( deleted, log.find( Owner.class, 1, 4, true ) );
			assertNull( log.find( Owner.class, 1, 5 ) );
		}
	}

	private static String describe(Owner owner) {
		return owner == null ? null
				: owner.name
						+ " children " + owner.children.stream().map( child -> child.name ).toList()
						+ " eager children " + owner.eagerChildren.stream().map( child -> child.name ).toList()
						+ " detail " + ( owner.detail == null ? null : owner.detail.name )
						+ " lazy target " + owner.lazyTarget.getName()
						+ " eager target " + owner.eagerTarget.name
						+ " elements " + owner.elements.stream().map( Target::getName ).toList();
	}

	@Audited
	@Entity(name = "FindOwner")
	static class Owner {
		@Id
		int id;
		String name;
		@OneToMany(mappedBy = "owner")
		List<Child> children = new ArrayList<>();
		@OneToMany(mappedBy = "eagerOwner", fetch = FetchType.EAGER)
		Set<Child> eagerChildren = new HashSet<>();
		@OneToOne(mappedBy = "owner")
		Detail detail;
		@ManyToOne(fetch = FetchType.LAZY)
		Target lazyTarget;
		@ManyToOne
		Target eagerTarget;
		@ManyToMany
		Set<Target> elements = new HashSet<>();
	}

	@Audited
	@Entity(name = "FindChild")
	static class Child {
		@Id
		int id;
		String name;
		@ManyToOne(fetch = FetchType.LAZY)
		Owner owner;
		@ManyToOne(fetch = FetchType.LAZY)
		Owner eagerOwner;
	}

	@Audited
	@Entity(name = "FindDetail")
	static class Detail {
		@Id
		int id;
		String name;
		@OneToOne(fetch = FetchType.LAZY)
		Owner owner;
	}

	@Audited
	@Entity(name = "FindTarget")
	static class Target {
		@Id
		int id;
		String name;

		Target() {
		}

		Target(int id, String name) {
			this.id = id;
			this.name = name;
		}

		String getName() {
			return name;
		}
	}
}
