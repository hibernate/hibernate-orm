package org.hibernate.orm.test.idgen.descriptor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.util.EnumSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;


import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;

import org.hibernate.annotations.IdGeneratorType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.MappingException;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.format.FormatMapper;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import org.hibernate.annotations.GenericGenerator;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.ExportableProducer;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.AnnotationBasedGenerator;
import org.hibernate.generator.GeneratorCreationContext;
import org.hibernate.generator.EventType;
import org.hibernate.generator.EventTypeSets;
import org.hibernate.id.IdentifierGenerator;
import org.hibernate.id.Configurable;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.service.spi.ServiceRegistryImplementor;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.internal.ExceptionHandlerHaltImpl;
import org.hibernate.tool.schema.internal.exec.ScriptTargetOutputToWriter;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.SchemaManagementTool;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;
import org.hibernate.tool.schema.spi.ScriptTargetOutput;
import org.hibernate.tool.schema.spi.TargetDescriptor;
import org.hibernate.boot.Metadata;
import org.hibernate.generator.Generator;
import org.hibernate.mapping.GeneratorDescriptor;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Value;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.orm.test.idgen.userdefined.SimpleBeanContainer;
import org.hibernate.annotations.ValueGenerationType;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.PreparedGenerator;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.TestMethodOrder;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DomainModel(annotatedClasses = {
		GeneratorDescriptorTests.TheEntity.class,
		GeneratorDescriptorTests.ExportableEntity.class,
		GeneratorDescriptorTests.GenericGeneratorEntity.class,
		GeneratorDescriptorTests.IdentityEntity.class,
		GeneratorDescriptorTests.UuidEntity.class,
		GeneratorDescriptorTests.SequenceEntity.class,
		GeneratorDescriptorTests.TableEntity.class
})
@SessionFactory
@TestMethodOrder(OrderAnnotation.class)
class GeneratorDescriptorTests {
	@Test
	@Order(0)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void metadataPreparationLeavesSqlInitializationForFactory(SessionFactoryScope scope) {
		assertThat( scope.getMetadataImplementor().getEntityBinding( ExportableEntity.class.getName() ) ).isNotNull();
		assertThat( ExportableGenerator.CONSTRUCTION_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.CONFIGURE_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.REGISTER_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.INITIALIZE_COUNT ).hasValue( 0 );
		assertThat( ExportableGenerator.EVENTS ).containsExactly( "construct", "annotation", "configure", "register" );
	}

	@AfterAll
	static void dropTestData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Order(1)
	void nonExportableGeneratorIsDeferredUntilFactoryConstruction(SessionFactoryScope scope) {
		final var entityBinding = scope.getMetadataImplementor().getEntityBinding( TheEntity.class.getName() );
		final var identifierValue = (BasicValue) entityBinding.getIdentifier();
		final var descriptor = identifierValue.getCustomIdGeneratorCreator();
		final var genericBinding =
				scope.getMetadataImplementor().getEntityBinding( GenericGeneratorEntity.class.getName() );
		final var genericDescriptor =
				((BasicValue) genericBinding.getIdentifier()).getCustomIdGeneratorCreator();

		assertThat( descriptor.getGeneratorClass( null ) ).isEqualTo( NonExportableGenerator.class );
		assertThat( genericDescriptor.getGeneratorClass( null ) )
				.isEqualTo( NonExportableGenericGenerator.class );
		assertThat( NonExportableGenerator.CONSTRUCTION_COUNT ).hasValue( 0 );
		assertThat( NonExportableGenericGenerator.CONSTRUCTION_COUNT ).hasValue( 0 );

		final TheEntity entity = new TheEntity();
		scope.inTransaction( session -> session.persist( entity ) );
		assertThat( NonExportableGenerator.CONSTRUCTION_COUNT ).hasValue( 1 );
		assertThat( NonExportableGenericGenerator.CONSTRUCTION_COUNT ).hasValue( 1 );
		assertThat( entity.id ).isEqualTo( 1L );
	}

