package org.hibernate.orm.test.namingstrategy;

import jakarta.annotation.Nonnull;


import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.FetchType;

import org.hibernate.boot.internal.BootstrapContextImpl;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.pipeline.internal.MappingResolutionOptionsImpl;
import org.hibernate.boot.pipeline.internal.MappingResolutionPipeline;
import org.hibernate.boot.pipeline.internal.MappingCustomizations;
import org.hibernate.boot.pipeline.internal.FunctionRegistryCustomizations;
import org.hibernate.boot.pipeline.internal.FunctionRegistryCoordinator;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.pipeline.internal.settings.SettingsResolver;
import org.hibernate.boot.pipeline.internal.source.XmlMappingSource;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.MappingException;
import org.hibernate.boot.model.naming.ImplicitNamingStrategyJpaCompliantImpl;
import org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl;
import org.hibernate.boot.model.naming.PhysicalNamingStrategyStandardImpl;
import org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper;
import org.hibernate.boot.model.naming.spi.PhysicalNamingContext;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.engine.jdbc.env.spi.IdentifierHelperBuilder;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.MappingSettings.GLOBALLY_QUOTED_IDENTIFIERS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Exercises physical-strategy inputs, quoting finalization, and real binding paths.
///
/// @author Steve Ebersole
@BaseUnitTest
class PhysicalNamingStrategyContractTest {
	@Test
	void strategyCannotRemoveMappingQuoting() {
		final var environment = environment();
		final var result = PhysicalNamingStrategyHelper.resolve(
				new LogicalName( "Mixed", true, true ), environment,
				(name, context) -> context.getPhysicalNameFactory().create( "Renamed", false ), "column", false );
		assertThat( result.getText() ).isEqualTo( "Renamed" );
		assertThat( result.isQuoted() ).isTrue();
		final var factory = environment.getIdentifierHelper().getPhysicalNameFactory();
		assertThat( result ).isEqualTo( factory.create( "Renamed", true ) );
		assertThat( result ).isNotEqualTo( factory.create( "Renamed", false ) );
	}

	@Test
	void strategyCanAddQuotingAndKeywordsAreCheckedAfterTransformation() {
		final var environment = environment();
		final var logical = new LogicalName( "ordinary", false, false );
		assertThat( PhysicalNamingStrategyHelper.resolve( logical, environment,
				(name, context) -> context.getPhysicalNameFactory().create( "Mixed", true ), "column", false ).isQuoted() )
				.isTrue();
		assertThat( PhysicalNamingStrategyHelper.resolve( logical, environment,
				(name, context) -> context.getPhysicalNameFactory().create( "select", false ), "column", false ).isQuoted() )
				.isTrue();
	}

	@Test
	void qualificationMayBeAbsentOrSuppliedButRequiredNamesMustExist() {
		final var environment = environment();
		assertThat( PhysicalNamingStrategyHelper.resolve( null, environment,
				(name, context) -> null, "schema", true ) ).isNull();
		assertThat( PhysicalNamingStrategyHelper.resolve( null, environment,
				(name, context) -> context.getPhysicalNameFactory().create( "tenant", false ), "schema", true ).getText() )
				.isEqualTo( "tenant" );
		assertThatThrownBy( () -> PhysicalNamingStrategyHelper.resolve( new LogicalName( "required", false, true ),
				environment, (name, context) -> null, "column", false ) )
				.isInstanceOf( MappingException.class ).hasMessageContaining( "column" ).hasMessageContaining( "required" );
	}

	@Test
	void globalQuotingFollowsSnakeCaseAndPreservesSourceQuoting() {
		try (var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( GLOBALLY_QUOTED_IDENTIFIERS, true ).build()) {
			final var metadata = MetadataBuildingTestHelper.buildMetadataWithNaming(
					registry, new MappingSources().addManagedClass( CustomerRecord.class ).addManagedClass( ImplicitRecord.class ),
					ImplicitNamingStrategyJpaCompliantImpl.INSTANCE, new PhysicalNamingStrategySnakeCaseImpl() );
			final var entity = metadata.getEntityBinding( CustomerRecord.class.getName() );
			assertThat( entity.getTable().getName() ).isEqualTo( "customer_record" );
			assertThat( entity.getTable().isQuoted() ).isTrue();
			final var implicitTable = metadata.getEntityBinding( ImplicitRecord.class.getName() ).getTable();
			assertThat( implicitTable.getName() ).isEqualTo( "implicit_record" );
			assertThat( implicitTable.isQuoted() ).isTrue();
			final var ordinary = entity.getProperty( "orderCount" ).getColumns().get( 0 );
			assertThat( ordinary.getName() ).isEqualTo( "order_count" );
			assertThat( ordinary.isQuoted() ).isTrue();
			final var quoted = entity.getProperty( "code" ).getColumns().get( 0 );
			assertThat( quoted.getName() ).isEqualTo( "MixedCode" );
			assertThat( quoted.isQuoted() ).isTrue();
		}
	}

