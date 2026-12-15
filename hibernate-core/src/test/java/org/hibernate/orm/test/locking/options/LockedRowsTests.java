package org.hibernate.orm.test.locking.options;

import jakarta.persistence.LockModeType;
import jakarta.persistence.Timeout;
import org.hibernate.PessimisticLockException;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.dialect.lock.internal.PessimisticEntityLockException;
import org.hibernate.jpa.SpecHints;
import org.hibernate.testing.orm.AsyncExecutor;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.LockMode.PESSIMISTIC_WRITE;
import static org.hibernate.Timeouts.NO_WAIT;
import static org.hibernate.Timeouts.SKIP_LOCKED;
import static org.hibernate.event.spi.LockEvent.ILLEGAL_SKIP_LOCKED;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Tests for {@linkplain jakarta.persistence.Timeout}, including
 * "magic values".
 *
 * @implNote Tests with {@linkplain org.hibernate.Session#find} and
 * {@linkplain org.hibernate.Session#lock} as hopefully representative.
 *
 * @see org.hibernate.Timeouts#SKIP_LOCKED
 * @see org.hibernate.Timeouts#NO_WAIT
 *
 * @author Steve Ebersole
 */
@SuppressWarnings("JUnitMalformedDeclaration")
@DomainModel(annotatedClasses = {Book.class, Person.class, Publisher.class, Report.class})
@SessionFactory(useCollectingStatementObserver = true)
@Jira( "https://hibernate.atlassian.net/browse/HHH-19336" )
@Jira( "https://hibernate.atlassian.net/browse/HHH-19459" )
@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsSelectLocking.class )
@Tag("db-locking")
public class LockedRowsTests {
	@BeforeEach
	void createTestData(SessionFactoryScope factoryScope) {
		factoryScope.dropData();
		Helper.createTestData( factoryScope );
	}

	@AfterEach
	void dropTestData(SessionFactoryScope factoryScope) {
		factoryScope.dropData();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportNoWait.class)
	@SkipForDialect(dialectClass = SybaseASEDialect.class, majorVersion = 16, minorVersion = 0, microVersion = 2,
			versionMatchMode = VersionMatchMode.SAME_OR_OLDER, reason = "holdlock isn't the same as updating a row. Bug in our Sybase ASE version?")
	void testFindNoWait(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			session.find(Book.class,1, PESSIMISTIC_WRITE);

			factoryScope.inTransaction( (session2) -> {
				try {
					session2.find(Book.class,1, PESSIMISTIC_WRITE, NO_WAIT);
					fail("Expecting a failure due to locked rows and no-wait");
				}
				catch (jakarta.persistence.PessimisticLockException | jakarta.persistence.LockTimeoutException expected) {
					System.out.println( "Caught expected exception - " + expected );
				}
			} );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportNoWait.class)
	@SkipForDialect(dialectClass = CockroachDialect.class, reason = "Seems FOR UPDATE locks might block read accesses of other TXs")
	@SkipForDialect(dialectClass = SybaseASEDialect.class, majorVersion = 16, minorVersion = 0, microVersion = 2,
			versionMatchMode = VersionMatchMode.SAME_OR_OLDER, reason = "holdlock isn't the same as updating a row. Bug in our Sybase ASE version?")
	void testLockNoWait(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			session.find(Book.class,1, PESSIMISTIC_WRITE);

			factoryScope.inTransaction( (session2) -> {
				try {
					final Book book = session2.find( Book.class, 1 );
					session2.lock( book, PESSIMISTIC_WRITE, NO_WAIT );
					fail("Expecting a failure due to locked rows and no-wait");
				}
				catch (PessimisticLockException | PessimisticEntityLockException expected) {
				}
			} );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSkipLocked.class)
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "Sybase ASE supports SKIP_LOCKED only with PESSIMISTIC_READ")
	void testQuerySkipLocked(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session1) -> {
			session1.find(Book.class,1, PESSIMISTIC_WRITE);

			factoryScope.inTransaction( (session2) -> {
				final List<Book> books = session2.createQuery( "from Book", Book.class )
						.setLockMode( LockModeType.PESSIMISTIC_WRITE )
						.setHint( SpecHints.HINT_SPEC_LOCK_TIMEOUT, SKIP_LOCKED.milliseconds() )
						.getResultList();
				// id=1 should be skipped since it is locked in `session1`
				assertThat( books ).hasSize( 3 );
				assertThat( books ).map( Book::getId ).containsOnly( 2, 3, 4 );
			} );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSkipLocked.class)
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "Sybase ASE supports SKIP_LOCKED only with PESSIMISTIC_READ")
	void testFindSkipLocked(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			session.find(Book.class,1, PESSIMISTIC_WRITE);

			factoryScope.inTransaction( (session2) -> {
				final Book book = session2.find( Book.class, 1, PESSIMISTIC_WRITE, SKIP_LOCKED );
				assertThat( book ).isNull();
			} );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSkipLocked.class)
	void testLockSkipLocked(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			final Book book = session.find( Book.class, 1 );
			try {
				session.lock( book, PESSIMISTIC_WRITE, SKIP_LOCKED );
				fail( "Expecting failure" );
			}
			catch (IllegalArgumentException iae) {
				assertThat( iae.getMessage() ).isEqualTo( ILLEGAL_SKIP_LOCKED );
			}
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsWait.class)
	void testFindWait(SessionFactoryScope factoryScope) {
		AsyncExecutor.executeAsync( 1, TimeUnit.SECONDS, () -> {
			factoryScope.inTransaction( (session) -> {
				session.find(Book.class,1, PESSIMISTIC_WRITE);
			} );
		} );

		factoryScope.inTransaction( (session) -> {
			final Book book = session.find( Book.class, 1, PESSIMISTIC_WRITE, Timeout.seconds(3) );
			assertThat( book ).isNotNull();
		} );
	}

	@Test
	@Jira( "https://hibernate.atlassian.net/browse/HHH-21458" )
	@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
	void testFindWaitTimeout(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			session.find( Book.class, 1, PESSIMISTIC_WRITE );

			factoryScope.inTransaction( (session2) -> {
				final long start = System.nanoTime();
				try {
					session2.find( Book.class, 1, PESSIMISTIC_WRITE, Timeout.seconds( 1 ) );
					fail( "Expecting a failure due to locked rows and timeout" );
				}
				catch (jakarta.persistence.LockTimeoutException expected) {
				}
				// without the timeout, MySQL waits for innodb_lock_wait_timeout (50 seconds by default)
				assertThat( TimeUnit.NANOSECONDS.toSeconds( System.nanoTime() - start ) ).isLessThan( 10 );
			} );
		} );
	}
}
