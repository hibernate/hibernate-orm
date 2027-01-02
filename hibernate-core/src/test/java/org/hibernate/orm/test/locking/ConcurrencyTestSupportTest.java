package org.hibernate.orm.test.locking;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.testing.orm.junit.Jira;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Guards against accepting Java scheduling delay as proof of a database lock.
/// H2 is an isolated physical fixture here, independent of the selected dialect.
///
/// @author Steve Ebersole
class ConcurrencyTestSupportTest {
	@ParameterizedTest
	@ValueSource(ints = { 100, 25 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void delayedDispatchWithoutOwnerLockFailsTheProof(int milliseconds) throws Exception {
		try ( var connection = DriverManager.getConnection( "jdbc:h2:mem:" + UUID.randomUUID() ) ) {
			seed( connection );
			final var released = new AtomicBoolean();
			final var ownerReleased = new CountDownLatch( 1 );
			final var dispatchedBeforeRelease = new AtomicBoolean();
			final var executions = new AtomicInteger();
			final var delayed = (Connection) Proxy.newProxyInstance(
					Connection.class.getClassLoader(),
					new Class<?>[] { Connection.class },
					(proxy, method, arguments) -> {
						try {
							final var value = method.invoke( connection, arguments );
							if ( method.getName().equals( "prepareStatement" ) ) {
								return Proxy.newProxyInstance(
										PreparedStatement.class.getClassLoader(),
										new Class<?>[] { PreparedStatement.class },
										(p, m, a) -> {
											try {
												if ( m.getName().equals( "executeUpdate" ) && executions.getAndIncrement() == 0 ) {
													// A premature release (the former 200 ms proof) opens this gate.
													// Otherwise dispatch SQL after the bounded gate wait.
													ownerReleased.await( 250, TimeUnit.MILLISECONDS );
													dispatchedBeforeRelease.set( !released.get() );
													assertEquals( milliseconds, timeout( connection ) );
												}
												return m.invoke( value, a );
											}
											catch (InvocationTargetException failure) {
												throw failure.getCause();
											}
										}
								);
							}
							return value;
						}
						catch (InvocationTargetException failure) {
							throw failure.getCause();
						}
					}
			);
			assertThrows( AssertionError.class, () -> assertProtected( factory( delayed ), milliseconds, () -> {
				released.set( true );
				ownerReleased.countDown();
			} ) );
			assertTrue( dispatchedBeforeRelease.get(), "A delayed contender must still execute before owner release" );
			assertTrue( released.get(), "Assertion failure must release the owner" );
			assertEquals( 0, revision( connection ), "Failed proof must roll back the contender" );
			assertEquals( 1897, timeout( connection ), "Restore the native timeout after failure" );
			assertTrue( connection.getAutoCommit(), "Restore auto-commit after failure" );
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { 100, 25 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void realLockConflictAndReleaseAreRequired(int milliseconds) throws Exception {
		final var url = "jdbc:h2:mem:" + UUID.randomUUID();
		try ( var owner = DriverManager.getConnection( url ); var contender = DriverManager.getConnection( url ) ) {
			seed( owner );
			try ( var statement = contender.createStatement() ) {
				statement.execute( "set lock_timeout 1897" );
			}
			owner.setAutoCommit( false );
			try ( var statement = owner.createStatement() ) {
				statement.executeUpdate( "update sample set revision=1 where id=1" );
			}
			assertProtected( factory( contender ), milliseconds, () -> {
				try {
					owner.commit();
				}
				catch (SQLException failure) {
					throw new IllegalStateException( failure );
				}
			} );
			assertEquals( 1, revision( contender ), "Only the owner's update persists" );
			assertEquals( 1897, timeout( contender ), "Restore the native timeout after a real conflict" );
			assertTrue( contender.getAutoCommit(), "Restore auto-commit after success" );
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { 100, 25 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void boundedWaitRestoresTheSelectedNativeTimeout(int milliseconds) throws Exception {
		try ( var connection = DriverManager.getConnection( "jdbc:h2:mem:" + UUID.randomUUID() ) ) {
			seed( connection );
			final var factory = factory( connection );
			try ( var wait = milliseconds == 100
					? ConcurrencyTestSupport.boundedLockWait( connection, factory )
					: ConcurrencyTestSupport.boundedLockWait( connection, factory, milliseconds ) ) {
				assertEquals( milliseconds, timeout( connection ) );
			}
			assertEquals( 1897, timeout( connection ) );
		}
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, -1 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21035")
	void invalidWaitRejectsBeforeAcquiringAContender(int milliseconds) {
		final var released = new AtomicBoolean();
		assertThrows( IllegalArgumentException.class, () -> ConcurrencyTestSupport.assertWriteProtected(
				null, "sample", 1, milliseconds, () -> released.set( true )
		) );
		assertThrows( IllegalArgumentException.class, () -> ConcurrencyTestSupport.boundedLockWait( null, null, milliseconds ) );
		assertFalse( released.get() );
	}

	private static void assertProtected(
			SessionFactoryImplementor factory,
			int milliseconds,
			Runnable release
	) throws Exception {
		if ( milliseconds == 100 ) {
			ConcurrencyTestSupport.assertWriteProtected( factory, "sample", 1, release );
		}
		else {
			ConcurrencyTestSupport.assertWriteProtected( factory, "sample", 1, milliseconds, release );
		}
	}

	private static SessionFactoryImplementor factory(Connection connection) throws Exception {
		final var factory = mock( SessionFactoryImplementor.class, RETURNS_DEEP_STUBS );
		when( factory.getJdbcServices().getDialect() ).thenReturn( new H2Dialect() );
		when( factory.getJdbcServices().getBootstrapJdbcConnectionAccess().obtainConnection() ).thenReturn( connection );
		when( factory.getJdbcServices().getJdbcEnvironment().getJdbcMetadata().getTransactionIsolation() ).thenReturn( 2 );
		return factory;
	}

	private static void seed(Connection connection) throws Exception {
		try ( var statement = connection.createStatement() ) {
			statement.execute( "create table sample (id int primary key, revision int)" );
			statement.execute( "insert into sample values (1,0)" );
			statement.execute( "set lock_timeout 1897" );
		}
	}

	private static int timeout(Connection connection) throws Exception {
		try ( var statement = connection.createStatement(); var rows = statement.executeQuery( "call lock_timeout()" ) ) {
			assertTrue( rows.next() );
			return rows.getInt( 1 );
		}
	}

	private static int revision(Connection connection) throws Exception {
		return ConcurrencyTestSupport.revision( connection, "select revision from sample where id=?", 1 );
	}
}
