package org.hibernate.orm.test.version;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Jpa(
		annotatedClasses = SecondaryTableVersionJpaTest.Customer.class,
		integrationSettings = {
				@Setting(name = AvailableSettings.STATEMENT_BATCH_SIZE, value = "5"),
				@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "graph")
		}
)
class SecondaryTableVersionJpaTest {
	@BeforeEach
	void prepareData(EntityManagerFactoryScope scope) {
		scope.inTransaction( entityManager -> {
			var customer = new Customer();
			customer.id = 1L;
			customer.name = "First";
			entityManager.persist( customer );
		} );
	}

	@AfterEach
	void cleanUp(EntityManagerFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20713")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
	void conflictingSecondaryTableUpdatesFailAtCommit(EntityManagerFactoryScope scope) {
		try (var first = scope.getEntityManagerFactory().createEntityManager();
				var second = scope.getEntityManagerFactory().createEntityManager()) {
			var firstTransaction = first.getTransaction();
			var secondTransaction = second.getTransaction();
			try {
				firstTransaction.begin();
				secondTransaction.begin();
				var firstCustomer = first.find( Customer.class, 1L );
				var secondCustomer = second.find( Customer.class, 1L );
				assertThat( firstCustomer.version ).isZero();
				assertThat( secondCustomer.version ).isZero();
				firstCustomer.comment = "Comment 1";
				secondCustomer.comment = "Comment 2";
				firstTransaction.commit();
				first.clear();
				var failure = assertThrows( RollbackException.class, secondTransaction::commit );
				assertThat( failure ).cause().isExactlyInstanceOf( OptimisticLockException.class );
			}
			finally {
				if ( firstTransaction.isActive() ) {
					firstTransaction.rollback();
				}
				if ( secondTransaction.isActive() ) {
					secondTransaction.rollback();
				}
			}
		}
		scope.inTransaction( entityManager -> {
			var customer = entityManager.find( Customer.class, 1L );
			assertThat( customer.comment ).isEqualTo( "Comment 1" );
			assertThat( customer.version ).isEqualTo( 1L );
		} );
	}

	@Entity(name = "Customer")
	@Table(name = "CUSTOMER")
	@SecondaryTable(name = "CUSTOMER_COMMENT")
	static class Customer {
		@Id
		@Column
		private long id;
		@Column
		private String name;
		@Column(name = "customer_comment", table = "CUSTOMER_COMMENT")
		private String comment;
		@Version
		@Column(table = "CUSTOMER_COMMENT")
		private Long version;
	}
}
