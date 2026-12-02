package org.hibernate.orm.test.dialect;

import java.sql.BatchUpdateException;
import java.sql.SQLException;
import java.util.stream.Stream;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.exception.LockAcquisitionException;
import org.hibernate.exception.SnapshotIsolationException;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-20171")
class SpannerSQLExceptionConversionTest {

	static Stream<Dialect> dialects() {
		return Stream.of( new SpannerDialect(), new SpannerPostgreSQLDialect() );
	}

	@ParameterizedTest
	@MethodSource("dialects")
	void concurrentModification(Dialect dialect) throws ReflectiveOperationException {
		final SQLException failure = concurrentModification();
		assertSnapshotIsolation( dialect, failure );
		assertTrue( dialect.causesRollback( failure ) );
	}

	@ParameterizedTest
	@MethodSource("dialects")
	void concurrentModificationInBatchCause(Dialect dialect) throws ReflectiveOperationException {
		assertSnapshotIsolation( dialect, new BatchUpdateException( new int[0], concurrentModification() ) );
	}

	@ParameterizedTest
	@MethodSource("dialects")
	void concurrentModificationInNextException(Dialect dialect) throws ReflectiveOperationException {
		final var failure = new BatchUpdateException();
		failure.setNextException( concurrentModification() );
		assertSnapshotIsolation( dialect, failure );
		assertTrue( dialect.causesRollback( failure ) );
	}

	@ParameterizedTest
	@MethodSource("dialects")
	void otherAbortsRemainLockAcquisitionFailures(Dialect dialect) {
		final var failure = new SQLException( "Transaction aborted", null, 10 );
		assertInstanceOf( LockAcquisitionException.class,
				dialect.buildSQLExceptionConversionDelegate().convert( failure, "update failed", "update t set v=1" ) );
		assertTrue( dialect.causesRollback( failure ) );
		assertNull( dialect.buildSQLExceptionConversionDelegate()
				.convert( new SQLException( "Other failure", null, 13 ), "update failed", "update t set v=1" ) );
	}

	private static void assertSnapshotIsolation(Dialect dialect, SQLException failure) {
		final String sql = "update t set version=? where id=? and version=?";
		final var converted = dialect.buildSQLExceptionConversionDelegate().convert( failure, "update failed", sql );
		assertInstanceOf( SnapshotIsolationException.class, converted );
		assertSame( failure, converted.getSQLException() );
		assertEquals( sql, converted.getSQL() );
	}

	private static SQLException concurrentModification() throws ReflectiveOperationException {
		// The driver is a test runtime dependency. Construct its actual exception without
		// making it a compile dependency or requiring an emulator connection.
		final var abortedType = Class.forName( "com.google.cloud.spanner.AbortedException" );
		final var concurrentType = Class.forName( "com.google.cloud.spanner.AbortedDueToConcurrentModificationException" );
		final var cause = Class.forName( "com.google.cloud.spanner.SpannerExceptionFactory" )
				.getMethod( "newAbortedDueToConcurrentModificationException", abortedType )
				.invoke( null, new Object[] { null } );
		final var constructor = Class.forName(
				"com.google.cloud.spanner.jdbc.JdbcSqlExceptionFactory$JdbcAbortedDueToConcurrentModificationException" )
				.getDeclaredConstructor( concurrentType );
		constructor.setAccessible( true );
		return (SQLException) constructor.newInstance( cause );
	}
}
