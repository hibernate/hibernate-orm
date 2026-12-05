package org.hibernate.orm.test.type.temporal.preservation;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.MappingException;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneAdjustment;
import org.hibernate.annotations.TimeZoneRepresentation;
import org.hibernate.annotations.TimeZoneStorage;
import org.hibernate.annotations.TimeZoneStorageType;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.type.spi.TemporalPreservation;
import org.hibernate.mapping.BasicValue;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.hibernate.type.descriptor.jdbc.LocalDateTimeJdbcType;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Attribute conversion is assessed using its resolved relational pair and factory.
///
/// @author Steve Ebersole
@RequiresDialect(H2Dialect.class)
class TemporalPreservationConverterTests {
	private static final AtomicInteger WRITES = new AtomicInteger();
	private static final AtomicInteger READS = new AtomicInteger();

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void explicitAndAutoConvertersUseRelationalPairs() {
		try ( var scope = new TemporalPreservationTestScope( Map.of(), Converted.class, Auto.class, Text.class, AutoOffset.class, OffsetTextConverter.class ) ) {
			pair( scope, Converted.class, "text", OffsetDateTime.class, String.class, true );
			pair( scope, Converted.class, "identity", LocalDateTime.class, LocalDateTime.class, true );
			pair( scope, Converted.class, "different", LocalDate.class, LocalDateTime.class, true );
			pair( scope, Auto.class, "stamp", String.class, LocalDateTime.class, true );
			pair( scope, AutoOffset.class, "stamp", OffsetDateTime.class, String.class, true );
			assertThat( value( scope, Converted.class, "identity" ).resolve().getJdbcType() )
					.isExactlyInstanceOf( LocalDateTimeJdbcType.class );
			WRITES.set( 0 );
			READS.set( 0 );
			var row = new Converted();
			row.id = 1;
			row.text = OffsetDateTime.parse( "2026-07-01T12:00+05:30" );
			row.identity = LocalDateTime.of( 2026, 7, 1, 12, 0 );
			row.different = LocalDate.of( 2026, 7, 1 );
			var auto = new Auto();
			auto.id = 2;
			auto.stamp = "2026-07-01T13:00";
			var autoOffset = new AutoOffset();
			autoOffset.id = 3;
			autoOffset.stamp = row.text;
			scope.factory.inTransaction( session -> {
				session.persist( row );
				session.persist( auto );
				session.persist( autoOffset );
			} );
			assertThat( WRITES.get() ).isGreaterThanOrEqualTo( 5 );
			scope.sql.clear();
			scope.factory.inTransaction( session -> {
				var loaded = session.find( Converted.class, 1 );
				assertThat( loaded.text ).isEqualTo( row.text );
				assertThat( loaded.identity ).isEqualTo( row.identity );
				assertThat( loaded.different ).isEqualTo( row.different );
				assertThat( session.find( Auto.class, 2 ).stamp ).isEqualTo( auto.stamp );
				assertThat( session.find( AutoOffset.class, 3 ).stamp ).isEqualTo( autoOffset.stamp );
			} );
			assertThat( READS.get() ).isGreaterThanOrEqualTo( 5 );
			assertThat( scope.sql.getSqlQueries() ).filteredOn( sql -> sql.startsWith( "select " ) ).hasSize( 3 );
		}
	}

	static Stream<Class<?>> temporalRelationalMappings() {
		return Stream.of( IdentityOnly.class, DifferentOnly.class, ExplicitText.class );
	}

