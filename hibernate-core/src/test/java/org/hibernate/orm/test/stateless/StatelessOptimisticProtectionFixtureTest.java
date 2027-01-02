package org.hibernate.orm.test.stateless;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.hibernate.HibernateException;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.orm.test.locking.ConcurrencyConfiguration;
import org.hibernate.orm.test.locking.ConcurrencyConfiguration.Fixture;
import org.hibernate.orm.test.locking.ConcurrencyConfiguration.Row;
import org.hibernate.orm.test.locking.ConcurrencyTestSupport;
import org.hibernate.orm.test.stateless.StatelessOptimisticProtectionTest.FixtureOwner;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.opentest4j.TestAbortedException;

import static org.hibernate.orm.test.stateless.StatelessOptimisticProtectionTest.CURRENT_ONLY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Retained fixtures must provide independent database/cache state and safe failure cleanup.
///
/// @author Steve Ebersole
@RequiresDialect(H2Dialect.class)
@Execution(ExecutionMode.SAME_THREAD)
class StatelessOptimisticProtectionFixtureTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void reuseResetsCommittedAndRolledBackRowsAndEvictsStaleCache() throws Exception {
		final var configuration = configuration();
		try ( var owner = new FixtureOwner() ) {
			final SessionFactoryImplementor first;
			try ( var use = owner.acquire( configuration, null ) ) {
				final var fixture = use.fixture();
				first = fixture.factory;
				assertFresh( fixture );
				first.inTransaction( session -> session.doWork( connection -> {
					try ( var statement = connection.createStatement() ) {
						statement.executeUpdate( "update concurrency_row set revision=7 where id=1" );
					}
				} ) );
				assertTrue( first.getCache().containsEntity( Row.class, 1 ) );
				first.inTransaction( session -> session.doWork( connection -> assertEquals(
						7, ConcurrencyTestSupport.revision( connection, "select revision from concurrency_row where id=?", 1 )
				) ) );
				use.markSuccessful();
			}
			try ( var use = owner.acquire( configuration, null ) ) {
				assertSame( first, use.fixture().factory );
				assertFresh( use.fixture() );
				try ( var session = first.openSession() ) {
					final var transaction = session.beginTransaction();
					try {
						session.doWork( connection -> {
							try ( var statement = connection.createStatement() ) {
								statement.executeUpdate( "update concurrency_row set revision=9 where id=2" );
							}
						} );
					}
					finally {
						transaction.rollback();
					}
				}
				use.markSuccessful();
			}
			try ( var use = owner.acquire( configuration, null ) ) {
				assertSame( first, use.fixture().factory );
				assertFresh( use.fixture() );
				use.markSuccessful();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void replacementClosesBeforeOpeningAndSeparatesDeclarations() throws Exception {
		final var configurations = ConcurrencyConfiguration.configurations().toList();
		final var previous = new AtomicReference<SessionFactoryImplementor>();
		final var opens = new AtomicInteger();
		try ( var owner = new FixtureOwner( (configuration, declaration) -> {
			if ( previous.get() != null ) {
				assertTrue( previous.get().isClosed(), "Previous schema owner must close before construction" );
			}
			final var fixture = configuration.open( declaration );
			previous.set( fixture.factory );
			opens.incrementAndGet();
			return fixture;
		}, Fixture::close ) ) {
			for ( var configuration : new ConcurrencyConfiguration[] {
					configurations.get( 0 ), configurations.get( 1 ), configurations.get( 0 )
			} ) {
				try ( var use = owner.acquire( configuration, null ) ) {
					assertFresh( use.fixture() );
					use.markSuccessful();
				}
			}
			try ( var use = owner.acquire( configurations.get( 0 ), CURRENT_ONLY ) ) {
				assertSame( CURRENT_ONLY, use.fixture().factory.getJdbcServices().getJdbcEnvironment().getTransactionConcurrency() );
				assertFresh( use.fixture() );
				use.markSuccessful();
			}
			try ( var use = owner.acquire( configurations.get( 0 ), null ) ) {
				assertNotSame( CURRENT_ONLY, use.fixture().factory.getJdbcServices().getJdbcEnvironment().getTransactionConcurrency() );
				assertFresh( use.fixture() );
				use.markSuccessful();
			}
			assertEquals( 5, opens.get() );
		}
		assertTrue( previous.get().isClosed() );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void failedAndAbortedInvocationsDiscardTheFixture(boolean aborted) throws Exception {
		try ( var owner = new FixtureOwner() ) {
			final var failedFactory = new AtomicReference<SessionFactoryImplementor>();
			final Throwable failure = aborted ? new TestAbortedException( "injected abort" ) : new AssertionError( "injected failure" );
			final var observed = assertThrows( failure.getClass(), () -> {
				try ( var use = owner.acquire( configuration(), null ) ) {
					failedFactory.set( use.fixture().factory );
					throw failure;
				}
			} );
			assertSame( failure, observed );
			assertTrue( failedFactory.get().isClosed() );
			try ( var use = owner.acquire( configuration(), null ) ) {
				assertNotSame( failedFactory.get(), use.fixture().factory );
				assertFresh( use.fixture() );
				use.markSuccessful();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void cleanupFailureIsSuppressedAndPoisonsFurtherAcquisition() throws Exception {
		final var cleanup = new IllegalStateException( "injected cleanup failure" );
		final var primary = new AssertionError( "primary assertion" );
		final var closedFactory = new AtomicReference<SessionFactoryImplementor>();
		final var closes = new AtomicInteger();
		try ( var owner = new FixtureOwner( ConcurrencyConfiguration::open, fixture -> {
			fixture.close();
			closedFactory.set( fixture.factory );
			closes.incrementAndGet();
			throw cleanup;
		} ) ) {
			final var observed = assertThrows( AssertionError.class, () -> {
				try ( var use = owner.acquire( configuration(), null ) ) {
					throw primary;
				}
			} );
			assertSame( primary, observed );
			assertEquals( 1, observed.getSuppressed().length );
			assertSame( cleanup, observed.getSuppressed()[0] );
			assertTrue( closedFactory.get().isClosed() );
			assertSame( cleanup, assertThrows( IllegalStateException.class, () -> owner.acquire( configuration(), null ) ).getCause() );
		}
		assertEquals( 1, closes.get(), "Do not retry uncertain schema teardown" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void resetFailureDiscardsTheDamagedSchema() throws Exception {
		try ( var owner = new FixtureOwner() ) {
			final SessionFactoryImplementor first;
			try ( var use = owner.acquire( configuration(), null ) ) {
				first = use.fixture().factory;
				use.markSuccessful();
			}
			first.inTransaction( session -> session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "drop table concurrency_row" );
				}
			} ) );
			assertThrows( HibernateException.class, () -> owner.acquire( configuration(), null ) );
			assertTrue( first.isClosed() );
			try ( var use = owner.acquire( configuration(), null ) ) {
				assertNotSame( first, use.fixture().factory );
				assertFresh( use.fixture() );
				use.markSuccessful();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void rejectsOverlappingLeasesAndUseAfterFinalClose() throws Exception {
		final var owner = new FixtureOwner();
		final SessionFactoryImplementor factory;
		try ( owner ) {
			try ( var use = owner.acquire( configuration(), null ) ) {
				factory = use.fixture().factory;
				assertThrows( IllegalStateException.class, () -> owner.acquire( configuration(), null ) );
				assertThrows( IllegalStateException.class, owner::close );
				assertFresh( use.fixture() );
				use.markSuccessful();
			}
		}
		assertTrue( factory.isClosed() );
		owner.close();
		assertThrows( IllegalStateException.class, () -> owner.acquire( configuration(), null ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void constructionFailureDoesNotInstallAReusableFixture() throws Exception {
		final var attempts = new AtomicInteger();
		final var failure = new IOException( "injected construction failure" );
		try ( var owner = new FixtureOwner( (configuration, declaration) -> {
			if ( attempts.incrementAndGet() == 1 ) {
				throw failure;
			}
			return configuration.open( declaration );
		}, Fixture::close ) ) {
			assertSame( failure, assertThrows( IOException.class, () -> owner.acquire( configuration(), null ) ) );
			try ( var use = owner.acquire( configuration(), null ) ) {
				assertFresh( use.fixture() );
				use.markSuccessful();
			}
			assertEquals( 2, attempts.get() );
		}
	}

	private static ConcurrencyConfiguration configuration() {
		return ConcurrencyConfiguration.configurations().findFirst().orElseThrow();
	}

	private static void assertFresh(Fixture fixture) {
		assertFalse( fixture.factory.getCache().containsEntity( Row.class, 1 ) );
		assertFalse( fixture.factory.getCache().containsEntity( Row.class, 2 ) );
		fixture.factory.inTransaction( session -> {
			session.doWork( fixture::assertConfiguration );
			assertEquals( 0, session.find( Row.class, 1 ).revision );
			assertEquals( 0, session.find( Row.class, 2 ).revision );
		} );
		assertTrue( fixture.factory.getCache().containsEntity( Row.class, 1 ) );
		assertTrue( fixture.factory.getCache().containsEntity( Row.class, 2 ) );
	}
}