	@Test
	void explicitTableOriginReachesStrategy() {
		try (var registry = ServiceRegistryUtil.serviceRegistry()) {
			final var strategy = new PhysicalNamingStrategyStandardImpl() {
				@Override
				@Nonnull
				public PhysicalName toPhysicalTableName(@Nonnull LogicalName name, @Nonnull PhysicalNamingContext context) {
					assertThat( name.isExplicit() ).isTrue();
					return super.toPhysicalTableName( name, context );
				}
			};
			MetadataBuildingTestHelper.buildMetadataWithNaming(
					registry, new MappingSources().addManagedClass( CustomerRecord.class ),
					ImplicitNamingStrategyJpaCompliantImpl.INSTANCE, strategy );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void implicitOptionsOverrideXmlWithoutQualifyingObjectsOrIndependentGenerators() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.DEFAULT_CATALOG, "runtime_catalog" )
				.applySetting( AvailableSettings.DEFAULT_SCHEMA, "runtime_schema" )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" ).build() ) {
			final var options = new MappingResolutionOptionsImpl( registry );
			final var types = options.getTypeConfiguration();
			options.applyImplicitCatalogName( "builder_catalog" );
			options.applyImplicitSchemaName( "builder_schema" );
			final var settings = registry.requireService( ConfigurationService.class ).getSettings();
			final var bootstrapSettings = SettingsResolver.resolveBootstrapSettings( settings, false );
			final var sources = new MappingSources().addManagedClasses( CustomerRecord.class, ScopedGeneratorRecord.class )
					.addXmlMappingSource( XmlMappingSource.fromResource(
							"org/hibernate/orm/test/mapping/qualifier-archive-global.orm.xml"
					) );
			final var resolved = MappingResolutionPipeline.resolve(
					bootstrapSettings,
					SettingsResolver.resolveMappingSettings( bootstrapSettings, FetchType.EAGER ),
					sources,
					MappingCustomizations.NONE,
					FunctionRegistryCustomizations.NONE,
					new BootstrapContextImpl( registry, types ),
					options
			);
			FunctionRegistryCoordinator.populate(
					resolved.metadata().getFunctionRegistry(),
					FunctionRegistryCustomizations.NONE,
					registry,
					types
			);
			final var metadata = new ResolvedMappingImplementor( resolved );
			final var implicit = metadata.getDatabase().getPhysicalImplicitNamespaceName();
			assertThat( implicit.catalog().getText() ).isEqualTo( "builder_catalog" );
			assertThat( implicit.schema().getText() ).isEqualTo( "builder_schema" );
			final var unqualified = metadata.getEntityBinding( CustomerRecord.class.getName() ).getTable();
			assertThat( unqualified.getCatalog() ).isNull();
			assertThat( unqualified.getSchema() ).isNull();
			final var explicit = metadata.getEntityBinding( ScopedGeneratorRecord.class.getName() ).getTable();
			assertThat( explicit.getCatalog() ).isEqualTo( "builder_catalog" );
			assertThat( explicit.getSchema() ).isEqualTo( "builder_schema" );
			try ( var factory = SessionFactoryPipeline.build( metadata, new SessionFactoryOptionsCollector() ) ) {
				final var environment = factory.getJdbcServices().getJdbcEnvironment();
				final var support = environment.getNameQualifierSupport();
				final var context = factory.getSqlStringGenerationContext();
				assertThat( context.getDefaultCatalog() )
						.isEqualTo( support.supportsCatalogs() ? Identifier.toIdentifier( "runtime_catalog" ) : null );
				assertThat( context.getDefaultSchema() )
						.isEqualTo( support.supportsSchemas() ? Identifier.toIdentifier( "runtime_schema" ) : null );
				final var fixed = environment.getQualifiedObjectNameFormatter().format(
						new QualifiedTableName(
								support.supportsCatalogs() ? Identifier.toIdentifier( "builder_catalog" ) : null,
								support.supportsSchemas() ? Identifier.toIdentifier( "builder_schema" ) : null,
								Identifier.toIdentifier( "scoped_generator_record" )
						),
						factory.getJdbcServices().getDialect()
				);
				assertThat( ((AbstractEntityPersister) factory.getMappingMetamodel()
						.getEntityDescriptor( ScopedGeneratorRecord.class )).getTableName() ).isEqualTo( fixed );
				final var generator = (SequenceStyleGenerator) factory.getMappingMetamodel()
						.getEntityDescriptor( ScopedGeneratorRecord.class ).getGenerator();
				assertThat( generator.getDatabaseStructure().getPhysicalName().catalogName() ).isNull();
				assertThat( generator.getDatabaseStructure().getPhysicalName().schemaName() ).isNull();
				final var expectedSequence = environment.getQualifiedObjectNameFormatter().format(
						new QualifiedTableName(
								support.supportsCatalogs() ? Identifier.toIdentifier( "runtime_catalog" ) : null,
								support.supportsSchemas() ? Identifier.toIdentifier( "runtime_schema" ) : null,
								Identifier.toIdentifier( "scoped_generator_record_seq" )
						),
						factory.getJdbcServices().getDialect()
				);
				assertThat( generator.getDatabaseStructure().getAllSqlForTests() )
						.isNotEmpty().allSatisfy( sql -> assertThat( sql ).contains( expectedSequence ) );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void strategySuppliedNullInputSchemaRemainsFixedUnderRuntimeDefaults() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.DEFAULT_SCHEMA, "runtime_schema" )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" ).build() ) {
			final var strategy = new PhysicalNamingStrategyStandardImpl() {
				@Override
				public PhysicalName toPhysicalSchemaName(LogicalName name, PhysicalNamingContext context) {
					if ( name != null ) {
						assertThat( name.getText() ).isNotEqualTo( "runtime_schema" );
					}
					return name == null ? context.getPhysicalNameFactory().create( "strategy_schema", true )
							: super.toPhysicalSchemaName( name, context );
				}
			};
			final var metadata = MetadataBuildingTestHelper.buildMetadataWithPhysicalNaming(
					registry,
					new MappingSources().addManagedClass( CustomerRecord.class ),
					strategy
			);
			assertThat( metadata.getEntityBinding( CustomerRecord.class.getName() ).getTable().getSchema() )
					.isEqualTo( "strategy_schema" );
			try ( var factory = SessionFactoryPipeline.build( metadata, new SessionFactoryOptionsCollector() ) ) {
				final var environment = factory.getJdbcServices().getJdbcEnvironment();
				final var expected = environment.getQualifiedObjectNameFormatter().format(
						new QualifiedTableName(
								null,
								Identifier.toIdentifier( "`strategy_schema`" ),
								Identifier.toIdentifier( "CustomerRecord" )
						),
						factory.getJdbcServices().getDialect()
				);
				assertThat( ((AbstractEntityPersister) factory.getMappingMetamodel().getEntityDescriptor( CustomerRecord.class ))
						.getTableName() ).isEqualTo( expected );
			}
		}
	}

	@Entity(name = "ScopedGeneratorRecord")
	@Table(name = "scoped_generator_record", catalog = "builder_catalog", schema = "builder_schema")
	static class ScopedGeneratorRecord {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "scoped_generator_record")
		@SequenceGenerator(name = "scoped_generator_record", sequenceName = "scoped_generator_record_seq")
		Long id;
	}

	private static JdbcEnvironment environment() {
		final var environment = mock( JdbcEnvironment.class );
		final var builder = IdentifierHelperBuilder.from( environment );
		builder.applyReservedWords( "select" );
		when( environment.getIdentifierHelper() ).thenReturn( builder.build() );
		return environment;
	}

	@Entity(name = "CustomerRecord")
	@Table(name = "CustomerRecord")
	static class CustomerRecord {
		@Id long id;
		int orderCount;
		@Column(name = "`MixedCode`") String code;
	}
	@Entity(name = "ImplicitRecord")
	static class ImplicitRecord {
		@Id long id;
	}

}
