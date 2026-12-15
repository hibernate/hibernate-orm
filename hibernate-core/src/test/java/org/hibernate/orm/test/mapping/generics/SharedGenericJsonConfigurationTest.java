package org.hibernate.orm.test.mapping.generics;

import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.Entity;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.Table;

import org.hibernate.MappingException;
import org.hibernate.boot.internal.SessionFactoryOptionsBuilder;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.pipeline.internal.SessionFactoryConstructionPlanBuilder;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.pipeline.internal.SessionFactoryRuntimeComponentsBuilder;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.type.Type;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.type.internal.SharedGenericBasicType;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.annotations.JdbcType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.Metadata;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.cfg.SchemaToolingSettings;
import org.hibernate.mapping.BasicValue;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.JsonJdbcType;
import org.hibernate.type.format.FormatMapper;
import org.hibernate.type.format.jackson.JacksonJsonFormatMapper;

import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Capability checks and custom descriptor framing at the JSON document boundary.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20641")
class SharedGenericJsonConfigurationTest {
	@Test
	void unsupportedMapperFailsBeforeConversion() {
		final var mapper = new SessionDependentMapper();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JSON_FORMAT_MAPPER, mapper )
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry, SharedGenericJsonTest.Root.class, SharedGenericJsonTest.StringRow.class
			);
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( metadata ) )
					.isInstanceOf( MappingException.class )
					.hasMessageContaining( "factory-scoped" ).hasMessageContaining( "declaration" )
					.hasMessageContaining( "hierarchy" ).hasMessageContaining( "payload" );
			assertThat( mapper.writes.get() ).isZero();
			assertThat( mapper.reads.get() ).isZero();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void requirementsAreDataWithoutArchiveCaptureAndUseFinalMapper() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, false ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry, SharedGenericJsonTest.Root.class, SharedGenericJsonTest.StringRow.class
			);
			final var handoff = ((ResolvedMappingImplementor) metadata).getResolvedMapping().runtimeMappingHandoff();
			assertThat( handoff.factoryScopedJsonRequirements() ).isNotEmpty();
			assertThat( handoff.factoryScopedJsonRequirements().keySet() )
					.allSatisfy( role -> assertThat( role.getFullPath() ).contains( "payload" ) );
			assertThatThrownBy( () -> handoff.factoryScopedJsonRequirements().clear() ).isInstanceOf( UnsupportedOperationException.class );
			final var mapper = new SessionDependentMapper();
			final var options = new SessionFactoryOptionsCollector();
			options.applyJsonFormatMapper( mapper );
			assertThatThrownBy( () -> SessionFactoryPipeline.build( metadata, options ) )
					.isInstanceOf( MappingException.class ).hasMessageContaining( "factory-scoped" ).hasMessageContaining( "payload" );
			assertThat( mapper.reads.get() ).isZero();
			assertThat( mapper.writes.get() ).isZero();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void suppliedRuntimeComponentsDoNotBypassRequirementValidation() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = (ResolvedMappingImplementor) MetadataBuildingTestHelper.buildMetadata(
					registry, SharedGenericJsonTest.Root.class, SharedGenericJsonTest.StringRow.class
			);
			final var resolved = metadata.getResolvedMapping();
			final var context = metadata.getTypeConfiguration().getMetadataBuildingContext().getBootstrapContext();
			final var optionBuilder = new SessionFactoryOptionsBuilder(
					registry,
					context,
					metadata.getTypeConfiguration().getMetadataBuildingContext().getBuildingPlan()
			);
			final var mapper = new SessionDependentMapper();
			optionBuilder.applyJsonFormatMapper( mapper );
			final var options = optionBuilder.buildOptions();
			final var components = SessionFactoryRuntimeComponentsBuilder.build(
					metadata,
					options,
					context,
					registry.requireService( JdbcServices.class )
			);
			assertThatThrownBy( () -> SessionFactoryConstructionPlanBuilder.build(
					metadata,
					null,
					null,
					options,
					context,
					resolved.runtimeMappingHandoff(),
					components
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "factory-scoped" );
			assertThat( mapper.reads.get() ).isZero();
			assertThat( mapper.writes.get() ).isZero();
		}
	}

	@Test
	void unknownDescriptorSubclassCannotInheritSupport() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry, UnprovenRoot.class, UnprovenText.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "raw JSON descriptor" )
					.hasMessageContaining( "declaration" ).hasMessageContaining( "hierarchy" );
		}
	}

	@Test
	@SuppressWarnings("unchecked")
	void configuredFramingAndSingleDomainConversion() {
		final var mapper = new FactorySafeMapper();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JSON_FORMAT_MAPPER, mapper )
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, FramedRoot.class, FramedText.class );
			final var mapping = mapping( metadata, FramedText.class );
			assertThat( mapping.getJdbcType() ).isInstanceOf( FramedDescriptor.class );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				factory.inTransaction( session -> session.doWork( connection -> {
					final var options = session.unwrap( SessionImplementor.class );
					mapper.writes.set( 0 );
					mapper.reads.set( 0 );
					final var raw = mapping.convertToRelationalValue( "{\"book\":\"2\"}" );
					assertThat( mapper.writes.get() ).isEqualTo( 1 );
					try ( var statement = connection.prepareStatement( "insert into json_framed_text (id,payload) values (1,?)" ) ) {
						mapping.getJdbcValueBinder().bind( statement, raw, 1, options );
						statement.executeUpdate();
					}
					assertThat( mapper.writes.get() ).isEqualTo( 1 );
					try ( var statement = connection.prepareStatement( "select payload from json_framed_text where id=1" );
							var rows = statement.executeQuery() ) {
						assertThat( rows.next() ).isTrue();
						final var extracted = mapping.getJdbcValueExtractor().extract( rows, 1, options );
						assertThat( mapper.reads.get() ).isZero();
						final Object domainValue = mapping.convertToDomainValue( extracted );
						assertThat( domainValue ).isEqualTo( "{\"book\":\"2\"}" );
						assertThat( mapper.reads.get() ).isEqualTo( 1 );
					}
				} ) );
				factory.inTransaction( session -> assertThat( session.find( FramedText.class, 1L ).payload )
						.isEqualTo( "{\"book\":\"2\"}" ) );
			}
		}
	}

	@Test
	void registrationOrderDoesNotSelectAConcreteCodec() {
		for ( var order : new Class<?>[][] {
				{ SharedGenericJsonTest.Root.class, SharedGenericJsonTest.MapRow.class, SharedGenericJsonTest.StringRow.class },
				{ SharedGenericJsonTest.StringRow.class, SharedGenericJsonTest.MapRow.class, SharedGenericJsonTest.Root.class }
		} ) {
			try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
				final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, order );
				final var root = (SharedGenericBasicType<?>) mapping( metadata, SharedGenericJsonTest.Root.class );
				assertThat( root.getStorageMapping().getJdbcJavaType() ).isSameAs( StringJavaType.INSTANCE );
				for ( var application : new Class<?>[] { SharedGenericJsonTest.MapRow.class, SharedGenericJsonTest.StringRow.class } ) {
					assertThat( ((SharedGenericBasicType<?>) mapping( metadata, application )).getStorageMapping() )
							.isSameAs( root.getStorageMapping() );
				}
			}
		}
	}

	@Test
	void ordinaryJsonDoesNotRequireTheNewMapperCapability() {
		final var mapper = new SessionDependentMapper();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JSON_FORMAT_MAPPER, mapper )
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, OrdinaryJson.class );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				factory.inTransaction( session -> {
					final var row = new OrdinaryJson();
					row.id = 1L;
					row.payload = "{\"book\":\"ordinary\"}";
					session.persist( row );
				} );
				factory.inTransaction( session -> assertThat( session.find( OrdinaryJson.class, 1L ).payload )
						.contains( "\"book\"", "\"ordinary\"" ) );
				assertThat( mapper.writes.get() ).isPositive();
				assertThat( mapper.reads.get() ).isPositive();
			}
		}
	}

	@Test
	void objectEntityCacheEntriesRetainTheOrdinaryDomainShape() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry, OrdinaryObjectJson.class, SharedGenericJsonTest.Root.class, SharedGenericJsonTest.ObjectRow.class
			);
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				final var ordinary = (Type) mapping( metadata, OrdinaryObjectJson.class );
				final var shared = (Type) mapping( metadata, SharedGenericJsonTest.ObjectRow.class );
				final var value = Map.of( "book", "cache" );
				final var legacyEntry = ordinary.disassemble( value, null, null );
				final var sharedEntry = shared.disassemble( value, null, null );
				assertThat( legacyEntry ).isInstanceOf( Map.class );
				assertThat( sharedEntry ).isInstanceOf( Map.class ).isEqualTo( legacyEntry );
				assertThat( shared.assemble( legacyEntry, null, null ) ).isEqualTo( value ).isNotSameAs( legacyEntry );
				assertThat( ordinary.assemble( sharedEntry, null, null ) ).isEqualTo( value );
			}
		}
	}

	private static JdbcMapping mapping(Metadata metadata, Class<?> entity) {
		return ((BasicValue) metadata.getEntityBinding( entity.getName() ).getProperty( "payload" ).getValue())
				.requireResolution().getJdbcMapping();
	}

	public static class SessionDependentMapper implements FormatMapper {
		final AtomicInteger reads = new AtomicInteger();
		final AtomicInteger writes = new AtomicInteger();
		final FormatMapper delegate = new JacksonJsonFormatMapper();

		@Override
		public <T> T fromString(CharSequence text, JavaType<T> type, WrapperOptions options) {
			reads.incrementAndGet();
			return delegate.fromString( text, type, options );
		}

		@Override
		public <T> String toString(T value, JavaType<T> type, WrapperOptions options) {
			writes.incrementAndGet();
			return delegate.toString( value, type, options );
		}
	}

	public static class FactorySafeMapper extends SessionDependentMapper {
		@Override
		public boolean supportsFactoryScopedConversions() {
			return true;
		}
	}

	public static class UnprovenDescriptor extends JsonJdbcType {
		public UnprovenDescriptor() {
			super( null );
		}
	}

	public static class FramedDescriptor extends JsonJdbcType {
		public FramedDescriptor() {
			super( null );
		}

		@Override
		public JdbcMapping getRawJsonStringMapping() {
			return getClass() == FramedDescriptor.class ? createRawJsonStringMapping() : null;
		}

		@Override
		protected <X> String toString(X value, JavaType<X> type, WrapperOptions options) {
			return "{\"framed\":" + super.toString( value, type, options ) + "}";
		}

		@Override
		protected <X> X fromString(String text, JavaType<X> type, WrapperOptions options) throws SQLException {
			return text == null ? null : super.fromString( text.substring( 10, text.length() - 1 ), type, options );
		}
	}

	@Entity(name = "UnprovenJsonRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class UnprovenRoot<T> {
		@Id
		Long id;
		@JdbcType(UnprovenDescriptor.class)
		T payload;
	}

	@Entity(name = "UnprovenJsonText")
	static class UnprovenText extends UnprovenRoot<String> {
	}

	@Entity(name = "FramedJsonRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class FramedRoot<T> {
		@Id
		Long id;
		@Column(columnDefinition = "varchar(4000)")
		@JdbcType(FramedDescriptor.class)
		T payload;
	}

	@Entity(name = "FramedJsonText")
	@Table(name = "json_framed_text")
	static class FramedText extends FramedRoot<String> {
	}
	@Entity(name = "OrdinaryCapabilityJson")
	static class OrdinaryJson {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		String payload;
	}

	@Entity(name = "OrdinaryObjectCacheJson")
	static class OrdinaryObjectJson {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		Object payload;
	}

}
