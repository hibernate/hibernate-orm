package org.hibernate.orm.test.sql.results;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Calendar;
import java.util.TimeZone;

import org.hibernate.sql.results.jdbc.internal.JsonArrayResultSet;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.type.format.StringJsonDocumentReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The contract of {@link JsonArrayResultSet}: which getter may read a column of which SQL type,
 * what is refused, and how the calendar of {@code java.sql} and {@code java.time} differ. That
 * the getters agree with JDBC drivers is checked against the drivers themselves by
 * {@link JsonArrayResultSetDriverTest}.
 */
@BaseUnitTest
class JsonArrayResultSetTest {

	private static JsonArrayResultSet rows(String json, int... columnTypes) throws SQLException {
		return new JsonArrayResultSet( new StringJsonDocumentReader( json ), columnTypes, false );
	}

	private static JsonArrayResultSet row(String json, int... columnTypes) throws SQLException {
		final var rows = rows( json, columnTypes );
		assertThat( rows.next() ).isTrue();
		return rows;
	}

	@Test
	void rowsAndNulls() throws SQLException {
		final var rows = rows( "[[1,\"a\",null],[2,\"b \\\"c\\\"\",true]]", Types.BIGINT, Types.VARCHAR, Types.BOOLEAN );
		assertThat( rows.next() ).isTrue();
		assertThat( rows.getRow() ).isEqualTo( 1 );
		assertThat( rows.getLong( 1 ) ).isEqualTo( 1L );
		assertThat( rows.wasNull() ).isFalse();
		assertThat( rows.getString( 2 ) ).isEqualTo( "a" );
		assertThat( rows.getBoolean( 3 ) ).isFalse();
		assertThat( rows.wasNull() ).isTrue();
		assertThat( rows.getObject( 3 ) ).isNull();
		assertThat( rows.getObject( 3, Boolean.class ) ).isNull();
		assertThat( rows.next() ).isTrue();
		assertThat( rows.getString( 2 ) ).isEqualTo( "b \"c\"" );
		assertThat( rows.getBoolean( 3 ) ).isTrue();
		assertThat( rows.next() ).isFalse();
		assertThat( rows.getRow() ).isZero();
		assertThatThrownBy( () -> rows.getString( 2 ) ).isInstanceOf( SQLException.class );
		assertThat( rows( "[]", Types.BIGINT ).next() ).isFalse();
	}

	@Test
	void objectsHaveTheClassOfTheSqlType() throws SQLException {
		final var row = row(
				"[[true,1,2,3,4,1.50,0.5,0.25,\"a\",\"2024-01-02\",\"12:34:56\",\"2024-01-02T12:34:56\"]]",
				Types.BOOLEAN, Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL,
				Types.REAL, Types.DOUBLE, Types.VARCHAR, Types.DATE, Types.TIME, Types.TIMESTAMP
		);
		assertThat( row.getObject( 1 ) ).isEqualTo( true );
		assertThat( row.getObject( 4 ) ).isEqualTo( 3 );
		assertThat( row.getObject( 5 ) ).isEqualTo( 4L );
		assertThat( row.getObject( 6 ) ).isEqualTo( new BigDecimal( "1.50" ) );
		assertThat( row.getObject( 7 ) ).isEqualTo( 0.5f );
		assertThat( row.getObject( 8 ) ).isEqualTo( 0.25d );
		assertThat( row.getObject( 9 ) ).isEqualTo( "a" );
		assertThat( row.getObject( 11 ) ).isEqualTo( Time.valueOf( "12:34:56" ) );
		assertThat( row.getObject( 5, Long.class ) ).isEqualTo( 4L );
		assertThat( row.getObject( 10, LocalDate.class ) ).isEqualTo( LocalDate.of( 2024, 1, 2 ) );
		assertThat( row.getObject( 11, LocalTime.class ) ).isEqualTo( LocalTime.of( 12, 34, 56 ) );
		assertThat( row.getObject( 12, LocalDateTime.class ) ).isEqualTo( LocalDateTime.of( 2024, 1, 2, 12, 34, 56 ) );
		assertThatThrownBy( () -> row.getObject( 9, java.util.UUID.class ) )
				.isInstanceOf( SQLFeatureNotSupportedException.class );
		// drivers return an Integer, a Short, or a Byte for a small integer, a Date or a Timestamp
		// for a date, and a Timestamp or a LocalDateTime for a timestamp
		for ( int column : new int[] { 2, 3, 10, 12 } ) {
			assertThatThrownBy( () -> row.getObject( column ) ).isInstanceOf( SQLFeatureNotSupportedException.class );
		}
		assertThat( row.getObject( 3, Integer.class ) ).isEqualTo( 2 );
		assertThat( row.getDate( 10 ) ).isEqualTo( Date.valueOf( "2024-01-02" ) );
		assertThat( row.getTimestamp( 12 ) ).isEqualTo( Timestamp.valueOf( "2024-01-02 12:34:56" ) );
	}

