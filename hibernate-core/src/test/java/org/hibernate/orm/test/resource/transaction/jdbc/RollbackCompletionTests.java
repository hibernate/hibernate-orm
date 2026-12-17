package org.hibernate.orm.test.resource.transaction.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;

import org.hibernate.SessionEventListener;
import org.hibernate.TransactionException;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.orm.test.common.JournalingTransactionObserver;
import org.hibernate.resource.transaction.spi.TransactionStatus;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = RollbackCompletionTests.RollbackEntity.class)
@SessionFactory
@ServiceRegistry(settings = @Setting(name = AvailableSettings.CONNECTION_PROVIDER_DISABLES_AUTOCOMMIT, value = "false"))
@JiraKey("HHH-14504")
class RollbackCompletionTests {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void successfulRollbackNotifiesOnce(boolean autoCommit, SessionFactoryScope scope) throws SQLException {
		checkRollback( autoCommit, false, false, scope );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void releaseFailureAfterRollbackStillNotifies(boolean autoCommit, SessionFactoryScope scope) throws SQLException {
		checkRollback( autoCommit, true, false, scope );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void callbackFailureDoesNotMaskReleaseFailure(boolean autoCommit, SessionFactoryScope scope) throws SQLException {
		checkRollback( autoCommit, true, true, scope );
	}

	private static void checkRollback(
			boolean autoCommit, boolean failRelease, boolean failCallback, SessionFactoryScope scope) throws SQLException {
		final var releaseFailure = new IllegalStateException( "Connection release failed" );
		final var callbackFailure = new IllegalStateException( "Completion callback failed" );
		final var listener = new CompletionListener( failRelease ? releaseFailure : null );
		final var observer = new JournalingTransactionObserver() {
			@Override
			public void afterCompletion(boolean successful, boolean delayed) {
				super.afterCompletion( successful, delayed );
				assertFalse( successful );
				if ( failCallback ) {
					throw callbackFailure;
				}
			}
		};
		try ( var session = scope.getSessionFactory().withOptions()
				.connectionHandlingMode( DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION )
				.eventListeners( listener ).openSession() ) {
			((SessionImplementor) session).getJdbcCoordinator().getLogicalConnection()
					.getPhysicalConnection().setAutoCommit( autoCommit );
			final var transaction = session.beginTransaction();
			transaction.registerSynchronization( listener );
			((SessionImplementor) session).getTransactionCoordinator().addObserver( observer );
			session.persist( new RollbackEntity() );
			session.flush();

			if ( failRelease ) {
				assertSame( releaseFailure, assertThrows( IllegalStateException.class, transaction::rollback ) );
				assertArrayEquals( failCallback ? new Throwable[] { callbackFailure } : new Throwable[0],
						releaseFailure.getSuppressed() );
			}
			else {
				transaction.rollback();
			}
			assertEquals( autoCommit ? TransactionStatus.NOT_ACTIVE : TransactionStatus.ROLLED_BACK,
					transaction.getStatus() );
			assertEquals( List.of( Status.STATUS_ROLLEDBACK ), listener.statuses );
			assertEquals( 1, listener.releases );
			assertEquals( 1, listener.completions );
			assertEquals( 1, observer.getAfterCompletions() );
		}
		scope.inTransaction( session -> assertNull( session.find( RollbackEntity.class, 1 ) ) );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@RequiresDialect(H2Dialect.class)
	void rollbackFailureDoesNotNotify(boolean autoCommit, SessionFactoryScope scope) throws SQLException {
		final var listener = new CompletionListener( null );
		final var observer = new JournalingTransactionObserver();
		try ( var session = scope.getSessionFactory().withOptions()
				.connectionHandlingMode( DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION )
				.eventListeners( listener ).openSession() ) {
			((SessionImplementor) session).getJdbcCoordinator().getLogicalConnection()
					.getPhysicalConnection().setAutoCommit( autoCommit );
			final var transaction = session.beginTransaction();
			transaction.registerSynchronization( listener );
			((SessionImplementor) session).getTransactionCoordinator().addObserver( observer );
			session.persist( new RollbackEntity() );
			session.flush();
			// H2 rolls back on close, but Hibernate cannot confirm that from the failed rollback call.
			session.doWork( Connection::close );

			assertThrows( TransactionException.class, transaction::rollback );
			assertEquals( TransactionStatus.FAILED_ROLLBACK, transaction.getStatus() );
			assertEquals( List.of(), listener.statuses );
			assertEquals( 0, listener.releases );
			assertEquals( 0, listener.completions );
			assertEquals( 0, observer.getAfterCompletions() );
		}
		scope.inTransaction( session -> assertNull( session.find( RollbackEntity.class, 1 ) ) );
	}

	private static class CompletionListener implements SessionEventListener, Synchronization {
		private final RuntimeException releaseFailure;
		private final List<Integer> statuses = new ArrayList<>();
		private int releases;
		private int completions;

		private CompletionListener(RuntimeException releaseFailure) {
			this.releaseFailure = releaseFailure;
		}

		@Override
		public void jdbcConnectionReleaseEnd() {
			releases++;
			if ( releaseFailure != null ) {
				throw releaseFailure;
			}
		}

		@Override
		public void transactionCompletion(boolean successful) {
			assertFalse( successful );
			completions++;
		}

		@Override
		public void beforeCompletion() {
		}

		@Override
		public void afterCompletion(int status) {
			statuses.add( status );
		}
	}

	@Entity(name = "RollbackEntity")
	static class RollbackEntity {
		@Id
		private int id = 1;
	}
}
