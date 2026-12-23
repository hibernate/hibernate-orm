package org.hibernate.orm.test.type.temporal.preservation;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import jakarta.persistence.Table;

import org.hibernate.Session;
import org.hibernate.TemporalPreservationException;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.PostgresPlusDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationBootMatrix.WithInstant;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationBootMatrix.WithLocalDate;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationBootMatrix.WithLocalDateTime;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationBootMatrix.WithLocalTime;

import org.hibernate.type.descriptor.java.InstantJavaType;

import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_HOLD;

/// Verifies against a live database that what temporal preservation stores
/// and reads does not depend on any time zone in the environment.
///
/// Four zones are varied independently: the default time zone of the JVM,
/// the JDBC time zone configured for the factory, the JDBC time zone given
/// to an individual session, and the time zone of the database session. For
/// every combination, the stored value must equal a literal written by hand
/// in the database's own syntax, an instant must be the same number of
/// seconds from the epoch by the database's own arithmetic, and the value
/// must read back, compare to a bound parameter, and compare to a literal
/// rendered by Hibernate.
///
/// This covers both kinds of access. A `LocalDate`, `LocalTime` or
/// `LocalDateTime` is passed to the JDBC driver directly, with no time zone
/// involved, apart from a `LocalDate` on DB2, which passes through a
/// `java.sql.Date`, and a `LocalDateTime` on DB2, which is exchanged as text
/// that the database converts. An `Instant` is converted on PostgreSQL to a `java.sql.Timestamp`
/// with a fixed UTC calendar, and on Oracle to an `OffsetDateTime` at UTC;
/// neither may be swayed by a configured JDBC time zone.
///
/// @author Steve Ebersole
@RequiresDialect(H2Dialect.class)
@RequiresDialect(HSQLDialect.class)
@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
@RequiresDialect(PostgresPlusDialect.class)
@RequiresDialect(CockroachDialect.class)
@RequiresDialect(MySQLDialect.class)
@RequiresDialect(SQLServerDialect.class)
@RequiresDialect(OracleDialect.class)
@RequiresDialect(value = DB2Dialect.class, matchSubTypes = false)
class TemporalPreservationTimeZoneTests {
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern( "uuuu-MM-dd" );
	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern( "uuuu-MM-dd HH:mm:ss.SSSSSS" );
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern( "HH:mm:ss" );

	/// `null` leaves the zone as it is.
	private static final String[] JDBC_ZONES = { null, "UTC", "America/New_York", "Asia/Kathmandu" };
	private static final String[] SESSION_JDBC_ZONES = { null, "Pacific/Chatham" };
	/// Manila was almost sixteen hours behind UTC until 1844, the greatest
	/// distance of any zone, which matters for values read near the first
	/// supported instant.
	private static final String[] DATABASE_SESSION_ZONES = { null, "Asia/Kathmandu", "America/New_York", "Asia/Manila" };

	private final AtomicInteger ids = new AtomicInteger();

	@Test
	void storageIsIndependentOfEveryTimeZone() {
		final TimeZone original = TimeZone.getDefault();
		final List<String> combinations = new ArrayList<>();
		try {
			for ( var jvmZone : new String[] { "UTC", "America/New_York" } ) {
				TimeZone.setDefault( TimeZone.getTimeZone( jvmZone ) );
				for ( var jdbcZone : JDBC_ZONES ) {
					inFactory( jdbcZone, factory -> {
						for ( var sessionJdbcZone : SESSION_JDBC_ZONES ) {
							for ( var databaseSessionZone : DATABASE_SESSION_ZONES ) {
								final String combination = "jvm=" + jvmZone + " jdbc=" + jdbcZone
									+ " sessionJdbc=" + sessionJdbcZone + " databaseSession=" + databaseSessionZone;
								check( factory, sessionJdbcZone, databaseSessionZone, combination );
								checkBoundary( factory, sessionJdbcZone, databaseSessionZone, combination );
								combinations.add( combination );
							}
						}
					} );
				}
			}
		}
		finally {
			TimeZone.setDefault( original );
		}
		assertThat( combinations ).hasSize(
				2 * JDBC_ZONES.length * SESSION_JDBC_ZONES.length * DATABASE_SESSION_ZONES.length
		);
	}

	private void check(
			SessionFactoryImplementor factory,
			String sessionJdbcZone,
			String databaseSessionZone,
			String combination) {
		final Dialect dialect = factory.getJdbcServices().getDialect();
		inSession( factory, sessionJdbcZone, databaseSessionZone, session -> {
			for ( var sample : samples( dialect ).entrySet() ) {
				checkSample( session, dialect, sample.getKey(), sample.getValue(), combination );
			}
		} );
	}