	@ParameterizedTest
	@MethodSource("temporalRelationalMappings")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void unassessedAndLosingRelationalPairsAreRejected(Class<?> type) {
		for ( var dialect : new Class<?>[] { UnassessedDialect.class, LosingDialect.class } ) {
			assertThatThrownBy( () -> {
				try ( var ignored = new TemporalPreservationTestScope( Map.of( "hibernate.dialect", dialect ), type ) ) {
				}
			} ).isInstanceOf( MappingException.class ).hasMessageContaining( "stamp" ).hasMessageContaining( "LocalDateTime" );
			try ( var scope = new TemporalPreservationTestScope(
					Map.of( "hibernate.dialect", dialect, "hibernate.type.temporal_preservation", false ), type ) ) {
				assertThat( value( scope, type, "stamp" ).resolve().getRelationalJavaType().getJavaTypeClass() )
						.isEqualTo( LocalDateTime.class );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void disabledAndAbsentConvertersUseTheirActualTypes() {
		try ( var scope = new TemporalPreservationTestScope( Map.of(), Disabled.class, Auto.class, Text.class ) ) {
			pair( scope, Disabled.class, "stamp", String.class, String.class, false );
			pair( scope, Auto.class, "stamp", String.class, LocalDateTime.class, true );
		}
		try ( var scope = new TemporalPreservationTestScope( Map.of(), Auto.class, Unconverted.class ) ) {
			pair( scope, Auto.class, "stamp", String.class, String.class, false );
			pair( scope, Unconverted.class, "stamp", LocalDateTime.class, LocalDateTime.class, false );
		}
		assertThatThrownBy( () -> {
			try ( var ignored = new TemporalPreservationTestScope( Map.of( "hibernate.dialect", UnassessedDialect.class ), Unconverted.class ) ) {
			}
		} ).isInstanceOf( MappingException.class ).hasMessageContaining( "stamp" );
		try ( var scope = new TemporalPreservationTestScope( Map.of( "hibernate.dialect", UnassessedDialect.class ), Disabled.class, Text.class ) ) {
			pair( scope, Disabled.class, "stamp", String.class, String.class, false );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void requiredPartsFollowTheTemporalRelationalValue() {
		// H2 retains an OffsetDateTime offset; a ZonedDateTime region needs more than its inline carrier.
		try ( var scope = new TemporalPreservationTestScope( Map.of(), OffsetText.class, NormalizedZone.class ) ) {
			pair( scope, OffsetText.class, "stamp", String.class, OffsetDateTime.class, true );
			pair( scope, NormalizedZone.class, "stamp", LocalDateTime.class, ZonedDateTime.class, true );
			var row = new OffsetText();
			row.id = 1;
			row.stamp = "2026-07-01T12:00+05:30";
			var normalized = new NormalizedZone();
			normalized.id = 2;
			normalized.stamp = LocalDateTime.of( 2026, 7, 1, 12, 0 );
			scope.factory.inTransaction( session -> {
				session.persist( row );
				session.persist( normalized );
			} );
			scope.factory.inTransaction( session -> {
				assertThat( session.find( OffsetText.class, 1 ).stamp ).isEqualTo( row.stamp );
				assertThat( session.find( NormalizedZone.class, 2 ).stamp ).isEqualTo( normalized.stamp );
			} );
		}
		assertThatThrownBy( () -> {
			try ( var ignored = new TemporalPreservationTestScope( Map.of(), ValueZone.class ) ) {
			}
		} ).isInstanceOf( MappingException.class ).hasMessageContaining( "ZONE_ID" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void conversionsDoNotBypassDeclarationEligibility() {
		for ( var type : new Class<?>[] { Legacy.class, InapplicablePolicy.class, InapplicableRepresentation.class, InapplicableAdjustment.class } ) {
			assertThatThrownBy( () -> {
				try ( var ignored = new TemporalPreservationTestScope( Map.of(), type ) ) {
				}
			} ).isInstanceOf( MappingException.class ).hasMessageContaining( "stamp" );
			try ( var ignored = new TemporalPreservationTestScope( Map.of( "hibernate.type.temporal_preservation", false ), type ) ) {
			}
		}
		try ( var scope = new TemporalPreservationTestScope( Map.of(), DefaultAdjustment.class ) ) {
			pair( scope, DefaultAdjustment.class, "stamp", String.class, OffsetDateTime.class, true );
			assertThat( value( scope, DefaultAdjustment.class, "stamp" ).resolve().getValueConverter() )
					.isInstanceOf( JpaAttributeConverter.class );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void converterRegistrationIsFactoryLocal() {
		for ( boolean firstConverted : new boolean[] { true, false } ) {
			var settings = Map.of( "hibernate.hbm2ddl.auto", "none" );
			try ( var first = new TemporalPreservationTestScope( settings, firstConverted ? new Class<?>[] { Auto.class, Text.class } : new Class<?>[] { Auto.class } );
					var second = new TemporalPreservationTestScope( settings, firstConverted ? new Class<?>[] { Auto.class } : new Class<?>[] { Auto.class, Text.class } ) ) {
				pair( first, Auto.class, "stamp", String.class, firstConverted ? LocalDateTime.class : String.class, firstConverted );
				pair( second, Auto.class, "stamp", String.class, firstConverted ? String.class : LocalDateTime.class, !firstConverted );
			}
		}
	}

	private static BasicValue value(TemporalPreservationTestScope scope, Class<?> type, String member) {
		return (BasicValue) scope.metadata.getEntityBinding( type.getName() ).getProperty( member ).getValue();
	}

	private static void pair(TemporalPreservationTestScope scope, Class<?> type, String member, Class<?> domain, Class<?> relational, boolean converted) {
		var resolution = value( scope, type, member ).resolve();
		assertThat( resolution.getDomainJavaType().getJavaTypeClass() ).isEqualTo( domain );
		assertThat( resolution.getRelationalJavaType().getJavaTypeClass() ).isEqualTo( relational );
		assertThat( resolution.getValueConverter() != null ).isEqualTo( converted );
	}

	@Entity(name = "ConvertedPairs")
	static class Converted {
		@Id
		int id;
		@Convert(converter = OffsetTextConverter.class)
		OffsetDateTime text;
		@Convert(converter = Identity.class)
		LocalDateTime identity;
		@Convert(converter = Different.class)
		LocalDate different;
	}

	@Entity(name = "AutoOffsetPair")
	static class AutoOffset {
		@Id
		int id;
		OffsetDateTime stamp;
	}

	@Entity(name = "AutoPair")
	static class Auto {
		@Id
		int id;
		String stamp;
	}

	@Entity(name = "DisabledPair")
	static class Disabled {
		@Id
		int id;
		@Convert(disableConversion = true)
		String stamp;
	}

	@Entity(name = "UnconvertedPair")
	static class Unconverted {
		@Id
		int id;
		LocalDateTime stamp;
	}

	@Entity(name = "IdentityPair")
	static class IdentityOnly {
		@Id
		int id;
		@Convert(converter = Identity.class)
		LocalDateTime stamp;
	}

	@Entity(name = "DifferentPair")
	static class DifferentOnly {
		@Id
		int id;
		@Convert(converter = Different.class)
		LocalDate stamp;
	}

	@Entity(name = "TextPair")
	static class ExplicitText {
		@Id
		int id;
		@Convert(converter = Text.class)
		String stamp;
	}

	@Entity(name = "OffsetTextPair")
	static class OffsetText {
		@Id
		int id;
		@Convert(converter = ParsedOffset.class)
		String stamp;
	}

	@Entity(name = "ValueZonePair")
	static class ValueZone {
		@Id
		int id;
		@Convert(converter = ToZone.class)
		LocalDateTime stamp;
	}

	@Entity(name = "NormalizedZonePair")
	static class NormalizedZone {
		@Id
		int id;
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		@Convert(converter = ToZone.class)
		LocalDateTime stamp;
	}

	@Entity(name = "LegacyPair")
	static class Legacy {
		@Id
		int id;
		@TimeZoneStorage(TimeZoneStorageType.NATIVE)
		@Convert(converter = ParsedOffset.class)
		String stamp;
	}

	@Entity(name = "InapplicablePolicyPair")
	static class InapplicablePolicy {
		@Id
		int id;
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		@Convert(converter = OffsetTextConverter.class)
		OffsetDateTime stamp;
	}

	@Entity(name = "InapplicableRepresentationPair")
	static class InapplicableRepresentation {
		@Id
		int id;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@Convert(converter = OffsetTextConverter.class)
		OffsetDateTime stamp;
	}

	@Entity(name = "InapplicableAdjustmentPair")
	static class InapplicableAdjustment {
		@Id
		int id;
		@TimeZoneAdjustment("UTC")
		@Convert(converter = ParsedOffset.class)
		String stamp;
	}

	@Entity(name = "DefaultAdjustmentPair")
	@TimeZoneAdjustment("UTC")
	static class DefaultAdjustment {
		@Id
		int id;
		@Convert(converter = ParsedOffset.class)
		String stamp;
	}

	@Converter(autoApply = true)
	public static class Text implements AttributeConverter<String, LocalDateTime> {
		@Override
		public LocalDateTime convertToDatabaseColumn(String value) {
			WRITES.incrementAndGet();
			return value == null ? null : LocalDateTime.parse( value );
		}

		@Override
		public String convertToEntityAttribute(LocalDateTime value) {
			READS.incrementAndGet();
			return value == null ? null : value.toString();
		}
	}

	public static class Identity implements AttributeConverter<LocalDateTime, LocalDateTime> {
		@Override
		public LocalDateTime convertToDatabaseColumn(LocalDateTime value) {
			WRITES.incrementAndGet();
			return value;
		}

		@Override
		public LocalDateTime convertToEntityAttribute(LocalDateTime value) {
			READS.incrementAndGet();
			return value;
		}
	}

	public static class Different implements AttributeConverter<LocalDate, LocalDateTime> {
		@Override
		public LocalDateTime convertToDatabaseColumn(LocalDate value) {
			WRITES.incrementAndGet();
			return value == null ? null : value.atTime( 12, 0 );
		}

		@Override
		public LocalDate convertToEntityAttribute(LocalDateTime value) {
			READS.incrementAndGet();
			return value == null ? null : value.toLocalDate();
		}
	}
	@Converter(autoApply = true)
	public static class OffsetTextConverter implements AttributeConverter<OffsetDateTime, String> {
		@Override
		public String convertToDatabaseColumn(OffsetDateTime value) {
			WRITES.incrementAndGet();
			return value == null ? null : value.toString();
		}

		@Override
		public OffsetDateTime convertToEntityAttribute(String value) {
			READS.incrementAndGet();
			return value == null ? null : OffsetDateTime.parse( value );
		}
	}

	public static class ParsedOffset implements AttributeConverter<String, OffsetDateTime> {
		@Override
		public OffsetDateTime convertToDatabaseColumn(String value) {
			return value == null ? null : OffsetDateTime.parse( value );
		}

		@Override
		public String convertToEntityAttribute(OffsetDateTime value) {
			return value == null ? null : value.toString();
		}
	}

	public static class ToZone implements AttributeConverter<LocalDateTime, ZonedDateTime> {
		@Override
		public ZonedDateTime convertToDatabaseColumn(LocalDateTime value) {
			return value == null ? null : value.atZone( ZoneId.of( "Europe/Paris" ) );
		}

		@Override
		public LocalDateTime convertToEntityAttribute(ZonedDateTime value) {
			return value == null ? null : value.withZoneSameInstant( ZoneId.of( "Europe/Paris" ) ).toLocalDateTime();
		}
	}

	public static class UnassessedDialect extends H2Dialect {
		@Override
		public TemporalPreservation getTemporalPreservation(JavaType<?> javaType, JdbcType jdbcType) {
			return TemporalPreservation.unknown();
		}
	}

	public static class LosingDialect extends H2Dialect {
		@Override
		public TemporalPreservation getTemporalPreservation(JavaType<?> javaType, JdbcType jdbcType) {
			return new TemporalPreservation( TemporalPreservation.Level.UNSUPPORTED, TemporalPreservation.Level.UNSUPPORTED, TemporalPreservation.Level.UNSUPPORTED, TemporalPreservation.Level.UNSUPPORTED, TemporalPreservation.Level.UNSUPPORTED, null, null, null );
		}
	}
}