	@Test
	void integersAreExact() throws SQLException {
		final var row = row( "[[1.6,7.00,3000000000,300,true]]",
				Types.DECIMAL, Types.DECIMAL, Types.BIGINT, Types.INTEGER, Types.BOOLEAN );
		// drivers disagree on how a fraction is rounded
		assertThatThrownBy( () -> row.getInt( 1 ) ).isInstanceOf( SQLDataException.class );
		assertThat( row.getInt( 2 ) ).isEqualTo( 7 );
		assertThat( row.getDouble( 1 ) ).isEqualTo( 1.6 );
		// drivers agree that a value out of range is an error
		assertThatThrownBy( () -> row.getInt( 3 ) ).isInstanceOf( SQLDataException.class );
		assertThat( row.getLong( 3 ) ).isEqualTo( 3_000_000_000L );
		assertThatThrownBy( () -> row.getByte( 4 ) ).isInstanceOf( SQLDataException.class );
		assertThat( row.getShort( 4 ) ).isEqualTo( (short) 300 );
		assertThat( row.getString( 4 ) ).isEqualTo( "300" );
		// a boolean is 1 or 0, and only 1 or 0 is a boolean
		assertThat( row.getInt( 5 ) ).isEqualTo( 1 );
		assertThatThrownBy( () -> row.getBoolean( 4 ) ).isInstanceOf( SQLDataException.class );
	}

	@Test
	void conversionsOnWhichDriversDisagreeAreRefused() throws SQLException {
		final var row = row( "[[1.5,0.5,1.50,\"a\",\"2024-01-02\",\"12:34:56\",true]]",
				Types.DOUBLE, Types.REAL, Types.DECIMAL, Types.VARCHAR, Types.DATE, Types.TIME, Types.BOOLEAN );
		assertThat( row.getDouble( 1 ) ).isEqualTo( 1.5 );
		assertThat( row.getFloat( 2 ) ).isEqualTo( 0.5f );
		for ( var refused : new Refused[] {
				// a floating point number has a getter of its own type only
				() -> row.getFloat( 1 ),
				() -> row.getDouble( 2 ),
				() -> row.getInt( 1 ),
				() -> row.getBigDecimal( 1 ),
				// only a string, or an integer, is read as a string
				() -> row.getString( 1 ),
				() -> row.getString( 3 ),
				() -> row.getString( 5 ),
				() -> row.getString( 7 ),
				() -> row.getInt( 4 ),
				() -> row.getBoolean( 4 ),
				() -> row.getDate( 4 ),
				// a time has no date, and a date no time
				() -> row.getTimestamp( 6 ),
				() -> row.getTime( 5 ),
				() -> row.getDate( 6 ),
				// streams, access by label, and so on
				() -> row.getCharacterStream( 4 ),
				() -> row.getBytes( 4 ),
				() -> row.getString( "name" ),
				row::getMetaData,
				row::previous
		} ) {
			assertThatThrownBy( refused::get ).isInstanceOf( SQLFeatureNotSupportedException.class );
		}
		// a refusal doesn't depend on the value
		final var nulls = row( "[[null,null]]", Types.DOUBLE, Types.VARCHAR );
		assertThatThrownBy( () -> nulls.getString( 1 ) ).isInstanceOf( SQLFeatureNotSupportedException.class );
		assertThatThrownBy( () -> nulls.getInt( 2 ) ).isInstanceOf( SQLFeatureNotSupportedException.class );
	}

