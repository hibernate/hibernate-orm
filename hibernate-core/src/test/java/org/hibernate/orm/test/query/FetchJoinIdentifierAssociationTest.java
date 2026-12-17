package org.hibernate.orm.test.query;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = {
		FetchJoinIdentifierAssociationTest.Parent.class,
		FetchJoinIdentifierAssociationTest.Child.class,
		FetchJoinIdentifierAssociationTest.Target.class
})
@SessionFactory
@JiraKey("HHH-21054")
class FetchJoinIdentifierAssociationTest {
	@BeforeEach
	void prepareTestData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var target = new Target();
			target.id = 1L;
			target.name = "target";
			session.persist( target );

			final var child = new Child();
			child.id = new ChildId();
			child.id.target = target;
			child.id.part = 1L;
			session.persist( child );

			final var parent = new Parent();
			parent.id = 1L;
			parent.child = child;
			session.persist( parent );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void testFetchAssociationInsideIdentifierOfPreviouslyFetchedEntity(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = session.createQuery(
					"from Parent p join fetch p.child", Parent.class ).getSingleResult();
			final var child = parent.child;
			final var target = child.id.target;
			assertTrue( Hibernate.isInitialized( child ) );
			assertFalse( Hibernate.isInitialized( target ) );

			final var fetchedParent = session.createQuery(
					"from Parent p join fetch p.child c join fetch c.id.target",
					Parent.class ).getSingleResult();

			assertSame( parent, fetchedParent );
			assertSame( child, fetchedParent.child );
			assertSame( target, child.id.target );
			assertTrue( Hibernate.isInitialized( target ) );
			assertEquals( "target", Hibernate.unproxy( target, Target.class ).name );
		} );
	}

	@Entity(name = "Parent")
	static class Parent {
		@Id
		private long id;
		@ManyToOne(fetch = LAZY)
		private Child child;
	}

	@Entity(name = "Child")
	static class Child {
		@EmbeddedId
		private ChildId id;
	}

	@Embeddable
	static class ChildId implements Serializable {
		@ManyToOne(fetch = LAZY)
		private Target target;
		private Long part;

		@Override
		public boolean equals(Object object) {
			return object instanceof ChildId other
					&& Objects.equals( target, other.target )
					&& Objects.equals( part, other.part );
		}

		@Override
		public int hashCode() {
			return Objects.hash( target, part );
		}
	}

	@Entity(name = "Target")
	static class Target {
		@Id
		private long id;
		private String name;
	}
}
