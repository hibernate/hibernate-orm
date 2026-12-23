package org.hibernate.orm.test.mapping;

import org.hibernate.boot.serial.RestoredMetadata;
import org.hibernate.boot.registry.StandardServiceRegistry;
import java.time.ZoneOffset;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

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
}