	@FunctionalInterface
	private interface Refused {
		Object get() throws SQLException;
	}

	@Test
	void partOfADateAndTime() throws SQLException {
		// some databases render a date with a time, and a space instead of the T
		final var row = row( "[[\"2004-08-01T00:00:00\",\"2024-05-17 10:15:30.123456\",\"2024-01-02\"]]",
				Types.DATE, Types.TIMESTAMP, Types.DATE );
		assertThat( row.getDate( 1 ) ).isEqualTo( Date.valueOf( "2004-08-01" ) );
		assertThat( row.getTimestamp( 2 ) )
				.isEqualTo( Timestamp.valueOf( LocalDateTime.of( 2024, 5, 17, 10, 15, 30, 123_456_000 ) ) );
		assertThat( row.getTime( 2 ).toLocalTime() ).isEqualTo( LocalTime.of( 10, 15, 30 ) );
		// a driver might keep the time of a timestamp in the date it returns
		assertThatThrownBy( () -> row.getDate( 2 ) ).isInstanceOf( SQLFeatureNotSupportedException.class );
		assertThat( row.getTimestamp( 3 ) ).isEqualTo( Timestamp.valueOf( "2024-01-02 00:00:00" ) );
	}

	@Test
	void nonFiniteNumbers() throws SQLException {
		final var row = row( "[[\"NaN\",\"-Infinity\"]]", Types.DOUBLE, Types.REAL );
		assertThat( row.getDouble( 1 ) ).isNaN();
		assertThat( row.getFloat( 2 ) ).isEqualTo( Float.NEGATIVE_INFINITY );
	}

	@Test
	void negativeZero() throws SQLException {
		final var row = row( "[[-0,-0.0,0,-0]]", Types.DOUBLE, Types.REAL, Types.DOUBLE, Types.BIGINT );
		// the sign of a zero is kept, as it is by a driver
		assertThat( row.getDouble( 1 ) ).isEqualTo( -0.0d );
		assertThat( row.getObject( 1 ) ).isEqualTo( -0.0d );
		assertThat( row.getFloat( 2 ) ).isEqualTo( -0.0f );
		assertThat( row.getDouble( 3 ) ).isEqualTo( 0.0d );
		assertThat( row.getLong( 4 ) ).isZero();
	}

	@Test
	void calendarOfTheDriver() throws SQLException {
		final var utc = Calendar.getInstance( TimeZone.getTimeZone( "UTC" ) );
		final var tokyo = Calendar.getInstance( TimeZone.getTimeZone( "Asia/Tokyo" ) );
		final var madrid = Calendar.getInstance( TimeZone.getTimeZone( "Europe/Madrid" ) );
		final String json = "[[\"1500-03-01\",\"1850-06-15T12:00:00\",\"2024-10-27T02:30:00.5\","
				+ "\"2024-03-31T02:30:00\",\"2024-05-17T10:15:30\",\"12:34:56\"]]";
		final int[] types =
				{ Types.DATE, Types.TIMESTAMP, Types.TIMESTAMP, Types.TIMESTAMP, Types.TIMESTAMP, Types.TIME };
		final var sql = new JsonArrayResultSet( new StringJsonDocumentReader( json ), types, false );
		final var javaTime = new JsonArrayResultSet( new StringJsonDocumentReader( json ), types, true );
		assertThat( sql.next() ).isTrue();
		assertThat( javaTime.next() ).isTrue();

		// before 1582, a date of java.sql is a date of the Julian calendar, ten days behind
		assertThat( sql.getDate( 1, utc ).getTime() ).isEqualTo( millis( "1500-03-11T00:00:00Z" ) );
		assertThat( javaTime.getDate( 1, utc ).getTime() ).isEqualTo( millis( "1500-03-01T00:00:00Z" ) );
		// Tokyo was 9:18:59 ahead until 1888, which java.sql doesn't know
		assertThat( sql.getTimestamp( 2, tokyo ).toInstant() ).isEqualTo( Instant.parse( "1850-06-15T03:00:00Z" ) );
		assertThat( javaTime.getTimestamp( 2, tokyo ).toInstant() ).isEqualTo( Instant.parse( "1850-06-15T02:41:01Z" ) );
		// a time which is repeated where clocks go back is the second for java.sql, and the first for java.time
		assertThat( sql.getTimestamp( 3, madrid ).toInstant() ).isEqualTo( Instant.parse( "2024-10-27T01:30:00.5Z" ) );
		assertThat( javaTime.getTimestamp( 3, madrid ).toInstant() ).isEqualTo( Instant.parse( "2024-10-27T00:30:00.5Z" ) );

		for ( var row : new JsonArrayResultSet[] { sql, javaTime } ) {
			// a time which is skipped where clocks go forward is moved forward
			assertThat( row.getTimestamp( 4, madrid ).toInstant() ).isEqualTo( Instant.parse( "2024-03-31T01:30:00Z" ) );
			// otherwise, the two agree
			assertThat( row.getTimestamp( 5, tokyo ).toInstant() ).isEqualTo( Instant.parse( "2024-05-17T01:15:30Z" ) );
			assertThat( row.getTimestamp( 2, utc ).toInstant() ).isEqualTo( Instant.parse( "1850-06-15T12:00:00Z" ) );
			assertThat( row.getTime( 6, tokyo ).getTime() ).isEqualTo( millis( "1970-01-01T03:34:56Z" ) );
			// a date of java.time has no time zone
			assertThat( row.getObject( 1, LocalDate.class ) ).isEqualTo( LocalDate.of( 1500, 3, 1 ) );
			assertThat( row.getObject( 2, LocalDateTime.class ) ).isEqualTo( LocalDateTime.of( 1850, 6, 15, 12, 0 ) );
		}
	}

