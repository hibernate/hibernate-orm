package org.hibernate.orm.test.batch.api;

import jakarta.persistence.TransactionRequiredException;
import org.hibernate.Batch;
import org.hibernate.SharedSessionContract;
import org.hibernate.TransactionException;
import org.hibernate.orm.test.batch.api.StatementBatchSizeTests.Thing;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.hibernate.orm.test.batch.api.StatementBatchSizeTests.INSERT_THING;
import static org.hibernate.orm.test.batch.api.StatementBatchTests.countBatchExecutions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests for the relationship of a [Batch] to the transaction and session,
/// for both stateful and stateless sessions.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = Thing.class)
@SessionFactory(useCollectingStatementInspector = true)
public class StatementBatchTransactionTests {
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void transactionRequired(SessionFactoryScope scope) {
		scope.inSession( session -> assertThrows(
				TransactionRequiredException.class,
				() -> session.createBatch( INSERT_THING, new Batch.Size( 2 ) )
		) );
		scope.inStatelessSession( session -> assertThrows(
				TransactionRequiredException.class,
				() -> session.createBatch( INSERT_THING, new Batch.Size( 2 ) )
		) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void commitWithOpenBatch(SessionFactoryScope scope) {
		// with unsent rows, with only sent rows, and with no rows at all
		for ( int rows : new int[] {3, 2, 0} ) {
			scope.inSession( session -> commitWithOpenBatch( session, rows ) );
			assertCount( scope, 0 );
			scope.inStatelessSession( session -> commitWithOpenBatch( session, rows ) );
			assertCount( scope, 0 );
		}
	}

	private static void commitWithOpenBatch(SharedSessionContract session, int rows) {
		final var transaction = session.beginTransaction();
		final var batch = session.createBatch( INSERT_THING, new Batch.Size( 2 ) );
		addThings( batch, rows );
		final var exception = assertThrows( RuntimeException.class, transaction::commit );
		assertTrue( messages( exception ).contains( INSERT_THING ), messages( exception ) );
		assertFalse( transaction.isActive() );
		assertThrows( IllegalStateException.class, () -> addThings( batch, 1 ) );
		assertThrows( IllegalStateException.class, batch::execute );
		batch.close();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void successiveTransactions(SessionFactoryScope scope) {
		// an open batch is detected in every transaction of a session
		scope.inSession( session -> {
			rollbackWithOpenBatch( session );
			commitWithOpenBatch( session, 3 );
			commitWithOpenBatch( session, 3 );
			final var transaction = session.beginTransaction();
			addThings( session.createBatch( INSERT_THING, new Batch.Size( 2 ) ), 3 ).execute();
			transaction.commit();
			commitWithOpenBatch( session, 0 );
		} );
		assertCount( scope, 3 );
		scope.inStatelessSession( session -> {
			final var transaction = session.beginTransaction();
			session.createBatch( INSERT_THING, new Batch.Size( 2 ) );
			transaction.rollback();
			commitWithOpenBatch( session, 0 );
			commitWithOpenBatch( session, 0 );
		} );
		assertCount( scope, 3 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void commitWithEndedBatches(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var transaction = session.beginTransaction();
			addThings( session.createBatch( INSERT_THING, new Batch.Size( 2 ) ), 3 ).execute();
			// one chunk is sent, and one row discarded
			addThings( session.createBatch( "insert into Thing (id, name) values (:id + 100, :name)", new Batch.Size( 2 ) ), 3 )
					.close();
			transaction.commit();
		} );
		assertCount( scope, 5 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void rollbackWithOpenBatch(SessionFactoryScope scope) {
		scope.inSession( session -> rollbackWithOpenBatch( session ) );
		assertCount( scope, 0 );
		scope.inStatelessSession( session -> rollbackWithOpenBatch( session ) );
		assertCount( scope, 0 );
	}

	private static void rollbackWithOpenBatch(SharedSessionContract session) {
		final var transaction = session.beginTransaction();
		final var batch = session.createBatch( INSERT_THING, new Batch.Size( 2 ) );
		addThings( batch, 3 );
		transaction.rollback();
		assertThrows( IllegalStateException.class, () -> addThings( batch, 1 ) );
		assertThrows( IllegalStateException.class, batch::execute );
		batch.close();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void closeSessionWithOpenBatch(SessionFactoryScope scope) {
		final var escaped = new AtomicReference<Batch>();
		try ( var session = scope.getSessionFactory().openSession() ) {
			session.beginTransaction();
			session.createMutationQuery( "insert into Thing (id, name) values (100, 'marker')" ).executeUpdate();
			escaped.set( addThings( session.createBatch( INSERT_THING, new Batch.Size( 2 ) ), 3 ) );
		}
		assertAbandoned( escaped.get() );
		// the work of the transaction is abandoned, including the rows already sent
		assertCount( scope, 0 );

		try ( var session = scope.getSessionFactory().openStatelessSession() ) {
			session.beginTransaction();
			escaped.set( addThings( session.createBatch( INSERT_THING, new Batch.Size( 2 ) ), 3 ) );
		}
		assertAbandoned( escaped.get() );
		assertCount( scope, 0 );
	}

	private static void assertAbandoned(Batch batch) {
		assertThrows( IllegalStateException.class, () -> addThings( batch, 1 ) );
		assertThrows( IllegalStateException.class, batch::execute );
		batch.close();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void closeSessionWithEndedBatch(SessionFactoryScope scope) {
		// closing a session whose batches have all ended is unaffected
		try ( var session = scope.getSessionFactory().openSession() ) {
			final var transaction = session.beginTransaction();
			addThings( session.createBatch( INSERT_THING, new Batch.Size( 2 ) ), 3 ).execute();
			transaction.commit();
		}
		assertCount( scope, 3 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void statelessWithSuppliedConnection(SessionFactoryScope scope) throws SQLException {
		final var connectionAccess = scope.getSessionFactory().getJdbcServices().getBootstrapJdbcConnectionAccess();
		final var connection = connectionAccess.obtainConnection();
		final boolean autoCommit = connection.getAutoCommit();
		try {
			connection.setAutoCommit( true );
			try ( var session = scope.getSessionFactory().openStatelessSession( connection ) ) {
				// a transaction which the session knows nothing about does not count
				assertThrows(
						TransactionRequiredException.class,
						() -> session.createBatch( INSERT_THING, new Batch.Size( 2 ) )
				);
				session.beginTransaction();
				final var abandoned = session.createBatch( INSERT_THING, new Batch.Size( 2 ) );
				addThings( abandoned, 3 );
				session.getTransaction().rollback();
				assertAbandoned( abandoned );

				session.beginTransaction();
				final var batch = session.createBatch( INSERT_THING, new Batch.Size( 2 ) );
				addThings( batch, 5 );
				assertEquals( 5, batch.execute().getRowsExecuted() );
				session.getTransaction().commit();
			}
		}
		finally {
			connection.setAutoCommit( autoCommit );
			connectionAccess.releaseConnection( connection );
		}
		assertCount( scope, 5 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void statelessRollbackDiscardsBeforeCompletionCallbacks(SessionFactoryScope scope) {
		final var calls = new AtomicInteger();
		scope.inStatelessSession( session -> {
			for ( int i = 0; i < 3; i++ ) {
				session.beginTransaction();
				session.getTransactionCompletionCallbacks().registerCallback( s -> calls.incrementAndGet() );
				session.createBatch( INSERT_THING, new Batch.Size( 2 ) ).close();
				session.getTransaction().rollback();
			}
			assertEquals( 0, calls.get() );
			// callbacks of the transactions rolled back do not run when a later one commits
			session.beginTransaction();
			session.getTransactionCompletionCallbacks().registerCallback( s -> calls.incrementAndGet() );
			session.getTransaction().commit();
			assertEquals( 1, calls.get() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void statelessRollbackWithoutCallbacks(SessionFactoryScope scope) {
		// nothing was registered to be called before completion
		scope.inStatelessSession( session -> {
			final var transaction = session.beginTransaction();
			transaction.rollback();
			assertFalse( transaction.isActive() );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void stateless(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			final var executions = countBatchExecutions( session );
			final var batch = session.createBatch( INSERT_THING, new Batch.Size( 2 ) );
			addThings( batch, 5 );
			final var result = batch.execute();
			assertEquals( 5, result.getRowsExecuted() );
			assertEquals( 3, executions.size() );
		} );
		assertCount( scope, 5 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	void statelessUpsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			final var thing = new Thing();
			thing.id = 1;
			thing.name = "original";
			session.insert( thing );
		} );
		final var inspector = scope.getCollectingStatementInspector();
		scope.inStatelessTransaction( session -> {
			final var executions = countBatchExecutions( session );
			inspector.clear();
			final var batch = session.createBatch(
					"insert into Thing (id, name) values (:id, :name)"
							+ " on conflict (id) do update set name = excluded.name",
					new Batch.Size( 3 )
			);
			addThings( batch, 7 );
			assertEquals( 7, batch.execute().getRowsExecuted() );
			inspector.assertExecutedCount( 1 );
			assertEquals( 3, executions.size() );
		} );
		assertCount( scope, 7 );
		scope.inStatelessTransaction( session -> assertEquals( "thing1", session.get( Thing.class, 1 ).name ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void transactionTimeoutExpiresBetweenChunks(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var transaction = session.getTransaction();
			transaction.setTimeout( 1 );
			transaction.begin();
			try {
				final var batch = session.createBatch( INSERT_THING, new Batch.Size( 2 ) );
				// the first chunk is sent in time
				addThings( batch, 2 );
				try {
					Thread.sleep( 1500 );
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException( e );
				}
				batch.add( row -> row.setParameter( "id", 3 ).setParameter( "name", "thing3" ) );
				// just as for any other statement executed after the timeout
				final var exception = assertThrows(
						TransactionException.class,
						() -> batch.add( row -> row.setParameter( "id", 4 ).setParameter( "name", "thing4" ) )
				);
				assertTrue( exception.getMessage().contains( "timeout" ), exception.getMessage() );
				assertAbandoned( batch );
			}
			finally {
				transaction.rollback();
			}
		} );
		assertCount( scope, 0 );
	}

	/// Add things with ids from 1 to the given number of rows.
	private static Batch addThings(Batch batch, int rows) {
		for ( int i = 1; i <= rows; i++ ) {
			final int id = i;
			batch.add( row -> row.setParameter( "id", id ).setParameter( "name", "thing" + id ) );
		}
		return batch;
	}

	private static void assertCount(SessionFactoryScope scope, long expected) {
		scope.inTransaction( session -> assertEquals(
				expected,
				session.createSelectionQuery( "select count(*) from Thing", Long.class ).getSingleResult()
		) );
	}

	private static String messages(Throwable throwable) {
		final var messages = new StringBuilder();
		for ( var current = throwable; current != null; current = current.getCause() ) {
			messages.append( current.getMessage() ).append( '\n' );
		}
		return messages.toString();
	}
}