	@Test
	@Order(2)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void exportableGeneratorIsReusedByRuntimeModel(SessionFactoryScope scope) {
		assertThat( ExportableGenerator.CONSTRUCTION_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.REGISTERED_INSTANCE ).isNotNull();

		final ExportableEntity entity = new ExportableEntity();
		scope.inTransaction( session -> session.persist( entity ) );

		assertThat( ExportableGenerator.CONSTRUCTION_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.GENERATING_INSTANCE )
				.isSameAs( ExportableGenerator.REGISTERED_INSTANCE );
		assertThat( ExportableGenerator.INITIALIZED_INSTANCE ).isSameAs( ExportableGenerator.REGISTERED_INSTANCE );
		assertThat( ExportableGenerator.CONFIGURE_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.REGISTER_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.INITIALIZE_COUNT ).hasValue( 1 );
		assertThat( ExportableGenerator.EVENTS )
				.containsExactly( "construct", "annotation", "configure", "register", "initialize" );
	}

	@Test
	@Order(3)
	void identityGeneratorCarriesItsBootSemantics(SessionFactoryScope scope) {
		final var entityBinding =
				scope.getMetadataImplementor().getEntityBinding( IdentityEntity.class.getName() );
		final var identifierValue = (BasicValue) entityBinding.getIdentifier();
		final var descriptor = identifierValue.getCustomIdGeneratorCreator();

		assertThat( descriptor.getGeneratorClass( null ) )
				.isEqualTo( org.hibernate.id.IdentityGenerator.class );
		assertThat( descriptor.requiresBootPreparation( null ) )
				.as( "boot preparation for %s", descriptor.getClass().getName() )
				.isFalse();
		assertThat( identifierValue.getColumns().get( 0 ).isIdentity() ).isTrue();
	}

	@Test
	@Order(4)
	void uuidGeneratorIsRepresentedDirectly(SessionFactoryScope scope) {
		final var entityBinding =
				scope.getMetadataImplementor().getEntityBinding( UuidEntity.class.getName() );
		final var descriptor =
				((BasicValue) entityBinding.getIdentifier()).getCustomIdGeneratorCreator();

		assertThat( descriptor.getGeneratorClass( null ) )
				.isEqualTo( org.hibernate.id.uuid.UuidGenerator.class );
		assertThat( descriptor.requiresBootPreparation( null ) ).isFalse();
	}

	@Test
	@Order(5)
	void sequenceAndTableGeneratorsAreRepresentedDirectly(SessionFactoryScope scope) {
		final var sequenceBinding =
				scope.getMetadataImplementor().getEntityBinding( SequenceEntity.class.getName() );
		final var sequenceDescriptor =
				((BasicValue) sequenceBinding.getIdentifier()).getCustomIdGeneratorCreator();
		final var tableBinding =
				scope.getMetadataImplementor().getEntityBinding( TableEntity.class.getName() );
		final var tableDescriptor =
				((BasicValue) tableBinding.getIdentifier()).getCustomIdGeneratorCreator();

		assertThat( sequenceDescriptor.getGeneratorClass( null ) )
				.isEqualTo( org.hibernate.id.enhanced.SequenceStyleGenerator.class );
		assertThat( sequenceDescriptor.isExportable( null ) ).isTrue();
		assertThat( tableDescriptor.getGeneratorClass( null ) )
				.isEqualTo( org.hibernate.id.enhanced.TableGenerator.class );
		assertThat( tableDescriptor.isExportable( null ) ).isTrue();

		final var sequenceEntity = new SequenceEntity();
		final var tableEntity = new TableEntity();
		scope.inTransaction( session -> {
			session.persist( sequenceEntity );
			session.persist( tableEntity );
		} );
		assertThat( sequenceEntity.id ).isNotNull();
		assertThat( tableEntity.id ).isNotNull();
	}

	@Test
	@Order(6)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void preparedHandoffDoesNotRepeatOrRetryCallbacks(SessionFactoryScope scope) {
		final var generator = new NonExportableGenericGenerator();
		final var context = scope.getSessionFactory().getSqlStringGenerationContext();
		final var completions = new AtomicInteger();
		final var product = PreparedGenerator.fromGenerator( generator, sqlContext -> completions.incrementAndGet() );
		assertThat( product.initialize( context ) ).isSameAs( generator );
		assertThat( product.initialize( context ) ).isSameAs( generator );
		assertThat( completions ).hasValue( 1 );

		final var attempts = new AtomicInteger();
		final var failure = new IllegalStateException( "deliberate generator initialization failure" );
		final var failingProduct = PreparedGenerator.fromGenerator( generator, sqlContext -> {
			attempts.incrementAndGet();
			throw failure;
		} );
		assertThatThrownBy( () -> failingProduct.initialize( context ) ).isSameAs( failure );
		assertThatThrownBy( () -> failingProduct.initialize( context ) ).isSameAs( failure );
		assertThat( attempts ).hasValue( 1 );
	}

