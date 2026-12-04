package org.hibernate.orm.test.type.temporal.preservation;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.type.internal.OracleInstantAtUtcJdbcType;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.InstantJavaType;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.ZONES;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.execute;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.inConnection;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationJdbcSupport.scalar;

/// Verifies the plain-timestamp UTC carrier with independently initialized
/// writers and readers and an independently interpreted physical key.
///
/// @author Steve Ebersole
@RequiresDialect(OracleDialect.class)
class OracleTemporalPreservationJdbcTests {

	private static final OracleInstantAtUtcJdbcType TYPE = OracleInstantAtUtcJdbcType.INSTANCE;
	private static final DateTimeFormatter TEXT = DateTimeFormatter.ofPattern( "uuuu-MM-dd HH:mm:ss.SSSSSSSSS", Locale.ROOT ).withZone( ZoneOffset.UTC );
	private static final List<Instant> VALUES = List.of(
			Instant.parse( "1582-10-15T00:00:00Z" ), Instant.parse( "1883-11-18T12:00:00Z" ), Instant.EPOCH,
			Instant.parse( "2021-11-07T05:30:00Z" ), Instant.parse( "2021-11-07T06:30:00Z" ),
			Instant.parse( "2021-03-14T07:30:00.123456789Z" ), Instant.parse( "9999-12-31T23:59:59.999999999Z" )
	);

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void utcTimestampIsIndependentOfWriterAndReaderZones() {
		withTables( false );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void utcTimestampSupportsKeyLookupAcrossEnvironments() {
		withTables( true );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void cleanupUsesTheOpenControlConnectionAfterWorkFails() {
		inConnection( "UTC", "UTC", (connection, options) -> {
			var failure = new AssertionError( "deliberate work failure" );
			assertThatThrownBy( () -> {
				try ( var tables = new Tables( connection ) ) {
					tables.createReferences();
					throw failure;
				}
			} ).isSameAs( failure );
			assertThat( failure.getSuppressed() ).isEmpty();
			assertNoTables( connection );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void cleanupKeepsTheWorkFailureAndAttemptsBothTableDrops() {
		inConnection( "UTC", "UTC", (connection, options) -> {
			var failure = new AssertionError( "deliberate work failure" );
			assertThatThrownBy( () -> {
				try ( var tables = new Tables( connection ) ) {
					tables.createReferences();
					execute( connection, "drop table tp_ora_utc_ref purge" );
					throw failure;
				}
			} ).isSameAs( failure );
			assertThat( failure.getSuppressed() ).hasSize( 1 );
			assertThat( failure.getSuppressed()[0] ).isInstanceOf( SQLException.class );
			assertNoTables( connection );
		} );
	}

	private static void assertNoTables(Connection connection) throws SQLException {
		assertThat( scalar(
				connection,
				"select count(*) from user_tables where table_name in ('TP_ORA_UTC_KEY','TP_ORA_UTC_REF')"
		) ).isEqualTo( "0" );
	}

	private static void withTables(boolean references) {
		inConnection( "UTC", "UTC", (control, controlOptions) -> {
			try ( var tables = new Tables( control ) ) {
				if ( references ) {
					tables.createReferences();
				}
				for ( String writerJvm : ZONES ) {
					for ( String writerDatabase : ZONES ) {
						final Connection[] writer = new Connection[1];
						inConnection( writerJvm, writerDatabase, (connection, options) -> {
							writer[0] = connection;
							try ( var statement = connection.prepareStatement( "insert into tp_ora_utc_key values (?,?)" ) ) {
								for ( int i = 0; i < VALUES.size(); i++ ) {
									statement.setInt( 1, i );
									TYPE.getBinder( InstantJavaType.INSTANCE ).bind( statement, VALUES.get( i ), 2, options );
									assertThat( statement.executeUpdate() ).isEqualTo( 1 );
								}
							}
						} );
						for ( String readerJvm : ZONES ) {
							for ( String readerDatabase : ZONES ) {
								inConnection( readerJvm, readerDatabase, (connection, options) -> {
									assertThat( connection ).isNotSameAs( writer[0] );
									for ( int i = 0; i < VALUES.size(); i++ ) {
										try ( var statement = connection.prepareStatement( "select ts,to_char(ts,'YYYY-MM-DD HH24:MI:SS.FF9') from tp_ora_utc_key where id=?" ) ) {
											statement.setInt( 1, i );
											try ( var result = statement.executeQuery() ) {
												assertThat( result.next() ).isTrue();
												final Instant read = TYPE.getExtractor( InstantJavaType.INSTANCE ).extract( result, 1, options );
												assertThat( read ).as( "%s/%s -> %s/%s", writerJvm, writerDatabase, readerJvm, readerDatabase ).isEqualTo( VALUES.get( i ) );
												assertThat( result.getString( 2 ) ).isEqualTo( TEXT.format( VALUES.get( i ) ) );
												assertLookup( connection, options, i, VALUES.get( i ) );
												assertLookup( connection, options, i, read );
												if ( references ) {
													try ( var reference = connection.prepareStatement( "insert into tp_ora_utc_ref values (?,?,?)" ) ) {
														reference.setInt( 1, i );
														reference.setInt( 2, i );
														TYPE.getBinder( InstantJavaType.INSTANCE ).bind( reference, read, 3, options );
														assertThat( reference.executeUpdate() ).isEqualTo( 1 );
													}
												}
											}
										}
									}
									if ( references ) {
										assertThat( scalar( connection, "select count(*) from tp_ora_utc_ref r join tp_ora_utc_key k on r.ref_id=k.id and r.ts=k.ts" ) ).isEqualTo( Integer.toString( VALUES.size() ) );
										execute( connection, "delete from tp_ora_utc_ref" );
									}
								} );
							}
						}
						inConnection( "UTC", "UTC", (connection, options) -> execute( connection, "delete from tp_ora_utc_key" ) );
					}
				}
			}
		} );
	}

	private static final class Tables implements AutoCloseable {
		private final Connection connection;
		private boolean references;

		private Tables(Connection connection) throws SQLException {
			this.connection = connection;
			execute( connection, "create table tp_ora_utc_key (id integer, ts timestamp(9), primary key (id,ts))" );
		}

		private void createReferences() throws SQLException {
			execute(
					connection,
					"create table tp_ora_utc_ref (id integer primary key, ref_id integer, ts timestamp(9), foreign key (ref_id,ts) references tp_ora_utc_key(id,ts))"
			);
			references = true;
		}

		@Override
		public void close() throws SQLException {
			SQLException failure = null;
			if ( references ) {
				try {
					execute( connection, "drop table tp_ora_utc_ref purge" );
				}
				catch (SQLException e) {
					failure = e;
				}
			}
			try {
				execute( connection, "drop table tp_ora_utc_key cascade constraints purge" );
			}
			catch (SQLException e) {
				if ( failure == null ) {
					failure = e;
				}
				else {
					failure.addSuppressed( e );
				}
			}
			if ( failure != null ) {
				throw failure;
			}
		}
	}

	private static void assertLookup(Connection connection, WrapperOptions options, int id, Instant value) throws SQLException {
		try ( var statement = connection.prepareStatement( "select count(*) from tp_ora_utc_key where id=? and ts=?" ) ) {
			statement.setInt( 1, id );
			TYPE.getBinder( InstantJavaType.INSTANCE ).bind( statement, value, 2, options );
			try ( var result = statement.executeQuery() ) {
				assertThat( result.next() ).isTrue();
				assertThat( result.getInt( 1 ) ).isEqualTo( 1 );
			}
		}
	}
}
