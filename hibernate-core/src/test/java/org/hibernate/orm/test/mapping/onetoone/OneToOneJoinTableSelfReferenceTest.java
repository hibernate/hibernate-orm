package org.hibernate.orm.test.mapping.onetoone;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.OneToOne;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Marco Belladelli
 */
@DomainModel( annotatedClasses = OneToOneJoinTableSelfReferenceTest.Person.class )
@SessionFactory
@Jira( "https://hibernate.atlassian.net/browse/HHH-18399" )
public class OneToOneJoinTableSelfReferenceTest {
	@Test
	public void testMapping(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Person parent = new Person();
			parent.setId( 2L );

			final Person child = new Person();
			child.setId( 1L );
			parent.setChild( child );

			session.persist( child );
			session.persist( parent );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery(
					"select count(*) from Parent_Child where parent_id = 2 and child_id = 1",
					Long.class
			).getSingleResult() ).isEqualTo( 1L );
		} );
		scope.inTransaction( session -> {
			final Person parent = session.find( Person.class, 2L );
			assertThat( parent.getChild() ).isNotNull().extracting( Person::getId ).isEqualTo( 1L );
		} );
		scope.inTransaction( session -> {
			final Person child = session.find( Person.class, 1L );
			assertThat( child.getParent() ).isNotNull().extracting( Person::getId ).isEqualTo( 2L );
		} );
		scope.inTransaction( session -> {
			final Person parent = session.find( Person.class, 2L );
			assertThat( parent.getParent() ).isNull();
		} );
		scope.inTransaction( session -> {
			final var rows = session.createQuery(
					"select p.id, c.id, a.id from Person p left join p.child c left join p.parent a order by p.id",
					Object[].class
			).getResultList();
			assertThat( rows ).hasSize( 2 );
			assertThat( rows.get( 0 ) ).containsExactly( 1L, null, 2L );
			assertThat( rows.get( 1 ) ).containsExactly( 2L, 1L, null );
		} );
		scope.inTransaction( session -> {
			final var people = session.createQuery(
					"select p from Person p left join fetch p.child left join fetch p.parent order by p.id",
					Person.class
			).getResultList();
			assertThat( people ).hasSize( 2 );
			assertThat( people.get( 0 ).getChild() ).isNull();
			assertThat( people.get( 0 ).getParent() ).isSameAs( people.get( 1 ) );
			assertThat( people.get( 1 ).getChild() ).isSameAs( people.get( 0 ) );
			assertThat( people.get( 1 ).getParent() ).isNull();
		} );
		scope.inTransaction( session -> {
			final var grandparent = new Person();
			grandparent.setId( 3L );
			grandparent.setChild( session.find( Person.class, 2L ) );
			session.persist( grandparent );
		} );
		scope.inTransaction( session -> {
			final var middle = session.find( Person.class, 2L );
			assertThat( middle.getChild() ).isNotNull().extracting( Person::getId ).isEqualTo( 1L );
			assertThat( middle.getParent() ).isNotNull().extracting( Person::getId ).isEqualTo( 3L );
			middle.setChild( null );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( Person.class, 1L ).getParent() ).isNull();
			assertThat( session.find( Person.class, 2L ).getChild() ).isNull();
			assertThat( session.find( Person.class, 2L ).getParent() ).isNotNull()
					.extracting( Person::getId ).isEqualTo( 3L );
			session.find( Person.class, 3L ).setChild( session.find( Person.class, 1L ) );
		} );
		scope.inTransaction( session -> {
			assertThat( session.find( Person.class, 2L ).getParent() ).isNull();
			assertThat( session.find( Person.class, 1L ).getParent() ).isNotNull()
					.extracting( Person::getId ).isEqualTo( 3L );
			assertThat( session.createNativeQuery(
					"select count(*) from Parent_Child where parent_id = 3 and child_id = 1",
					Long.class
			).getSingleResult() ).isEqualTo( 1L );
			assertThat( session.createNativeQuery(
					"select count(*) from Parent_Child", Long.class
			).getSingleResult() ).isEqualTo( 1L );
		} );
	}

	@AfterAll
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Entity( name = "Person" )
	static class Person {
		@Id
		private Long id;

		@OneToOne( fetch = FetchType.LAZY )
		@JoinTable(
				name = "Parent_Child",
				joinColumns = @JoinColumn( name = "parent_id", referencedColumnName = "id" ),
				inverseJoinColumns = @JoinColumn( name = "child_id", referencedColumnName = "id" )
		)
		private Person child;

		@OneToOne( mappedBy = "child", fetch = FetchType.LAZY )
		private Person parent;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public Person getChild() {
			return child;
		}

		public void setChild(Person child) {
			this.child = child;
		}

		public Person getParent() {
			return parent;
		}
	}
}
