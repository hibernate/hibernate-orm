package org.hibernate.orm.test.unidir;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-18878")
@DomainModel(annotatedClasses = {
		MultipleParentTypesPersistPerformanceTest.FirstParent.class,
		MultipleParentTypesPersistPerformanceTest.SecondParent.class,
		MultipleParentTypesPersistPerformanceTest.Child.class
})
@SessionFactory
@RequiresDialect(H2Dialect.class)
class MultipleParentTypesPersistPerformanceTest {
	private static final int PARENTS = 200;
	private static int reads;

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		reads = 0;
		scope.inTransaction( session -> {
			for ( var column : List.of( "first_id", "first_index", "second_id", "second_index" ) ) {
				session.createNativeMutationQuery( "alter table Child alter column " + column + " drop not null" )
						.executeUpdate();
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void parentsOfOneType(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= PARENTS; id++ ) {
				session.persist( secondParent( id ) );
			}
		} );
		assertTrue( reads < 40 * PARENTS, "collections read " + reads + " times" );
		scope.inTransaction( session -> {
			for ( long id = 1; id <= PARENTS; id++ ) {
				assertChildren( session.find( SecondParent.class, id ).getSecondChildren(), id );
			}
		} );
	}

	@Test
	void parentsOfBothTypes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var first = new FirstParent();
			first.setId( 1L );
			first.getFirstChildren().add( new Child( -1L ) );
			first.getFirstChildren().add( new Child( -2L ) );
			session.persist( first );
			for ( long id = 1; id <= PARENTS; id++ ) {
				session.persist( secondParent( id ) );
			}
		} );
		assertTrue( reads < 40 * PARENTS, "collections read " + reads + " times" );
		scope.inTransaction( session -> {
			final var first = session.find( FirstParent.class, 1L );
			assertEquals( List.of( -1L, -2L ), first.getFirstChildren().stream().map( child -> child.id ).toList() );
			for ( long id = 1; id <= PARENTS; id++ ) {
				assertChildren( session.find( SecondParent.class, id ).getSecondChildren(), id );
			}
		} );
	}

	@Test
	void childWithParentsOfBothTypes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var child = new Child( 1L );
			final var first = new FirstParent();
			first.setId( 1L );
			first.getFirstChildren().add( child );
			final var second = new SecondParent();
			second.setId( 2L );
			second.getSecondChildren().add( child );
			session.persist( first );
			session.persist( second );
		} );
		scope.inTransaction( session -> {
			assertEquals( 1, session.find( FirstParent.class, 1L ).getFirstChildren().size() );
			assertEquals( 1, session.find( SecondParent.class, 2L ).getSecondChildren().size() );
		} );
	}

	private static SecondParent secondParent(long id) {
		final var parent = new SecondParent();
		parent.setId( id );
		parent.getSecondChildren().add( new Child( 2 * id ) );
		parent.getSecondChildren().add( new Child( 2 * id + 1 ) );
		return parent;
	}

	private static void assertChildren(List<Child> children, long id) {
		assertEquals( List.of( 2 * id, 2 * id + 1 ), children.stream().map( child -> child.id ).toList() );
	}

	@Entity(name = "FirstParent")
	@Access(AccessType.PROPERTY)
	static class FirstParent {
		private Long id;
		private List<Child> children = new ArrayList<>();

		@Id
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		@OneToMany(cascade = CascadeType.ALL)
		@JoinColumn(name = "first_id", nullable = false)
		@OrderColumn(name = "first_index", nullable = false)
		public List<Child> getFirstChildren() {
			reads++;
			return children;
		}

		public void setFirstChildren(List<Child> children) {
			this.children = children;
		}
	}

	@Entity(name = "SecondParent")
	@Access(AccessType.PROPERTY)
	static class SecondParent {
		private Long id;
		private List<Child> children = new ArrayList<>();

		@Id
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		@OneToMany(cascade = CascadeType.ALL)
		@JoinColumn(name = "second_id", nullable = false)
		@OrderColumn(name = "second_index", nullable = false)
		public List<Child> getSecondChildren() {
			reads++;
			return children;
		}

		public void setSecondChildren(List<Child> children) {
			this.children = children;
		}
	}

	@Entity(name = "Child")
	static class Child {
		@Id
		Long id;

		Child() {
		}

		Child(Long id) {
			this.id = id;
		}
	}
}
