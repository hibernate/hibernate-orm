package org.hibernate.orm.test.collection;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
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

@DomainModel(annotatedClasses = { HistoricalBidirectionalSetterTest.Address.class, HistoricalBidirectionalSetterTest.Person.class })
@SessionFactory
class HistoricalBidirectionalSetterTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var address = new Address();
			address.id = 1;
			session.persist( address );
			for ( int id = 1; id <= 2; id++ ) {
				var person = new Person();
				person.id = id;
				person.firstName = "Person " + id;
				session.persist( person );
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-5833")
	void associateSecondPersonWithAddress(SessionFactoryScope scope) {
		for ( int id = 1; id <= 2; id++ ) {
			var personId = id;
			scope.inTransaction( session -> {
				var address = session.find( Address.class, 1 );
				var person = session.find( Person.class, personId );
				person.setAddress( address );
				assertEquals( personId, address.inhabitants.size(), "Inhabitants after setting address" );
			} );
		}
		scope.inTransaction( session -> {
			var address = session.find( Address.class, 1 );
			var ids = address.inhabitants.stream().map( Person::getId ).collect( toSet() );
			System.out.println( "HHH-5833: persisted inhabitant ids=" + ids );
			assertEquals( Set.of( 1, 2 ), ids );
			assertEquals( 2, address.inhabitants.size() );
		} );
	}

	@Entity(name = "SetterAddress")
	static final class Address {
		int id;
		Set<Person> inhabitants = new HashSet<>();

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		@OneToMany(mappedBy = "address", fetch = FetchType.LAZY)
		public Set<Person> getInhabitants() {
			return inhabitants;
		}

		public void setInhabitants(Set<Person> inhabitants) {
			this.inhabitants = inhabitants == null ? new HashSet<>() : inhabitants;
		}

		public boolean addInhabitant(Person inhabitant) {
			if ( inhabitants.add( inhabitant ) ) {
				inhabitant.setAddress( this );
				return true;
			}
			return false;
		}

		public boolean remInhabitant(Person inhabitant) {
			if ( inhabitants.remove( inhabitant ) ) {
				inhabitant.setAddress( null );
				return true;
			}
			return false;
		}
	}

	@Entity(name = "SetterPerson")
	static class Person {
		int id;
		String firstName;
		Address address;

		@Id
		public int getId() {
			return id;
		}

		public void setId(int id) {
			this.id = id;
		}

		public String getFirstName() {
			return firstName;
		}

		public void setFirstName(String firstName) {
			this.firstName = firstName;
		}

		@ManyToOne(fetch = FetchType.LAZY)
		public Address getAddress() {
			return address;
		}

		public void setAddress(Address address) {
			if ( this.address != address ) {
				if ( this.address != null ) {
					this.address.remInhabitant( this );
				}
				this.address = address;
				if ( this.address != null ) {
					this.address.addInhabitant( this );
				}
			}
		}

		@Override
		public boolean equals(Object other) {
			return this == other || other instanceof Person person
					&& Objects.equals( getFirstName(), person.getFirstName() );
		}

		@Override
		public int hashCode() {
			return Objects.hashCode( getFirstName() );
		}
	}
}
