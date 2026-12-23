package org.hibernate.orm.test.type.temporal.preservation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.sql.Connection;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Mutability;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneRepresentation;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;
import org.hibernate.mapping.BasicValue;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.type.descriptor.converter.internal.TimeZoneAdjustmentConverter;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/// Database-free adjustment, explicit-payload and serialization contracts.
///
/// @author Steve Ebersole
@BaseUnitTest
class TemporalPreservationAdjustmentPlanTests {
	static final ZoneId NEW_YORK = ZoneId.of( "America/New_York" );
	private static final ThreadLocal<Consumer<SharedSessionContract>> SESSION_CHECK = new ThreadLocal<>();

	static List<Object> inputs() {
		var paris = ZonedDateTime.parse( "2026-11-01T06:30:00+01:00[Europe/Paris]" );
		return List.of( paris, paris.toOffsetDateTime(), paris.toOffsetDateTime().toOffsetTime() );
	}

	@SuppressWarnings("unchecked")
	static TimeZoneAdjustmentConverter<Object> converter(Object input) {
		return (TimeZoneAdjustmentConverter<Object>) TimeZoneAdjustmentConverter.forClass(
				input.getClass(),
				input instanceof OffsetTime ? ZoneOffset.ofHours( 2 ) : NEW_YORK,
				false,
				"test.value"
		);
	}

