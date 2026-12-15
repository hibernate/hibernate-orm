package org.hibernate.orm.test.sql.results;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.sql.results.jdbc.internal.JsonArrayResultSet;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.orm.junit.VersionMatchMode;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.format.StringJsonDocumentReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Compares {@link JsonArrayResultSet} with the JDBC driver: a row is read by the driver, and from
 * the JSON array the database renders for the same row, and every getter of every column must
 * return the same thing, unless one of the two refuses the conversion. So whatever a
 * {@code JsonArrayResultSet} returns is what the driver returns. In every row, the getter of the
 * type of a column must not refuse a value which the driver returns. Every disagreement is
 * reported, not just the first. For MySQL FLOAT values, a separate DOUBLE projection supplies
 * the exact reference, since MySQL's text protocol rounds FLOAT values to six significant digits.
 */
@DomainModel(annotatedClasses = JsonArrayResultSetDriverTest.Sample.class)
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedCollectionFetch.class)
@SkipForDialect(dialectClass = PostgreSQLDialect.class, matchSubTypes = true, majorVersion = 16, versionMatchMode = VersionMatchMode.OLDER,
		reason = "Before PostgreSQL 16, json_array was using jsonb_build_array, which doesn't support negative zero")
class JsonArrayResultSetDriverTest {

	private static final String[] ATTRIBUTES =
			{ "flag", "small", "medium", "large", "amount", "ratio", "factor", "text", "chr", "day", "clock", "moment" };
	private static final String[] COLUMNS =
			{ "flag_", "small_", "medium_", "large_", "amount_", "ratio_", "factor_", "text_", "chr_", "day_", "clock_", "moment_" };
	/**
	 * For each attribute, the getters which read a column of its type.
	 */
	private static final List<List<String>> OWN_GETTERS = List.of(
			List.of( "getBoolean" ),
			List.of( "getShort" ),
			List.of( "getInt" ),
			List.of( "getLong" ),
			List.of( "getBigDecimal" ),
			List.of( "getFloat" ),
			List.of( "getDouble" ),
			List.of( "getString" ),
			List.of( "getString" ),
			List.of( "getDate", "getDate(Calendar)", "getObject(LocalDate)" ),
			List.of( "getTime", "getTime(Calendar)", "getObject(LocalTime)" ),
			List.of( "getTimestamp", "getTimestamp(Calendar)", "getObject(LocalDateTime)" )
	);

	private static final Calendar TOKYO = Calendar.getInstance( TimeZone.getTimeZone( "Asia/Tokyo" ) );

	@FunctionalInterface
	private interface Getter {
		Object get(ResultSet resultSet, int column) throws SQLException;
	}

	private record Access(String name, Getter getter) {
	}

	private static Getter nullable(Getter getter) {
		return (resultSet, column) -> {
			final Object value = getter.get( resultSet, column );
			return resultSet.wasNull() ? null : value;
		};
	}

	private static Access object(Class<?> type) {
		return new Access( "getObject(" + type.getSimpleName() + ")", (rs, column) -> rs.getObject( column, type ) );
	}

	private static final List<Access> ACCESSES = List.of(
			new Access( "getObject", ResultSet::getObject ),
			new Access( "getString", ResultSet::getString ),
			new Access( "getBoolean", nullable( ResultSet::getBoolean ) ),
			new Access( "getByte", nullable( ResultSet::getByte ) ),
			new Access( "getShort", nullable( ResultSet::getShort ) ),
			new Access( "getInt", nullable( ResultSet::getInt ) ),
			new Access( "getLong", nullable( ResultSet::getLong ) ),
			new Access( "getFloat", nullable( ResultSet::getFloat ) ),
			new Access( "getDouble", nullable( ResultSet::getDouble ) ),
			new Access( "getBigDecimal", ResultSet::getBigDecimal ),
			new Access( "getDate", ResultSet::getDate ),
			new Access( "getTime", ResultSet::getTime ),
			new Access( "getTimestamp", ResultSet::getTimestamp ),
			new Access( "getDate(Calendar)", (rs, column) -> rs.getDate( column, TOKYO ) ),
			new Access( "getTime(Calendar)", (rs, column) -> rs.getTime( column, TOKYO ) ),
			new Access( "getTimestamp(Calendar)", (rs, column) -> rs.getTimestamp( column, TOKYO ) ),
			object( String.class ),
			object( Boolean.class ),
			object( Integer.class ),
			object( Long.class ),
			object( Float.class ),
			object( Double.class ),
			object( BigDecimal.class ),
			object( Date.class ),
			object( Time.class ),
			object( Timestamp.class ),
			object( LocalDate.class ),
			object( LocalTime.class ),
			object( LocalDateTime.class )
	);

