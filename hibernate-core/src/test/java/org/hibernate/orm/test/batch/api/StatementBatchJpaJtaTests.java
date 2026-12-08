package org.hibernate.orm.test.batch.api;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.transaction.RollbackException;
import jakarta.transaction.Status;
import org.hibernate.Batch;
import org.hibernate.Session;
import org.hibernate.testing.jta.TestingJtaBootstrap;
import org.hibernate.testing.jta.TestingJtaPlatformImpl;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.SettingConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Batch abandonment must also run when JPA defers physical session close.
///
/// @author Steve Ebersole
@Jpa(
		annotatedClasses = StatementBatchJpaJtaTests.Item.class,
		transactionType = PersistenceUnitTransactionType.JTA,
		settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class)
)
class StatementBatchJpaJtaTests {

	@AfterEach
	void cleanup(EntityManagerFactoryScope scope) throws Exception {
		final var tm = TestingJtaPlatformImpl.transactionManager();
		if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
			tm.rollback();
		}
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(ints = {0, 1, 2, 3})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void closeSessionWithOpenBatch(int rows, EntityManagerFactoryScope scope) throws Exception {
		final var factory = scope.getEntityManagerFactory();
		final var tm = TestingJtaPlatformImpl.transactionManager();
		tm.begin();
		final var entityManager = factory.createEntityManager();
		try {
			final var session = entityManager.unwrap( Session.class );
			session.createMutationQuery( "insert into BatchJpaJtaItem (id) values (100)" ).executeUpdate();
			final var batch = session.createBatch(
					"insert into BatchJpaJtaItem (id) values (:id)",
					new Batch.Size( 2 )
			);
			for ( int i = 1; i <= rows; i++ ) {
				final int id = i;
				batch.add( row -> row.setParameter( "id", id ) );
			}
			entityManager.close();
			assertFalse( entityManager.isOpen() );
			assertEquals( Status.STATUS_MARKED_ROLLBACK, tm.getStatus() );
			// Closing the batch after the session must not allow already-sent rows to commit.
			batch.close();
			assertThrows( IllegalStateException.class, batch::execute );
			assertThrows( IllegalStateException.class, () -> batch.add( row -> row.setParameter( "id", 99 ) ) );
			assertThrows( RollbackException.class, tm::commit );
		}
		finally {
			if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
				tm.rollback();
			}
			if ( entityManager.isOpen() ) {
				entityManager.close();
			}
		}
		assertCount( scope, 0 );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void closeSessionWithEndedBatch(boolean execute, EntityManagerFactoryScope scope) throws Exception {
		final var factory = scope.getEntityManagerFactory();
		final var tm = TestingJtaPlatformImpl.transactionManager();
		tm.begin();
		final var entityManager = factory.createEntityManager();
		try {
			try ( var batch = entityManager.unwrap( Session.class ).createBatch(
					"insert into BatchJpaJtaItem (id) values (:id)",
					new Batch.Size( 2 )
			) ) {
				batch.add( row -> row.setParameter( "id", 1 ) );
				batch.add( row -> row.setParameter( "id", 2 ) );
				if ( execute ) {
					batch.execute();
				}
			}
			entityManager.close();
			assertEquals( Status.STATUS_ACTIVE, tm.getStatus() );
			tm.commit();
		}
		finally {
			if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
				tm.rollback();
			}
			if ( entityManager.isOpen() ) {
				entityManager.close();
			}
		}
		assertCount( scope, 2 );
	}

	private static void assertCount(EntityManagerFactoryScope scope, long expected) throws Exception {
		final var tm = TestingJtaPlatformImpl.transactionManager();
		tm.begin();
		try ( var entityManager = scope.getEntityManagerFactory().createEntityManager() ) {
			assertEquals( expected, entityManager.createQuery( "select count(*) from BatchJpaJtaItem", Long.class )
					.getSingleResult() );
			tm.commit();
		}
		finally {
			if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
				tm.rollback();
			}
		}
	}

	@Entity(name = "BatchJpaJtaItem")
	@Table(name = "batch_jpa_jta_item")
	static class Item {
		@Id
		Integer id;
	}
}
