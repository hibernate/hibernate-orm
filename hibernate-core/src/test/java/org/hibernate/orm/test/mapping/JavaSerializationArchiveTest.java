package org.hibernate.orm.test.mapping;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Serializable;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.SessionFactory;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.Audited;
import org.hibernate.boot.mapping.internal.PersistentValueSerialization;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Persistent serialization authority belongs to the archive consumer.
///
/// @author Steve Ebersole
@BaseUnitTest
class JavaSerializationArchiveTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void defaultAndExplicitDisallowRejectLiveMappings() {
		for ( var handling : new String[] { null, "disallow" } ) {
			final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
			if ( handling != null ) {
				builder.applySetting( MappingSettings.JAVA_SERIALIZATION, handling );
			}
			try ( var registry = builder.build() ) {
				assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Record.class ) )
						.hasStackTraceContaining( "Java serialization of persistent values is disallowed" );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void permissiveProducerCannotGrantConsumerAuthority() {
		for ( var producerPolicy : JavaSerializationHandling.values() ) {
			if ( producerPolicy == JavaSerializationHandling.DISALLOW ) {
				continue;
			}
			try ( var producer = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
					.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
					.applySetting( MappingSettings.JAVA_SERIALIZATION, producerPolicy )
					.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
				final var metadata = MetadataBuildingTestHelper.buildMetadata( producer, Record.class );
				try ( var original = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
					verifyIo( original );
					final var bytes = new ByteArrayOutputStream();
					MetadataSerialization.serialize( metadata ).writeTo( bytes );
					for ( var consumerPolicy : new String[] { null, "disallow", "sometimes" } ) {
						final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
						if ( consumerPolicy != null ) {
							builder.applySetting( MappingSettings.JAVA_SERIALIZATION, consumerPolicy );
						}
						try ( var consumer = builder.build() ) {
							assertThatThrownBy( () -> MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) ).restore( consumer ) )
									.hasStackTraceContaining( consumerPolicy != null && consumerPolicy.equals( "sometimes" )
											? "sometimes" : "Java serialization of persistent values is disallowed" );
						}
					}
					for ( var consumerPolicy : new String[] { "warn", "allow" } ) {
						try ( var consumer = ServiceRegistryUtil.serviceRegistryBuilder()
								.applySetting( MappingSettings.JAVA_SERIALIZATION, consumerPolicy )
								.applySetting( "hibernate.hbm2ddl.auto", "none" ).build();
								var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) )
										.restore( consumer ).buildSessionFactory() ) {
							verifyIo( restored );
						}
					}
				}
			}
		}
	}

	@Test
	void auditStorageIsReconstructedAndValidatedWithoutPermission() {
		final var bytes = new ByteArrayOutputStream();
		try ( var producer = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( producer, AuditedRecord.class );
			try ( var original = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				auditedIo( original, 1 );
				MetadataSerialization.serialize( metadata ).writeTo( bytes );
			}
		}
		for ( int consumer = 2; consumer <= 3; consumer++ ) {
			try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
					.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
				final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) ).restore( registry );
				assertThat( PersistentValueSerialization.analyze( (MetadataImplementor) restored.getMetadata() ) ).isEmpty();
				try ( var factory = restored.buildSessionFactory() ) {
					auditedIo( factory, consumer );
				}
			}
		}
	}

	private static void auditedIo(SessionFactory factory, int id) {
		factory.inTransaction( session -> {
			final var row = new AuditedRecord();
			row.id = id;
			row.text = "audit";
			session.persist( row );
		} );
		factory.inTransaction( session -> {
			final var row = session.find( AuditedRecord.class, id );
			assertThat( row.text ).isEqualTo( "audit" );
			session.remove( row );
		} );
	}

	@Entity(name = "PolicyAuditedRecord")
	@Audited
	static class AuditedRecord {
		@Id
		Integer id;
		String text;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void metadataArchivingDoesNotRequirePersistentSerializationPermission() {
		try ( var producer = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true ).build();
				var consumer = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var bytes = new ByteArrayOutputStream();
			MetadataSerialization.serialize( MetadataBuildingTestHelper.buildMetadata( producer, Neutral.class ) ).writeTo( bytes );
			assertThat( MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) ).restore( consumer )
					.getMetadata().getEntityBinding( Neutral.class.getName() ) ).isNotNull();
		}
	}

	private static void verifyIo(SessionFactory factory) {
		try ( var session = factory.openSession() ) {
			final var transaction = session.beginTransaction();
			final var record = new Record();
			record.id = 1;
			record.payload = new Payload( "payload" );
			record.converted = "converted";
			record.array = new Payload[] { new Payload( "array" ) };
			session.persist( record );
			transaction.commit();
		}
		try ( var session = factory.openSession() ) {
			final var transaction = session.beginTransaction();
			final var record = session.find( Record.class, 1 );
			assertThat( record.payload.text() ).isEqualTo( "payload" );
			assertThat( record.converted ).isEqualTo( "converted" );
			assertThat( record.array ).containsExactly( new Payload( "array" ) );
			session.remove( record );
			transaction.commit();
		}
	}

	@Entity(name = "ArchiveSerializedRecord")
	static class Record {
		@Id
		Integer id;
		Payload payload;
		@Convert(converter = PayloadConverter.class)
		String converted;
		@JdbcTypeCode(SqlTypes.VARBINARY)
		@Column(name = "payload_array", length = 2048)
		Payload[] array;
	}

	@Entity(name = "ArchiveUnserializedRecord")
	static class Neutral {
		@Id
		Integer id;
	}

	public record Payload(String text) implements Serializable {
	}

	public static class PayloadConverter implements AttributeConverter<String, Payload> {
		@Override
		public Payload convertToDatabaseColumn(String value) {
			return value == null ? null : new Payload( value );
		}

		@Override
		public String convertToEntityAttribute(Payload value) {
			return value == null ? null : value.text();
		}
	}
}
