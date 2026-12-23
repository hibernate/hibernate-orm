package org.hibernate.orm.test.mapping;

import org.hibernate.boot.serial.RestoredMetadata;
import org.hibernate.boot.registry.StandardServiceRegistry;
import java.io.IOException;
import java.io.Serializable;
import java.time.ZoneOffset;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;

import org.hibernate.SessionFactory;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneAdjustment;
import org.hibernate.annotations.TimeZoneRepresentation;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Temporal archives retain resolved choices while each consumer owns its options and services.
///
/// @author Steve Ebersole
@BaseUnitTest
class TemporalPreservationArchiveTest {
	private static final OffsetDateTime OFFSET = OffsetDateTime.parse( "2024-06-10T12:34:56.123456+02:00" );
	private static final ZonedDateTime ZONED = OFFSET.toInstant().atZone( ZoneId.of( "Europe/Paris" ) );

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void roundTripTemporalPreservation() {
		final var bytes = archive( true );
		for ( int consumer = 0; consumer < 2; consumer++ ) {
			try ( var registry = consumer().applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
				final var settings = registry.requireService( ConfigurationService.class ).getSettings();
				final var before = new HashMap<>( settings );
				try ( var restored = restore( bytes, registry ).buildSessionFactory() ) {
					assertThat( restored.unwrap( SessionFactoryImplementor.class ).getSessionFactoryOptions().isTemporalPreservationEnabled() ).isTrue();
					assertThat( restored.unwrap( SessionFactoryImplementor.class ).getSessionFactoryOptions().isPreferJavaTimeJdbcTypesEnabled() ).isTrue();
					verifyIo( restored );
				}
				assertThat( settings.get( MappingSettings.TEMPORAL_PRESERVATION ) )
						.isEqualTo( before.get( MappingSettings.TEMPORAL_PRESERVATION ) );
				assertThat( settings.get( MappingSettings.JAVA_TIME_USE_DIRECT_JDBC ) )
						.isEqualTo( before.get( MappingSettings.JAVA_TIME_USE_DIRECT_JDBC ) );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void effectiveEquivalentPolicyOverrideIsAccepted() {
		final var bytes = archive( true );
		try ( var registry = consumer()
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "normalized" )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build();
				var factory = restore( bytes, registry ).buildSessionFactory() ) {
			verifyIo( factory );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void conflictingFlagsRequireRebuild() {
		final var bytes = archive( true );
		for ( var key : new String[] { MappingSettings.TEMPORAL_PRESERVATION, MappingSettings.JAVA_TIME_USE_DIRECT_JDBC } ) {
			try ( var registry = consumer().applySetting( key, false ).build() ) {
				assertThatThrownBy( () -> restore( bytes, registry ) )
						.hasStackTraceContaining( "rebuild the archive" ).hasStackTraceContaining( key );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void contradictoryLiveSettingsAreRejected() {
		try ( var registry = consumer()
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION, true )
				.applySetting( MappingSettings.JAVA_TIME_USE_DIRECT_JDBC, false ).build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Record.class ) )
					.hasStackTraceContaining( "explicitly disabled" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void materialPolicyOverrideRequiresRebuild() {
		final var bytes = new ByteArrayOutputStream();
		try ( var producer = consumer()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION, true )
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "normalized" ).build() ) {
			MetadataSerialization.serialize( MetadataBuildingTestHelper.buildMetadata( producer, PolicyRecord.class ) ).writeTo( bytes );
		}
		try ( var consumer = consumer().applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "value" ).build() ) {
			assertThatThrownBy( () -> restore( bytes.toByteArray(), consumer ) )
					.hasStackTraceContaining( "stamp" ).hasStackTraceContaining( "rebuild the archive" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void factoriesSharingRegistryKeepDistinctArchivedChoices() {
		final var enabled = archive( true );
		final var disabled = archive( false );
		try ( var registry = consumer().disableAutoClose().applySetting( "hibernate.hbm2ddl.auto", "none" ).build();
				var first = restore( enabled, registry ).buildSessionFactory();
				var second = restore( disabled, registry ).buildSessionFactory() ) {
			assertThat( first.unwrap( SessionFactoryImplementor.class ).getSessionFactoryOptions().isTemporalPreservationEnabled() ).isTrue();
			assertThat( second.unwrap( SessionFactoryImplementor.class ).getSessionFactoryOptions().isTemporalPreservationEnabled() ).isFalse();
			assertThat( second.unwrap( SessionFactoryImplementor.class ).getSessionFactoryOptions().isPreferJavaTimeJdbcTypesEnabled() ).isFalse();
			assertThat( first.unwrap( SessionFactoryImplementor.class ).getSessionFactoryOptions().isTemporalPreservationEnabled() ).isTrue();
			assertThat( registry.requireService( ConfigurationService.class ).getSettings() )
					.doesNotContainKeys( MappingSettings.TEMPORAL_PRESERVATION, MappingSettings.JAVA_TIME_USE_DIRECT_JDBC );
		}
	}

	@Test
	void legacyAndCurrentConverterArchivesCheckStoredPolicy() throws IOException {
		for ( var bytes : List.of( legacyArchive( "converter" ), policyArchive( ConvertedPolicyRecord.class ) ) ) {
			try ( var registry = consumer().applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "value" ).build() ) {
				assertThatThrownBy( () -> restore( bytes, registry ) )
						.hasStackTraceContaining( "stamp" ).hasStackTraceContaining( "rebuild the archive" );
			}
			verifyIndependentPolicyConsumers( bytes, ConvertedPolicyRecord.class, "normalized" );
		}
	}

	@Test
	void legacyAndCurrentCompanionArchivesUseTheMappedGetter() throws IOException {
		for ( var bytes : List.of( legacyArchive( "companion" ), policyArchive( CompanionPolicyRecord.class ) ) ) {
			// The mapped getter fixes NORMALIZED. Changing the global default is equivalent,
			// even though the old archive recorded the annotated, unmapped backing field.
			verifyIndependentPolicyConsumers( bytes, CompanionPolicyRecord.class, "value" );
		}
	}

	@Test
	void currentArchivesCheckGenericStorageAndComponentMapKeyPolicies() {
		for ( var type : new Class<?>[] { GenericTemporalText.class, MapPolicyRecord.class } ) {
			final var bytes = policyArchive( type );
			try ( var registry = consumer().applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "value" ).build() ) {
				assertThatThrownBy( () -> restore( bytes, registry ) )
						.hasStackTraceContaining( "stamp" ).hasStackTraceContaining( "rebuild the archive" );
			}
			verifyIndependentPolicyConsumers( bytes, type, "normalized" );
		}
	}

	@Test
	void disabledArchivesKeepDormantPolicyParsingRules() {
		try ( var registry = consumer().applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION, false )
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "invalid" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, PolicyRecord.class );
			assertThatThrownBy( () -> MetadataSerialization.serialize( metadata ) )
					.hasStackTraceContaining( "expected 'value' or 'normalized'" );
		}
		final var bytes = archive( false );
		try ( var registry = consumer().applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "invalid" ).build() ) {
			assertThatThrownBy( () -> restore( bytes, registry ) )
					.hasStackTraceContaining( "expected 'value' or 'normalized'" );
		}
	}

	private static byte[] legacyArchive(String name) throws IOException {
		// Genuine format-4 archives written by 1811c5400d2 with these nested models,
		// before any temporal implementation changes. Keep the payloads unchanged.
		try ( var input = TemporalPreservationArchiveTest.class.getResourceAsStream( "temporal/format4-" + name + ".bin" ) ) {
			assertThat( input ).isNotNull();
			return input.readAllBytes();
		}
	}

	private static byte[] policyArchive(Class<?> type) {
		try ( var registry = consumer().applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION, true )
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "normalized" )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
			final var metadata = type == GenericTemporalText.class
					? MetadataBuildingTestHelper.buildMetadata( registry, GenericTemporalRoot.class, GenericTemporalText.class )
					: MetadataBuildingTestHelper.buildMetadata( registry, type );
			try ( var original = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				policyIo( original, type );
				final var bytes = new ByteArrayOutputStream();
				MetadataSerialization.serialize( metadata ).writeTo( bytes );
				return bytes.toByteArray();
			}
		}
	}

