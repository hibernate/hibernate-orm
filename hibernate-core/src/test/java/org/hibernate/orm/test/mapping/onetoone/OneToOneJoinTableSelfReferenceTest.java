package org.hibernate.orm.test.mapping.onetoone;

import java.util.HashSet;
import java.util.Set;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToOne;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Marco Belladelli
 */
@DomainModel( annotatedClasses = {
		OneToOneJoinTableSelfReferenceTest.Person.class,
		OneToOneJoinTableSelfReferenceTest.Holder.class
} )
@SessionFactory( useCollectingStatementObserver = true )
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

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21533" )
	void findLeafDoesNotLoadEveryAncestor(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Person child = null;
			for ( long id = 1; id <= 20; id++ ) {
				final var person = new Person();
				person.setId( id );
				person.setChild( child );
				session.persist( person );
				child = person;
			}
		} );

		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( session -> {
			final var leaf = session.find( Person.class, 1L );
			assertThat( leaf ).isNotNull();
			// Allow the initial select and a lookup of the immediate parent's id.
			assertThat( observer.getSqlQueries().size() ).isLessThanOrEqualTo( 2 );
			assertThat( leaf.getChild() ).isNull();
			assertThat( leaf.getParent() ).isNotNull().extracting( Person::getId ).isEqualTo( 2L );
		} );
		scope.inTransaction( session -> {
			final var root = session.find( Person.class, 20L );
			assertThat( root.getParent() ).isNull();
			assertThat( root.getChild() ).isNotNull().extracting( Person::getId ).isEqualTo( 19L );
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21533" )
	void loadsBothJoinRolesInCollectionElement(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var leaf = new Person();
			leaf.setId( 1L );
			final var middle = new Person();
			middle.setId( 2L );
			middle.setChild( leaf );
			final var root = new Person();
			root.setId( 3L );
			root.setChild( middle );
			session.persist( leaf );
			session.persist( middle );
			session.persist( root );

			final var holder = new Holder();
			holder.id = 1L;
			holder.people.add( middle );
			session.persist( holder );
		} );
		scope.inTransaction( session -> {
			final var holder = session.find( Holder.class, 1L );
			assertMiddle( holder );
		} );
		scope.inTransaction( session -> {
			final var holder = session.createSelectionQuery(
					"select h from Holder h join fetch h.people p where h.id = :id", Holder.class
			).setParameter( "id", 1L ).getSingleResult();
			assertMiddle( holder );
		} );
	}

	private void assertMiddle(Holder holder) {
		assertThat( holder.people ).singleElement().satisfies( middle -> {
			assertThat( middle.getId() ).isEqualTo( 2L );
			assertThat( middle.getChild() ).isNotNull().extracting( Person::getId ).isEqualTo( 1L );
			assertThat( middle.getParent() ).isNotNull().extracting( Person::getId ).isEqualTo( 3L );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Entity( name = "Holder" )
	static class Holder {
		@Id
		private Long id;

		@ManyToMany
		@JoinTable( name = "Holder_Person" )
		private Set<Person> people = new HashSet<>();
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
