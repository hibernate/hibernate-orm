package org.hibernate.orm.test.query;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.ManyToOne;

import org.hibernate.Hibernate;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.FetchType.LAZY;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		DelayedFetchInitializationTest.Parent.class,
		DelayedFetchInitializationTest.ChildWithEmbeddedId.class,
		DelayedFetchInitializationTest.ChildWithIdClass.class
})
@SessionFactory
@JiraKey("HHH-21054")
class DelayedFetchInitializationTest {
	@BeforeEach
	void prepareTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var childWithEmbeddedId = new ChildWithEmbeddedId();
			childWithEmbeddedId.id = new ChildId();
			childWithEmbeddedId.id.firstPart = 1L;
			childWithEmbeddedId.id.secondPart = 2L;
			final var childWithIdClass = new ChildWithIdClass();
			childWithIdClass.child = childWithEmbeddedId;
			childWithIdClass.part = 1L;
			final var parent = new Parent();
			parent.id = 1L;
			parent.childWithEmbeddedId = childWithEmbeddedId;
			parent.childWithIdClass = childWithIdClass;
			parent.reference = new Reference();
			parent.reference.child = childWithEmbeddedId;
			session.persist( childWithEmbeddedId );
			session.persist( childWithIdClass );
			session.persist( parent );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void testFetchJoinInitializesEmbeddedIdAssociation(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = session.createQuery( "from Parent", Parent.class ).getSingleResult();
			final var child = parent.childWithEmbeddedId;
			assertFalse( Hibernate.isInitialized( child ) );

			final var fetchedParent = session.createQuery(
					"from Parent p join fetch p.childWithEmbeddedId", Parent.class ).getSingleResult();

			assertSame( parent, fetchedParent );
			assertSame( child, parent.childWithEmbeddedId );
			assertTrue( Hibernate.isInitialized( child ) );
		} );
	}

	@Test
	void testFetchJoinInitializesAssociationInsideEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = session.createQuery( "from Parent", Parent.class ).getSingleResult();
			final var child = parent.reference.child;
			assertFalse( Hibernate.isInitialized( child ) );

			final var fetchedParent = session.createQuery(
					"from Parent p join fetch p.reference.child", Parent.class ).getSingleResult();

			assertSame( parent, fetchedParent );
			assertSame( child, parent.reference.child );
			assertTrue( Hibernate.isInitialized( child ) );
		} );
	}

	@Test
	void testFetchJoinInitializesAssociationInsideIdClass(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = session.createQuery(
					"from Parent p join fetch p.childWithIdClass", Parent.class ).getSingleResult();
			final var childWithIdClass = parent.childWithIdClass;
			final var child = childWithIdClass.child;
			assertTrue( Hibernate.isInitialized( childWithIdClass ) );
			assertFalse( Hibernate.isInitialized( child ) );

			final var fetchedParent = session.createQuery(
					"from Parent p join fetch p.childWithIdClass c join fetch c.child",
					Parent.class ).getSingleResult();

			assertSame( parent, fetchedParent );
			assertSame( childWithIdClass, parent.childWithIdClass );
			assertSame( child, childWithIdClass.child );
			assertTrue( Hibernate.isInitialized( child ) );
		} );
	}

	@Entity(name = "Parent")
	static class Parent {
		@Id
		private long id;
		@ManyToOne(fetch = LAZY)
		private ChildWithEmbeddedId childWithEmbeddedId;
		@ManyToOne(fetch = LAZY)
		private ChildWithIdClass childWithIdClass;
		@Embedded
		private Reference reference;
	}

	@Embeddable
	static class Reference {
		@ManyToOne(fetch = LAZY)
		private ChildWithEmbeddedId child;
	}

	@Entity(name = "ChildWithEmbeddedId")
	static class ChildWithEmbeddedId {
		@EmbeddedId
		private ChildId id;
	}

	@Embeddable
	static class ChildId {
		private long firstPart;
		private long secondPart;
	}

	@Entity(name = "ChildWithIdClass")
	@IdClass(AssociationId.class)
	static class ChildWithIdClass {
		@Id
		@ManyToOne(fetch = LAZY)
		private ChildWithEmbeddedId child;
		@Id
		private Long part;
	}

	static class AssociationId implements Serializable {
		private ChildId child;
		private Long part;

		public AssociationId() {
		}

		@Override
		public boolean equals(Object object) {
			return object instanceof AssociationId other
					&& Objects.equals( child, other.child )
					&& Objects.equals( part, other.part );
		}

		@Override
		public int hashCode() {
			return Objects.hash( child, part );
		}
	}
}
