package org.hibernate.orm.test.type.temporal.preservation;

import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Mutability;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneAdjustment;
import org.hibernate.annotations.TimeZoneColumn;
import org.hibernate.annotations.TimeZoneRepresentation;

import static org.assertj.core.api.Assertions.assertThat;

/// Exact storage-grid vectors, ordinary mutable cache entities and their oracles.
///
/// @author Steve Ebersole
final class TemporalPreservationCacheModels {
	static final ZoneId PARIS = ZoneId.of( "Europe/Paris" );
	static final ZoneId NEW_YORK = ZoneId.of( "America/New_York" );
	static final ZonedDateTime EARLY = ZonedDateTime.parse( "2026-11-01T01:30:00-04:00[America/New_York]" );
	static final ZonedDateTime LATE = ZonedDateTime.parse( "2026-11-01T01:30:00-05:00[America/New_York]" );

	static Values values(int state) {
		var zone = state == 2 ? LATE : EARLY;
		var offset = zone.toOffsetDateTime();
		var time = offset.toOffsetTime();
		if ( state == 1 ) {
			var changedOffset = ZoneOffset.ofHoursMinutes( 5, 45 );
			offset = offset.withOffsetSameInstant( changedOffset );
			time = time.withOffsetSameInstant( changedOffset );
			zone = zone.withZoneSameInstant( PARIS );
		}
		return new Values( time, offset, zone, zone.withZoneSameInstant( PARIS ) );
	}

	static Event event(int id, int state) {
		var row = new Event();
		row.id = id;
		row.label = "source";
		values( state ).apply( row );
		return row;
	}

	static Values snapshot(Event event) {
		return new Values( event.time, event.offset, event.zoned, event.normalized );
	}

	static void check(Event row, Values expected) {
		assertThat( row ).isNotNull();
		assertThat( row.time ).isEqualTo( expected.time );
		assertThat( row.offset ).isEqualTo( expected.offset );
		assertThat( row.zoned ).isEqualTo( expected.zoned );
		assertThat( row.normalized == null ? null : row.normalized.toInstant() )
				.isEqualTo( expected.normalized == null ? null : expected.normalized.toInstant() );
	}

	static Values snapshot(DynamicEvent row) {
		return new Values( row.time, row.offset, row.zoned, row.normalized );
	}

	static void check(DynamicEvent row, Values expected) {
		assertThat( row.time ).isEqualTo( expected.time );
		assertThat( row.offset ).isEqualTo( expected.offset );
		assertThat( row.zoned ).isEqualTo( expected.zoned );
		assertThat( row.normalized.toInstant() ).isEqualTo( expected.normalized.toInstant() );
	}

	record Values(OffsetTime time, OffsetDateTime offset, ZonedDateTime zoned, ZonedDateTime normalized) {
		void apply(DynamicEvent event) {
			event.time = time;
			event.offset = offset;
			event.zoned = zoned;
			event.normalized = normalized;
		}

		void apply(Event event) {
			event.time = time;
			event.offset = offset;
			event.zoned = zoned;
			event.normalized = normalized;
		}
	}

	@Entity(name = "PcEvent")
	@Table(name = "tp_pc_event")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_event")
	static class Event {
		@Id
		int id;
		@Version
		int version;
		String label;
		@Column(name = "ot_utc")
		@TimeZoneColumn(name = "ot_offset")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetTime time;
		@Column(name = "odt_utc")
		@TimeZoneColumn(name = "odt_offset")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetDateTime offset;
		@Column(name = "zdt_utc")
		@TimeZoneColumn(name = "zdt_zone")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		ZonedDateTime zoned;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		ZonedDateTime normalized;
	}

	@Entity(name = "PcDynamicEvent")
	@Table(name = "tp_pc_dynamic_event")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_dynamic_event")
	@DynamicUpdate
	static class DynamicEvent {
		@Id
		int id;
		@Version
		int version;
		String label;
		@Column(name = "ot_utc")
		@TimeZoneColumn(name = "ot_offset")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetTime time;
		@Column(name = "odt_utc")
		@TimeZoneColumn(name = "odt_offset")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetDateTime offset;
		@Column(name = "zdt_utc")
		@TimeZoneColumn(name = "zdt_zone")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		ZonedDateTime zoned;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		ZonedDateTime normalized;
	}

	@Entity(name = "PcAdjusted")
	@Table(name = "tp_pc_adjusted")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_adjusted")
	static class Adjusted {
		@Id
		int id;
		@Version
		int version;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneAdjustment("America/New_York")
		@Column(name = "adjusted_value")
		ZonedDateTime value;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneAdjustment("America/New_York")
		OffsetDateTime adjustedOffset;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneAdjustment("+02:00")
		OffsetTime adjustedTime;
		@Mutability(TemporalPreservationAdjustmentPlanTests.PayloadPlan.class)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneAdjustment("America/New_York")
		@Column(name = "explicit_zoned")
		ZonedDateTime explicitZoned;
		@Mutability(TemporalPreservationAdjustmentPlanTests.PayloadPlan.class)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneAdjustment("America/New_York")
		OffsetDateTime explicitOffset;
		@Mutability(TemporalPreservationAdjustmentPlanTests.PayloadPlan.class)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneAdjustment("+02:00")
		OffsetTime explicitTime;
	}
}