	private static long millis(String instant) {
		return Instant.parse( instant ).toEpochMilli();
	}

	@Test
	void truncatedDocument() throws SQLException {
		final String json = "[[1,\"a\\\"b\\u00e9\",true,null,-1.5E3,\"2024-01-02\"],[2,\"\",false,null,0,\"2024-01-03\"]]";
		final int[] types = { Types.BIGINT, Types.VARCHAR, Types.BOOLEAN, Types.VARCHAR, Types.DOUBLE, Types.DATE };
		assertThat( readAll( json, types ) ).isEqualTo( 2 );
		// a truncated document is never read as fewer rows, and is reported by a
		// SQLException which holds none of its values
		for ( int length = 0; length < json.length(); length++ ) {
			final String truncated = json.substring( 0, length );
			assertThatThrownBy( () -> readAll( truncated, types ) )
					.as( truncated )
					.isExactlyInstanceOf( SQLException.class )
					.hasNoCause()
					.hasMessageNotContaining( "1.5" )
					.hasMessageNotContaining( "2024" );
		}
	}

	private static int readAll(String json, int[] types) throws SQLException {
		final var rows = rows( json, types );
		int count = 0;
		while ( rows.next() ) {
			rows.getLong( 1 );
			rows.getString( 2 );
			rows.getBoolean( 3 );
			rows.getString( 4 );
			rows.getDouble( 5 );
			rows.getDate( 6 );
			count++;
		}
		return count;
	}

	@Test
	void malformed() {
		assertThatThrownBy( () -> rows( "{}", Types.BIGINT ) ).isInstanceOf( SQLException.class );
		assertThatThrownBy( () -> rows( "[1]", Types.BIGINT ).next() ).isInstanceOf( SQLException.class );
		assertThatThrownBy( () -> rows( "[[{}]]", Types.BIGINT ).next() ).isInstanceOf( SQLException.class );
		assertThatThrownBy( () -> rows( "[[1,2]]", Types.BIGINT ).next() ).isInstanceOf( SQLException.class );
		assertThatThrownBy( () -> rows( "[[1]]", Types.BIGINT, Types.BIGINT ).next() ).isInstanceOf( SQLException.class );
		assertThatThrownBy( () -> row( "[[\"x\"]]", Types.BIGINT ).getLong( 1 ) ).isInstanceOf( SQLDataException.class );
		assertThatThrownBy( () -> row( "[[\"x\"]]", Types.DATE ).getDate( 1 ) ).isInstanceOf( SQLDataException.class );
	}
}
