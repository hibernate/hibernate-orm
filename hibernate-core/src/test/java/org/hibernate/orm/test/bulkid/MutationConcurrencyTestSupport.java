package org.hibernate.orm.test.bulkid;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.hibernate.dialect.lock.spi.BlockingDuration;
import org.hibernate.dialect.lock.spi.Operation;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public final class MutationConcurrencyTestSupport {
	private MutationConcurrencyTestSupport() {
	}

	public static void assumeHsqlTableLocks(SessionFactoryScope scope) {
		final var environment = scope.getSessionFactory().getJdbcServices().getJdbcEnvironment();
		final var concurrency = environment.getTransactionConcurrency();
		assumeTrue(
				concurrency.getBlockingDuration( Operation.READ, Operation.WRITE ) != BlockingDuration.NONE,
				"HyperSQL ignores table locks in MVCC mode"
		);
	}

	static void assertAfterWaiting(
			SessionFactoryScope scope,
			String sql,
			String hql,
			Object value,
			int expectedCount
	) throws Exception {
		assertAfterWaiting(
				scope,
				session -> session.createNativeMutationQuery( sql ).executeUpdate(),
				session -> session.createMutationQuery( hql ).setParameter( "value", value ).executeUpdate(),
				expectedCount
		);
	}

	public static void assertAfterWaiting(
			SessionFactoryScope scope,
			Function<Session, Integer> first,
			Function<Session, Integer> second,
			int expectedCount
	) throws Exception {
		final var factory = scope.getSessionFactory();
		final var started = new CountDownLatch( 1 );
		final var listener = new SessionEventListener() {
			@Override
			public void jdbcExecuteStatementStart() {
				started.countDown();
			}
		};
		final var executor = Executors.newSingleThreadExecutor();
		try ( var owner = factory.openSession() ) {
			final var transaction = owner.beginTransaction();
			try {
				assertThat( first.apply( owner ) ).isOne();
				final var contender = executor.submit( () -> {
					try ( var session = factory.withOptions().eventListeners( listener ).openSession() ) {
						return session.fromTransaction( tx -> second.apply( session ) );
					}
				} );
				assertThat( started.await( 10, SECONDS ) ).isTrue();
				assertThrows( TimeoutException.class, () -> contender.get( 200, MILLISECONDS ) );
				transaction.commit();
				assertThat( contender.get( 30, SECONDS ) ).isEqualTo( expectedCount );
			}
			finally {
				if ( transaction.isActive() ) {
					transaction.rollback();
				}
			}
		}
		finally {
			executor.shutdownNow();
		}
	}
}