	/// The first supported instant is stored and read as itself, and a row
	/// from before it is rejected and never returned as a different instant,
	/// whatever the time zones.
	private void checkBoundary(
			SessionFactoryImplementor factory,
			String sessionJdbcZone,
			String databaseSessionZone,
			String combination) {
		final Dialect dialect = factory.getJdbcServices().getDialect();
		final Instant first = (Instant) dialect.getTemporalPreservation(
				InstantJavaType.INSTANCE,
				factory.getTypeConfiguration().getBasicTypeForJavaType( Instant.class ).getJdbcType()
		).minimum();
		assertThat( first ).isNotNull();

		inSession( factory, sessionJdbcZone, databaseSessionZone, session -> {
			for ( var value : new Instant[] { first, first.plusSeconds( 1 ), first.plusSeconds( 20 * 3600 ) } ) {
				checkSample( session, dialect, value, instantLiteral( dialect, value ), combination );
			}
		} );

		final long hour = 3600;
		final long day = 24 * hour;
		// The ten days before 1582-10-15 do not exist in Oracle's calendar,
		// and Oracle itself stores such a literal as 1582-10-15.
		final long[] secondsEarlier = dialect instanceof OracleDialect || dialect instanceof HSQLDialect
				? new long[] { 11 * day, 400 * day }
				: new long[] { 1, hour, 5 * hour, 16 * hour, day, 2 * day, 9 * day, 10 * day, 11 * day,
						60 * day, 78 * day, 79 * day, 80 * day, 90 * day, 400 * day };
		for ( long seconds : secondsEarlier ) {
			final Instant earlier = first.minusSeconds( seconds );
			final int id = ids.incrementAndGet();
			inSession( factory, sessionJdbcZone, databaseSessionZone, session -> {
				session.createNativeMutationQuery(
						"insert into tp_instant (id, theValue) values (" + id + ", "
							+ instantLiteral( dialect, earlier ) + ")"
				).executeUpdate();
				assertThatThrownBy( () -> {
					final Object read = session.createQuery(
							"select e.theValue from WithInstant e where e.id = :id",
							Object.class
					).setParameter( "id", id ).getSingleResult();
					throw new AssertionError( "Read " + read + " for " + earlier );
				} ).as( "read of %s with %s", earlier, combination )
						.isInstanceOf( TemporalPreservationException.class );
			} );
		}
	}

	private static void inSession(
			SessionFactoryImplementor factory,
			String sessionJdbcZone,
			String databaseSessionZone,
			Consumer<Session> action) {
		final Dialect dialect = factory.getJdbcServices().getDialect();
		// The session time zone belongs to the physical connection. Keep it
		// for both the checks and the reset, even with aggressive release.
		final var sessionBuilder = factory.withOptions()
				.connectionHandlingMode( DELAYED_ACQUISITION_AND_HOLD );
		if ( sessionJdbcZone != null ) {
			sessionBuilder.jdbcTimeZone( TimeZone.getTimeZone( sessionJdbcZone ) );
		}
		try ( Session session = sessionBuilder.openSession() ) {
			session.beginTransaction();
			final String[] restore = new String[1];
			try {
				if ( databaseSessionZone != null ) {
					session.doWork( connection -> restore[0] = setDatabaseSessionZone(
							connection,
							dialect,
							databaseSessionZone
					) );
				}
				action.accept( session );
			}
			finally {
				if ( restore[0] != null ) {
					session.doWork( connection -> execute( connection, restore[0] ) );
				}
				session.getTransaction().rollback();
			}
		}
	}

	private static String instantLiteral(Dialect dialect, Instant value) {
		final String fields = DATE_TIME.format( value.atOffset( ZoneOffset.UTC ) );
		if ( dialect instanceof OracleDialect ) {
			return "timestamp '" + fields + " +00:00'";
		}
		else if ( dialect instanceof MySQLDialect || dialect instanceof DB2Dialect ) {
			// the column holds the date and time at UTC
			return "timestamp '" + fields + "'";
		}
		else if ( dialect instanceof SQLServerDialect ) {
			return TemporalPreservationSql.sqlServerInstantLiteral( fields );
		}
		else if ( dialect instanceof HSQLDialect ) {
			// the column holds the date and time at UTC
			return TemporalPreservationSql.hsqlInstantLiteral( fields, false );
		}
		else {
			return "timestamp with time zone '" + fields + "+00:00'";
		}
	}