	/**
	 * The rows every database stores and renders.
	 */
	private static List<Sample> ordinaryRows() {
		final var typical = new Sample( "typical" );
		typical.flag = true;
		typical.small = 12;
		typical.medium = 42;
		typical.large = 3_000_000_000L;
		typical.amount = new BigDecimal( "1234.5678" );
		typical.ratio = 0.1f;
		typical.factor = 0.1;
		typical.text = "it's \"quoted\", \\ and ünïcode";
		typical.chr = "ab";
		typical.day = LocalDate.of( 2024, 1, 2 );
		typical.clock = LocalTime.of( 12, 34, 56, 789_000_000 );
		typical.moment = LocalDateTime.of( 2024, 5, 17, 10, 15, 30, 123_456_000 );

		final var extreme = new Sample( "extreme" );
		extreme.flag = false;
		extreme.small = Short.MIN_VALUE;
		extreme.medium = Integer.MIN_VALUE;
		extreme.large = Long.MAX_VALUE;
		extreme.amount = new BigDecimal( "-0.0001" );
		extreme.ratio = -1.5e30f;
		extreme.factor = 1.0e300;
		extreme.text = "x";
		extreme.day = LocalDate.of( 1970, 1, 1 );
		extreme.clock = LocalTime.MIDNIGHT;
		extreme.moment = LocalDateTime.of( 1999, 12, 31, 23, 59, 59 );

		final var integral = new Sample( "integral" );
		integral.flag = true;
		integral.small = 1;
		integral.medium = 0;
		integral.large = 1L;
		integral.amount = new BigDecimal( "7.0000" );
		integral.ratio = 2f;
		integral.factor = 3.0;
		integral.text = "1";
		integral.day = LocalDate.of( 2024, 2, 29 );
		integral.clock = LocalTime.of( 23, 59, 59 );
		integral.moment = LocalDateTime.of( 2024, 2, 29, 0, 0, 0 );

		return List.of( typical, new Sample( "nulls" ), extreme, integral );
	}

	/**
	 * Rows at the limits of the types, which a database might not store, or render in JSON.
	 */
	private static List<Sample> unusualRows() {
		final List<Sample> rows = new ArrayList<>();
		Sample row;

		row = unusual( rows, "empty string" );
		row.text = "";
		row = unusual( rows, "control characters and escapes" );
		row.text = "\u0001\b\f\n\r\t/\\\"'";
		row = unusual( rows, "characters which are not ASCII" );
		row.text = "\uD83D\uDE00 e\u0301 \u2028 \u00e9 \u00df \u4e2d\u6587";
		row.chr = "\u00e9\u4e2d";
		row = unusual( rows, "long string" );
		row.text = "x\"\\".repeat( 10_000 );
		row = unusual( rows, "the string null" );
		row.text = "null";

		row = unusual( rows, "not a number" );
		row.factor = Double.NaN;
		row.ratio = Float.NaN;
		row = unusual( rows, "positive infinity" );
		row.factor = Double.POSITIVE_INFINITY;
		row.ratio = Float.POSITIVE_INFINITY;
		row = unusual( rows, "negative infinity" );
		row.factor = Double.NEGATIVE_INFINITY;
		row.ratio = Float.NEGATIVE_INFINITY;
		row = unusual( rows, "negative zero" );
		row.factor = -0.0;
		row.ratio = -0.0f;
		row = unusual( rows, "smallest floating point numbers" );
		row.factor = Double.MIN_VALUE;
		row.ratio = Float.MIN_VALUE;
		row = unusual( rows, "largest floating point numbers" );
		row.factor = Double.MAX_VALUE;
		row.ratio = Float.MAX_VALUE;
		row = unusual( rows, "numbers at their limits" );
		row.factor = 0.1 + 0.2;
		row.ratio = 16777217f;
		row.amount = new BigDecimal( "1234567890123456789012345678.0123456789" );
		row.large = Long.MIN_VALUE;
		row.small = Short.MAX_VALUE;
		row.medium = Integer.MAX_VALUE;
		row = unusual( rows, "smallest decimal" );
		row.amount = new BigDecimal( "-0.0000000001" );
		row = unusual( rows, "zero decimal" );
		row.amount = BigDecimal.ZERO;

		// the calendar of java.sql and java.time differ for these, at least in some time zone,
		// and a driver uses one or the other, see Dialect.convertsJdbcTemporalsUsingJavaTime()
		row = unusual( rows, "year 1" );
		row.day = LocalDate.of( 1, 1, 1 );
		row.moment = LocalDateTime.of( 1, 1, 1, 0, 0 );
		row = unusual( rows, "year 1500" );
		row.day = LocalDate.of( 1500, 3, 1 );
		row.moment = LocalDateTime.of( 1500, 3, 1, 12, 0 );
		row = unusual( rows, "after the Julian calendar" );
		row.day = LocalDate.of( 1582, 10, 20 );
		row.moment = LocalDateTime.of( 1582, 10, 20, 12, 0 );
		row = unusual( rows, "before standard time" );
		row.day = LocalDate.of( 1850, 6, 15 );
		row.moment = LocalDateTime.of( 1850, 6, 15, 12, 0 );
		row = unusual( rows, "before standard time in some time zones" );
		row.day = LocalDate.of( 1895, 3, 1 );
		row.moment = LocalDateTime.of( 1895, 3, 1, 10, 0 );
		row = unusual( rows, "a time repeated where clocks go back in some time zones" );
		row.moment = LocalDateTime.of( 2024, 10, 27, 2, 30 );

		row = unusual( rows, "year 9999" );
		row.day = LocalDate.of( 9999, 12, 31 );
		row.moment = LocalDateTime.of( 9999, 12, 31, 23, 59, 59, 999_999_000 );
		row.clock = LocalTime.of( 0, 0, 0, 1_000_000 );
		row = unusual( rows, "just before the epoch" );
		row.day = LocalDate.of( 1970, 1, 1 );
		row.moment = LocalDateTime.of( 1969, 12, 31, 23, 59, 59, 500_000_000 );
		row.clock = LocalTime.of( 23, 59, 59, 999_000_000 );
		return rows;
	}

