package org.hibernate.orm.test.stateless;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.LockModeType;

import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.StatelessSession;
import org.hibernate.dialect.lock.spi.Operation;
import org.hibernate.dialect.lock.spi.TransactionConcurrencies;
import org.hibernate.dialect.lock.spi.TransactionConcurrency;
import org.hibernate.orm.test.locking.ConcurrencyConfiguration;
import org.hibernate.orm.test.locking.ConcurrencyConfiguration.Row;
import org.hibernate.orm.test.locking.ConcurrencyTestSupport;
import org.hibernate.testing.orm.TransactionConcurrencyChecks;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.*;

/// Stateless optimistic protection must survive result consumption, resource
/// closure, and temporary-context cleanup until its transaction completes.
///
/// @author Steve Ebersole
@JiraKey("HHH-21035")
@Tag("db-locking")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class StatelessOptimisticProtectionTest {
	// Deliberately supplied configuration: freshness alone must never be used
	// as proof of retained protection, even on a database capable of locking.
	static final TransactionConcurrency CURRENT_ONLY = TransactionConcurrencies.builder( "current-only-test" )
			.read( Operation.READ, new TransactionConcurrencies.Guarantees( true, false, false, false, true ) )
			.read( Operation.CURRENT_READ, new TransactionConcurrencies.Guarantees( true, false, false, false, true ) ).build();

	private static final int H2_LOCK_TIMEOUT_MILLIS = 25;
	private final FixtureOwner fixtures = new FixtureOwner();

	@AfterAll
	void closeFixtures() throws Exception {
		fixtures.close();
	}

	enum Read { FIND, REFRESH, MULTIPLE, LIST, STREAM, EARLY_STREAM, LEGACY_ALIAS }

	static Stream<Arguments> protections() {
		return ConcurrencyConfiguration.configurations().flatMap( configuration ->
				Stream.of( LockModeType.OPTIMISTIC, LockModeType.OPTIMISTIC_FORCE_INCREMENT ).flatMap( mode ->
						Stream.of( Read.values() ).flatMap( read ->
								Stream.of( true, false ).flatMap( commit ->
										(read == Read.MULTIPLE || read == Read.LIST || read == Read.STREAM || read == Read.LEGACY_ALIAS
												? Stream.of( 1, 2 ) : Stream.of( 1 ))
										.map( id -> Arguments.of( configuration, mode, read, commit, id ) ) ) ) ) );
	}

	static Stream<Arguments> rejections() {
		// All public request routes are checked without multiplying a simulated
		// descriptor by snapshot variants that cannot influence its declared facts.
		return Stream.of( Read.values() ).map( read -> Arguments.of( read ) );
	}

	@ParameterizedTest
	@MethodSource("protections")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsConcurrentTransactions.class)
	void protectsExposedRowsUntilCompletion(
			ConcurrencyConfiguration configuration,
			LockModeType mode,
			Read read,
			boolean commit,
			int probeId
	) throws Exception {
		try ( var invocation = fixtures.acquire( configuration, null ) ) {
			final var fixture = invocation.fixture();
			// Each invocation starts with evicted cache entries and independently seeded rows.
			try ( var warm = fixture.factory.openSession() ) {
				warm.beginTransaction();
				assertEquals( 0, warm.find( Row.class, 1 ).revision );
				assertEquals( 0, warm.find( Row.class, 2 ).revision );
				warm.getTransaction().commit();
			}
			assertTrue( fixture.factory.getCache().containsEntity( Row.class, 1 ) );
			assertTrue( fixture.factory.getCache().containsEntity( Row.class, 2 ) );
			try ( var session = fixture.factory.openStatelessSession() ) {
				final var transaction = session.beginTransaction();
				try {
					session.doWork( fixture::assertConfiguration );
					final var concurrency = fixture.factory.getJdbcServices().getJdbcEnvironment().getTransactionConcurrency();
					final boolean supported = TransactionConcurrencyChecks.supportsStatelessOptimisticLocking( concurrency );
					if ( mode == LockModeType.OPTIMISTIC && !supported ) {
						assertFalse( configuration.knownReadProfile( fixture.factory.getJdbcServices().getDialect() ),
								"Required profile unexpectedly lost retained protection: " + configuration );
						assertThrows( HibernateException.class, () -> read( session, read, mode ) );
					}
					else {
						final var rows = read( session, read, mode );
						assertTrue( rows.stream().anyMatch( row -> row.id == probeId ) );
						final int exposedRevision = mode == LockModeType.OPTIMISTIC ? 0 : 1;
						rows.forEach( row -> assertEquals( exposedRevision, row.revision, "Increment must precede exposure" ) );
						ConcurrencyTestSupport.assertWriteProtected(
								fixture.factory,
								"concurrency_row",
								probeId,
								H2_LOCK_TIMEOUT_MILLIS,
								() -> {
									if ( commit ) {
										transaction.commit();
									}
									else {
										transaction.rollback();
									}
								}
						);
						assertStored( fixture, probeId, commit ? exposedRevision : 0 );
						// No deferred increment and no replay in the next healthy transaction.
						session.beginTransaction().commit();
						assertStored( fixture, probeId, commit ? exposedRevision : 0 );
					}
				}
				finally {
					if ( transaction.isActive() ) {
						transaction.rollback();
					}
				}
			}
			invocation.markSuccessful();
		}
	}

	@ParameterizedTest
	@MethodSource("rejections")
	void freshnessWithoutRetentionIsRejectedBeforeSql(Read read) throws Exception {
		final var configuration = ConcurrencyConfiguration.configurations().findFirst().orElseThrow();
		try ( var invocation = fixtures.acquire( configuration, CURRENT_ONLY ) ) {
			final var fixture = invocation.fixture();
			final var statements = new ArrayList<String>();
			try ( var session = fixture.factory.createEntityAgent(
					(org.hibernate.StatementObserver) (sql, batch) -> statements.add( sql ) ) ) {
				final var transaction = session.beginTransaction();
				try {
					final var failure = assertThrows( HibernateException.class, () -> read( session, read, LockModeType.OPTIMISTIC ) );
					assertTrue( failure.getMessage().contains( "transaction-long row protection" ) );
					assertTrue( statements.isEmpty(), "Unsupported request executed SQL: " + statements );
				}
				finally {
					if ( transaction.isActive() ) {
						transaction.rollback();
					}
				}
			}
			invocation.markSuccessful();
		}
	}

	@SuppressWarnings("removal")
	private static List<Row> read(StatelessSession session, Read read, LockModeType mode) {
		return switch ( read ) {
			case FIND -> List.of( session.find( Row.class, 1, mode ) );
			case REFRESH -> {
				final var row = new Row( 1 );
				row.revision = -1;
				session.refresh( row, mode );
				yield List.of( row );
			}
			case MULTIPLE -> session.findMultiple( Row.class, List.of( 1, 2 ), mode );
			case LIST, LEGACY_ALIAS, STREAM, EARLY_STREAM -> {
				final var query = session.createSelectionQuery( "from ConcurrencyRow r order by r.id", Row.class );
				if ( read == Read.LEGACY_ALIAS ) {
					// The deprecated alias setter now promotes the global mode.
					((org.hibernate.query.internal.SelectionQueryImpl<Row>) query).getQueryOptions().getLockOptions()
							.setAliasSpecificLockMode( "r", LockMode.fromJpaLockMode( mode ) );
				}
				else query.setLockMode( mode );
				final List<Row> result;
				if ( read == Read.STREAM || read == Read.EARLY_STREAM ) {
					try ( var stream = query.getResultStream() ) {
						result = read == Read.EARLY_STREAM ? List.of( stream.findFirst().orElseThrow() ) : stream.toList();
					}
				}
				else result = query.getResultList();
				assertEquals( mode, query.getLockMode(), "Execution must not mutate caller-visible locking options" );
				yield result;
			}
		};
	}

	private static void assertStored(ConcurrencyConfiguration.Fixture fixture, int id, int revision) {
		try ( var session = fixture.factory.openSession() ) {
			session.beginTransaction();
			try {
				assertEquals( revision, session.find( Row.class, id ).revision, "Cache-visible revision" );
				assertEquals( revision, session.createSelectionQuery( "select revision from ConcurrencyRow where id=:id", Integer.class )
						.setParameter( "id", id ).getSingleResult(), "Database revision" );
			}
			finally { session.getTransaction().rollback(); }
		}
	}

	/// One active schema only: configurations use overlapping tables outside SQL Server.
	static final class FixtureOwner implements AutoCloseable {
		@FunctionalInterface
		interface Opener {
			ConcurrencyConfiguration.Fixture open(
					ConcurrencyConfiguration configuration,
					TransactionConcurrency declaration
			) throws Exception;
		}

		@FunctionalInterface
		interface Closer {
			void close(ConcurrencyConfiguration.Fixture fixture) throws Exception;
		}

		private final Opener opener;
		private final Closer closer;
		private ConcurrencyConfiguration.Fixture active;
		private ConcurrencyConfiguration configuration;
		private TransactionConcurrency declaration;
		private Throwable closeFailure;
		private boolean acquired;
		private boolean closed;

		FixtureOwner() {
			this( ConcurrencyConfiguration::open, ConcurrencyConfiguration.Fixture::close );
		}

		FixtureOwner(Opener opener, Closer closer) {
			this.opener = opener;
			this.closer = closer;
		}

		FixtureUse acquire(
				ConcurrencyConfiguration requested,
				TransactionConcurrency requestedDeclaration
		) throws Exception {
			if ( closed || acquired || closeFailure != null ) {
				throw new IllegalStateException( "Fixture owner is closed, in use, or failed to close", closeFailure );
			}
			if ( active == null || !requested.equals( configuration ) || requestedDeclaration != declaration ) {
				discard();
				active = opener.open( requested, requestedDeclaration );
				configuration = requested;
				declaration = requestedDeclaration;
			}
			try {
				active.resetRows();
			}
			catch (Exception | Error failure) {
				try {
					discard();
				}
				catch (Exception | Error cleanup) {
					failure.addSuppressed( cleanup );
				}
				throw failure;
			}
			acquired = true;
			return new FixtureUse( this, active );
		}

		private void discard() throws Exception {
			if ( active != null ) {
				try {
					closer.close( active );
					active = null;
					configuration = null;
					declaration = null;
				}
				catch (Exception | Error failure) {
					closeFailure = failure;
					throw failure;
				}
			}
		}

		private void release(boolean successful) throws Exception {
			acquired = false;
			if ( !successful ) {
				discard();
			}
		}

		@Override
		public void close() throws Exception {
			if ( acquired ) {
				throw new IllegalStateException( "Cannot close a fixture with an active invocation" );
			}
			if ( !closed ) {
				closed = true;
				// A failed close was already reported. Do not retry uncertain schema teardown.
				if ( closeFailure == null ) {
					discard();
				}
			}
		}
	}

	static final class FixtureUse implements AutoCloseable {
		private FixtureOwner owner;
		private final ConcurrencyConfiguration.Fixture fixture;
		private boolean successful;

		private FixtureUse(FixtureOwner owner, ConcurrencyConfiguration.Fixture fixture) {
			this.owner = owner;
			this.fixture = fixture;
		}

		ConcurrencyConfiguration.Fixture fixture() {
			if ( owner == null ) {
				throw new IllegalStateException( "Invocation already closed" );
			}
			return fixture;
		}

		void markSuccessful() {
			if ( owner == null ) {
				throw new IllegalStateException( "Invocation already closed" );
			}
			successful = true;
		}

		@Override
		public void close() throws Exception {
			if ( owner != null ) {
				final var current = owner;
				owner = null;
				current.release( successful );
			}
		}
	}
}
