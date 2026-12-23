package org.hibernate.orm.test.type.temporal.preservation;

import java.lang.reflect.Field;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SecondaryTable;
import org.hibernate.MappingException;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.annotations.TimeZoneColumn;
import org.hibernate.annotations.TimeZoneRepresentation;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// SQL inclusion and database-origin checks for complete preservation tuples.
///
/// @author Steve Ebersole
@RequiresDialect(H2Dialect.class)
class TemporalPreservationColumnLayoutTests {
	private static final Object[] ORIGINAL = {
			OffsetDateTime.parse( "2026-07-01T12:00:00+05:30:15" ),
			OffsetTime.parse( "12:00:00+05:30:15" ),
			ZonedDateTime.parse( "2026-07-01T12:00:00+02:00[Europe/Paris]" )
	};
	private static final Object[] CHANGED = {
			OffsetDateTime.parse( "2026-07-02T13:00:00-03:00" ),
			OffsetTime.parse( "13:00:00-03:00" ),
			ZonedDateTime.parse( "2026-07-02T13:00:00-04:00[America/New_York]" )
	};

	static Stream<Class<? extends Row>> matchingLayouts() {
		return Stream.of( Explicit11.class, Explicit10.class, Explicit01.class, Explicit00.class, Inherited11.class, Inherited10.class, Inherited01.class, Inherited00.class, Implicit11.class, Implicit10.class, Implicit01.class, Implicit00.class, InheritedMemberLayout.class );
	}

	@ParameterizedTest
	@MethodSource("matchingLayouts")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void matchingFlagsControlBothColumns(Class<? extends Row> type) throws Exception {
		try ( var scope = new TemporalPreservationTestScope( Map.of(), type ) ) {
			var binding = scope.metadata.getEntityBinding( type.getName() );
			var table = binding.getTable().getName();
			var row = type.getDeclaredConstructor().newInstance();
			row.id = 1;
			row.marker = "original";
			for ( int i = 0; i < 3; i++ ) {
				field( type, "stamp" + i ).set( row, ORIGINAL[i] );
			}
			boolean insert = field( type, "stamp0" ).getAnnotation( Column.class ).insertable();
			boolean update = field( type, "stamp0" ).getAnnotation( Column.class ).updatable();
			for ( int i = 0; i < 3; i++ ) {
				var value = binding.getProperty( "stamp" + i ).getValue();
				assertThat( value.getColumnSpan() ).isEqualTo( 2 );
				assertThat( value.getColumnInsertability() ).containsOnly( insert );
				assertThat( value.getColumnUpdateability() ).containsOnly( update );
			}
			scope.sql.clear();
			scope.factory.inTransaction( session -> session.persist( row ) );
			assertColumns( scope, binding, "insert", insert );
			if ( !insert ) {
				scope.factory.inTransaction( session -> session.doWork( connection -> {
					for ( int i = 0; i < 3; i++ ) {
						var columns = binding.getProperty( "stamp" + i ).getValue().getColumns();
						try ( var statement = connection.prepareStatement( "update " + table + " set "
								+ columns.get( 0 ).getName() + "=?," + columns.get( 1 ).getName() + "=? where id=1" ) ) {
							// Component property order is instant/utcTime, then offset/zoneId.
							if ( i == 0 ) {
								statement.setObject( 1, ((OffsetDateTime) ORIGINAL[i]).withOffsetSameInstant( ZoneOffset.UTC ) );
								statement.setInt( 2, ((OffsetDateTime) ORIGINAL[i]).getOffset().getTotalSeconds() );
							}
							else if ( i == 1 ) {
								statement.setObject( 1, ((OffsetTime) ORIGINAL[i]).withOffsetSameInstant( ZoneOffset.UTC ).toLocalTime() );
								statement.setInt( 2, ((OffsetTime) ORIGINAL[i]).getOffset().getTotalSeconds() );
							}
							else {
								statement.setObject( 1, ((ZonedDateTime) ORIGINAL[i]).toOffsetDateTime().withOffsetSameInstant( ZoneOffset.UTC ) );
								statement.setString( 2, ((ZonedDateTime) ORIGINAL[i]).getZone().getId() );
							}
							assertThat( statement.executeUpdate() ).isEqualTo( 1 );
						}
					}
				} ) );
			}
			assertStored( scope, binding, ORIGINAL );
			var originalTuple = raw( scope, table );
			scope.sql.clear();
			scope.factory.inTransaction( session -> {
				var found = session.find( type, 1 );
				found.marker = "changed";
				for ( int i = 0; i < 3; i++ ) {
					try {
						var field = field( type, "stamp" + i );
						assertThat( field.get( found ) ).isEqualTo( ORIGINAL[i] );
						field.set( found, CHANGED[i] );
					}
					catch (ReflectiveOperationException failure) {
						throw new AssertionError( failure );
					}
				}
			} );
			assertColumns( scope, binding, "update", update );
			scope.factory.inTransaction( session -> {
				var found = session.find( type, 1 );
				for ( int i = 0; i < 3; i++ ) {
					try {
						assertThat( field( type, "stamp" + i ).get( found ) )
								.isEqualTo( update ? CHANGED[i] : ORIGINAL[i] );
					}
					catch (ReflectiveOperationException failure) {
						throw new AssertionError( failure );
					}
				}
			} );
			assertStored( scope, binding, update ? CHANGED : ORIGINAL );
			if ( update ) {
				assertThat( raw( scope, table ) ).isNotEqualTo( originalTuple );
			}
			else {
				assertThat( raw( scope, table ) ).isEqualTo( originalTuple );
			}
		}
	}

