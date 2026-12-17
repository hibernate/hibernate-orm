package org.hibernate.orm.test.polymorphic;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.TypedQuery;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(
		annotatedClasses = {
				PolymorphicQueriesWithJoinTest.Person.class,
				PolymorphicQueriesWithJoinTest.Dog.class,
				PolymorphicQueriesWithJoinTest.Cat.class
		}
)
@SessionFactory
@JiraKey(value = "HHH-15944")
public class PolymorphicQueriesWithJoinTest {

	public static final Long PERSON_ID = 1l;

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var owners = List.of( new Person( PERSON_ID ), new Person( 2L ), new Person( 3L ) );
			owners.forEach( session::persist );
			for ( int i = 0; i < 3; i++ ) {
				var cat = new Cat();
				var dog = new Dog();
				owners.forEach( cat::addToOwners );
				owners.forEach( dog::addToOwners );
				session.persist( cat );
				session.persist( dog );
			}
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 2, 4, 6, 7 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-16588")
	void fetchJoinLimitAppliesAcrossImplementors(int max, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var animals = session.createQuery(
					"from " + Animal.class.getName() + " a join fetch a.owners",
					Animal.class
			).setMaxResults( max ).getResultList();
			assertThat( animals ).hasSize( Math.min( max, 6 ) ).doesNotHaveDuplicates();
			assertThat( animals ).allSatisfy( animal -> {
				assertThat( Hibernate.isInitialized( animal.getOwners() ) ).isTrue();
				assertThat( animal.getOwners() ).extracting( Person::getId )
						.containsExactlyInAnyOrder( PERSON_ID, 2L, 3L );
			} );
		} );
	}

	@Test
	public void testSelect(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					List<Animal> animals = session
							.createQuery(
									"SELECT an FROM org.hibernate.orm.test.polymorphic.PolymorphicQueriesWithJoinTest$Animal an",
									Animal.class
							)
							.getResultList();

				}
		);
	}

	@Test
	public void testSelectWithJoin(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					List<Person> owners = session
							.createQuery(
									"SELECT p FROM org.hibernate.orm.test.polymorphic.PolymorphicQueriesWithJoinTest$Animal an JOIN an.owners p",
									Person.class
							)
							.getResultList();
				}

		);
	}

	@Test
	public void testSelectWithFetchJoin(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					List<Animal> animals = session
							.createQuery(
									"SELECT an FROM org.hibernate.orm.test.polymorphic.PolymorphicQueriesWithJoinTest$Animal an JOIN FETCH an.owners p",
									Animal.class
							)
							.getResultList();
				}

		);
	}

	@Test
	public void testSelectWithWhereClause(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					Person owner = session.find( Person.class, PERSON_ID );
					TypedQuery<Animal> query = session.createQuery(
							"SELECT an FROM org.hibernate.orm.test.polymorphic.PolymorphicQueriesWithJoinTest$Animal an WHERE :owner = some elements(an.owners) ",
							Animal.class
					);
					query.setParameter( "owner", owner );
					List<Animal> animals = query.getResultList();
				}

		);
	}

	@Entity(name = "Person")
	public static class Person {

		@Id
		private long id;

		private String name;

		public Person() {
		}

		public Person(long id) {
			this.id = id;
		}

		public long getId() {
			return this.id;
		}
	}


	public interface Animal {
		Set<Person> getOwners();

		void addToOwners(Person person);
	}

	@Entity(name = "Cat")
	public static class Cat implements Animal {

		@Id
		@GeneratedValue(strategy = GenerationType.AUTO)
		private long id;

		private String name;

		@ManyToMany
		private Set<Person> owners = new HashSet<>();

		@Override
		public Set<Person> getOwners() {
			return this.owners;
		}

		@Override
		public void addToOwners(Person person) {
			owners.add( person );
		}

	}


	@Entity(name = "Dog")
	public static class Dog implements Animal {

		@Id
		@GeneratedValue(strategy = GenerationType.AUTO)
		private long id;

		private String name;

		@ManyToMany
		private Set<Person> owners = new HashSet<>();

		@Override
		public Set<Person> getOwners() {
			return this.owners;
		}

		@Override
		public void addToOwners(Person person) {
			owners.add( person );
		}
	}
}
