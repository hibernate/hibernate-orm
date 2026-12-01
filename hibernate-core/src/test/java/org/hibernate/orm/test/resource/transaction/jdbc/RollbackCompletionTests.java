package org.hibernate.orm.test.resource.transaction.jdbc;

import java.sql.Connection;
import java.sql.SQLException;

import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;

import org.hibernate.TransactionException;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;
import org.hibernate.resource.jdbc.internal.LogicalConnectionManagedImpl;
import org.hibernate.resource.jdbc.internal.ResourceRegistryStandardImpl;
import org.hibernate.resource.jdbc.spi.JdbcSessionOwner;
import org.hibernate.resource.transaction.backend.jdbc.internal.JdbcResourceLocalTransactionCoordinatorBuilderImpl;
import org.hibernate.resource.transaction.backend.jdbc.spi.JdbcResourceTransactionAccess;
import org.hibernate.resource.transaction.spi.TransactionCoordinator;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorOwner;
import org.hibernate.resource.transaction.spi.TransactionObserver;
import org.hibernate.resource.transaction.spi.TransactionStatus;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

@JiraKey("HHH-14504")
class RollbackCompletionTests {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void successfulRollbackNotifiesOnce(boolean autoCommit) throws SQLException {
		final var fixture = fixture( autoCommit );
		fixture.driver.rollback();
		verify( fixture.connection ).rollback();
		verifyCompletion( fixture );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void releaseFailureAfterRollbackStillNotifies(boolean autoCommit) throws SQLException {
		final var fixture = fixture( autoCommit );
		final var failure = new IllegalStateException( "Connection release failed" );
		doThrow( failure ).when( fixture.access ).releaseConnection( fixture.connection );

		assertSame( failure, assertThrows( IllegalStateException.class, fixture.driver::rollback ) );
		assertEquals( autoCommit ? TransactionStatus.NOT_ACTIVE : TransactionStatus.ROLLED_BACK,
				fixture.driver.getStatus() );
		verify( fixture.connection ).rollback();
		verifyCompletion( fixture );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void rollbackFailureDoesNotNotify(boolean sqlException) throws SQLException {
		final var fixture = fixture( false );
		final Exception failure = sqlException
				? new SQLException( "Rollback failed" )
				: new IllegalStateException( "Rollback failed" );
		doThrow( failure ).when( fixture.connection ).rollback();

		final var thrown = assertThrows( RuntimeException.class, fixture.driver::rollback );
		if ( sqlException ) {
			assertEquals( TransactionException.class, thrown.getClass() );
			assertSame( failure, thrown.getCause() );
		}
		else {
			assertSame( failure, thrown );
		}
		assertEquals( sqlException ? TransactionStatus.FAILED_ROLLBACK : TransactionStatus.ROLLING_BACK,
				fixture.driver.getStatus() );
		verify( fixture.access, never() ).releaseConnection( fixture.connection );
		verifyNoInteractions( fixture.synchronization );
		verify( fixture.owner, never() ).afterTransactionCompletion( false, false );
		verify( fixture.observer, never() ).afterCompletion( false, false );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void callbackFailureDoesNotMaskReleaseFailure(boolean autoCommit) throws SQLException {
		final var fixture = fixture( autoCommit );
		final var releaseFailure = new IllegalStateException( "Connection release failed" );
		final var callbackFailure = new IllegalStateException( "Completion callback failed" );
		doThrow( releaseFailure ).when( fixture.access ).releaseConnection( fixture.connection );
		doThrow( callbackFailure ).when( fixture.observer ).afterCompletion( false, false );

		assertSame( releaseFailure, assertThrows( IllegalStateException.class, fixture.driver::rollback ) );
		assertArrayEquals( new Throwable[] { callbackFailure }, releaseFailure.getSuppressed() );
		verifyCompletion( fixture );
	}

	private static void verifyCompletion(Fixture fixture) {
		verify( fixture.synchronization ).afterCompletion( Status.STATUS_ROLLEDBACK );
		verify( fixture.owner ).afterTransactionCompletion( false, false );
		verify( fixture.observer ).afterCompletion( false, false );
	}

	private static Fixture fixture(boolean autoCommit) throws SQLException {
		final var connection = mock( Connection.class );
		when( connection.getAutoCommit() ).thenReturn( autoCommit );
		final var access = mock( JdbcConnectionAccess.class );
		when( access.obtainConnection() ).thenReturn( connection );
		final var jdbcOwner = mock( JdbcSessionOwner.class, RETURNS_DEEP_STUBS );
		when( jdbcOwner.getJdbcConnectionAccess() ).thenReturn( access );
		when( jdbcOwner.getJdbcSessionContext().getPhysicalConnectionHandlingMode() )
				.thenReturn( DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION );
		when( jdbcOwner.getSqlExceptionHelper() ).thenReturn( new SqlExceptionHelper( false ) );
		final var logicalConnection = new LogicalConnectionManagedImpl(
				jdbcOwner, new ResourceRegistryStandardImpl() );
		final var owner = mock( TransactionCoordinatorOwner.class,
				withSettings().extraInterfaces( JdbcResourceTransactionAccess.class ) );
		when( owner.getJdbcSessionOwner() ).thenReturn( jdbcOwner );
		when( ((JdbcResourceTransactionAccess) owner).getResourceLocalTransaction() )
				.thenReturn( logicalConnection );
		final var coordinator = JdbcResourceLocalTransactionCoordinatorBuilderImpl.INSTANCE
				.buildTransactionCoordinator( owner, null );
		final var synchronization = mock( Synchronization.class );
		final var observer = mock( TransactionObserver.class );
		coordinator.getLocalSynchronizations().registerSynchronization( synchronization );
		coordinator.addObserver( observer );
		final var driver = coordinator.getTransactionDriverControl();
		driver.begin();
		return new Fixture( connection, access, owner, driver, synchronization, observer );
	}

	private record Fixture(
			Connection connection,
			JdbcConnectionAccess access,
			TransactionCoordinatorOwner owner,
			TransactionCoordinator.TransactionDriver driver,
			Synchronization synchronization,
			TransactionObserver observer) {
	}
}
