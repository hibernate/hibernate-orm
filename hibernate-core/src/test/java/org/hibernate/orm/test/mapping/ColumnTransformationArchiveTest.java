package org.hibernate.orm.test.mapping;

import org.hibernate.sql.Template;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Version;

import org.hibernate.SessionFactory;
import org.hibernate.action.queue.internal.GraphBasedActionQueue;
import org.hibernate.engine.spi.ActionQueueLegacy;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.ListIndexBase;
import org.hibernate.annotations.SecondaryRow;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.mapping.BasicValue;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Runtime transformations survive archives without retaining producer factories or types.
///
/// @author Steve Ebersole
@BaseUnitTest
class ColumnTransformationArchiveTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void roundTripColumnTransformations() {
		try ( var producer = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( producer, DerivedReference.class, Reference.class, Record.class );
			final var word = (BasicValue) metadata.getEntityBinding( Record.class.getName() ).getProperty( "word" ).getValue();
			((org.hibernate.mapping.Column) word.getColumn()).setValueTransformer(
					new SqlColumnTransformer( "word", "upper(" + Template.TEMPLATE + ".word)", "lower(?)" )
			);
			try ( var original = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				verifyIo( original );
				final var bytes = new ByteArrayOutputStream();
				MetadataSerialization.serialize( metadata ).writeTo( bytes );
				for ( int consumer = 0; consumer < 2; consumer++ ) {
					try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
							.applySetting( "hibernate.hbm2ddl.auto", "none" ).build() ) {
						final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) ).restore( registry );
						assertThat( restored.getMetadata().getEntityBinding( Record.class.getName() ).getTable().getColumns() )
								.extracting( org.hibernate.mapping.Column::getPhysicalName ).doesNotContainNull();
						try ( var factory = restored.buildSessionFactory() ) {
							verifyIo( factory );
						}
					}
				}
				verifyIo( original );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void unknownStatefulFactoryIsRejectedAtCapture() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, Record.class );
			final var value = (BasicValue) metadata.getEntityBinding( Record.class.getName() ).getProperty( "word" ).getValue();
			final var state = new StringBuilder( "upper(?)" );
			((org.hibernate.mapping.Column) value.getColumn()).setValueTransformerFactory(
					factory -> new SqlColumnTransformer( null, state.toString() )
			);
			assertThatThrownBy( () -> MetadataSerialization.serialize( metadata ) )
					.hasStackTraceContaining( "word" ).hasStackTraceContaining( "unsupported stateful type" );
		}
	}

	private static void verifyIo(SessionFactory factory) {
		try ( var session = factory.openSession() ) {
			final var expectedQueue = "legacy".equals( System.getProperty( FlushSettings.FLUSH_QUEUE_TYPE ) )
					? ActionQueueLegacy.class : GraphBasedActionQueue.class;
			assertThat( session.unwrap( SessionImplementor.class ).getActionQueue() ).isInstanceOf( expectedQueue );
			final var transaction = session.beginTransaction();
			final var record = new Record();
			record.id = 1;
			record.word = "Mixed";
			record.positive.addAll( List.of( "first", "second" ) );
			record.negative.addAll( List.of( "left", "right" ) );
			session.persist( record );
			final var reference = new Reference();
			reference.id = 2;
			reference.record = record;
			session.persist( reference );
			final var derived = new DerivedReference();
			derived.record = record;
			session.persist( derived );
			transaction.commit();
		}
		try ( var session = factory.openSession() ) {
			final var transaction = session.beginTransaction();
			final var record = session.find( Record.class, 1 );
			assertThat( record.word ).isEqualTo( "MIXED" );
			assertThat( record.positive ).containsExactly( "first", "second" );
			assertThat( record.negative ).containsExactly( "left", "right" );
			assertThat( session.find( Reference.class, 2 ).record.id ).isEqualTo( 1 );
			assertThat( session.find( DerivedReference.class, 1 ).record.id ).isEqualTo( 1 );
			assertThat( session.createNativeQuery( "select id from ArchiveTransformRecord", Integer.class ).getSingleResult() ).isEqualTo( 11 );
			assertThat( session.createNativeQuery( "select min(positive_position) from ArchiveTransformRecord_positive", Integer.class ).getSingleResult() ).isEqualTo( 3 );
			assertThat( session.createNativeQuery( "select min(negative_position) from ArchiveTransformRecord_negative", Integer.class ).getSingleResult() ).isEqualTo( -2 );
			record.word = "Changed";
			record.detail = "secondary";
			transaction.commit();
		}
		try ( var session = factory.openSession() ) {
			final var transaction = session.beginTransaction();
			final var record = session.find( Record.class, 1 );
			assertThat( record.word ).isEqualTo( "CHANGED" );
			assertThat( record.detail ).isEqualTo( "secondary" );
			assertThat( record.revision ).isEqualTo( 1 );
			assertThat( session.createNativeQuery( "select revision from ArchiveTransformRecord", Integer.class ).getSingleResult() ).isEqualTo( 21 );
			session.remove( session.find( DerivedReference.class, 1 ) );
			session.remove( session.find( Reference.class, 2 ) );
			session.remove( record );
			transaction.commit();
		}
	}

	@Entity(name = "ArchiveTransformRecord")
	@SecondaryTable(name = "archive_transform_detail")
	@SecondaryRow(table = "archive_transform_detail", optional = true)
	static class Record {
		@Id
		@ColumnTransformer(read = "id - 10", write = "? + 10")
		Integer id;
		@Version
		@ColumnTransformer(read = "revision - 20", write = "? + 20")
		int revision;
		String word;
		@Column(table = "archive_transform_detail")
		String detail;
		@ElementCollection
		@OrderColumn(name = "positive_position")
		@ListIndexBase(3)
		List<String> positive = new ArrayList<>();
		@ElementCollection
		@OrderColumn(name = "negative_position")
		@ListIndexBase(-2)
		List<String> negative = new ArrayList<>();
	}

	@Entity(name = "ArchiveTransformReference")
	static class Reference {
		@Id
		Integer id;
		@ManyToOne
		@JoinColumn(name = "record_fk")
		Record record;
	}

	@Entity(name = "ArchiveTransformDerived")
	static class DerivedReference {
		@Id
		Integer id;
		@MapsId
		@OneToOne
		@JoinColumn(name = "owner_id")
		Record record;
	}
}