	private static void verifyIndependentPolicyConsumers(byte[] bytes, Class<?> type, String policy) {
		for ( int consumer = 0; consumer < 2; consumer++ ) {
			try ( var registry = consumer().applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, policy )
					.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
				final var settings = registry.requireService( ConfigurationService.class ).getSettings();
				final var before = new HashMap<>( settings );
				try ( var factory = restore( bytes, registry ).buildSessionFactory() ) {
					policyIo( factory, type );
				}
				assertThat( settings ).isEqualTo( before );
			}
		}
	}

	private static void policyIo(SessionFactory factory, Class<?> type) {
		if ( type == ConvertedPolicyRecord.class ) {
			final var written = new ConvertedPolicyRecord();
			written.id = 1;
			written.stamp = OFFSET.toString();
			factory.inTransaction( session -> session.persist( written ) );
			factory.inTransaction( session -> {
				final var read = session.find( ConvertedPolicyRecord.class, 1 );
				assertThat( read.stamp ).isEqualTo( written.stamp );
				session.remove( read );
			} );
		}
		else if ( type == GenericTemporalText.class ) {
			final var written = new GenericTemporalText();
			written.id = 1;
			written.stamp = OFFSET.toString();
			factory.inTransaction( session -> session.persist( written ) );
			factory.inTransaction( session -> {
				final var read = session.find( GenericTemporalText.class, 1 );
				assertThat( read.stamp ).isEqualTo( written.stamp );
				session.remove( read );
			} );
		}
		else if ( type == MapPolicyRecord.class ) {
			final var written = new MapPolicyRecord();
			written.id = 1;
			final var key = new TemporalMapKey();
			key.stamp = ZONED;
			written.entries.put( key, "entry" );
			factory.inTransaction( session -> session.persist( written ) );
			factory.inTransaction( session -> {
				final var read = session.find( MapPolicyRecord.class, 1 );
				assertThat( read.entries ).containsEntry( key, "entry" );
				session.remove( read );
			} );
		}
		else {
			final var written = new CompanionPolicyRecord();
			written.setId( 1 );
			written.setStamp( ZONED );
			factory.inTransaction( session -> session.persist( written ) );
			factory.inTransaction( session -> {
				final var read = session.find( CompanionPolicyRecord.class, 1 );
				assertThat( read.getStamp() ).isEqualTo( written.getStamp() );
				session.remove( read );
			} );
		}
	}

	private static StandardServiceRegistryBuilder consumer() {
		final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
		builder.getSettings().remove( MappingSettings.TEMPORAL_PRESERVATION );
		builder.getSettings().remove( MappingSettings.JAVA_TIME_USE_DIRECT_JDBC );
		return builder;
	}

	private static RestoredMetadata restore(
			byte[] bytes,
			StandardServiceRegistry registry
	) {
		return MetadataSerialization.read( new ByteArrayInputStream( bytes ) ).restore( registry );
	}

	private static byte[] archive(boolean preservation) {
		try ( var registry = consumer()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION, preservation )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, Record.class );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				if ( preservation ) {
					verifyIo( factory );
				}
				final var bytes = new ByteArrayOutputStream();
				MetadataSerialization.serialize( metadata ).writeTo( bytes );
				return bytes.toByteArray();
			}
		}
	}

	private static void verifyIo(SessionFactory factory) {
		try ( var session = factory.openSession() ) {
			final var transaction = session.beginTransaction();
			final var record = new Record();
			record.id = 1;
			record.adjusted = OFFSET.withOffsetSameInstant( ZoneOffset.UTC );
			record.zoned = ZONED;
			session.persist( record );
			transaction.commit();
		}
		try ( var session = factory.openSession() ) {
			final var transaction = session.beginTransaction();
			final var record = session.find( Record.class, 1 );
			assertThat( record.adjusted ).isEqualTo( OFFSET );
			assertThat( record.zoned ).isEqualTo( ZONED );
			session.remove( record );
			transaction.commit();
		}
	}

	@Entity(name = "ArchiveTemporalRecord")
	static class Record {
		@Id
		Integer id;
		@Column(secondPrecision = 6)
		@TimeZoneAdjustment("+02:00")
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		OffsetDateTime adjusted;
		@Column(secondPrecision = 6)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.VALUE)
		ZonedDateTime zoned;
	}

	@Entity(name = "ArchiveTemporalPolicyRecord")
	static class PolicyRecord {
		@Id
		Integer id;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		OffsetDateTime stamp;
	}

	@Entity(name = "ArchiveGenericTemporalRoot")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	public abstract static class GenericTemporalRoot<T extends Serializable> {
		@Id
		Integer id;
		@Column(secondPrecision = 6)
		@Convert(converter = GenericToOffsetDateTime.class)
		T stamp;
	}

	@Entity(name = "ArchiveGenericTemporalText")
	public static class GenericTemporalText extends GenericTemporalRoot<String> {
	}

	public static class GenericToOffsetDateTime implements AttributeConverter<Serializable, OffsetDateTime> {
		@Override
		public OffsetDateTime convertToDatabaseColumn(Serializable value) {
			return value == null ? null : OffsetDateTime.parse( value.toString() );
		}

		@Override
		public Serializable convertToEntityAttribute(OffsetDateTime value) {
			return value == null ? null : value.toString();
		}
	}

	@Entity(name = "ArchiveMapTemporalPolicyRecord")
	public static class MapPolicyRecord {
		@Id
		Integer id;
		@ElementCollection
		Map<TemporalMapKey, String> entries = new HashMap<>();
	}

	@Embeddable
	public static class TemporalMapKey {
		@Column(secondPrecision = 6)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		ZonedDateTime stamp;

		@Override
		public boolean equals(Object object) {
			return object instanceof TemporalMapKey other && Objects.equals( stamp, other.stamp );
		}

		@Override
		public int hashCode() {
			return Objects.hashCode( stamp );
		}
	}

	@Entity(name = "ArchiveConvertedTemporalPolicyRecord")
	public static class ConvertedPolicyRecord {
		@Id
		Integer id;
		@Convert(converter = TextToOffsetDateTime.class)
		String stamp;
	}

	public static class TextToOffsetDateTime implements AttributeConverter<String, OffsetDateTime> {
		@Override
		public OffsetDateTime convertToDatabaseColumn(String value) {
			return value == null ? null : OffsetDateTime.parse( value );
		}

		@Override
		public String convertToEntityAttribute(OffsetDateTime value) {
			return value == null ? null : value.toString();
		}
	}

	@Entity(name = "ArchiveCompanionTemporalPolicyRecord")
	@Access(AccessType.PROPERTY)
	public static class CompanionPolicyRecord {
		private Integer id;
		@Deprecated
		private ZonedDateTime stamp;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		@Column(secondPrecision = 6)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.COLUMN)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		public ZonedDateTime getStamp() {
			return stamp;
		}

		public void setStamp(ZonedDateTime stamp) {
			this.stamp = stamp;
		}
	}
}
