/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.mapping.javatime;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.orm.test.type.temporal.Environment;
import org.hibernate.orm.test.type.temporal.Timezones;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;

@ServiceRegistry(settings = {
		@Setting(name = MappingSettings.JAVA_TIME_USE_DIRECT_JDBC, value = "true"),
		@Setting(name = MappingSettings.PREFERRED_INSTANT_JDBC_TYPE, value = "INSTANT")
})
@DomainModel(annotatedClasses = JavaTimeArrayTest.Schedule.class)
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsStandardArrays.class)
@SkipForDialect(dialectClass = SpannerDialect.class, reason = "Spanner JDBC does not support time arrays")
@Jira("https://hibernate.atlassian.net/browse/HHH-21548")
class JavaTimeArrayTest {
	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void preservesDateSkippedByJvmTimeZone(SessionFactoryScope scope) {
		// In Pacific/Apia, December 29, 2011 was followed by December 31.
		final var environment = new Environment( ZoneId.of( "Pacific/Apia" ), null, null );
		Timezones.withDefaultTimeZone( environment, () -> scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into Schedule (id, dates) values
					(1, array[date '2011-12-29', date '2011-12-30', null, date '2011-12-31'])
					""" ).executeUpdate();
			assertThat( session.find( Schedule.class, 1 ).dates ).containsExactly(
					LocalDate.of( 2011, 12, 29 ), LocalDate.of( 2011, 12, 30 ),
					null, LocalDate.of( 2011, 12, 31 )
			);
		} ) );
	}

	@Test
	void preservesTimeMicroseconds(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into Schedule (id, times) values
					(1, array[time '00:00:00.000001', null, time '12:34:56.123456', time '23:59:59.999999'])
					""" ).executeUpdate();
			assertThat( session.find( Schedule.class, 1 ).times ).containsExactly(
					LocalTime.parse( "00:00:00.000001" ), null,
					LocalTime.parse( "12:34:56.123456" ), LocalTime.parse( "23:59:59.999999" )
			);
		} );
	}

	@Test
	void preservesLocalDateTimesAcrossDaylightSavingTransitions(SessionFactoryScope scope) {
		final var environment = new Environment( ZoneId.of( "Europe/Prague" ), null, null );
		Timezones.withDefaultTimeZone( environment, () -> scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into Schedule (id, moments) values
					(1, array[timestamp '2025-03-30 02:30:00.123456', null, timestamp '2025-10-26 02:30:00.000001'])
					""" ).executeUpdate();
			assertThat( session.find( Schedule.class, 1 ).moments ).containsExactly(
					LocalDateTime.parse( "2025-03-30T02:30:00.123456" ), null,
					LocalDateTime.parse( "2025-10-26T02:30:00.000001" )
			);
		} ) );
	}

	@Test
	void preservesOffsetTimeAndMicroseconds(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into Schedule (id, offsetTimes) values
					(1, array[cast('08:34:05.123456+05:30' as time(6) with time zone), null])
					""" ).executeUpdate();
			assertThat( session.find( Schedule.class, 1 ).offsetTimes ).containsExactly(
					OffsetTime.parse( "08:34:05.123456+05:30" ), null
			);
		} );
	}

	@Test
	void readsOffsetDateTimeLikeScalar(SessionFactoryScope scope) {
		final var environment = new Environment( ZoneId.of( "Europe/Prague" ), null, null );
		Timezones.withDefaultTimeZone( environment, () -> scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into Schedule (id, offsetMoment, offsetMoments) values
					(1, cast(:moment as timestamp(6) with time zone),
						array[cast(:moment as timestamp(6) with time zone), null])
					""" ).setParameter( "moment", "2025-01-02 08:34:05.123456+05:30" ).executeUpdate();
			final var loaded = session.find( Schedule.class, 1 );
			assertThat( loaded.offsetMoment.toInstant() ).isEqualTo( Instant.parse( "2025-01-02T03:04:05.123456Z" ) );
			assertThat( loaded.offsetMoments ).containsExactly( loaded.offsetMoment, null );
		} ) );
	}

	@Test
	void readsZonedDateTimeArray(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into Schedule (id, zonedMoments) values
					(1, array[cast('2025-01-02 08:34:05.123456+05:30' as timestamp(6) with time zone)])
					""" ).executeUpdate();
			final var values = session.find( Schedule.class, 1 ).zonedMoments;
			assertThat( values ).extracting( ZonedDateTime::toInstant )
					.containsExactly( Instant.parse( "2025-01-02T03:04:05.123456Z" ) );
		} );
	}

	@Test
	void readsInstantArrayWithPreferredInstantJdbcType(SessionFactoryScope scope) {
		assertThat( instantElementType( scope, Schedule.class ).getJdbcTypeCode() )
				.as( "JDBC type code for Schedule.instants elements" )
				.isEqualTo( SqlTypes.INSTANT );

		scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into Schedule (id, instants) values
					(1, array[cast('2025-01-02 03:04:05.123456+00:00' as timestamp(6) with time zone), null])
					""" ).executeUpdate();
			assertThat( session.find( Schedule.class, 1 ).instants ).containsExactly(
					Instant.parse( "2025-01-02T03:04:05.123456Z" ), null
			);
		} );
	}

	@Test
	@ServiceRegistry(settings = @Setting(name = MappingSettings.JAVA_TIME_USE_DIRECT_JDBC, value = "true"))
	@DomainModel(annotatedClasses = InstantSchedule.class)
	@SessionFactory
	void readsInstantArrayWithDefaultJdbcType(SessionFactoryScope scope) {
		// The physical JDBC code for TIMESTAMP_UTC varies by dialect.
		assertThat( instantElementType( scope, InstantSchedule.class ).getDefaultSqlTypeCode() )
				.isEqualTo( SqlTypes.TIMESTAMP_UTC );

		// HSQLDB stores UTC timestamps without a time zone and reads them in the JVM default zone.
		final var environment = new Environment( ZoneId.of( "UTC" ), null, null );
		Timezones.withDefaultTimeZone( environment, () -> scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into InstantSchedule (id, instants) values
					(1, array[cast('2025-01-02 03:04:05.123456+00:00' as timestamp(6) with time zone), null])
					""" ).executeUpdate();
			assertThat( session.find( InstantSchedule.class, 1 ).instants ).containsExactly(
					Instant.parse( "2025-01-02T03:04:05.123456Z" ), null
			);
		} ) );
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = MappingSettings.JAVA_TIME_USE_DIRECT_JDBC, value = "true"),
			@Setting(name = MappingSettings.PREFERRED_INSTANT_JDBC_TYPE, value = "TIMESTAMP")
	})
	@DomainModel(annotatedClasses = InstantSchedule.class)
	@SessionFactory
	void readsInstantArrayWithTimestampJdbcType(SessionFactoryScope scope) {
		assertThat( instantElementType( scope, InstantSchedule.class ).getDefaultSqlTypeCode() )
				.isEqualTo( SqlTypes.TIMESTAMP );

		final var instant = Instant.parse( "2025-01-02T03:04:05.123456Z" );
		final var environment = new Environment( ZoneId.of( "Europe/Prague" ), null, null );
		Timezones.withDefaultTimeZone( environment, () -> scope.inTransaction( session -> {
			session.createNativeMutationQuery( """
					insert into InstantSchedule (id, instants) values
					(1, array[cast(:instant as timestamp(6)), null])
					""" ).setParameter( "instant", instant ).executeUpdate();
			assertThat( session.find( InstantSchedule.class, 1 ).instants ).containsExactly( instant, null );
		} ) );
	}

	private static JdbcType instantElementType(SessionFactoryScope scope, Class<?> entityClass) {
		final var arrayType = (ArrayJdbcType) scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( entityClass )
				.findAttributeMapping( "instants" )
				.getSingleJdbcMapping().getJdbcType();
		return arrayType.getElementJdbcType();
	}

	@Test
	void roundTripsLocalDates(SessionFactoryScope scope) {
		final var beforeEpoch = LocalDate.of( 1968, 2, 29 );
		final var leapDay = LocalDate.of( 2000, 2, 29 );
		scope.inTransaction( session -> {
			final var schedule = new Schedule();
			schedule.id = 1;
			schedule.dates = new LocalDate[] { beforeEpoch, null, leapDay };
			session.persist( schedule );
			session.flush();
			session.clear();

			assertThat( session.find( Schedule.class, 1 ).dates ).containsExactly( beforeEpoch, null, leapDay );
		} );
	}

	@Test
	@SkipForDialect(dialectClass = H2Dialect.class, reason = "H2 setArray() converts LocalTime to java.sql.Time on write")
	@SkipForDialect(dialectClass = HSQLDialect.class, reason = "HSQLDB createArrayOf() uses time(0) on write")
	void roundTripsLocalTimesAndDateTimes(SessionFactoryScope scope) {
		final var time = LocalTime.parse( "12:34:56.123456" );
		final var dateTime = LocalDateTime.parse( "1977-07-24T12:34:56.123456" );
		scope.inTransaction( session -> {
			final var schedule = new Schedule();
			schedule.id = 1;
			schedule.times = new LocalTime[] { time, null };
			schedule.moments = new LocalDateTime[] { null, dateTime };
			session.persist( schedule );
			session.flush();
			session.clear();

			final var loaded = session.find( Schedule.class, 1 );
			assertThat( loaded.times ).containsExactly( time, null );
			assertThat( loaded.moments ).containsExactly( null, dateTime );
		} );
	}

	@Test
	void distinguishesNullAndEmptyArrays(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var missing = new Schedule();
			missing.id = 1;
			session.persist( missing );
			final var empty = new Schedule();
			empty.id = 2;
			empty.dates = new LocalDate[0];
			empty.times = new LocalTime[0];
			empty.moments = new LocalDateTime[0];
			empty.offsetTimes = new OffsetTime[0];
			empty.offsetMoments = new OffsetDateTime[0];
			session.persist( empty );
			session.flush();
			session.clear();

			final var first = session.find( Schedule.class, 1 );
			assertThat( first.dates ).isNull();
			assertThat( first.times ).isNull();
			assertThat( first.moments ).isNull();
			assertThat( first.offsetTimes ).isNull();
			assertThat( first.offsetMoments ).isNull();
			final var second = session.find( Schedule.class, 2 );
			assertThat( second.dates ).isEmpty();
			assertThat( second.times ).isEmpty();
			assertThat( second.moments ).isEmpty();
			assertThat( second.offsetTimes ).isEmpty();
			assertThat( second.offsetMoments ).isEmpty();
		} );
	}

	@Entity(name = "InstantSchedule")
	static class InstantSchedule {
		@Id
		int id;
		Instant[] instants;
	}

	@Entity(name = "Schedule")
	static class Schedule {
		@Id
		int id;
		LocalDate[] dates;
		@Column(columnDefinition = "time(6) array")
		LocalTime[] times;
		LocalDateTime[] moments;
		@Column(columnDefinition = "time(6) with time zone array")
		OffsetTime[] offsetTimes;
		OffsetDateTime offsetMoment;
		OffsetDateTime[] offsetMoments;
		ZonedDateTime[] zonedMoments;
		@Column(columnDefinition = "timestamp(6) with time zone array")
		Instant[] instants;
	}
}