	private void checkSample(Session session, Dialect dialect, Object value, String literal, String combination) {
		final Class<?> entityClass = entityClassFor( value );
		final String table = entityClass.getAnnotation( Table.class ).name();
		final String entityName = entityClass.getSimpleName();
		final int id = ids.incrementAndGet();
		final String description = value + " with " + combination;

		session.persist( newEntity( entityClass, id, value ) );
		session.flush();
		session.clear();

		// the database agrees that the stored value is the one written
		assertThat( ( (Number) session.createNativeQuery(
				"select count(*) from " + table + " where id = " + id + " and theValue = " + literal,
				Object.class
		).getSingleResult() ).intValue() ).as( "%s stored for %s", literal, description ).isEqualTo( 1 );

		if ( value instanceof Instant instant ) {
			final String epoch;
			if ( dialect instanceof OracleDialect ) {
				epoch = "round((cast(sys_extract_utc(theValue) as date) - date '1970-01-01') * 86400)";
			}
			else if ( dialect instanceof MySQLDialect ) {
				// the column holds the date and time at UTC
				epoch = "timestampdiff(second, timestamp '1970-01-01 00:00:00', theValue)"
					+ " - (case when theValue < timestamp '1970-01-01 00:00:00' and microsecond(theValue) <> 0 then 1 else 0 end)";
			}
			else if ( dialect instanceof SQLServerDialect ) {
				epoch = TemporalPreservationSql.SQL_SERVER_EPOCH;
			}
			else if ( dialect instanceof HSQLDialect ) {
				epoch = TemporalPreservationSql.hsqlEpoch( false );
			}
			else if ( dialect instanceof DB2Dialect ) {
				epoch = TemporalPreservationSql.DB2_EPOCH;
			}
			else if ( dialect instanceof CockroachDialect ) {
				epoch = TemporalPreservationSql.COCKROACH_EPOCH;
			}
			else {
				epoch = "extract(epoch from theValue)";
			}
			assertThat( new BigDecimal( session.createNativeQuery(
					"select " + epoch + " from " + table + " where id = " + id,
					Object.class
			).getSingleResult().toString() ).setScale( 0, RoundingMode.FLOOR ).longValueExact() )
					.as( "epoch second stored for %s", description )
					.isEqualTo( instant.getEpochSecond() );
		}

		// read back
		assertThat( session.createQuery(
				"select e.theValue from " + entityName + " e where e.id = :id",
				Object.class
		).setParameter( "id", id ).getSingleResult() ).as( "read of %s", description ).isEqualTo( value );

		// compared to a bound parameter
		assertThat( session.createQuery(
				"select count(e) from " + entityName + " e where e.id = :id and e.theValue = :theValue",
				Long.class
		).setParameter( "id", id ).setParameter( "theValue", value ).getSingleResult() )
				.as( "parameter %s", description )
				.isEqualTo( 1L );

		// compared to a literal rendered by Hibernate
		final var builder = session.getCriteriaBuilder();
		final var criteria = builder.createQuery( Long.class );
		final var root = criteria.from( entityClass );
		criteria.select( builder.count( root ) ).where(
				builder.equal( root.get( "id" ), id ),
				builder.equal( root.get( "theValue" ), builder.literal( value ) )
		);
		assertThat( session.createQuery( criteria ).getSingleResult() )
				.as( "literal rendered for %s", description )
				.isEqualTo( 1L );

		// written by the database itself and read through Hibernate
		final int seededId = ids.incrementAndGet();
		session.createNativeMutationQuery(
				"insert into " + table + " (id, theValue) values (" + seededId + ", " + literal + ")"
		).executeUpdate();
		assertThat( session.createQuery(
				"select e.theValue from " + entityName + " e where e.id = :id",
				Object.class
		).setParameter( "id", seededId ).getSingleResult() ).as( "read of %s with %s", literal, combination )
				.isEqualTo( value );
	}