	private static Sample unusual(List<Sample> rows, String label) {
		final var row = new Sample( label );
		row.unusual = true;
		rows.add( row );
		return row;
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void gettersAgreeWithTheDriver(SessionFactoryScope scope) {
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		final boolean javaTimeCalendar = dialect.convertsJdbcTemporalsUsingJavaTime();
		final boolean mysqlFloatReference = dialect instanceof MySQLDialect && !( dialect instanceof MariaDBDialect );
		final String projection = String.join( ", ", COLUMNS )
				+ ( mysqlFloatReference ? ", cast(ratio_ as double)" : "" );
		final var descriptor = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Sample.class );
		final int[] columnTypes = new int[ATTRIBUTES.length];
		for ( int i = 0; i < ATTRIBUTES.length; i++ ) {
			columnTypes[i] = descriptor.findAttributeMapping( ATTRIBUTES[i] ).getSingleJdbcMapping()
					.getJdbcType().getJdbcTypeCode();
		}
		final List<Sample> samples = new ArrayList<>( ordinaryRows() );
		samples.addAll( unusualRows() );
		final List<String> agreed = new ArrayList<>();
		final List<String> disagreed = new ArrayList<>();
		long id = 0;
		for ( var sample : samples ) {
			sample.id = ++id;
			final String json;
			try {
				scope.inTransaction( session -> session.persist( sample ) );
				// the database renders the row just as it renders a row of a nested collection
				json = scope.fromSession( session -> session.createSelectionQuery(
								"select json_array(s." + String.join( ", s.", ATTRIBUTES )
										+ " null on null) from DriverSample s where s.id = :id",
								String.class
						)
						.setParameter( "id", sample.id )
						.getSingleResult() );
			}
			catch (RuntimeException e) {
				if ( sample.unusual ) {
					// the database doesn't store the row, or doesn't render it in JSON
					continue;
				}
				throw e;
			}
			scope.inSession( session -> session.doWork( connection -> {
				try ( var statement = connection.prepareStatement(
						"select " + projection + " from DriverSample where id = ?" ) ) {
					statement.setLong( 1, sample.id );
					try ( var driver = statement.executeQuery() ) {
						assertThat( driver.next() ).isTrue();
						Float floatReference = null;
						if ( mysqlFloatReference ) {
							// Widen the stored FLOAT on the server, before text-protocol formatting loses digits.
							final double value = driver.getDouble( COLUMNS.length + 1 );
							if ( !driver.wasNull() ) {
								floatReference = (float) value;
							}
						}
						final var rows = new JsonArrayResultSet(
								new StringJsonDocumentReader( "[" + json + "]" ),
								columnTypes,
								javaTimeCalendar
						);
						assertThat( rows.next() ).as( sample.label ).isTrue();
						compare( sample, driver, rows, floatReference, agreed, disagreed );
						assertThat( rows.next() ).as( sample.label ).isFalse();
					}
				}
			} ) );
		}
		assertThat( disagreed ).as( "getters which disagree with the driver" ).isEmpty();
		// every getter of the type of a column returned a value which isn't null, and which is
		// the value the driver returns: not every driver has getObject() for a class of java.time
		for ( int column = 0; column < ATTRIBUTES.length; column++ ) {
			for ( String getter : OWN_GETTERS.get( column ) ) {
				if ( !getter.startsWith( "getObject" ) ) {
					assertThat( agreed ).contains( ATTRIBUTES[column] + "." + getter );
				}
			}
		}
	}

