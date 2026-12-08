package org.hibernate.orm.test.batch.api;

import java.util.concurrent.atomic.AtomicReference;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.transaction.RollbackException;
import jakarta.transaction.Status;
import org.hibernate.Batch;
import org.hibernate.HibernateException;
import org.hibernate.SharedSessionContract;
import org.hibernate.batch.BatchExecutionException;
import org.hibernate.testing.jta.TestingJtaBootstrap;
import org.hibernate.testing.jta.TestingJtaPlatformImpl;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SettingConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.cfg.TransactionSettings.ALLOW_JTA_TRANSACTION_ACCESS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// JTA lifecycle tests for stateful and stateless statement batches.
///
/// @author Steve Ebersole
@ServiceRegistry(
		settings = @Setting(name = ALLOW_JTA_TRANSACTION_ACCESS, value = "true"),
		settingConfigurations = @SettingConfiguration(configurer = TestingJtaBootstrap.class)
)
@DomainModel(annotatedClasses = StatementBatchJtaTests.Item.class)
@SessionFactory
class StatementBatchJtaTests {
	private static final String INSERT_ITEM = "insert into BatchJtaItem (id) values (:id)";

	@AfterEach
	void cleanup(SessionFactoryScope scope) throws Exception {
		final var tm = TestingJtaPlatformImpl.transactionManager();
		if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
			tm.rollback();
		}
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void rollback(boolean stateless, SessionFactoryScope scope) throws Exception {
		try ( var session = openSession( scope, stateless ) ) {
			final var tm = TestingJtaPlatformImpl.transactionManager();
			tm.begin();
			final var batch = batch( session );
			add( batch, 1 );
			add( batch, 2 );
			add( batch, 3 );
			tm.rollback();
			assertEnded( batch );
			assertCount( scope, 0 );

			// Completion callbacks from the rollback must not affect the next transaction.
			tm.begin();
			try ( var next = batch( session ) ) {
				add( next, 4 );
				next.execute();
			}
			tm.commit();
			assertCount( scope, 1 );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void chunkFailure(boolean stateless, SessionFactoryScope scope) throws Exception {
		try ( var session = openSession( scope, stateless ) ) {
			final var tm = TestingJtaPlatformImpl.transactionManager();
			tm.begin();
			final var batch = batch( session );
			add( batch, 1 );
			add( batch, 2 );
			add( batch, 3 );
			final var failure = assertThrows( BatchExecutionException.class, () -> add( batch, 3 ) );
			assertEquals( 2, failure.getRowsSentBeforeFailure() );
			assertEquals( Status.STATUS_MARKED_ROLLBACK, tm.getStatus() );
			assertEnded( batch );
			assertThrows( RollbackException.class, tm::commit );
		}
		assertCount( scope, 0 );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void closeSessionWithOpenBatch(boolean stateless, SessionFactoryScope scope) throws Exception {
		for ( int rows : new int[] {0, 1, 2, 3} ) {
			final var session = openSession( scope, stateless );
			final var tm = TestingJtaPlatformImpl.transactionManager();
			tm.begin();
			try {
				session.createMutationQuery( "insert into BatchJtaItem (id) values (100)" ).executeUpdate();
				final var batch = batch( session );
				for ( int id = 1; id <= rows; id++ ) {
					add( batch, id );
				}
				session.close();
				assertEquals( Status.STATUS_MARKED_ROLLBACK, tm.getStatus() );
				assertEnded( batch );
				assertThrows( RollbackException.class, tm::commit );
			}
			finally {
				if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
					tm.rollback();
				}
				session.close();
			}
			assertCount( scope, 0 );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void closeSessionWithEndedBatch(boolean stateless, SessionFactoryScope scope) throws Exception {
		final var session = openSession( scope, stateless );
		final var tm = TestingJtaPlatformImpl.transactionManager();
		tm.begin();
		try {
			try ( var batch = batch( session ) ) {
				add( batch, 1 );
				add( batch, 2 );
				batch.execute();
			}
			session.close();
			assertEquals( Status.STATUS_ACTIVE, tm.getStatus() );
			tm.commit();
		}
		finally {
			if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
				tm.rollback();
			}
			session.close();
		}
		assertCount( scope, 2 );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void backgroundRollbackBeforeExecute(boolean stateless, SessionFactoryScope scope) throws Exception {
		backgroundRollback( stateless, scope, false );
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void backgroundRollbackBeforeAdd(boolean stateless, SessionFactoryScope scope) throws Exception {
		backgroundRollback( stateless, scope, true );
	}

	private static void backgroundRollback(
			boolean stateless,
			SessionFactoryScope scope,
			boolean addAfterRollback) throws Exception {
		try ( var session = openSession( scope, stateless ) ) {
			final var tm = TestingJtaPlatformImpl.transactionManager();
			tm.begin();
			final var batch = batch( session );
			add( batch, 1 );
			add( batch, 2 );
			final var transaction = tm.getTransaction();
			final var backgroundFailure = new AtomicReference<Throwable>();
			final var thread = new Thread( () -> {
				try {
					transaction.rollback();
				}
				catch (Throwable failure) {
					backgroundFailure.set( failure );
				}
			} );
			thread.start();
			thread.join( 30_000 );
			assertFalse( thread.isAlive(), "Background rollback did not finish" );
			assertNull( backgroundFailure.get() );
			assertEquals( Status.STATUS_ROLLEDBACK, tm.getStatus() );
			try {
				final var failure = assertThrows( HibernateException.class, () -> {
					if ( addAfterRollback ) {
						add( batch, 3 );
					}
					else {
						batch.execute();
					}
				} );
				assertEquals( "Transaction was rolled back in a different thread", failure.getMessage() );
				assertEnded( batch );
			}
			finally {
				// The transaction manager still associates the completed transaction with this thread.
				tm.suspend();
			}
		}
		assertCount( scope, 0 );
	}

	private static SharedSessionContract openSession(SessionFactoryScope scope, boolean stateless) {
		return stateless ? scope.getSessionFactory().openStatelessSession() : scope.getSessionFactory().openSession();
	}

	private static Batch batch(SharedSessionContract session) {
		return session.createBatch( INSERT_ITEM, new Batch.Size( 2 ) );
	}

	private static void add(Batch batch, int id) {
		batch.add( row -> row.setParameter( "id", id ) );
	}

	private static void assertEnded(Batch batch) {
		assertThrows( IllegalStateException.class, () -> add( batch, 99 ) );
		assertThrows( IllegalStateException.class, batch::execute );
		batch.close();
	}

	private static void assertCount(SessionFactoryScope scope, long expected) throws Exception {
		final var tm = TestingJtaPlatformImpl.transactionManager();
		tm.begin();
		try ( var session = scope.getSessionFactory().openSession() ) {
			assertEquals( expected, session.createSelectionQuery( "select count(*) from BatchJtaItem", Long.class )
					.getSingleResult() );
			tm.commit();
		}
		finally {
			if ( tm.getStatus() != Status.STATUS_NO_TRANSACTION ) {
				tm.rollback();
			}
		}
	}

	@Entity(name = "BatchJtaItem")
	@Table(name = "batch_jta_item")
	static class Item {
		@Id
		Integer id;
	}
}