	/// Values paired with their literal in the database's own syntax. The
	/// local values include a time skipped and a time repeated in New York;
	/// the instants include both occurrences of that repeated time, and one
	/// from before Kathmandu changed its offset.
	private static Map<Object, String> samples(Dialect dialect) {
		final Map<Object, String> samples = new LinkedHashMap<>();
		for ( var value : new LocalDate[] { LocalDate.of( 2021, 3, 14 ), LocalDate.of( 1985, 12, 31 ) } ) {
			samples.put( value, TemporalPreservationSql.dateLiteral( dialect, DATE.format( value ) ) );
		}
		for ( var value : new LocalDateTime[] {
				LocalDateTime.of( 2021, 3, 14, 2, 30, 0 ),
				LocalDateTime.of( 2021, 11, 7, 1, 30, 0 ),
				LocalDateTime.of( 1985, 12, 31, 23, 59, 59, 123_456_000 )
		} ) {
			samples.put( value, TemporalPreservationSql.dateTimeLiteral( dialect, DATE_TIME.format( value ) ) );
		}
		for ( var value : new LocalTime[] { LocalTime.of( 2, 30, 15 ), LocalTime.MIDNIGHT } ) {
			samples.put( value, TemporalPreservationSql.timeLiteral( dialect, TIME.format( value ) ) );
		}
		for ( var value : new Instant[] {
				Instant.parse( "2021-03-14T07:30:00.123456Z" ),
				Instant.parse( "2021-11-07T05:30:00Z" ),
				Instant.parse( "2021-11-07T06:30:00Z" ),
				Instant.parse( "1985-12-31T18:15:00Z" ),
				Instant.EPOCH
		} ) {
			final String fields = DATE_TIME.format( value.atOffset( ZoneOffset.UTC ) );
			samples.put( value, instantLiteral( dialect, value ) );
		}
		return samples;
	}

	private static Class<?> entityClassFor(Object value) {
		if ( value instanceof LocalDate ) {
			return WithLocalDate.class;
		}
		else if ( value instanceof LocalTime ) {
			return WithLocalTime.class;
		}
		else if ( value instanceof LocalDateTime ) {
			return WithLocalDateTime.class;
		}
		else {
			return WithInstant.class;
		}
	}

	private static Object newEntity(Class<?> entityClass, int id, Object value) {
		try {
			final Object entity = entityClass.getDeclaredConstructor().newInstance();
			entityClass.getDeclaredField( "id" ).set( entity, id );
			entityClass.getDeclaredField( "theValue" ).set( entity, value );
			return entity;
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException( e );
		}
	}

	/// Change the time zone of the database session, and answer the statement
	/// which changes it back.
	private static String setDatabaseSessionZone(Connection connection, Dialect dialect, String zone)
			throws SQLException {
		if ( dialect instanceof OracleDialect ) {
			final String current = queryString( connection, "select sessiontimezone from dual" );
			execute( connection, "alter session set time_zone = '" + zone + "'" );
			return "alter session set time_zone = '" + current + "'";
		}
		else if ( ( dialect instanceof PostgreSQLDialect || dialect instanceof CockroachDialect ) ) {
			final String current = queryString( connection, "show time zone" );
			execute( connection, "set time zone '" + zone + "'" );
			return "set time zone '" + current + "'";
		}
		else if ( dialect instanceof MySQLDialect ) {
			// MySQL and MariaDB
			execute( connection, "set time_zone = '" + zone + "'" );
			return "set time_zone = @@global.time_zone";
		}
		else if ( dialect instanceof SQLServerDialect || dialect instanceof DB2Dialect ) {
			// a session of SQL Server or of DB2 has no time zone which bears on what is stored
			return null;
		}
		else if ( dialect instanceof HSQLDialect ) {
			execute( connection, TemporalPreservationSql.hsqlSessionZone( zone ) );
			return "set time zone local";
		}
		else {
			execute( connection, "set time zone '" + zone + "'" );
			return "set time zone local";
		}
	}

	private static String queryString(Connection connection, String sql) throws SQLException {
		try ( var statement = connection.createStatement(); var results = statement.executeQuery( sql ) ) {
			results.next();
			return results.getString( 1 );
		}
	}

	private static void execute(Connection connection, String sql) throws SQLException {
		try ( var statement = connection.createStatement() ) {
			statement.execute( sql );
		}
	}

	private static void inFactory(String jdbcZone, Consumer<SessionFactoryImplementor> action) {
		final var registryBuilder = ServiceRegistryUtil.serviceRegistryBuilder();
		registryBuilder.applySetting( "hibernate.hbm2ddl.auto", "create-drop" );
		registryBuilder.applySetting( MappingSettings.TEMPORAL_PRESERVATION, true );
		registryBuilder.applySetting( QuerySettings.CRITERIA_VALUE_HANDLING_MODE, "inline" );
		if ( jdbcZone != null ) {
			registryBuilder.applySetting( JdbcSettings.JDBC_TIME_ZONE, jdbcZone );
		}
		try ( var registry = registryBuilder.build() ) {
			final var sources = new MappingSources()
					.addManagedClass( WithLocalDate.class )
					.addManagedClass( WithInstant.class )
					.addManagedClass( WithLocalDateTime.class )
					.addManagedClass( WithLocalTime.class );
			try ( var factory = (SessionFactoryImplementor) SessionFactoryUtil.buildSessionFactory( MetadataBuildingHelper.buildMetadata( registry, sources ) ) ) {
				action.accept( factory );
			}
		}
	}
}