	private static void assertStored(TemporalPreservationTestScope scope, PersistentClass binding, Object[] expected) {
		scope.factory.inSession( session -> session.doWork( connection -> {
			for ( int i = 0; i < 3; i++ ) {
				var columns = binding.getProperty( "stamp" + i ).getValue().getColumns();
				try ( var statement = connection.createStatement();
						var result = statement.executeQuery( "select " + columns.get( 0 ).getName() + ","
								+ columns.get( 1 ).getName() + " from " + binding.getTable().getName() + " where id=1" ) ) {
					assertThat( result.next() ).isTrue();
					if ( i == 0 ) {
						var value = (OffsetDateTime) expected[i];
						assertThat( result.getObject( 1, OffsetDateTime.class ).toInstant() ).isEqualTo( value.toInstant() );
						assertThat( result.getInt( 2 ) ).isEqualTo( value.getOffset().getTotalSeconds() );
					}
					else if ( i == 1 ) {
						var value = (OffsetTime) expected[i];
						assertThat( result.getObject( 1, LocalTime.class ) ).isEqualTo( value.withOffsetSameInstant( ZoneOffset.UTC ).toLocalTime() );
						assertThat( result.getInt( 2 ) ).isEqualTo( value.getOffset().getTotalSeconds() );
					}
					else {
						var value = (ZonedDateTime) expected[i];
						assertThat( result.getObject( 1, OffsetDateTime.class ).toInstant() ).isEqualTo( value.toInstant() );
						assertThat( result.getString( 2 ) ).isEqualTo( value.getZone().getId() );
					}
				}
			}
		} ) );
	}

	private static List<String> raw(TemporalPreservationTestScope scope, String table) {
		return scope.factory.fromSession( session -> session.doReturningWork( connection -> {
			try ( var statement = connection.createStatement();
					var result = statement.executeQuery( "select * from " + table + " where id=1" ) ) {
				assertThat( result.next() ).isTrue();
				var tuple = new ArrayList<String>();
				for ( int i = 1; i <= result.getMetaData().getColumnCount(); i++ ) {
					if ( !result.getMetaData().getColumnName( i ).equalsIgnoreCase( "marker" ) ) {
						tuple.add( result.getString( i ) );
					}
				}
				return tuple;
			}
		} ) );
	}

