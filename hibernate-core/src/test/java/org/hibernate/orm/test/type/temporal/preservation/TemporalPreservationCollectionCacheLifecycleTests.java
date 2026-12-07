package org.hibernate.orm.test.type.temporal.preservation;

import java.sql.Types;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.Cacheable;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.Hibernate;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneAdjustment;
import org.hibernate.annotations.TimeZoneColumn;
import org.hibernate.annotations.TimeZoneRepresentation;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.mapping.Component;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.EARLY;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.LATE;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheModels.PARIS;
import static org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationCacheRegionFactory.Mode.SERIALIZED;

/// Independent owner/collection origins, value semantics and real maintenance.
/// Temporal members in minimal embeddables use the ordinary scalar COLUMN path.
///
/// @author Steve Ebersole
@RequiresDialect(value = H2Dialect.class, matchSubTypes = false)
@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
class TemporalPreservationCollectionCacheLifecycleTests {
	private static final String[] MEMBERS = { "offsets", "times", "zones" };
	private static final String[] TABLES = { "tp_pc_offsets", "tp_pc_times", "tp_pc_zones" };

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void originsAndIndependentEvictionWithNoopFlushAndIsolation() {
		try ( var scope = open() ) {
			var source = seed( scope );
			var expected = snapshot( source );
			warm( scope, expected );
			Owner previous = null;
			for ( var eviction : List.of( "none", "owner", "offsets", "times", "zones", "collections", "all" ) ) {
				boolean ownerEvicted = eviction.equals( "owner" ) || eviction.equals( "all" );
				if ( ownerEvicted ) {
					scope.factory.getCache().evictEntityData( Owner.class );
				}
				for ( var member : MEMBERS ) {
					if ( eviction.equals( member ) || eviction.equals( "collections" ) || eviction.equals( "all" ) ) {
						scope.factory.getCache().evictCollectionData( role( member ) );
					}
				}
				scope.measure( "eviction-" + eviction );
				var loaded = load( scope );
				check( loaded, expected );
				if ( ownerEvicted ) {
					scope.populated( scope.entityRegion( Owner.class ), "tp_pc_owner" );
				}
				else {
					scope.hit( scope.entityRegion( Owner.class ), "tp_pc_owner" );
				}
				for ( int i = 0; i < MEMBERS.length; i++ ) {
					boolean evicted = eviction.equals( MEMBERS[i] ) || eviction.equals( "collections" ) || eviction.equals( "all" );
					if ( evicted ) {
						scope.populated( scope.collectionRegion( role( MEMBERS[i] ) ), TABLES[i] );
					}
					else {
						scope.hit( scope.collectionRegion( role( MEMBERS[i] ) ), TABLES[i] );
					}
				}
				scope.noMutation();
				if ( previous != null ) {
					assertThat( loaded ).isNotSameAs( previous );
					assertThat( loaded.offsets ).isNotSameAs( previous.offsets );
					assertThat( loaded.times ).isNotSameAs( previous.times );
					assertThat( loaded.zones ).isNotSameAs( previous.zones );
					assertThat( loaded.times.get( 0 ) ).isNotSameAs( previous.times.get( 0 ) );
					previous.offsets.iterator().next().value = LATE.plusDays( 1 ).toOffsetDateTime();
					previous.times.get( 0 ).value = OffsetTime.parse( "12:00:00Z" );
					previous.zones.iterator().next().value = LATE.plusDays( 1 );
					check( loaded, expected );
				}
				previous = loaded;
				check( source, expected );
				scope.measure( "rewarmed-hit-" + eviction );
				check( load( scope ), expected );
				allHits( scope );
			}
			physical( scope, expected );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void committedChangesPreserveMembershipOrderAndMultiplicity() {
		try ( var scope = open() ) {
			var source = seed( scope );
			var original = snapshot( source );
			warm( scope, original );
			var changed = expectedMutation( original );
			scope.measure( "collection-mutation" );
			scope.factory.inTransaction( session -> {
				change( session.find( Owner.class, 1 ) );
				session.flush();
			} );
			for ( var table : TABLES ) {
				assertThat( scope.mutations( table ) ).isPositive();
			}
			scope.measure( "committed-cache-first" );
			check( load( scope ), changed );
			maintenance( scope );
			check( source, original );
			physical( scope, changed );
			warm( scope, changed );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void rolledBackCollectionsNeverPublishUncommittedContents() {
		try ( var scope = open() ) {
			var source = seed( scope );
			var original = snapshot( source );
			warm( scope, original );
			scope.measure( "collection-rollback" );
			try ( var session = scope.factory.openSession() ) {
				session.beginTransaction();
				change( session.find( Owner.class, 1 ) );
				session.flush();
				for ( var table : TABLES ) {
					assertThat( scope.mutations( table ) ).isPositive();
				}
				session.getTransaction().rollback();
			}
			scope.measure( "rollback-cache-first" );
			check( load( scope ), original );
			maintenance( scope );
			physical( scope, original );
			check( source, original );
			warm( scope, original );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void adjustedEmbeddableCollectionIsReconstructedFromItsOwnRegion() {
		try ( var scope = new TemporalPreservationCacheScope( SERIALIZED, AdjustedOwner.class ) ) {
			var role = AdjustedOwner.class.getName() + ".values";
			var mapping = scope.orm.metadata.getCollectionBinding( role );
			assertThat( ((Component) mapping.getElement()).getProperty( "value" ).getColumnSpan() ).isEqualTo( 1 );
			assertThat( mapping.isLazy() ).isTrue();
			var region = scope.collectionRegion( role );
			var source = new AdjustedOwner();
			source.id = 1;
			var input = new AdjustedValue();
			input.value = EARLY.withZoneSameInstant( PARIS );
			var assigned = input.value;
			source.values.add( input );
			scope.factory.inTransaction( session -> session.persist( source ) );
			scope.factory.getCache().evictAllRegions();
			scope.measure( "adjusted-collection-database-origin" );
			var database = loadAdjusted( scope );
			assertThat( database.values.get( 0 ).value ).isEqualTo( EARLY );
			scope.populated( region, "tp_pc_adjusted_values" );
			scope.populated( scope.entityRegion( AdjustedOwner.class ), "tp_pc_adjusted_owner" );
			scope.noMutation();
			scope.measure( "adjusted-collection-cache-origin" );
			var cached = loadAdjusted( scope );
			scope.hit( region, "tp_pc_adjusted_values" );
			scope.hit( scope.entityRegion( AdjustedOwner.class ), "tp_pc_adjusted_owner" );
			assertThat( cached ).isNotSameAs( database ).isNotSameAs( source );
			assertThat( cached.values ).isNotSameAs( database.values ).isNotSameAs( source.values );
			assertThat( cached.values.get( 0 ) ).isNotSameAs( database.values.get( 0 ) ).isNotSameAs( input );
			assertThat( cached.values.get( 0 ).value ).isEqualTo( EARLY );
			database.values.get( 0 ).value = LATE;
			assertThat( cached.values.get( 0 ).value ).isEqualTo( EARLY );
			assertThat( input.value ).isEqualTo( assigned );
			scope.noMutation();
		}
	}

	private static AdjustedOwner loadAdjusted(TemporalPreservationCacheScope scope) {
		return scope.factory.fromTransaction( session -> {
			var owner = session.find( AdjustedOwner.class, 1 );
			assertThat( Hibernate.isInitialized( owner.values ) ).isFalse();
			Hibernate.initialize( owner.values );
			session.flush();
			session.flush();
			return owner;
		} );
	}

	@Entity(name = "PcAdjustedOwner")
	@Table(name = "tp_pc_adjusted_owner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_adjusted_owner")
	static class AdjustedOwner {
		@Id int id;
		@Version int version;
		@ElementCollection
		@CollectionTable(name = "tp_pc_adjusted_values", joinColumns = @JoinColumn(name = "owner_id"))
		@OrderColumn(name = "item_order")
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_adjusted_values")
		List<AdjustedValue> values = new ArrayList<>();
	}

	@Embeddable
	static class AdjustedValue {
		@Column(name = "adjusted_value")
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TimeZoneAdjustment("America/New_York")
		ZonedDateTime value;
	}

	private static TemporalPreservationCacheScope open() {
		var scope = new TemporalPreservationCacheScope( SERIALIZED, Owner.class );
		var regions = new HashSet<String>();
		for ( int i = 0; i < MEMBERS.length; i++ ) {
			var mapping = scope.orm.metadata.getCollectionBinding( role( MEMBERS[i] ) );
			var value = ((Component) mapping.getElement()).getProperty( "value" ).getValue();
			TemporalPreservationProcessSupport.tuple( scope.orm.metadata, value,
					i == 2 ? "value_zone" : "value_offset", i == 2 ? Types.VARCHAR : Types.INTEGER,
					new Class<?>[] { OffsetDateTime.class, OffsetTime.class, ZonedDateTime.class }[i] );
			assertThat( mapping.isLazy() ).isTrue();
			assertThat( mapping.getCollectionSemantics().getCollectionClassification().name() )
					.isEqualTo( new String[] { "SET", "LIST", "BAG" }[i] );
			assertThat( regions.add( scope.collectionRegion( role( MEMBERS[i] ) ).getName() ) ).isTrue();
		}
		return scope;
	}

	private static String role(String member) {
		return Owner.class.getName() + "." + member;
	}

	private static Owner seed(TemporalPreservationCacheScope scope) {
		var owner = new Owner();
		owner.id = 1;
		owner.label = "source";
		owner.offsets.add( new OffsetValue( EARLY.toOffsetDateTime() ) );
		owner.offsets.add( new OffsetValue( EARLY.toOffsetDateTime().withOffsetSameInstant( ZoneOffset.ofHoursMinutes( 5, 45 ) ) ) );
		var time = OffsetTime.parse( "00:30:00+05:45" );
		owner.times.add( new TimeValue( time ) );
		owner.times.add( new TimeValue( time.withOffsetSameInstant( ZoneOffset.UTC ) ) );
		owner.times.add( new TimeValue( time ) );
		owner.zones.add( new ZonedValue( EARLY ) );
		owner.zones.add( new ZonedValue( EARLY ) );
		owner.zones.add( new ZonedValue( LATE ) );
		scope.factory.inTransaction( session -> session.persist( owner ) );
		return owner;
	}

	private static Owner load(TemporalPreservationCacheScope scope) {
		return scope.factory.fromTransaction( session -> {
			var owner = session.find( Owner.class, 1 );
			assertThat( Hibernate.isInitialized( owner.offsets ) ).isFalse();
			assertThat( Hibernate.isInitialized( owner.times ) ).isFalse();
			assertThat( Hibernate.isInitialized( owner.zones ) ).isFalse();
			owner.offsets.size();
			owner.times.size();
			owner.zones.size();
			session.flush();
			session.flush();
			return owner;
		} );
	}

	private static void warm(TemporalPreservationCacheScope scope, State expected) {
		scope.factory.getCache().evictAllRegions();
		scope.measure( "database-populate" );
		check( load( scope ), expected );
		scope.populated( scope.entityRegion( Owner.class ), "tp_pc_owner" );
		for ( int i = 0; i < MEMBERS.length; i++ ) {
			scope.populated( scope.collectionRegion( role( MEMBERS[i] ) ), TABLES[i] );
		}
		scope.noMutation();
		scope.measure( "database-origin-hits" );
		check( load( scope ), expected );
		allHits( scope );
	}

	private static void allHits(TemporalPreservationCacheScope scope) {
		scope.hit( scope.entityRegion( Owner.class ), "tp_pc_owner" );
		for ( int i = 0; i < MEMBERS.length; i++ ) {
			scope.hit( scope.collectionRegion( role( MEMBERS[i] ) ), TABLES[i] );
		}
		scope.noMutation();
	}

	private static void maintenance(TemporalPreservationCacheScope scope) {
		var regions = new ArrayList<>( List.of( scope.entityRegion( Owner.class ) ) );
		for ( var member : MEMBERS ) {
			regions.add( scope.collectionRegion( role( member ) ) );
		}
		var tables = new String[] { "tp_pc_owner", TABLES[0], TABLES[1], TABLES[2] };
		for ( int i = 0; i < regions.size(); i++ ) {
			var stats = scope.factory.getStatistics().getDomainDataRegionStatistics( regions.get( i ).getName() );
			if ( stats.getHitCount() == 1 ) {
				scope.hit( regions.get( i ), tables[i] );
			}
			else {
				assertThat( stats.getMissCount() ).isEqualTo( 1 );
				assertThat( scope.selects( tables[i] ) ).isEqualTo( 1 );
			}
		}
		scope.noMutation();
	}

	private static State snapshot(Owner owner) {
		return new State(
				owner.offsets.stream().map( value -> value.value ).collect( Collectors.toSet() ),
				owner.times.stream().map( value -> value.value ).toList(),
				owner.zones.stream().map( value -> value.value ).toList()
		);
	}

	private static void check(Owner owner, State expected) {
		var actual = snapshot( owner );
		assertThat( actual.offsets ).isEqualTo( expected.offsets );
		assertThat( actual.times ).isEqualTo( expected.times );
		assertThat( actual.zones ).containsExactlyInAnyOrderElementsOf( expected.zones );
	}

	private static State expectedMutation(State original) {
		// Compute the physical oracle from the input vectors, independently of ORM/cache assembly.
		var expected = new Owner();
		original.offsets.forEach( value -> expected.offsets.add( new OffsetValue( value ) ) );
		original.times.forEach( value -> expected.times.add( new TimeValue( value ) ) );
		original.zones.forEach( value -> expected.zones.add( new ZonedValue( value ) ) );
		change( expected );
		return snapshot( expected );
	}

	private static void change(Owner owner) {
		owner.offsets.remove( new OffsetValue( EARLY.toOffsetDateTime() ) );
		owner.offsets.add( new OffsetValue( EARLY.plusMinutes( 2 ).toOffsetDateTime() ) );
		owner.times.remove( 0 );
		owner.times.add( new TimeValue( OffsetTime.parse( "00:32:00+05:45" ) ) );
		owner.zones.remove( new ZonedValue( EARLY ) );
		owner.zones.add( new ZonedValue( EARLY.withZoneSameInstant( PARIS ) ) );
	}

	private static void physical(TemporalPreservationCacheScope scope, State expected) {
		scope.factory.inSession( session -> session.doWork( connection -> {
			var offsets = new HashSet<String>();
			try ( var statement = connection.createStatement();
					var result = statement.executeQuery( "select extract(epoch from value_utc),value_offset from tp_pc_offsets where owner_id=1" ) ) {
				while ( result.next() ) {
					offsets.add( result.getBigDecimal( 1 ).longValueExact() + ":" + result.getInt( 2 ) );
				}
			}
			assertThat( offsets ).isEqualTo( expected.offsets.stream().map( value -> value.toEpochSecond() + ":" + value.getOffset().getTotalSeconds() ).collect( Collectors.toSet() ) );
			var times = new ArrayList<String>();
			try ( var statement = connection.createStatement();
					var result = statement.executeQuery( "select value_utc,value_offset,item_order from tp_pc_times where owner_id=1 order by item_order" ) ) {
				while ( result.next() ) {
					LocalTime utc;
					if ( result.getMetaData().getColumnType( 1 ) == Types.TIME_WITH_TIMEZONE ) {
						var value = result.getObject( 1, OffsetTime.class );
						assertThat( value.getOffset() ).isEqualTo( ZoneOffset.UTC );
						utc = value.toLocalTime();
					}
					else {
						utc = result.getObject( 1, LocalTime.class );
					}
					assertThat( result.getInt( 3 ) ).isEqualTo( times.size() );
					times.add( utc.toSecondOfDay() + ":" + result.getInt( 2 ) );
				}
			}
			assertThat( times ).isEqualTo( expected.times.stream().map( value -> value.withOffsetSameInstant( ZoneOffset.UTC ).toLocalTime().toSecondOfDay() + ":" + value.getOffset().getTotalSeconds() ).toList() );
			var zones = new ArrayList<String>();
			try ( var statement = connection.createStatement();
					var result = statement.executeQuery( "select extract(epoch from value_utc),value_zone from tp_pc_zones where owner_id=1" ) ) {
				while ( result.next() ) {
					zones.add( result.getBigDecimal( 1 ).longValueExact() + ":" + result.getString( 2 ) );
				}
			}
			assertThat( zones ).containsExactlyInAnyOrderElementsOf( expected.zones.stream().map( value -> value.toEpochSecond() + ":" + value.getZone().getId() ).toList() );
		} ) );
	}

	record State(Set<OffsetDateTime> offsets, List<OffsetTime> times, List<ZonedDateTime> zones) {
	}

	@Entity(name = "PcCollectionOwner")
	@Table(name = "tp_pc_owner")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_owner")
	static class Owner {
		@Id
		int id;
		@Version
		int version;
		String label;
		@ElementCollection
		@CollectionTable(name = "tp_pc_offsets", joinColumns = @JoinColumn(name = "owner_id"))
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_offsets")
		Set<OffsetValue> offsets = new HashSet<>();
		@ElementCollection
		@CollectionTable(name = "tp_pc_times", joinColumns = @JoinColumn(name = "owner_id"))
		@OrderColumn(name = "item_order")
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_times")
		List<TimeValue> times = new ArrayList<>();
		@ElementCollection
		@CollectionTable(name = "tp_pc_zones", joinColumns = @JoinColumn(name = "owner_id"))
		@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_zones")
		Collection<ZonedValue> zones = new ArrayList<>();
	}

	@Embeddable
	static class OffsetValue {
		@Column(name = "value_utc", nullable = false)
		@TimeZoneColumn(name = "value_offset")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetDateTime value;
		OffsetValue() {
		}
		OffsetValue(OffsetDateTime value) {
			this.value = value;
		}
		@Override
		public boolean equals(Object other) {
			return other instanceof OffsetValue that && Objects.equals( value, that.value );
		}
		@Override
		public int hashCode() {
			return Objects.hashCode( value );
		}
	}

	@Embeddable
	static class TimeValue {
		@Column(name = "value_utc", nullable = false)
		@TimeZoneColumn(name = "value_offset")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		OffsetTime value;
		TimeValue() {
		}
		TimeValue(OffsetTime value) {
			this.value = value;
		}
		@Override
		public boolean equals(Object other) {
			return other instanceof TimeValue that && Objects.equals( value, that.value );
		}
		@Override
		public int hashCode() {
			return Objects.hashCode( value );
		}
	}

	@Embeddable
	static class ZonedValue {
		@Column(name = "value_utc", nullable = false)
		@TimeZoneColumn(name = "value_zone")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		ZonedDateTime value;
		ZonedValue() {
		}
		ZonedValue(ZonedDateTime value) {
			this.value = value;
		}
		@Override
		public boolean equals(Object other) {
			return other instanceof ZonedValue that && Objects.equals( value, that.value );
		}
		@Override
		public int hashCode() {
			return Objects.hashCode( value );
		}
	}
}
