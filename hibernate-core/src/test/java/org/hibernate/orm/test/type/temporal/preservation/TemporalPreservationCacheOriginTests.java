package org.hibernate.orm.test.type.temporal.preservation;

import java.sql.Types;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.mapping.BasicValue;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.Adjusted;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.DynamicEvent;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.Event;
import org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.Values;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.EARLY;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.PARIS;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.check;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.event;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.snapshot;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.values;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheRegionFactory.Mode.SERIALIZED;

/// Region-proven write/database origins and entity lifecycle at exact precision.
///
/// @author Steve Ebersole
@RequiresDialect(value = H2Dialect.class, matchSubTypes = false)
@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
class TemporalPreservationCacheOriginTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void writeOriginRequiresNoInterveningDatabaseLoad() {
		try ( var scope = open() ) {
			var source = seed( scope );
			var original = snapshot( source );
			scope.published( scope.entityRegion( Event.class ) );
			var descriptor = scope.factory.getMappingMetamodel().getEntityDescriptor( Event.class );
			var access = descriptor.getCacheAccessStrategy();
			var publications = List.copyOf( scope.storage( access.getRegion() ).events );
			for ( int id : new int[] { 1, 2 } ) {
				var key = access.generateCacheKey( id, descriptor, scope.factory, null );
				assertThat( access.getCacheKeyId( key ) ).isEqualTo( id );
				assertThat( publications ).anyMatch( event -> event.key().equals( key )
						&& event.operation().equals( "put" ) && event.readable() );
				scope.measure( "write-hit-" + id );
				var row = read( scope, id );
				check( row, id == 1 ? values( 0 ) : new Values( null, null, null, null ) );
				scope.hit( scope.entityRegion( Event.class ), "tp_pc_event" );
				assertThat( scope.storage( access.getRegion() ).events ).anyMatch( event -> event.key().equals( key )
						&& event.operation().equals( "get" ) && event.readable() );
			}
			assertThat( snapshot( source ) ).isEqualTo( original );
			physical( scope, values( 0 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void databaseOriginIsPopulatedThenHit() {
		try ( var scope = open() ) {
			seed( scope );
			for ( int id : new int[] { 1, 2 } ) {
				scope.factory.getCache().evictEntityData( Event.class, id );
				scope.measure( "database-load-" + id );
				check( read( scope, id ), id == 1 ? values( 0 ) : new Values( null, null, null, null ) );
				scope.populated( scope.entityRegion( Event.class ), "tp_pc_event" );
				scope.measure( "database-hit-" + id );
				check( read( scope, id ), id == 1 ? values( 0 ) : new Values( null, null, null, null ) );
				scope.hit( scope.entityRegion( Event.class ), "tp_pc_event" );
			}
			physical( scope, values( 0 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void unchangedFlushAndIndependentEnvelopes() {
		try ( var scope = open() ) {
			var source = seed( scope );
			scope.measure( "first-hit" );
			var first = read( scope, 1 );
			scope.hit( scope.entityRegion( Event.class ), "tp_pc_event" );
			var firstEnvelope = scope.storage( scope.entityRegion( Event.class ) ).decodedReadable.get( 0 );
			scope.measure( "second-hit-noop" );
			var second = scope.factory.fromTransaction( session -> {
				var row = session.find( Event.class, 1 );
				session.flush();
				session.flush();
				return row;
			} );
			scope.hit( scope.entityRegion( Event.class ), "tp_pc_event" );
			scope.noMutation();
			assertThat( second ).isNotSameAs( first ).isNotSameAs( source );
			assertThat( scope.storage( scope.entityRegion( Event.class ) ).decodedReadable.get( 0 ) ).isNotSameAs( firstEnvelope );
			first.label = "detached mutation";
			assertThat( second.label ).isEqualTo( "source" );
			scope.measure( "third-hit" );
			assertThat( read( scope, 1 ).label ).isEqualTo( "source" );
			scope.hit( scope.entityRegion( Event.class ), "tp_pc_event" );
			check( source, values( 0 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void realTupleReassignmentMaintainsCacheBeforeEviction() {
		try ( var scope = open() ) {
			var source = seed( scope );
			for ( int state : new int[] { 1, 2 } ) {
				scope.measure( "update-V" + state );
				scope.factory.inTransaction( session -> values( state ).apply( session.find( Event.class, 1 ) ) );
				assertThat( scope.sql.getSqlQueries() ).filteredOn( sql -> sql.startsWith( "update " ) )
						.singleElement().satisfies( sql -> assertThat( sql ).contains( "ot_utc", "ot_offset", "odt_utc", "odt_offset", "zdt_utc", "zdt_zone" ) );
				scope.measure( "post-update-cache-V" + state );
				check( read( scope, 1 ), values( state ) );
				observedMaintenanceRead( scope );
				physical( scope, values( state ) );
				repopulate( scope, values( state ) );
			}
			check( source, values( 0 ) );
		}
		dynamicDirtyColumns();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void detachedMergeDoesNotMutateItsInput() {
		try ( var scope = open() ) {
			var source = seed( scope );
			values( 1 ).apply( source );
			var supplied = snapshot( source );
			scope.measure( "merge" );
			var managed = scope.factory.fromTransaction( session -> session.merge( source ) );
			assertThat( managed ).isNotSameAs( source );
			assertThat( snapshot( source ) ).isEqualTo( supplied );
			assertThat( scope.mutations( "tp_pc_event" ) ).isPositive();
			scope.measure( "merged-cache" );
			check( read( scope, 1 ), values( 1 ) );
			observedMaintenanceRead( scope );
			physical( scope, values( 1 ) );
			repopulate( scope, values( 1 ) );
			assertThat( snapshot( source ) ).isEqualTo( supplied );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void rollbackDoesNotPublishUncommittedValues() {
		try ( var scope = open() ) {
			seed( scope );
			scope.measure( "flushed-rollback" );
			try ( var session = scope.factory.openSession() ) {
				session.beginTransaction();
				values( 1 ).apply( session.find( Event.class, 1 ) );
				session.flush();
				assertThat( scope.mutations( "tp_pc_event" ) ).isPositive();
				session.getTransaction().rollback();
			}
			scope.measure( "rollback-cache-first" );
			check( read( scope, 1 ), values( 0 ) );
			observedMaintenanceRead( scope );
			physical( scope, values( 0 ) );
			repopulate( scope, values( 0 ) );
		}
	}

	@ParameterizedTest
	@EnumSource(TemporalPreservationCacheRegionFactory.Mode.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void declaredZoneAppliesToWriteAndDatabaseOrigins(TemporalPreservationCacheRegionFactory.Mode mode) {
		try ( var scope = new TemporalPreservationCacheScope( mode, Adjusted.class ) ) {
			var source = new Adjusted();
			source.id = 1;
			source.value = EARLY.withZoneSameInstant( PARIS );
			source.adjustedOffset = source.value.toOffsetDateTime();
			source.adjustedTime = source.adjustedOffset.toOffsetTime();
			source.explicitZoned = source.value;
			source.explicitOffset = source.adjustedOffset;
			source.explicitTime = source.adjustedTime;
			var assigned = source.value;
			var assignedOffset = source.adjustedOffset;
			var assignedTime = source.adjustedTime;
			var empty = new Adjusted();
			empty.id = 2;
			var binding = scope.orm.metadata.getEntityBinding( Adjusted.class.getName() );
			for ( var member : List.of( "value", "adjustedOffset", "adjustedTime", "explicitZoned", "explicitOffset", "explicitTime" ) ) {
				var value = (BasicValue) binding.getProperty( member ).getValue();
				var plan = value.resolve().getMutabilityPlan();
				assertThat( plan.isMutable() ).isFalse();
				var input = switch (member) {
					case "value", "explicitZoned" -> assigned;
					case "adjustedOffset", "explicitOffset" -> assignedOffset;
					default -> assignedTime;
				};
				// The binding's plan must preserve the existing immutable domain payload.
				checkAdjustedPlan( plan, input, member.startsWith( "explicit" ) );
			}
			scope.measure( "adjusted-insert" );
			scope.factory.inTransaction( session -> {
				session.persist( source );
				session.persist( empty );
			} );
			scope.published( scope.entityRegion( Adjusted.class ) );
			for ( int id : new int[] { 1, 2 } ) {
				scope.measure( "adjusted-write-hit-" + id );
				var loaded = scope.factory.fromTransaction( session -> session.find( Adjusted.class, id ) );
				scope.hit( scope.entityRegion( Adjusted.class ), "tp_pc_adjusted" );
				checkAdjusted( loaded, id == 2 );
				scope.factory.getCache().evictEntityData( Adjusted.class, id );
				scope.measure( "adjusted-database-load-" + id );
				checkAdjusted( scope.factory.fromTransaction( session -> session.find( Adjusted.class, id ) ), id == 2 );
				scope.populated( scope.entityRegion( Adjusted.class ), "tp_pc_adjusted" );
				scope.measure( "adjusted-database-hit-" + id );
				checkAdjusted( scope.factory.fromTransaction( session -> session.find( Adjusted.class, id ) ), id == 2 );
				scope.hit( scope.entityRegion( Adjusted.class ), "tp_pc_adjusted" );
			}
			assertThat( source.value ).isEqualTo( assigned );
			assertThat( source.adjustedOffset ).isEqualTo( assignedOffset );
			assertThat( source.adjustedTime ).isEqualTo( assignedTime );
			assertThat( source.explicitZoned ).isEqualTo( assigned );
			assertThat( source.explicitOffset ).isEqualTo( assignedOffset );
			assertThat( source.explicitTime ).isEqualTo( assignedTime );
		}
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static void checkAdjustedPlan(MutabilityPlan plan, Object input, boolean explicit) {
		assertThat( plan.deepCopy( input ) ).isSameAs( input );
		var payload = plan.disassemble( input, null );
		if ( explicit ) {
			assertThat( payload ).isInstanceOf( TemporalPreservationAdjustmentPlanTests.Payload.class );
		}
		else {
			assertThat( payload ).isSameAs( input );
		}
		TemporalPreservationAdjustmentPlanTests.adjusted( plan.assemble( payload, null ), input );
		assertThat( plan.assemble( null, null ) ).isNull();
	}

	private static void checkAdjusted(Adjusted loaded, boolean empty) {
		if ( empty ) {
			assertThat( loaded.value ).isNull();
			assertThat( loaded.adjustedOffset ).isNull();
			assertThat( loaded.adjustedTime ).isNull();
			assertThat( loaded.explicitZoned ).isNull();
			assertThat( loaded.explicitOffset ).isNull();
			assertThat( loaded.explicitTime ).isNull();
		}
		else {
			assertThat( loaded.explicitZoned ).isEqualTo( EARLY );
			assertThat( loaded.explicitOffset ).isEqualTo( EARLY.toOffsetDateTime() );
			assertThat( loaded.explicitTime ).isEqualTo( EARLY.toOffsetDateTime().toOffsetTime().withOffsetSameInstant( ZoneOffset.ofHours( 2 ) ) );
			assertThat( loaded.value ).isEqualTo( EARLY );
			assertThat( loaded.adjustedOffset ).isEqualTo( EARLY.toOffsetDateTime() );
			assertThat( loaded.adjustedTime ).isEqualTo( EARLY.toOffsetDateTime().toOffsetTime()
					.withOffsetSameInstant( ZoneOffset.ofHours( 2 ) ) );
		}
	}

	private static void dynamicDirtyColumns() {
		try ( var scope = new TemporalPreservationCacheScope( SERIALIZED, DynamicEvent.class ) ) {
			var source = new DynamicEvent();
			source.id = 1;
			source.label = "source";
			values( 0 ).apply( source );
			scope.factory.inTransaction( session -> session.persist( source ) );
			var region = scope.entityRegion( DynamicEvent.class );
			for ( int state : new int[] { 1, 2 } ) {
				scope.measure( "dynamic-update-V" + state );
				scope.factory.inTransaction( session -> values( state ).apply( session.find( DynamicEvent.class, 1 ) ) );
				assertThat( scope.sql.getSqlQueries() ).filteredOn( sql -> sql.startsWith( "update " ) )
						.singleElement().satisfies( sql -> {
							var set = sql.substring( sql.indexOf( " set " ) + 5, sql.indexOf( " where " ) );
							assertThat( set ).contains( "ot_utc", "ot_offset", "odt_utc", "odt_offset", "zdt_utc", "zdt_zone" )
									.doesNotContain( "label" );
							if ( state == 1 ) {
								assertThat( set ).doesNotContain( "normalized" );
							}
							else {
								assertThat( set ).contains( "normalized" );
							}
						} );
				scope.measure( "dynamic-cache-first-V" + state );
				var cacheFirst = scope.factory.fromTransaction( session -> session.find( DynamicEvent.class, 1 ) );
				check( cacheFirst, values( state ) );
				var stats = scope.factory.getStatistics().getDomainDataRegionStatistics( region.getName() );
				if ( stats.getHitCount() == 1 ) {
					scope.hit( region, "tp_pc_dynamic_event" );
				}
				else {
					assertThat( stats.getMissCount() ).isEqualTo( 1 );
					assertThat( scope.selects( "tp_pc_dynamic_event" ) ).isEqualTo( 1 );
				}
				physical( scope, values( state ), "tp_pc_dynamic_event" );
				scope.factory.getCache().evictEntityData( DynamicEvent.class, 1 );
				scope.measure( "dynamic-populate-V" + state );
				var databaseValue = scope.factory.fromTransaction( session -> session.find( DynamicEvent.class, 1 ) );
				check( databaseValue, values( state ) );
				scope.populated( region, "tp_pc_dynamic_event" );
				scope.measure( "dynamic-hit-V" + state );
				var cachedValue = scope.factory.fromTransaction( session -> session.find( DynamicEvent.class, 1 ) );
				check( cachedValue, values( state ) );
				scope.hit( region, "tp_pc_dynamic_event" );
			}
			check( source, values( 0 ) );
		}
	}

	private static TemporalPreservationCacheScope open() {
		var scope = new TemporalPreservationCacheScope( SERIALIZED, Event.class );
		var binding = scope.orm.metadata.getEntityBinding( Event.class.getName() );
		TemporalPreservationProcessSupport.tuple( scope.orm.metadata, binding.getProperty( "time" ).getValue(),
				"ot_offset", Types.INTEGER, OffsetTime.class );
		TemporalPreservationProcessSupport.tuple( scope.orm.metadata, binding.getProperty( "offset" ).getValue(),
				"odt_offset", Types.INTEGER, OffsetDateTime.class );
		TemporalPreservationProcessSupport.tuple( scope.orm.metadata, binding.getProperty( "zoned" ).getValue(),
				"zdt_zone", Types.VARCHAR, ZonedDateTime.class );
		for ( var member : List.of( "time", "offset", "zoned" ) ) {
			assertThat( scope.orm.metadata.getEntityBinding( Event.class.getName() ).getProperty( member ).getColumnSpan() ).isEqualTo( 2 );
		}
		assertThat( scope.orm.metadata.getEntityBinding( Event.class.getName() ).getProperty( "normalized" ).getColumnSpan() ).isEqualTo( 1 );
		return scope;
	}

	private static Event seed(TemporalPreservationCacheScope scope) {
		var source = event( 1, 0 );
		scope.measure( "seed" );
		scope.factory.inTransaction( session -> {
			session.persist( source );
			var empty = new Event();
			empty.id = 2;
			empty.label = "null row";
			session.persist( empty );
		} );
		return source;
	}

	private static Event read(TemporalPreservationCacheScope scope, int id) {
		return scope.factory.fromTransaction( session -> session.find( Event.class, id ) );
	}

	private static void observedMaintenanceRead(TemporalPreservationCacheScope scope) {
		var counters = scope.factory.getStatistics().getDomainDataRegionStatistics( scope.entityRegion( Event.class ).getName() );
		if ( counters.getHitCount() == 1 ) {
			scope.hit( scope.entityRegion( Event.class ), "tp_pc_event" );
		}
		else {
			assertThat( counters.getMissCount() ).isEqualTo( 1 );
			assertThat( scope.selects( "tp_pc_event" ) ).isEqualTo( 1 );
		}
	}

	private static void repopulate(TemporalPreservationCacheScope scope, Values expected) {
		scope.factory.getCache().evictEntityData( Event.class, 1 );
		scope.measure( "repopulate-" + expected.zoned() );
		check( read( scope, 1 ), expected );
		scope.populated( scope.entityRegion( Event.class ), "tp_pc_event" );
		scope.measure( "repopulated-hit-" + expected.zoned() );
		check( read( scope, 1 ), expected );
		scope.hit( scope.entityRegion( Event.class ), "tp_pc_event" );
	}

	private static void physical(TemporalPreservationCacheScope scope, Values expected) {
		physical( scope, expected, "tp_pc_event" );
	}

	private static void physical(TemporalPreservationCacheScope scope, Values expected, String table) {
		scope.factory.inSession( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement();
					var result = statement.executeQuery( "select extract(epoch from odt_utc),odt_offset,extract(epoch from zdt_utc),zdt_zone,ot_utc,ot_offset from " + table + " where id=1" ) ) {
				assertThat( result.next() ).isTrue();
				assertThat( result.getBigDecimal( 1 ).longValueExact() ).isEqualTo( expected.offset().toEpochSecond() );
				assertThat( result.getInt( 2 ) ).isEqualTo( expected.offset().getOffset().getTotalSeconds() );
				assertThat( result.getBigDecimal( 3 ).longValueExact() ).isEqualTo( expected.zoned().toEpochSecond() );
				assertThat( result.getString( 4 ) ).isEqualTo( expected.zoned().getZone().getId() );
				LocalTime utc;
				if ( result.getMetaData().getColumnType( 5 ) == Types.TIME_WITH_TIMEZONE ) {
					var value = result.getObject( 5, OffsetTime.class );
					assertThat( value.getOffset() ).isEqualTo( ZoneOffset.UTC );
					utc = value.toLocalTime();
				}
				else {
					utc = result.getObject( 5, LocalTime.class );
				}
				assertThat( utc ).isEqualTo( expected.time().withOffsetSameInstant( ZoneOffset.UTC ).toLocalTime() );
				assertThat( result.getInt( 6 ) ).isEqualTo( expected.time().getOffset().getTotalSeconds() );
			}
		} ) );
	}
}