	private static void assertColumns(
			TemporalPreservationTestScope scope,
			PersistentClass binding,
			String operation,
			boolean included) {
		var statements = scope.sql.getSqlQueries().stream().filter( sql -> sql.startsWith( operation + " " ) ).toList();
		assertThat( statements ).hasSize( 1 );
		var tokens = Arrays.asList( statements.get( 0 ).split( "[^a-zA-Z0-9_]+" ) );
		for ( int i = 0; i < 3; i++ ) {
			for ( var column : binding.getProperty( "stamp" + i ).getValue().getColumns() ) {
				assertThat( tokens.contains( column.getName() ) ).as( column.getName() ).isEqualTo( included );
			}
		}
	}

	static Stream<Class<? extends Row>> mismatchedLayouts() {
		return Stream.of( Mismatch01.class, Mismatch02.class, Mismatch03.class, Mismatch10.class, Mismatch12.class, Mismatch13.class, Mismatch20.class, Mismatch21.class, Mismatch23.class, Mismatch30.class, Mismatch31.class, Mismatch32.class );
	}

	@ParameterizedTest
	@MethodSource("mismatchedLayouts")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void mismatchedFlagsRejectAtBoot(Class<? extends Row> type) {
		assertThatThrownBy( () -> {
			try ( var ignored = new TemporalPreservationTestScope( Map.of(), type ) ) {
			}
		} ).isInstanceOf( MappingException.class )
				.hasMessageContaining( "stamp" )
				.hasMessageContaining( "matching insertability and updatability" );
	}

	@MappedSuperclass
	static class Row {
		@Id
		int id;
		String marker;
	}

