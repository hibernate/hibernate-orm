package org.hibernate.orm.test.envers.integration;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.envers.AuditReader;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.Audited;
import org.hibernate.envers.query.AuditEntity;

import org.hibernate.testing.envers.junit.EnversTest;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnversTest
@Jpa(annotatedClasses = {
		MultipleInverseCollectionModifiedFlagsTest.Parent.class,
		MultipleInverseCollectionModifiedFlagsTest.FirstChild.class,
		MultipleInverseCollectionModifiedFlagsTest.SecondChild.class
})
class MultipleInverseCollectionModifiedFlagsTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-16251")
	void modifiedFlagsForBothCollectionsAndScalar(EntityManagerFactoryScope scope) {
		scope.inTransaction( em -> em.persist( new Parent( 1L, "initial" ) ) );
		scope.inTransaction( em -> {
			final Parent parent = em.find( Parent.class, 1L );
			parent.label = "first change";
			final FirstChild first = new FirstChild( 1L, parent );
			parent.firstChildren.add( first );
			em.persist( first );
			final SecondChild second = new SecondChild( 1L, parent );
			parent.secondChildren.add( second );
			em.persist( second );
		} );
		scope.inTransaction( em -> {
			final Parent parent = em.find( Parent.class, 1L );
			parent.label = "reverse change";
			final SecondChild second = new SecondChild( 2L, parent );
			parent.secondChildren.add( second );
			em.persist( second );
			final FirstChild first = new FirstChild( 2L, parent );
			parent.firstChildren.add( first );
			em.persist( first );
		} );
		scope.inTransaction( em -> {
			final Parent parent = em.find( Parent.class, 1L );
			final FirstChild first = new FirstChild( 3L, parent );
			parent.firstChildren.add( first );
			em.persist( first );
			final SecondChild second = new SecondChild( 3L, parent );
			parent.secondChildren.add( second );
			em.persist( second );
		} );
		scope.inTransaction( em -> {
			final AuditReader reader = AuditReaderFactory.get( em );
			final List<Number> revisions = reader.getRevisions( Parent.class, 1L );
			assertEquals( 4, revisions.size() );
			assertEquals( revisions.subList( 1, 4 ), changedRevisions( reader, "firstChildren", revisions.get( 0 ) ) );
			assertEquals( revisions.subList( 1, 4 ), changedRevisions( reader, "secondChildren", revisions.get( 0 ) ) );
			assertEquals( revisions.subList( 1, 3 ), changedRevisions( reader, "label", revisions.get( 0 ) ) );
			for ( int i = 1; i < revisions.size(); i++ ) {
				final Parent snapshot = reader.find( Parent.class, 1L, revisions.get( i ) );
				assertEquals( i, snapshot.firstChildren.size() );
				assertEquals( i, snapshot.secondChildren.size() );
			}
		} );
	}

	private List<?> changedRevisions(AuditReader reader, String property, Number initialRevision) {
		return reader.createQuery().forRevisionsOfEntity( Parent.class, false, true )
				.addProjection( AuditEntity.revisionNumber() )
				.add( AuditEntity.id().eq( 1L ) )
				.add( AuditEntity.revisionNumber().gt( initialRevision ) )
				.add( AuditEntity.property( property ).hasChanged() )
				.addOrder( AuditEntity.revisionNumber().asc() )
				.getResultList();
	}

	@Entity(name = "ModifiedFlagsParent")
	@Audited(withModifiedFlag = true)
	public static class Parent {
		@Id
		Long id;
		String label;
		@OneToMany(mappedBy = "parent")
		Set<FirstChild> firstChildren = new HashSet<>();
		@OneToMany(mappedBy = "parent")
		Set<SecondChild> secondChildren = new HashSet<>();

		protected Parent() {
		}

		Parent(Long id, String label) {
			this.id = id;
			this.label = label;
		}
	}

	@Entity(name = "ModifiedFlagsFirstChild")
	@Audited
	public static class FirstChild {
		@Id
		Long id;
		@ManyToOne
		Parent parent;

		protected FirstChild() {
		}

		FirstChild(Long id, Parent parent) {
			this.id = id;
			this.parent = parent;
		}
	}

	@Entity(name = "ModifiedFlagsSecondChild")
	@Audited
	public static class SecondChild {
		@Id
		Long id;
		@ManyToOne
		Parent parent;

		protected SecondChild() {
		}

		SecondChild(Long id, Parent parent) {
			this.id = id;
			this.parent = parent;
		}
	}
}
