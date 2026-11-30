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
import org.hibernate.sql.results.jdbc.internal.JsonArrayResultSet;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.format.StringJsonDocumentReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Compares {@link JsonArrayResultSet} with the JDBC driver: a row is read by the driver, and from
 * the JSON array the database renders for the same row, and every getter of every column must
 * return the same thing, unless one of the two refuses the conversion. So whatever a
 * {@code JsonArrayResultSet} returns is what the driver returns. Every disagreement is reported,
 * not just the first.
 */
@DomainModel(annotatedClasses = JsonArrayResultSetDriverTest.Sample.class)
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedCollectionFetch.class)
class JsonArrayResultSetDriverTest {

	private static final String[] ATTRIBUTES =
			{ "flag", "small", "medium", "large", "amount", "ratio", "factor", "text", "day", "clock", "moment" };
	private static final String[] COLUMNS =
			{ "flag_", "small_", "medium_", "large_", "amount_", "ratio_", "factor_", "text_", "day_", "clock_", "moment_" };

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

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var typical = new Sample( 1L );
			typical.flag = true;
			typical.small = 12;
			typical.medium = 42;
			typical.large = 3_000_000_000L;
			typical.amount = new BigDecimal( "1234.5678" );
			typical.ratio = 0.1f;
			typical.factor = 0.1;
			typical.text = "it's \"quoted\", \\ and ünïcode";
			typical.day = LocalDate.of( 2024, 1, 2 );
			typical.clock = LocalTime.of( 12, 34, 56, 789_000_000 );
			typical.moment = LocalDateTime.of( 2024, 5, 17, 10, 15, 30, 123_456_000 );
			session.persist( typical );

			session.persist( new Sample( 2L ) );

			final var extreme = new Sample( 3L );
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
			session.persist( extreme );

			final var integral = new Sample( 4L );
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
			session.persist( integral );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void gettersAgreeWithTheDriver(SessionFactoryScope scope) {
		final var sample = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Sample.class );
		final int[] columnTypes = new int[ATTRIBUTES.length];
		for ( int i = 0; i < ATTRIBUTES.length; i++ ) {
			columnTypes[i] = sample.findAttributeMapping( ATTRIBUTES[i] ).getSingleJdbcMapping()
					.getJdbcType().getJdbcTypeCode();
		}
		final List<String> agreed = new ArrayList<>();
		final List<String> disagreed = new ArrayList<>();
		scope.inSession( session -> {
			for ( long id = 1; id <= 4; id++ ) {
				// the database renders the row just as it renders a row of a nested collection
				final String json = session.createSelectionQuery(
								"select json_array(s." + String.join( ", s.", ATTRIBUTES )
										+ " null on null) from DriverSample s where s.id = :id",
								String.class
						)
						.setParameter( "id", id )
						.getSingleResult();
				final long row = id;
				session.doWork( connection -> {
					try ( var statement = connection.prepareStatement(
							"select " + String.join( ", ", COLUMNS ) + " from DriverSample where id = ?" ) ) {
						statement.setLong( 1, row );
						try ( var driver = statement.executeQuery() ) {
							assertThat( driver.next() ).isTrue();
							final var rows =
									new JsonArrayResultSet( new StringJsonDocumentReader( "[" + json + "]" ), columnTypes );
							assertThat( rows.next() ).isTrue();
							compare( row, driver, rows, agreed, disagreed );
							assertThat( rows.next() ).isFalse();
						}
					}
				} );
			}
		} );
		assertThat( disagreed ).as( "getters which disagree with the driver" ).isEmpty();
		// the getter of its own type is never refused
		assertThat( agreed ).contains(
				"flag.getBoolean",
				"small.getShort",
				"medium.getInt",
				"large.getLong",
				"amount.getBigDecimal",
				"ratio.getFloat",
				"factor.getDouble",
				"text.getString",
				"day.getDate",
				"clock.getTime", "clock.getTime(Calendar)",
				"moment.getTimestamp", "moment.getTimestamp(Calendar)"
		);
	}

	private static void compare(
			long row,
			ResultSet driver,
			ResultSet rows,
			List<String> agreed,
			List<String> disagreed) {
		for ( int column = 1; column <= ATTRIBUTES.length; column++ ) {
			for ( var access : ACCESSES ) {
				final String description = ATTRIBUTES[column - 1] + "." + access.name();
				final Object actual;
				try {
					actual = access.getter().get( rows, column );
				}
				catch (SQLFeatureNotSupportedException | SQLDataException refused) {
					continue;
				}
				catch (SQLException | RuntimeException e) {
					disagreed.add( description + " of row " + row + " failed: " + e );
					continue;
				}
				final Object expected;
				try {
					expected = access.getter().get( driver, column );
				}
				catch (SQLException | RuntimeException refused) {
					// the driver doesn't convert, so there is nothing to disagree with
					continue;
				}
				if ( same( expected, actual ) ) {
					agreed.add( description );
				}
				else {
					disagreed.add( description + " of row " + row + ": the driver returns " + describe( expected )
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
			return expected.getClass() == actual.getClass() && expected.equals( actual );
		}
	}

	private static String describe(Object value) {
		return value == null ? "null" : value.getClass().getSimpleName() + " " + value;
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
		@Column(name = "amount_", precision = 19, scale = 4)
		BigDecimal amount;
		@Column(name = "ratio_")
		Float ratio;
		@Column(name = "factor_")
		Double factor;
		@Column(name = "text_")
		String text;
		@Column(name = "day_")
		LocalDate day;
		@Column(name = "clock_", secondPrecision = 3)
		LocalTime clock;
		@Column(name = "moment_")
		LocalDateTime moment;

		Sample() {
		}

		Sample(Long id) {
			this.id = id;
		}
	}
}