	private static void compare(
			Sample sample,
			ResultSet driver,
			ResultSet rows,
			Float floatReference,
			List<String> agreed,
			List<String> disagreed) {
		for ( int column = 1; column <= ATTRIBUTES.length; column++ ) {
			for ( var access : ACCESSES ) {
				final String getter = ATTRIBUTES[column - 1] + "." + access.name();
				final String description = getter + " of the row [" + sample.label + "]";
				final boolean own = OWN_GETTERS.get( column - 1 ).contains( access.name() );
				Object expected = null;
				boolean driverRefuses = false;
				try {
					expected = access.getter().get( driver, column );
				}
				catch (SQLException | RuntimeException refused) {
					// the driver doesn't convert, so there is nothing to disagree with
					driverRefuses = true;
				}
				final Object actual;
				try {
					actual = access.getter().get( rows, column );
				}
				catch (SQLFeatureNotSupportedException refused) {
					if ( own && !driverRefuses ) {
						disagreed.add( description + ": refused for a column of its own type" );
					}
					continue;
				}
				catch (SQLDataException refused) {
					if ( own && !driverRefuses ) {
						disagreed.add( description + ": refused, but the driver returns " + describe( expected ) );
					}
					continue;
				}
				catch (SQLException | RuntimeException e) {
					disagreed.add( description + " failed: " + e );
					continue;
				}
				if ( driverRefuses ) {
					continue;
				}
				if ( floatReference != null && ATTRIBUTES[column - 1].equals( "ratio" ) && expected instanceof Float ) {
					// Compare exactly even when JSON agrees with the rounded FLOAT result: both may have lost digits.
					expected = floatReference;
				}
				if ( same( expected, actual ) ) {
					if ( expected != null ) {
						agreed.add( getter );
					}
				}
				else {
					disagreed.add( description + ": the reference returns " + describe( expected )
							+ ", not " + describe( actual ) );
				}
			}
		}
	}

	private static boolean same(Object expected, Object actual) {
		if ( expected == null || actual == null ) {
			return expected == actual;
		}
		else if ( expected instanceof BigDecimal number && actual instanceof BigDecimal other ) {
			// the scale is not significant to Hibernate
			return number.compareTo( other ) == 0;
		}
		else {
			// a negative zero is not a zero, and a Timestamp has nanoseconds
			return expected.getClass() == actual.getClass() && expected.equals( actual );
		}
	}

	private static String describe(Object value) {
		if ( value == null ) {
			return "null";
		}
		final String string = value.toString();
		return value.getClass().getSimpleName() + " "
				+ ( string.length() > 60 ? string.substring( 0, 60 ) + "..." : string )
				+ ( value instanceof java.util.Date date ? " (" + date.getTime() + ")" : "" );
	}

	@Entity(name = "DriverSample")
	static class Sample {
		@Id
		Long id;
		@Column(name = "flag_")
		Boolean flag;
		@Column(name = "small_")
		Short small;
		@Column(name = "medium_")
		Integer medium;
		@Column(name = "large_")
		Long large;
		@Column(name = "amount_", precision = 38, scale = 10)
		BigDecimal amount;
		@Column(name = "ratio_")
		Float ratio;
		@Column(name = "factor_")
		Double factor;
		@Column(name = "text_", length = 40_000)
		String text;
		@Column(name = "chr_", length = 5)
		@JdbcTypeCode(SqlTypes.CHAR)
		String chr;
		@Column(name = "day_")
		LocalDate day;
		@Column(name = "clock_", secondPrecision = 3)
		LocalTime clock;
		@Column(name = "moment_")
		LocalDateTime moment;

		final transient String label;
		transient boolean unusual;

		Sample() {
			this( null );
		}

		Sample(String label) {
			this.label = label;
		}
	}
}
