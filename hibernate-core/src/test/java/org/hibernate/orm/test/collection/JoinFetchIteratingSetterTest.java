package org.hibernate.orm.test.collection;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = { JoinFetchIteratingSetterTest.Parent.class, JoinFetchIteratingSetterTest.Child.class })
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21344")
class JoinFetchIteratingSetterTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1;
			session.persist( parent );
			for ( int id = 1; id <= 3; id++ ) {
				var child = new Child();
				child.id = id;
				child.parent = parent;
				session.persist( child );
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void joinFetchLoadsAllChildren(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = session.createSelectionQuery( "from Parent p join fetch p.children", Parent.class )
					.getSingleResult();
			assertEquals( 3, parent.getChildren().size() );
		} );
	}

	@Test
	void joinFetchPreservesInitializedCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = session.find( Parent.class, 1 );
			var children = parent.getChildren();
			assertEquals( 3, children.size() );
			children.removeIf( child -> child.id == 2 );

			session.createSelectionQuery( "from Parent p join fetch p.children", Parent.class )
					.getSingleResult();
			assertEquals( Set.of( 1, 3 ), children.stream().map( child -> child.id ).collect( toSet() ) );
		} );
	}

	@Entity(name = "Parent")
	static class Parent {
		int id;
		Set<Child> children = new HashSet<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@OneToMany(mappedBy = "parent")
		public Set<Child> getChildren() {
			return children;
		}

		public void setChildren(Set<Child> children) {
			this.children = children;
			children.forEach( child -> child.parent = this );
		}
	}

	@Entity(name = "Child")
	static class Child {
		@Id
		int id;

		@ManyToOne
		Parent parent;
	}
}
