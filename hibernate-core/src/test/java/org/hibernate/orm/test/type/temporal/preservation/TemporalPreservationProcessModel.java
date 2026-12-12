package org.hibernate.orm.test.type.temporal.preservation;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneAdjustment;
import org.hibernate.annotations.TimeZoneColumn;
import org.hibernate.annotations.TimeZoneRepresentation;

import static org.assertj.core.api.Assertions.assertThat;

/// Fixed whole-second vectors shared by independently initialized child processes.
///
/// @author Steve Ebersole
final class TemporalPreservationProcessModel {
	static final ZoneId NEW_YORK = ZoneId.of( "America/New_York" );
	static final ZoneId PARIS = ZoneId.of( "Europe/Paris" );

	static HandoffRow vector(int id) {
		var row = new HandoffRow();
		row.id = id;
		if ( id == 4 || id == 999 ) {
			return row;
		}
		var offset = id == 3 ? ZoneOffset.ofHoursMinutesSeconds( 5, 45, 15 )
				: ZoneOffset.ofHours( id == 1 ? -4 : -5 );
		var date = id == 3 ? LocalDate.of( 2026, 7, 1 ) : LocalDate.of( 2026, 11, 1 );
		var time = id == 3 ? LocalTime.of( 0, 30 ) : LocalTime.of( 1, 30 );
		row.offsetTime = OffsetTime.of( time, offset );
		row.zoned = OffsetDateTime.of( date, time, offset ).atZoneSameInstant( id == 3 ? PARIS : NEW_YORK );
		if ( id != 101 ) {
			row.date = date;
			row.time = time;
			row.datetime = LocalDateTime.of( date, time );
			row.offsetDatetime = OffsetDateTime.of( date, time, offset );
			row.instant = row.offsetDatetime.toInstant();
			row.normalized = row.instant.atZone( PARIS );
			row.adjusted = row.normalized;
		}
		return row;
	}

	static void check(HandoffRow actual, HandoffRow expected) {
		assertThat( actual.id ).isEqualTo( expected.id );
		assertThat( actual.date ).isEqualTo( expected.date );
		assertThat( actual.time ).isEqualTo( expected.time );
		assertThat( actual.datetime ).isEqualTo( expected.datetime );
		assertThat( actual.instant ).isEqualTo( expected.instant );
		assertThat( actual.offsetTime ).isEqualTo( expected.offsetTime );
		assertThat( actual.offsetDatetime ).isEqualTo( expected.offsetDatetime );
		assertThat( actual.zoned ).isEqualTo( expected.zoned );
		if ( expected.normalized == null ) {
			assertThat( actual.normalized ).isNull();
			assertThat( actual.adjusted ).isNull();
		}
		else {
			assertThat( actual.normalized.toInstant() ).isEqualTo( expected.instant );
			assertThat( actual.adjusted ).isEqualTo( expected.instant.atZone( NEW_YORK ) );
		}
	}

	@Entity(name = "PcHandoffRow")
	@Table(name = "tp_pc_handoff")
	static class HandoffRow {
		@Id int id;
		@Column(name = "local_date") LocalDate date;
		@Column(name = "local_time") LocalTime time;
		@Column(name = "local_datetime") LocalDateTime datetime;
		@Column(name = "instant_value") Instant instant;
		@Column(name = "offset_time_utc")
		@TimeZoneColumn(name = "offset_time_seconds")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetTime offsetTime;
		@Column(name = "offset_datetime_utc")
		@TimeZoneColumn(name = "offset_datetime_seconds")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetDateTime offsetDatetime;
		@Column(name = "zoned_utc")
		@TimeZoneColumn(name = "zoned_id")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		ZonedDateTime zoned;
		@Column(name = "normalized_zoned")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		ZonedDateTime normalized;
		@Column(name = "adjusted_zoned")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneAdjustment("America/New_York")
		ZonedDateTime adjusted;
	}

	@Entity(name = "PcProcessProof")
	@Table(name = "tp_pc_proof")
	static class Proof {
		@Id int id;
		String token;
		long pid;
		String started;
		String nonce;
		String jvmZone;
		String databaseZone;
		String fingerprint;
	}
}