	static void adjusted(Object actual, Object original) {
		if ( original instanceof ZonedDateTime value ) {
			assertThat( actual ).isEqualTo( value.withZoneSameInstant( NEW_YORK ) );
		}
		else if ( original instanceof OffsetDateTime value ) {
			assertThat( actual ).isEqualTo( value.atZoneSameInstant( NEW_YORK ).toOffsetDateTime() );
		}
		else {
			assertThat( actual ).isEqualTo( ((OffsetTime) original).withOffsetSameInstant( ZoneOffset.ofHours( 2 ) ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void defaultPlansAdjustAllTypesBeforeAndAfterSerialization() throws Exception {
		for ( var input : inputs() ) {
			var plan = converter( input ).getMutabilityPlan();
			for ( var candidate : List.of( plan, roundTrip( plan ) ) ) {
				assertThat( candidate.isMutable() ).isFalse();
				assertThat( candidate.deepCopy( input ) ).isSameAs( input );
				assertThat( candidate.disassemble( input, null ) ).isSameAs( input );
				adjusted( candidate.assemble( (Serializable) input, null ), input );
				assertThat( candidate.deepCopy( null ) ).isNull();
				assertThat( candidate.disassemble( null, null ) ).isNull();
				assertThat( candidate.assemble( null, null ) ).isNull();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void explicitPlansKeepDelegationAndPayloadWhileAdjustingReads() throws Exception {
		var session = mock( SharedSessionContract.class );
		try {
			SESSION_CHECK.set( actual -> assertThat( actual ).isSameAs( session ) );
			for ( var input : inputs() ) {
				for ( boolean mutable : new boolean[] { false, true } ) {
					var delegate = new PayloadPlan( mutable );
					var plan = converter( input ).getMutabilityPlan( delegate );
					assertThat( plan.isMutable() ).isEqualTo( mutable );
					assertThat( plan.deepCopy( input ) ).isSameAs( input );
					var payload = plan.disassemble( input, session );
					assertThat( payload ).isInstanceOf( Payload.class );
					adjusted( plan.assemble( payload, session ), input );
					assertThat( delegate.copies ).isEqualTo( 1 );
					assertThat( delegate.writes ).isEqualTo( 1 );
					assertThat( delegate.reads ).isEqualTo( 1 );
					assertThat( plan.assemble( plan.disassemble( null, session ), session ) ).isNull();
					assertThat( plan.deepCopy( null ) ).isNull();
					var restored = roundTrip( plan );
					assertThat( restored.isMutable() ).isEqualTo( mutable );
					adjusted( restored.assemble( restored.disassemble( input, session ), session ), input );
					assertThat( restored.assemble( restored.disassemble( null, session ), session ) ).isNull();
					var failure = new IllegalStateException( "delegate failure" );
					delegate.failure = failure;
					assertThatThrownBy( () -> plan.deepCopy( input ) ).isSameAs( failure );
					assertThatThrownBy( () -> plan.disassemble( input, session ) ).isSameAs( failure );
					assertThatThrownBy( () -> plan.assemble( payload, session ) ).isSameAs( failure );
				}
			}
		}
		finally {
			SESSION_CHECK.remove();
		}
		var connections = new RefusingConnections();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( "hibernate.type.temporal_preservation", true )
				.applySetting( "hibernate.boot.allow_jdbc_metadata_access", false )
				.applySetting( "hibernate.dialect", H2Dialect.class.getName() )
				.applySetting( "hibernate.connection.provider_class", connections ).build() ) {
			var metadata = MetadataBuildingHelper.buildMetadata( registry, new MappingSources().addManagedClass( Neutral.class ) );
			for ( var name : new String[] { "plain", "converted" } ) {
				var value = (BasicValue) metadata.getEntityBinding( Neutral.class.getName() ).getProperty( name ).getValue();
				var plan = value.resolve().getMutabilityPlan();
				assertThat( plan ).isExactlyInstanceOf( PayloadPlan.class );
				neutralRoundTrip( plan, inputs().get( 0 ) );
			}
		}
		assertThat( connections.calls ).isZero();
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static void neutralRoundTrip(MutabilityPlan plan, Object input) {
		assertThat( plan.assemble( plan.disassemble( input, null ), null ) ).isEqualTo( input );
	}

	@SuppressWarnings("unchecked")
	private static <T> T roundTrip(T object) throws Exception {
		var bytes = new ByteArrayOutputStream();
		try ( var output = new ObjectOutputStream( bytes ) ) {
			output.writeObject( object );
		}
		try ( var input = new ObjectInputStream( new ByteArrayInputStream( bytes.toByteArray() ) ) ) {
			return (T) input.readObject();
		}
	}

	record Payload(String kind, String text) implements Serializable {
	}

	public static class PayloadPlan implements MutabilityPlan<Object> {
		private final boolean mutable;
		int copies;
		int writes;
		int reads;
		RuntimeException failure;

		public PayloadPlan() {
			this( false );
		}

		PayloadPlan(boolean mutable) {
			this.mutable = mutable;
		}

		@Override
		public boolean isMutable() {
			return mutable;
		}

		@Override
		public Object deepCopy(Object value) {
			copies++;
			fail();
			return value;
		}

		@Override
		public Serializable disassemble(Object value, SharedSessionContract session) {
			writes++;
			observe( session );
			fail();
			return value == null ? new Payload( "null", "" ) : new Payload( value.getClass().getSimpleName(), value.toString() );
		}

		@Override
		public Object assemble(Serializable cached, SharedSessionContract session) {
			reads++;
			observe( session );
			fail();
			if ( cached == null ) {
				return null;
			}
			var payload = (Payload) cached;
			return switch (payload.kind) {
				case "ZonedDateTime" -> ZonedDateTime.parse( payload.text );
				case "OffsetDateTime" -> OffsetDateTime.parse( payload.text );
				case "OffsetTime" -> OffsetTime.parse( payload.text );
				case "null" -> null;
				default -> throw new IllegalArgumentException( payload.kind );
			};
		}

		private void fail() {
			if ( failure != null ) {
				throw failure;
			}
		}

		private static void observe(SharedSessionContract session) {
			var observer = SESSION_CHECK.get();
			if ( observer != null ) {
				observer.accept( session );
			}
		}
	}

	@Entity(name = "PcNeutralPlan")
	static class Neutral {
		@Id int id;
		@Mutability(PayloadPlan.class)
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		ZonedDateTime plain;
		@Mutability(PayloadPlan.class)
		@Convert(converter = StringConverter.class)
		ZonedDateTime converted;
	}

	public static class StringConverter implements AttributeConverter<ZonedDateTime, String> {
		@Override
		public String convertToDatabaseColumn(ZonedDateTime value) {
			return value == null ? null : value.toString();
		}

		@Override
		public ZonedDateTime convertToEntityAttribute(String value) {
			return value == null ? null : ZonedDateTime.parse( value );
		}
	}

	static class RefusingConnections implements ConnectionProvider {
		int calls;

		@Override
		public Connection getConnection() {
			calls++;
			throw new AssertionError( "Unexpected JDBC access" );
		}

		@Override
		public void closeConnection(Connection connection) {
			throw new AssertionError( "Unexpected JDBC close" );
		}

		@Override
		public boolean supportsAggressiveRelease() {
			return false;
		}

		@Override
		public boolean isUnwrappableAs(Class<?> type) {
			return type.isInstance( this );
		}

		@Override
		public <T> T unwrap(Class<T> type) {
			return type.cast( this );
		}
	}
}
