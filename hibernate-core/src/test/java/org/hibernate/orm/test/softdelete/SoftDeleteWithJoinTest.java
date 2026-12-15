package org.hibernate.orm.test.softdelete;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;

import org.hibernate.annotations.SoftDelete;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		SoftDeleteWithJoinTest.Customer.class,
		SoftDeleteWithJoinTest.Account.class,
		SoftDeleteWithJoinTest.SavingsAccount.class
})
@SessionFactory
class SoftDeleteWithJoinTest {
	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var customer = new Customer();
			customer.id = 1;
			customer.tags.addAll( List.of( "a", "b" ) );
			session.persist( customer );
			var untagged = new Customer();
			untagged.id = 2;
			session.persist( untagged );

			var account = new Account();
			account.id = 1;
			account.customer = customer;
			session.persist( account );
			var unassigned = new SavingsAccount();
			unassigned.id = 2;
			session.persist( unassigned );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18967")
	void joinCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var delete = session.createMutationQuery( "delete from Customer c join c.tags t" );
			assertThat( delete.executeUpdate() ).isEqualTo( 1 );
			assertThat( session.createSelectionQuery( "select c.id from Customer c", Integer.class ).getResultList() )
					.containsExactly( 2 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18967")
	void restrictOwnerOnly(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var delete = session.createMutationQuery( "delete from Customer c join c.tags t where c.id = 2" );
			assertThat( delete.executeUpdate() ).isZero();
			assertThat( session.find( Customer.class, 2 ) ).isNotNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-18967")
	void joinToOneOnHierarchyRoot(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var delete = session.createMutationQuery( "delete from Account a join a.customer c" );
			assertThat( delete.executeUpdate() ).isEqualTo( 1 );
			assertThat( session.createSelectionQuery( "select a.id from Account a", Integer.class ).getResultList() )
					.containsExactly( 2 );
		} );
	}

	@Entity(name = "Customer")
	@SoftDelete
	static class Customer {
		@Id
		int id;
		@ElementCollection
		List<String> tags = new ArrayList<>();
	}

	@Entity(name = "Account")
	@Inheritance(strategy = InheritanceType.JOINED)
	@SoftDelete
	static class Account {
		@Id
		int id;
		@ManyToOne
		Customer customer;
	}

	@Entity(name = "SavingsAccount")
	static class SavingsAccount extends Account {
	}
}