	@Entity(name = "LayoutExplicit11")
	static class Explicit11 extends Row {
		@Column(name = "stamp0_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp0_zone", insertable = true, updatable = true)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp1_zone", insertable = true, updatable = true)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp2_zone", insertable = true, updatable = true)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutExplicit10")
	static class Explicit10 extends Row {
		@Column(name = "stamp0_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp0_zone", insertable = true, updatable = false)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp1_zone", insertable = true, updatable = false)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp2_zone", insertable = true, updatable = false)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutExplicit01")
	static class Explicit01 extends Row {
		@Column(name = "stamp0_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp0_zone", insertable = false, updatable = true)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp1_zone", insertable = false, updatable = true)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp2_zone", insertable = false, updatable = true)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutExplicit00")
	static class Explicit00 extends Row {
		@Column(name = "stamp0_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp0_zone", insertable = false, updatable = false)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp1_zone", insertable = false, updatable = false)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp2_zone", insertable = false, updatable = false)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutInherited11")
	static class Inherited11 extends Row {
		@Column(name = "stamp0_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutInherited10")
	static class Inherited10 extends Row {
		@Column(name = "stamp0_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutInherited01")
	static class Inherited01 extends Row {
		@Column(name = "stamp0_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutInherited00")
	static class Inherited00 extends Row {
		@Column(name = "stamp0_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutImplicit11")
	static class Implicit11 extends Row {
		@Column(insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutImplicit10")
	static class Implicit10 extends Row {
		@Column(insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutImplicit01")
	static class Implicit01 extends Row {
		@Column(insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutImplicit00")
	static class Implicit00 extends Row {
		@Column(insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutMismatch01")
	static class Mismatch01 extends Row {
		@Column(name = "stamp_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = false, updatable = true)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch02")
	static class Mismatch02 extends Row {
		@Column(name = "stamp_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = true, updatable = false)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch03")
	static class Mismatch03 extends Row {
		@Column(name = "stamp_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = true, updatable = true)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch10")
	static class Mismatch10 extends Row {
		@Column(name = "stamp_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = false, updatable = false)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch12")
	static class Mismatch12 extends Row {
		@Column(name = "stamp_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = true, updatable = false)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch13")
	static class Mismatch13 extends Row {
		@Column(name = "stamp_time", insertable = false, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = true, updatable = true)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch20")
	static class Mismatch20 extends Row {
		@Column(name = "stamp_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = false, updatable = false)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch21")
	static class Mismatch21 extends Row {
		@Column(name = "stamp_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = false, updatable = true)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch23")
	static class Mismatch23 extends Row {
		@Column(name = "stamp_time", insertable = true, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = true, updatable = true)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch30")
	static class Mismatch30 extends Row {
		@Column(name = "stamp_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = false, updatable = false)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch31")
	static class Mismatch31 extends Row {
		@Column(name = "stamp_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = false, updatable = true)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutMismatch32")
	static class Mismatch32 extends Row {
		@Column(name = "stamp_time", insertable = true, updatable = true)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", insertable = true, updatable = false)
		OffsetDateTime stamp;
	}

	private static Field field(Class<?> type, String name) throws NoSuchFieldException {
		for ( var current = type; current != null; current = current.getSuperclass() ) {
			try {
				return current.getDeclaredField( name );
			}
			catch (NoSuchFieldException ignored) {
			}
		}
		throw new NoSuchFieldException( name );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void writableTuplesChangeBetweenNullAndValue() throws Exception {
		try ( var scope = new TemporalPreservationTestScope( Map.of(), Explicit11.class ) ) {
			var row = new Explicit11();
			row.id = 1;
			scope.factory.inTransaction( session -> session.persist( row ) );
			for ( boolean present : new boolean[] { true, false } ) {
				scope.factory.inTransaction( session -> {
					var found = session.find( Explicit11.class, 1 );
					found.stamp0 = present ? (OffsetDateTime) ORIGINAL[0] : null;
					found.stamp1 = present ? (OffsetTime) ORIGINAL[1] : null;
					found.stamp2 = present ? (ZonedDateTime) ORIGINAL[2] : null;
				} );
				scope.factory.inTransaction( session -> {
					var found = session.find( Explicit11.class, 1 );
					assertThat( found.stamp0 ).isEqualTo( present ? ORIGINAL[0] : null );
					assertThat( found.stamp1 ).isEqualTo( present ? ORIGINAL[1] : null );
					assertThat( found.stamp2 ).isEqualTo( present ? ORIGINAL[2] : null );
					session.doWork( connection -> {
						try ( var statement = connection.createStatement();
								var result = statement.executeQuery( "select stamp0_time,stamp0_zone,stamp1_time,stamp1_zone,stamp2_time,stamp2_zone from LayoutExplicit11 where id=1" ) ) {
							assertThat( result.next() ).isTrue();
							for ( int i = 1; i <= 6; i++ ) {
								assertThat( result.getObject( i ) != null ).isEqualTo( present );
							}
						}
					} );
				} );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void propertyAccessUsesMatchingFlags() {
		try ( var scope = new TemporalPreservationTestScope( Map.of(), PropertyLayout.class ) ) {
			var binding = scope.metadata.getEntityBinding( PropertyLayout.class.getName() );
			var value = binding.getProperty( "stamp" ).getValue();
			assertThat( value.getColumnInsertability() ).containsOnly( true );
			assertThat( value.getColumnUpdateability() ).containsOnly( false );
			var row = new PropertyLayout();
			row.id = 1;
			row.stamp = (ZonedDateTime) ORIGINAL[2];
			scope.factory.inTransaction( session -> session.persist( row ) );
			scope.sql.clear();
			scope.factory.inTransaction( session -> {
				var found = session.find( PropertyLayout.class, 1 );
				found.stamp = (ZonedDateTime) CHANGED[2];
				found.marker = "changed";
			} );
			assertThat( scope.sql.getSqlQueries() ).filteredOn( sql -> sql.startsWith( "update " ) )
					.singleElement().satisfies( sql -> assertThat( sql ).doesNotContain( "stamp_time", "stamp_zone" ) );
			scope.factory.inTransaction( session -> assertThat( session.find( PropertyLayout.class, 1 ).stamp ).isEqualTo( ORIGINAL[2] ) );
		}
	}

	@Entity(name = "LayoutProperty")
	@Access(AccessType.PROPERTY)
	static class PropertyLayout {
		int id;
		String marker;
		ZonedDateTime stamp;

		@Id
		public int getId() {
			return id;
		}
		public void setId(int value) {
			id = value;
		}
		public String getMarker() {
			return marker;
		}
		public void setMarker(String value) {
			marker = value;
		}
		@Column(name = "stamp_time", updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", updatable = false)
		public ZonedDateTime getStamp() {
			return stamp;
		}
		public void setStamp(ZonedDateTime value) {
			stamp = value;
		}
	}

	@MappedSuperclass
	static class InheritedMember extends Row {
		@Column(name = "stamp0_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetDateTime stamp0;
		@Column(name = "stamp1_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		OffsetTime stamp1;
		@Column(name = "stamp2_time", insertable = false, updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp2;
	}

	@Entity(name = "LayoutInheritedMember")
	static class InheritedMemberLayout extends InheritedMember {
	}

	static Stream<Class<?>> inheritedAndPropertyMismatches() {
		return Stream.of( InheritedMismatch.class, PropertyMismatch.class );
	}

	@ParameterizedTest
	@MethodSource("inheritedAndPropertyMismatches")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void inheritedAndPropertyAccessMismatchesAreRejected(Class<?> type) {
		assertThatThrownBy( () -> {
			try ( var ignored = new TemporalPreservationTestScope( Map.of(), type ) ) {
			}
		} ).isInstanceOf( MappingException.class )
				.hasMessageContaining( "stamp" )
				.hasMessageContaining( "matching insertability and updatability" );
	}

	@ParameterizedTest
	@MethodSource("mismatchedLayouts")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void legacyModeRetainsExplicitMismatchAcceptance(Class<? extends Row> type) {
		try ( var scope = new TemporalPreservationTestScope( Map.of( "hibernate.type.temporal_preservation", false ), type ) ) {
			assertThat( scope.factory.getSessionFactoryOptions().isTemporalPreservationEnabled() ).isFalse();
		}
	}

	@MappedSuperclass
	static class MismatchedMember extends Row {
		@Column(name = "stamp_time", updatable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone")
		ZonedDateTime stamp;
	}

	@Entity(name = "LayoutInheritedMismatch")
	static class InheritedMismatch extends MismatchedMember {
	}

	@Entity(name = "LayoutPropertyMismatch")
	@Access(AccessType.PROPERTY)
	static class PropertyMismatch {
		int id;
		OffsetTime stamp;
		@Id
		public int getId() {
			return id;
		}
		public void setId(int value) {
			id = value;
		}
		@Column(name = "stamp_time", insertable = false)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone")
		public OffsetTime getStamp() {
			return stamp;
		}
		public void setStamp(OffsetTime value) {
			stamp = value;
		}
	}

	@ParameterizedTest
	@MethodSource("matchingLayouts")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void legacyColumnMappingsRetainDeclaredFlags(Class<? extends Row> type) throws Exception {
		try ( var scope = new TemporalPreservationTestScope(
				Map.of(
						"hibernate.type.temporal_preservation", false,
						"hibernate.timezone.default_storage", "COLUMN"
				),
				type
		) ) {
			assertThat( scope.factory.getSessionFactoryOptions().isTemporalPreservationEnabled() ).isFalse();
			var binding = scope.metadata.getEntityBinding( type.getName() );
			for ( int i = 0; i < 3; i++ ) {
				var declaration = field( type, "stamp" + i ).getAnnotation( Column.class );
				var value = binding.getProperty( "stamp" + i ).getValue();
				assertThat( value.getColumnSpan() ).isEqualTo( 2 );
				assertThat( value.getColumnInsertability() ).containsOnly( declaration.insertable() );
				assertThat( value.getColumnUpdateability() ).containsOnly( declaration.updatable() );
			}
		}
	}

	static Stream<Class<?>> columnCharacteristics() {
		return Stream.of( NamedCharacteristics.class, UnnamedCharacteristics.class );
	}

	@ParameterizedTest
	@MethodSource("columnCharacteristics")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void implicitNamingRetainsColumnCharacteristicsWithoutMutatingDeclaration(Class<?> type) throws Exception {
		for ( boolean enabled : new boolean[] { true, false } ) {
			// Metadata-only characterization of annotation copying; no custom SQL type is qualified here.
			var settings = enabled
					? Map.<String, Object>of( "hibernate.hbm2ddl.auto", "none" )
					: Map.<String, Object>of(
							"hibernate.hbm2ddl.auto", "none",
							"hibernate.type.temporal_preservation", false,
							"hibernate.timezone.default_storage", "COLUMN"
					);
			try ( var scope = new TemporalPreservationTestScope( settings, type ) ) {
				var annotation = type.getDeclaredField( "stamp" ).getAnnotation( Column.class );
				var member = scope.models.getClassDetailsRegistry().resolveClassDetails( type.getName() )
						.getFields().stream().filter( field -> field.getName().equals( "stamp" ) ).findFirst().orElseThrow();
				var source = member.getDirectAnnotationUsage( Column.class );
				assertThat( source.name() ).isEqualTo( annotation.name() );
				assertThat( source.insertable() ).isFalse();
				assertThat( source.updatable() ).isFalse();
				var value = scope.metadata.getEntityBinding( type.getName() ).getProperty( "stamp" ).getValue();
				var column = value.getColumns().stream()
						.filter( candidate -> !candidate.getName().equals( "stamp_zone" ) ).findFirst().orElseThrow();
				assertThat( column.getName() ).isEqualTo( annotation.name().isEmpty() ? "stamp" : annotation.name() );
				assertThat( value.getColumnContainer().requireTable().getName() ).isEqualTo( "layout_characteristics" );
				assertThat( value.getColumnInsertability() ).containsOnly( false );
				assertThat( value.getColumnUpdateability() ).containsOnly( false );
				assertThat( column.isNullable() ).isFalse();
				assertThat( column.isUnique() ).isTrue();
				assertThat( column.getLength() ).isEqualTo( 77L );
				assertThat( column.getPrecision() ).isEqualTo( 12 );
				assertThat( column.getScale() ).isEqualTo( 3 );
				assertThat( column.getTemporalPrecision() ).isEqualTo( 6 );
				assertThat( column.getSqlType() ).isEqualTo( "timestamp(6) with time zone" );
				assertThat( column.getOptions() ).isEqualTo( "/* declared column options */" );
				assertThat( column.getComment() ).isEqualTo( "declared column comment" );
			}
		}
	}

	@Entity(name = "LayoutNamedCharacteristics")
	@SecondaryTable(name = "layout_characteristics")
	static class NamedCharacteristics {
		@Id
		int id;
		@Column(
				name = "named_stamp",
				table = "layout_characteristics",
				nullable = false,
				unique = true,
				insertable = false,
				updatable = false,
				length = 77,
				precision = 12,
				scale = 3,
				secondPrecision = 6,
				columnDefinition = "timestamp(6) with time zone",
				options = "/* declared column options */",
				comment = "declared column comment"
		)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", table = "layout_characteristics", insertable = false, updatable = false)
		OffsetDateTime stamp;
	}

	@Entity(name = "LayoutUnnamedCharacteristics")
	@SecondaryTable(name = "layout_characteristics")
	static class UnnamedCharacteristics {
		@Id
		int id;
		@Column(
				name = "",
				table = "layout_characteristics",
				nullable = false,
				unique = true,
				insertable = false,
				updatable = false,
				length = 77,
				precision = 12,
				scale = 3,
				secondPrecision = 6,
				columnDefinition = "timestamp(6) with time zone",
				options = "/* declared column options */",
				comment = "declared column comment"
		)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TimeZoneColumn(name = "stamp_zone", table = "layout_characteristics", insertable = false, updatable = false)
		OffsetDateTime stamp;
	}
}