	@Test
	@Order(7)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void finalInitializationFailureStopsFactoryAndFreshRestoreHasIndependentState() throws Exception {
		InitializationFailureGenerator.reset();
		final var bytes = new ByteArrayOutputStream();
		final var originalRegistry = failureRegistry( "failure_schema_original" );
		try ( originalRegistry ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata(
					originalRegistry,
					InitializationFailureEntity.class
			);
			assertThat( InitializationFailureGenerator.CONFIGURE_COUNT ).hasValue( 1 );
			assertThat( InitializationFailureGenerator.REGISTER_COUNT ).hasValue( 1 );
			assertThat( InitializationFailureGenerator.INITIALIZE_COUNT ).hasValue( 0 );
			MetadataSerialization.serialize( metadata ).writeTo( bytes );
			assertFailedInitialization( metadata, originalRegistry, "failure_schema_original", 1 );
		}
		assertThat( ((ServiceRegistryImplementor) originalRegistry).isActive() ).isFalse();
		final var restoredRegistry = failureRegistry( "failure_schema_restored" );
		try ( restoredRegistry ) {
			final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) )
					.restore( restoredRegistry );
			assertFailedInitialization( restored.getMetadata(), restoredRegistry, "failure_schema_restored", 2 );
		}
		assertThat( ((ServiceRegistryImplementor) restoredRegistry).isActive() ).isFalse();
	}

	private static StandardServiceRegistry failureRegistry(String schema) {
		final var builder = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" )
				.applySetting( AvailableSettings.METADATA_SERIALIZATION_ENABLED, true );
		if ( schema != null ) {
			builder.applySetting( AvailableSettings.DEFAULT_SCHEMA, schema );
		}
		return builder.build();
	}

	private static void assertFailedInitialization(
			Metadata metadata,
			StandardServiceRegistry registry,
			String schema,
			int expectedCalls
	) {
		final boolean supportsSchemas = registry.requireService( JdbcEnvironment.class )
				.getNameQualifierSupport().supportsSchemas();
		assertThatThrownBy( () -> SessionFactoryPipeline.build( metadata, new SessionFactoryOptionsCollector() ) )
				.isInstanceOf( RuntimeException.class )
				.hasStackTraceContaining( "deliberate final SQL initialization failure" );
		assertThat( InitializationFailureGenerator.CONSTRUCTION_COUNT ).hasValue( expectedCalls );
		assertThat( InitializationFailureGenerator.CONFIGURE_COUNT ).hasValue( expectedCalls );
		assertThat( InitializationFailureGenerator.REGISTER_COUNT ).hasValue( expectedCalls );
		assertThat( InitializationFailureGenerator.INITIALIZE_COUNT ).hasValue( expectedCalls );
		assertThat( InitializationFailureGenerator.INITIALIZED_INSTANCE )
				.isSameAs( InitializationFailureGenerator.REGISTERED_INSTANCE );
		assertThat( InitializationFailureGenerator.LAST_SCHEMA ).isEqualTo( supportsSchemas ? schema : null );
	}

	@Test
	@Order(8)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void metadataOnlySchemaAndSeedScriptsDoNotInitializeRuntimeSql() {
		InitializationFailureGenerator.reset();
		try ( var registry = failureRegistry( null ) ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata(
					registry,
					InitializationFailureEntity.class
			);
			final var generatorTable = InitializationFailureGenerator.REGISTERED_INSTANCE
					.getDatabaseStructure().getPhysicalName().objectName().getText();
			final var create = metadataSchemaScript( metadata, registry, "create" );
			assertThat( create ).contains( "init_failure_entity" ).contains( generatorTable ).containsIgnoringCase( "insert into" );
			assertThat( metadataSchemaScript( metadata, registry, "create" ) ).isEqualTo( create );
			assertThat( metadataSchemaScript( metadata, registry, "drop" ) ).contains( generatorTable );
			assertThat( metadataSchemaScript( metadata, registry, "update" ) ).contains( generatorTable );
			assertThat( InitializationFailureGenerator.CONSTRUCTION_COUNT ).hasValue( 1 );
			assertThat( InitializationFailureGenerator.CONFIGURE_COUNT ).hasValue( 1 );
			assertThat( InitializationFailureGenerator.REGISTER_COUNT ).hasValue( 1 );
			assertThat( InitializationFailureGenerator.INITIALIZE_COUNT ).hasValue( 0 );
		}
	}

	private static String metadataSchemaScript(
			MetadataImplementor metadata,
			StandardServiceRegistry registry,
			String action
	) {
		final var writer = new StringWriter();
		final TargetDescriptor target = new TargetDescriptor() {
			@Override
			public EnumSet<TargetType> getTargetTypes() {
				return EnumSet.of( TargetType.SCRIPT );
			}

			@Override
			public ScriptTargetOutput getScriptTargetOutput() {
				return new ScriptTargetOutputToWriter( writer );
			}
		};
		if ( action.equals( "update" ) ) {
			final var settings = registry.requireService( ConfigurationService.class ).getSettings();
			registry.requireService( SchemaManagementTool.class ).getSchemaMigrator( settings ).doMigration(
					metadata,
					SchemaManagementToolCoordinator.buildExecutionOptions( settings, ExceptionHandlerHaltImpl.INSTANCE ),
					ContributableMatcher.ALL,
					target
			);
		}
		else {
			new SchemaExport().doExecution(
					action.equals( "create" ) ? SchemaExport.Action.CREATE : SchemaExport.Action.DROP,
					false,
					metadata,
					(ServiceRegistryImplementor) registry,
					target
			);
		}
		return writer.toString();
	}

	@Entity(name = "InitializationFailureEntity")
	@Table(name = "init_failure_entity")
	static class InitializationFailureEntity {
		@Id
		@FailureGeneratedId
		Long id;
	}

	@Target(FIELD)
	@Retention(RUNTIME)
	@IdGeneratorType(InitializationFailureGenerator.class)
	@interface FailureGeneratedId {
	}

	public static class InitializationFailureGenerator extends SequenceStyleGenerator {
		private static final AtomicInteger CONSTRUCTION_COUNT = new AtomicInteger();
		private static final AtomicInteger CONFIGURE_COUNT = new AtomicInteger();
		private static final AtomicInteger REGISTER_COUNT = new AtomicInteger();
		private static final AtomicInteger INITIALIZE_COUNT = new AtomicInteger();
		private static InitializationFailureGenerator REGISTERED_INSTANCE;
		private static InitializationFailureGenerator INITIALIZED_INSTANCE;
		private static String LAST_SCHEMA;

		public InitializationFailureGenerator() {
			CONSTRUCTION_COUNT.incrementAndGet();
		}

		private static void reset() {
			CONSTRUCTION_COUNT.set( 0 );
			CONFIGURE_COUNT.set( 0 );
			REGISTER_COUNT.set( 0 );
			INITIALIZE_COUNT.set( 0 );
			REGISTERED_INSTANCE = null;
			INITIALIZED_INSTANCE = null;
			LAST_SCHEMA = null;
		}

		@Override
		public void configure(GeneratorCreationContext context, Properties parameters) {
			CONFIGURE_COUNT.incrementAndGet();
			parameters.setProperty( FORCE_TBL_PARAM, "true" );
			super.configure( context, parameters );
		}

		@Override
		public void registerExportables(Database database) {
			REGISTER_COUNT.incrementAndGet();
			REGISTERED_INSTANCE = this;
			super.registerExportables( database );
		}

		@Override
		public void initialize(SqlStringGenerationContext context) {
			INITIALIZE_COUNT.incrementAndGet();
			INITIALIZED_INSTANCE = this;
			LAST_SCHEMA = context.getDefaultSchema() == null ? null : context.getDefaultSchema().getText();
			throw new IllegalStateException( "deliberate final SQL initialization failure" );
		}
	}

	@Test
	@Order(9)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void completeAndOpaqueDescriptorEntryPointsKeepTheirOwnedCallbacks(SessionFactoryScope scope) {
		final var context = new DescriptorTestContext( scope );
		final GeneratorDescriptor opaque = creation -> {
			final var generator = new SqlInitializationProbe();
			generator.configure( creation, new Properties() );
			generator.initialize( creation.getSqlStringGenerationContext() );
			return generator;
		};
		assertThat( ((SqlInitializationProbe) opaque.createGenerator( context )).initializations ).isEqualTo( 1 );
		final var complete = opaque.prepareGenerator( context );
		assertThat( ((SqlInitializationProbe) complete.getGenerator()).initializations ).isEqualTo( 1 );
		final var boot = opaque.prepareGeneratorForBoot( context );
		assertThat( ((SqlInitializationProbe) boot.getGenerator()).initializations ).isEqualTo( 1 );
		assertThat( boot.initialize( context.getSqlStringGenerationContext() ) ).isSameAs( boot.getGenerator() );
		assertThat( ((SqlInitializationProbe) boot.getGenerator()).initializations ).isEqualTo( 1 );

		final GeneratorDescriptor participating = new GeneratorDescriptor() {
			@Override
			public Generator createGenerator(GeneratorCreationContext creation) {
				return opaque.createGenerator( creation );
			}

			@Override
			public PreparedGenerator<?> prepareGeneratorForBoot(GeneratorCreationContext creation) {
				final var generator = new SqlInitializationProbe();
				generator.configure( creation, new Properties() );
				return PreparedGenerator.fromGenerator( generator, generator::initialize );
			}
		};
		final var pending = participating.prepareGeneratorForBoot( context );
		assertThat( ((SqlInitializationProbe) pending.getGenerator()).initializations ).isEqualTo( 0 );
		pending.initialize( context.getSqlStringGenerationContext() );
		pending.initialize( context.getSqlStringGenerationContext() );
		assertThat( ((SqlInitializationProbe) pending.getGenerator()).initializations ).isEqualTo( 1 );
	}

	private record DescriptorTestContext(SessionFactoryScope scope) implements GeneratorCreationContext {
		@Override
		public Database getDatabase() {
			return scope.getMetadataImplementor().getDatabase();
		}

		@Override
		public ServiceRegistry getServiceRegistry() {
			return scope.getSessionFactory().getServiceRegistry();
		}

		@Override
		public String getDefaultCatalog() {
			return scope.getSessionFactory().getSessionFactoryOptions().getDefaultCatalog();
		}

		@Override
		public String getDefaultSchema() {
			return scope.getSessionFactory().getSessionFactoryOptions().getDefaultSchema();
		}

		@Override
		public PersistentClass getPersistentClass() {
			return scope.getMetadataImplementor().getEntityBinding( TheEntity.class.getName() );
		}

		@Override
		public RootClass getRootClass() {
			return getPersistentClass().getRootClass();
		}

		@Override
		public Property getProperty() {
			return getPersistentClass().getIdentifierProperty();
		}

		@Override
		public Value getValue() {
			return getPersistentClass().getIdentifier();
		}

		@Override
		public SqlStringGenerationContext getSqlStringGenerationContext() {
			return scope.getSessionFactory().getSqlStringGenerationContext();
		}
	}

	private static class SqlInitializationProbe implements BeforeExecutionGenerator, Configurable {
		private int initializations;

		@Override
		public void initialize(SqlStringGenerationContext context) {
			initializations++;
		}

		@Override
		public Object generate(
				SharedSessionContractImplementor session,
				Object owner,
				Object currentValue,
				EventType eventType
		) {
			return 1L;
		}

		@Override
		public EnumSet<EventType> getEventTypes() {
			return EventTypeSets.INSERT_ONLY;
		}
	}

	@Test
	@Order(10)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void exportableHandoffKeepsTheStableCustomContainerReference() {
		ManagedHandoffGenerator.reset();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.BEAN_CONTAINER, new SimpleBeanContainer() )
				.applySetting( AvailableSettings.ALLOW_EXTENSIONS_IN_CDI, true )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, ManagedHandoffEntity.class );
			assertThat( ManagedHandoffGenerator.constructions ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.configurations ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.registrations ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.initializations ).isEqualTo( 0 );
			try ( var factory = SessionFactoryPipeline.build( metadata, new SessionFactoryOptionsCollector() ) ) {
				final var entity = new ManagedHandoffEntity();
				factory.inTransaction( session -> session.persist( entity ) );
				assertThat( entity.id ).isNotNull();
				assertThat( ManagedHandoffGenerator.constructions ).isEqualTo( 1 );
				assertThat( ManagedHandoffGenerator.configurations ).isEqualTo( 1 );
				assertThat( ManagedHandoffGenerator.registrations ).isEqualTo( 1 );
				assertThat( ManagedHandoffGenerator.initializations ).isEqualTo( 1 );
				assertThat( ManagedHandoffGenerator.initialized ).isSameAs( ManagedHandoffGenerator.registered );
				assertThat( ManagedHandoffGenerator.generating ).isSameAs( ManagedHandoffGenerator.registered );
				factory.inTransaction( session -> session.remove( session.find( ManagedHandoffEntity.class, entity.id ) ) );
			}
		}
	}

	@Test
	@Order(15)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void jsonCapabilityFailurePrecedesFinalGeneratorInitialization() {
		ManagedHandoffGenerator.reset();
		final var mapper = new FormatMapper() {
			@Override
			public <T> T fromString(CharSequence text, JavaType<T> type, WrapperOptions options) {
				throw new AssertionError( "No JSON conversion during preparation" );
			}

			@Override
			public <T> String toString(T value, JavaType<T> type, WrapperOptions options) {
				throw new AssertionError( "No JSON conversion during preparation" );
			}
		};
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( AvailableSettings.JSON_FORMAT_MAPPER, mapper )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry,
					ManagedHandoffEntity.class,
					FailureJsonRoot.class,
					FailureJsonText.class
			);
			assertThat( ManagedHandoffGenerator.constructions ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.configurations ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.registrations ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.initializations ).isZero();
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( metadata ) )
					.isInstanceOf( MappingException.class ).hasMessageContaining( "factory-scoped" );
			assertThat( ManagedHandoffGenerator.constructions ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.configurations ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.registrations ).isEqualTo( 1 );
			assertThat( ManagedHandoffGenerator.initializations ).isZero();
		}
	}

	@Entity(name = "FailureJsonRoot")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	static class FailureJsonRoot<T> {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		T payload;
	}

	@Entity(name = "FailureJsonText")
	static class FailureJsonText extends FailureJsonRoot<String> {
	}

	@Entity(name = "ManagedHandoffEntity")
	@Table(name = "managed_handoff_entity")
	static class ManagedHandoffEntity {
		@Id
		@ManagedHandoffId
		Long id;
	}

	@Target(FIELD)
	@Retention(RUNTIME)
	@IdGeneratorType(ManagedHandoffGenerator.class)
	@interface ManagedHandoffId {
	}

	public static class ManagedHandoffGenerator extends SequenceStyleGenerator {
		private static int constructions;
		private static int configurations;
		private static int registrations;
		private static int initializations;
		private static ManagedHandoffGenerator registered;
		private static ManagedHandoffGenerator initialized;
		private static ManagedHandoffGenerator generating;

		public ManagedHandoffGenerator() {
			constructions++;
		}

		private static void reset() {
			constructions = 0;
			configurations = 0;
			registrations = 0;
			initializations = 0;
			registered = null;
			initialized = null;
			generating = null;
		}

		@Override
		public void configure(GeneratorCreationContext context, Properties parameters) {
			configurations++;
			super.configure( context, parameters );
		}

		@Override
		public void registerExportables(Database database) {
			registrations++;
			registered = this;
			super.registerExportables( database );
		}

		@Override
		public void initialize(SqlStringGenerationContext context) {
			initializations++;
			initialized = this;
			super.initialize( context );
		}

		@Override
		public Object generate(SharedSessionContractImplementor session, Object owner) {
			generating = this;
			return super.generate( session, owner );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@Order(11)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void nestedValueGeneratorCompletesOnceWithFactoryDefaults(boolean lateDefaults) {
		NestedValueSequenceGenerator.last = null;
		try ( var metadataRegistry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" ).build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( metadataRegistry, NestedValueOwner.class );
			final var generator = NestedValueSequenceGenerator.last;
			assertThat( generator ).isNotNull();
			assertThat( generator.configurations ).isEqualTo( 1 );
			assertThat( generator.registrations ).isEqualTo( 1 );
			assertThat( generator.initializations ).isEqualTo( 0 );
			assertThat( generator.configuredSchema ).isNull();
			final var factoryBuilder = ServiceRegistryUtil.serviceRegistryBuilder()
					.applySetting( AvailableSettings.HBM2DDL_AUTO, lateDefaults ? "none" : "create-drop" );
			if ( lateDefaults ) {
				factoryBuilder.applySetting( AvailableSettings.DEFAULT_SCHEMA, "`Nested Runtime Schema`" );
			}
			try ( var factoryRegistry = factoryBuilder.build();
					var factory = SessionFactoryPipeline.build( metadata, factoryRegistry, new SessionFactoryOptionsCollector() ) ) {
				final var environment = factory.getJdbcServices().getJdbcEnvironment();
				final var expectedSchema = lateDefaults && environment.getNameQualifierSupport().supportsSchemas()
						? Identifier.toIdentifier( "`Nested Runtime Schema`" ) : null;
				assertThat( generator.initializedSchema ).isEqualTo( expectedSchema == null ? null : expectedSchema.getText() );
				assertThat( generator.initializations ).isEqualTo( 1 );
				assertThat( generator.configurations ).isEqualTo( 1 );
				assertThat( generator.registrations ).isEqualTo( 1 );
				assertThat( generator.initialized ).isSameAs( generator.registered );
				final var expectedSequence = environment.getQualifiedObjectNameFormatter().format(
						new QualifiedTableName( null, expectedSchema, Identifier.toIdentifier( "nested_value_seq" ) ),
						factory.getJdbcServices().getDialect()
				);
				assertThat( generator.getDatabaseStructure().getAllSqlForTests() )
						.isNotEmpty().allSatisfy( sql -> assertThat( sql ).contains( expectedSequence ) );
				if ( !lateDefaults ) {
					final var owner = new NestedValueOwner();
					factory.inTransaction( session -> session.persist( owner ) );
					assertThat( owner.holder.generatedValue ).isNotNull();
					assertThat( generator.generating ).isSameAs( generator.registered );
					factory.inTransaction( session -> {
						assertThat( session.find( NestedValueOwner.class, 1L ).holder.generatedValue )
								.isEqualTo( owner.holder.generatedValue );
						session.remove( session.find( NestedValueOwner.class, 1L ) );
					} );
				}
			}
		}
	}

	@Entity(name = "NestedValueOwner")
	@Table(name = "nested_value_owner")
	static class NestedValueOwner {
		@Id Long id = 1L;
		@Embedded GeneratedHolder holder = new GeneratedHolder();
	}

	@Embeddable
	static class GeneratedHolder {
		@NestedGeneratedValue Long generatedValue;
	}

	@Target(FIELD)
	@Retention(RUNTIME)
	@ValueGenerationType(generatedBy = NestedValueSequenceGenerator.class)
	@interface NestedGeneratedValue {
	}

	public static class NestedValueSequenceGenerator extends SequenceStyleGenerator {
		private static NestedValueSequenceGenerator last;
		private int configurations;
		private int registrations;
		private int initializations;
		private String configuredSchema;
		private String initializedSchema;
		private NestedValueSequenceGenerator registered;
		private NestedValueSequenceGenerator initialized;
		private NestedValueSequenceGenerator generating;

		public NestedValueSequenceGenerator() {
			last = this;
		}

		@Override
		public void configure(GeneratorCreationContext context, Properties parameters) {
			configurations++;
			assertThat( context.getPersistentClass() ).isNotNull();
			assertThat( context.getRootClass() ).isNotNull();
			configuredSchema = context.getDefaultSchema();
			parameters.setProperty( SEQUENCE_PARAM, "nested_value_seq" );
			super.configure( context, parameters );
		}

		@Override
		public void registerExportables(Database database) {
			registrations++;
			registered = this;
			super.registerExportables( database );
		}

		@Override
		public void initialize(SqlStringGenerationContext context) {
			initializations++;
			initialized = this;
			initializedSchema = context.getDefaultSchema() == null ? null : context.getDefaultSchema().getText();
			super.initialize( context );
		}

		@Override
		public Object generate(SharedSessionContractImplementor session, Object owner) {
			generating = this;
			return super.generate( session, owner );
		}
	}

	@Target(FIELD)
	@Retention(RUNTIME)
	@IdGeneratorType(NonExportableGenerator.class)
	@interface GeneratedId {
	}

	@Target(FIELD)
	@Retention(RUNTIME)
	@IdGeneratorType(ExportableGenerator.class)
	@interface ExportedGeneratedId {
	}

	public static class NonExportableGenerator implements BeforeExecutionGenerator {
		private static final AtomicInteger CONSTRUCTION_COUNT = new AtomicInteger();
		private static final AtomicLong VALUE = new AtomicLong();

		public NonExportableGenerator() {
			CONSTRUCTION_COUNT.incrementAndGet();
		}

		@Override
		public Object generate(
				SharedSessionContractImplementor session,
				Object owner,
				Object currentValue,
				EventType eventType) {
			return VALUE.incrementAndGet();
		}

		@Override
		public EnumSet<EventType> getEventTypes() {
			return EventTypeSets.INSERT_ONLY;
		}
	}

	public static class ExportableGenerator implements BeforeExecutionGenerator, ExportableProducer,
			Configurable, AnnotationBasedGenerator<ExportedGeneratedId> {
		private static final AtomicInteger CONSTRUCTION_COUNT = new AtomicInteger();
		private static final AtomicInteger CONFIGURE_COUNT = new AtomicInteger();
		private static final AtomicInteger REGISTER_COUNT = new AtomicInteger();
		private static final AtomicInteger INITIALIZE_COUNT = new AtomicInteger();
		private static final List<String> EVENTS = new ArrayList<>();
		private static ExportableGenerator INITIALIZED_INSTANCE;
		private static ExportableGenerator REGISTERED_INSTANCE;
		private static ExportableGenerator GENERATING_INSTANCE;

		public ExportableGenerator() {
			CONSTRUCTION_COUNT.incrementAndGet();
			EVENTS.add( "construct" );
		}

		@Override
		public void initialize(ExportedGeneratedId annotation, GeneratorCreationContext context) {
			EVENTS.add( "annotation" );
		}

		@Override
		public void configure(GeneratorCreationContext context, Properties parameters) {
			CONFIGURE_COUNT.incrementAndGet();
			EVENTS.add( "configure" );
		}

		@Override
		public void initialize(SqlStringGenerationContext context) {
			INITIALIZE_COUNT.incrementAndGet();
			INITIALIZED_INSTANCE = this;
			EVENTS.add( "initialize" );
		}

		@Override
		public void registerExportables(Database database) {
			REGISTERED_INSTANCE = this;
			REGISTER_COUNT.incrementAndGet();
			EVENTS.add( "register" );
		}

		@Override
		public Object generate(
				SharedSessionContractImplementor session,
				Object owner,
				Object currentValue,
				EventType eventType) {
			GENERATING_INSTANCE = this;
			return 1L;
		}

		@Override
		public EnumSet<EventType> getEventTypes() {
			return EventTypeSets.INSERT_ONLY;
		}
	}

	public static class NonExportableGenericGenerator implements IdentifierGenerator {
		private static final AtomicInteger CONSTRUCTION_COUNT = new AtomicInteger();

		public NonExportableGenericGenerator() {
			CONSTRUCTION_COUNT.incrementAndGet();
		}

		@Override
		public Object generate(SharedSessionContractImplementor session, Object object) {
			return 1L;
		}
	}

	@Entity(name = "GeneratorDescriptorEntity")
	static class TheEntity {
		@Id
		@GeneratedId
		Long id;
	}

	@Entity(name = "ExportableGeneratorDescriptorEntity")
	static class ExportableEntity {
		@Id
		@ExportedGeneratedId
		Long id;
	}

	@Entity(name = "GenericGeneratorDescriptorEntity")
	static class GenericGeneratorEntity {
		@Id
		@GenericGenerator(type = NonExportableGenericGenerator.class)
		Long id;
	}

	@Entity(name = "IdentityGeneratorDescriptorEntity")
	static class IdentityEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.IDENTITY)
		Long id;
	}

	@Entity(name = "UuidGeneratorDescriptorEntity")
	static class UuidEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.UUID)
		UUID id;
	}

	@Entity(name = "SequenceGeneratorDescriptorEntity")
	static class SequenceEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "descriptor-sequence")
		@SequenceGenerator(
				name = "descriptor-sequence",
				sequenceName = "descriptor_sequence",
				initialValue = 3,
				allocationSize = 7
		)
		Long id;
	}

	@Entity(name = "TableGeneratorDescriptorEntity")
	static class TableEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.TABLE, generator = "descriptor-table")
		@TableGenerator(
				name = "descriptor-table",
				table = "descriptor_generator_table",
				pkColumnName = "generator_name",
				valueColumnName = "generator_value",
				pkColumnValue = "table-entity",
				initialValue = 5,
				allocationSize = 3
		)
		Long id;
	}
}
