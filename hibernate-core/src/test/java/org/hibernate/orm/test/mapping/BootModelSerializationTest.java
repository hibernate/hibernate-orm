package org.hibernate.orm.test.mapping;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Serializable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Instant;
import java.util.Properties;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityResult;
import jakarta.persistence.FieldResult;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.NamedAttributeNode;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.NamedStoredProcedureQuery;
import jakarta.persistence.ParameterMode;
import jakarta.persistence.Table;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.StoredProcedureParameter;
import jakarta.persistence.SqlResultSetMapping;
import jakarta.persistence.ColumnResult;
import jakarta.persistence.ConstructorResult;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;

import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.CollectionType;
import org.hibernate.annotations.GenericGenerator;
import org.hibernate.annotations.IdGeneratorType;
import org.hibernate.annotations.Parameter;
import org.hibernate.annotations.ParamDef;
import org.hibernate.annotations.SortComparator;
import org.hibernate.annotations.SQLInsert;
import org.hibernate.annotations.SQLUpdate;
import org.hibernate.annotations.Type;
import org.hibernate.annotations.ValueGenerationType;
import org.hibernate.annotations.AttributeBinderType;
import org.hibernate.annotations.TypeBinderType;
import org.hibernate.binder.AttributeBinder;
import org.hibernate.binder.AttributeBindingContext;
import org.hibernate.binder.EntityBindingContext;
import org.hibernate.binder.TypeBinder;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.PhysicalNamingStrategyStandardImpl;
import org.hibernate.boot.model.naming.spi.PhysicalNamingContext;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.SimpleAuxiliaryDatabaseObject;
import org.hibernate.boot.pipeline.internal.MappingCustomizations;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.pipeline.internal.source.XmlMappingSource;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.id.GenericGeneratorGeneration;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.boot.Metadata;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.boot.serial.MetadataSerializationException;
import org.hibernate.boot.internal.MetadataImpl;
import org.hibernate.boot.serial.internal.MappingModelGraphIndex;
import org.hibernate.boot.serial.internal.MappingResolutionEnvironmentFingerprint;
import org.hibernate.boot.serial.internal.MappingResolutionSnapshot;
import org.hibernate.boot.serial.internal.BasicValueRestorationRecipe;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.mapping.internal.context.MappingResolutionState;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.GeneratorCreationContext;
import org.hibernate.generator.EventType;
import org.hibernate.generator.EventTypeSets;
import org.hibernate.generator.OnExecutionGenerator;
import org.hibernate.jdbc.Expectation;
import org.hibernate.mapping.BasicValue;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.RootClass;
import org.hibernate.metamodel.model.domain.ManagedDomainType;
import org.hibernate.metamodel.spi.ValueAccess;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.usertype.CompositeUserType;
import org.hibernate.usertype.UserType;

import org.hibernate.orm.test.idgen.GeneratorSettingsImpl;
import org.hibernate.orm.test.mapping.collections.custom.declaredtype.HeadList;
import org.hibernate.orm.test.mapping.collections.custom.declaredtype.HeadListType;
import org.hibernate.orm.test.mapping.collections.custom.declaredtype.IHeadList;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DomainModel( annotatedClasses = {
		BootModelSerializationTest.Publisher.class,
		BootModelSerializationTest.Book.class,
		BootModelSerializationTest.TableGeneratedEntity.class,
		BootModelSerializationTest.CustomGeneratedEntity.class,
		BootModelSerializationTest.GenericGeneratedEntity.class,
		BootModelSerializationTest.GenericStringEntity.class,
		BootModelSerializationTest.GenericIntegerEntity.class,
		BootModelSerializationTest.GenericIntegerIdEntity.class,
		BootModelSerializationTest.GenericAmountEntity.class,
		BootModelSerializationTest.PublicationDetails.class,
		BootModelSerializationTest.SpecialPublicationDetails.class
} )
@ServiceRegistry(settings = {
		@Setting(name = org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_AUTO, value = "create-drop"),
		@Setting(name = org.hibernate.cfg.MappingSettings.METADATA_SERIALIZATION_ENABLED, value = "true")
})
class BootModelSerializationTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@DomainModel(
			annotatedClasses = {
					QualifierArchiveDefault.class,
					QualifierArchiveExplicit.class,
					QualifierArchiveDocument.class
			},
			xmlMappings = {
					"org/hibernate/orm/test/mapping/qualifier-archive-global.orm.xml",
					"org/hibernate/orm/test/mapping/qualifier-archive-document.orm.xml"
			}
	)
	@ServiceRegistry(settings = {
			@Setting(name = org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_AUTO, value = "none"),
			@Setting(name = org.hibernate.cfg.MappingSettings.METADATA_SERIALIZATION_ENABLED, value = "true")
	})
	void qualifierArchivePreservesStoredNames(DomainModelScope scope) throws Exception {
		final var metadata = scope.getDomainModel();
		final var bytes = new ByteArrayOutputStream();
		MetadataSerialization.serialize( metadata ).writeTo( bytes );
		final var captureFile = System.getProperty( "hibernate.test.qualifier.capture" );
		if ( captureFile != null ) {
			assertThat( metadata.getEntityBinding( QualifierArchiveDefault.class.getName() ).getTable().getSchema() )
					.isEqualTo( "archive_global_schema" );
			Files.write( Path.of( captureFile ), bytes.toByteArray() );
		}
		final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) )
				.restore( metadata.getMappingResolutionOptions().getServiceRegistry() );
		final var restoredDefault = restored.getMetadata().getEntityBinding( QualifierArchiveDefault.class.getName() );
		assertThat( restoredDefault.getCustomSqlInsert().sql() )
				.isEqualTo( metadata.getEntityBinding( QualifierArchiveDefault.class.getName() ).getCustomSqlInsert().sql() )
				.contains( "{h-catalog}{h-schema}" );
		assertThat( restoredDefault.getCustomSqlUpdate().sql() ).contains( "{h-domain}" );
		assertThat( restoredDefault.getCustomSqlUpdate().expectation().get() ).isInstanceOf( Expectation.RowCount.class );
		for ( var type : List.of( QualifierArchiveDefault.class, QualifierArchiveExplicit.class, QualifierArchiveDocument.class ) ) {
			final var originalTable = metadata.getEntityBinding( type.getName() ).getTable();
			final var restoredTable = restored.getMetadata().getEntityBinding( type.getName() ).getTable();
			assertThat( restoredTable.getCatalog() ).isEqualTo( originalTable.getCatalog() );
			assertThat( restoredTable.getSchema() ).isEqualTo( originalTable.getSchema() );
			assertThat( restoredTable.getName() ).isEqualTo( originalTable.getName() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@RequiresDialect(H2Dialect.class)
	void preFallbackArchiveRequiresRebuild() throws Exception {
		try ( var input = getClass().getResourceAsStream( "qualifier-pre-fallback.bin" ) ) {
			assertThat( input ).isNotNull();
			assertThatThrownBy( () -> MetadataSerialization.read( input ) )
					.isInstanceOf( MetadataSerializationException.class )
					.hasRootCauseMessage( "Unsupported ORM metadata archive format version: 1; expected 4. Rebuild the archive from mapping sources" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void qualifierFactoriesUseIndependentArchiveDefaults() throws Exception {
		final var strategy = new QualifierArchiveNamingStrategy();
		try ( var registry = qualifierRegistry( strategy, null, null ) ) {
			final var sources = new MappingSources().addManagedClasses(
					QualifierArchiveDefault.class,
					QualifierArchiveExplicit.class,
					QualifierArchiveDocument.class,
					QualifierArchiveSchemaOnly.class,
					QualifierArchiveCatalogOnly.class,
					QualifierArchiveQuoted.class,
					QualifierArchivePartialDocument.class
			);
			for ( var resource : List.of( "global", "document", "partial-document" ) ) {
				sources.addXmlMappingSource( XmlMappingSource.fromResource(
						"org/hibernate/orm/test/mapping/qualifier-archive-" + resource + ".orm.xml"
				) );
			}
			final var auxiliary = new SimpleAuxiliaryDatabaseObject(
					null,
					null,
					null,
					new String[] { "create archive_aux ${catalog}|${schema}" },
					new String[] { "drop archive_aux ${catalog}|${schema}" }
			);
			final int constructionBefore = QualifierArchiveSequenceGenerator.constructions.get();
			final int configureBefore = QualifierArchiveSequenceGenerator.configurations.get();
			final int registrationBefore = QualifierArchiveSequenceGenerator.registrations.get();
			final int initializationBefore = QualifierArchiveSequenceGenerator.initializations.get();
			final int contextStart = QualifierArchiveSequenceGenerator.contexts.size();
			final var expectedContexts = new ArrayList<String>();
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata(
					registry,
					sources,
					new MappingCustomizations(
							null,
							null,
							null,
							null,
							null,
							List.of( auxiliary ),
							null,
							null,
							null,
							null,
							null
					)
			);
			assertThat( QualifierArchiveSequenceGenerator.constructions ).hasValue( constructionBefore + 1 );
			assertThat( QualifierArchiveSequenceGenerator.configurations ).hasValue( configureBefore + 1 );
			assertThat( QualifierArchiveSequenceGenerator.registrations ).hasValue( registrationBefore + 1 );
			assertThat( QualifierArchiveSequenceGenerator.initializations ).hasValue( initializationBefore );
			assertThat( strategy.globalCatalogCalls ).hasValue( 1 );
			assertThat( strategy.globalSchemaCalls ).hasValue( 1 );
			final int namingCalls = strategy.calls.get();
			final int sequenceCalls = strategy.sequenceCalls.get();
			final int attributeCalls = ArchiveAttributeBinder.callCount.get();
			final int typeCalls = ArchiveTypeBinder.callCount.get();
			final int lateCalls = ArchiveTypeBinder.lateCallCount.get();
			assertThat( attributeCalls ).isPositive();
			assertThat( typeCalls ).isPositive();
			assertThat( lateCalls ).isEqualTo( typeCalls );
			final var bytes = new ByteArrayOutputStream();
			MetadataSerialization.serialize( metadata ).writeTo( bytes );
			final var archive = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) );
			try ( var factory = SessionFactoryPipeline.build( metadata, new SessionFactoryOptionsCollector() ) ) {
				assertQualifierFactory( factory, metadata, "archive_global_catalog", "archive_global_schema" );
				expectedContexts.add( qualifierContext( factory.getSqlStringGenerationContext() ) );
			}
			try ( var firstRegistry = qualifierRegistry( strategy, null, "`Archive Runtime Schema A`" );
					var secondRegistry = qualifierRegistry( strategy, "`Archive Runtime Catalog B`", null ) ) {
				final var first = archive.restore( firstRegistry ).getMetadata();
				final var second = archive.restore( secondRegistry ).getMetadata();
				assertThat( strategy.calls ).hasValue( namingCalls );
				assertThat( first.getDatabase() ).isNotSameAs( metadata.getDatabase() ).isNotSameAs( second.getDatabase() );
				assertThat( first.getEntityBinding( QualifierArchiveDefault.class.getName() ).getTable() )
						.isNotSameAs( metadata.getEntityBinding( QualifierArchiveDefault.class.getName() ).getTable() )
						.isNotSameAs( second.getEntityBinding( QualifierArchiveDefault.class.getName() ).getTable() );
				try ( var factory = SessionFactoryPipeline.build( first, new SessionFactoryOptionsCollector() ) ) {
					assertQualifierFactory( factory, first, "archive_global_catalog", "`Archive Runtime Schema A`" );
				expectedContexts.add( qualifierContext( factory.getSqlStringGenerationContext() ) );
				}
				try ( var factory = SessionFactoryPipeline.build( second, new SessionFactoryOptionsCollector() ) ) {
					assertQualifierFactory( factory, second, "`Archive Runtime Catalog B`", "archive_global_schema" );
				expectedContexts.add( qualifierContext( factory.getSqlStringGenerationContext() ) );
				}
			}
			assertThat( QualifierArchiveSequenceGenerator.constructions ).hasValue( constructionBefore + 3 );
			assertThat( QualifierArchiveSequenceGenerator.configurations ).hasValue( configureBefore + 3 );
			assertThat( QualifierArchiveSequenceGenerator.registrations ).hasValue( registrationBefore + 3 );
			assertThat( QualifierArchiveSequenceGenerator.initializations ).hasValue( initializationBefore + 3 );
			assertThat( QualifierArchiveSequenceGenerator.contexts.subList(
					contextStart,
					QualifierArchiveSequenceGenerator.contexts.size()
			) ).containsExactlyElementsOf( expectedContexts );
			assertThat( strategy.calls.get() - strategy.sequenceCalls.get() ).isEqualTo( namingCalls - sequenceCalls );
			// Each restored pooled generator validates its logical sequence name once.
			final int validationCalls = metadata.getDatabase().getDialect().getSequenceSupport().supportsSequences() ? 4 : 0;
			assertThat( strategy.sequenceCalls ).hasValue( sequenceCalls + validationCalls );
			assertThat( strategy.globalCatalogCalls ).hasValue( 1 );
			assertThat( strategy.globalSchemaCalls ).hasValue( 1 );
			assertThat( ArchiveAttributeBinder.callCount ).hasValue( attributeCalls );
			assertThat( ArchiveTypeBinder.callCount ).hasValue( typeCalls );
			assertThat( ArchiveTypeBinder.lateCallCount ).hasValue( lateCalls );
			assertThat( metadata.getEntityBinding( QualifierArchiveDefault.class.getName() ).getTable().getSchema() ).isNull();
			assertThat( metadata.getEntityBinding( QualifierArchiveDefault.class.getName() ).getCustomSqlInsert().sql() )
					.contains( "{h-catalog}{h-schema}" );
		}
	}

	private static StandardServiceRegistry qualifierRegistry(
			QualifierArchiveNamingStrategy strategy,
			String catalog,
			String schema
	) {
		final var builder = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" )
				.applySetting( AvailableSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( AvailableSettings.PHYSICAL_NAMING_STRATEGY, strategy )
				.applySetting( AvailableSettings.PREFERRED_POOLED_OPTIMIZER, "pooled" )
				.applySetting( AvailableSettings.SEQUENCE_INCREMENT_SIZE_MISMATCH_STRATEGY, "exception" );
		if ( catalog != null ) {
			builder.applySetting( AvailableSettings.DEFAULT_CATALOG, catalog );
		}
		if ( schema != null ) {
			builder.applySetting( AvailableSettings.DEFAULT_SCHEMA, schema );
		}
		return builder.build();
	}

	private static void assertQualifierFactory(
			SessionFactoryImplementor factory,
			Metadata metadata,
			String defaultCatalog,
			String defaultSchema
	) {
		final var context = factory.getSqlStringGenerationContext();
		final var support = factory.getJdbcServices().getJdbcEnvironment().getNameQualifierSupport();
		assertThat( context.getDefaultCatalog() )
				.isEqualTo( support.supportsCatalogs() ? Identifier.toIdentifier( defaultCatalog ) : null );
		assertThat( context.getDefaultSchema() )
				.isEqualTo( support.supportsSchemas() ? Identifier.toIdentifier( defaultSchema ) : null );
		for ( var type : List.of(
				QualifierArchiveDefault.class,
				QualifierArchiveExplicit.class,
				QualifierArchiveDocument.class,
				QualifierArchiveSchemaOnly.class,
				QualifierArchiveCatalogOnly.class,
				QualifierArchiveQuoted.class,
				QualifierArchivePartialDocument.class
		) ) {
			String catalog = null;
			String schema = null;
			if ( type == QualifierArchiveExplicit.class ) {
				catalog = "archive_global_catalog";
				schema = "archive_global_schema";
			}
			else if ( type == QualifierArchiveDocument.class ) {
				catalog = "archive_document_catalog";
				schema = "archive_document_schema";
			}
			else if ( type == QualifierArchiveSchemaOnly.class ) {
				schema = "archive_global_schema";
			}
			else if ( type == QualifierArchiveCatalogOnly.class ) {
				catalog = "archive_global_catalog";
			}
			else if ( type == QualifierArchiveQuoted.class ) {
				catalog = "`Archive Fixed Catalog`";
				schema = "`Archive Fixed Schema`";
			}
			else if ( type == QualifierArchivePartialDocument.class ) {
				schema = "archive_document_schema";
			}
			final var table = metadata.getEntityBinding( type.getName() ).getTable();
			assertThat( table.getCatalog() ).isEqualTo( catalog == null ? null : Identifier.toIdentifier( catalog ).getText() );
			assertThat( table.getSchema() ).isEqualTo( schema == null ? null : Identifier.toIdentifier( schema ).getText() );
			final var expected = qualifierName(
					factory,
					catalog == null ? defaultCatalog : catalog,
					schema == null ? defaultSchema : schema,
					table.getName()
			);
			final var persister = (AbstractEntityPersister) factory.getMappingMetamodel().getEntityDescriptor( type );
			assertThat( persister.getTableName() ).isEqualTo( expected );
		}
		final var defaultPersister = (AbstractEntityPersister) factory.getMappingMetamodel()
				.getEntityDescriptor( QualifierArchiveDefault.class );
		final var defaultTable = qualifierName( factory, defaultCatalog, defaultSchema, "qualifier_archive_default" );
		assertThat( defaultPersister.getTableMappings()[0].getInsertCustomSql() )
				.isEqualTo( "insert into " + defaultTable + " (label, id) values (?, ?)" );
		assertThat( defaultPersister.getTableMappings()[0].getUpdateCustomSql() )
				.isEqualTo( "update " + defaultTable + " set label=? where id=?" );
		for ( var type : List.of( QualifierArchiveDefault.class, QualifierArchiveExplicit.class ) ) {
			final var candidate = factory.getMappingMetamodel().getEntityDescriptor( type ).getGenerator();
			final var generator = (SequenceStyleGenerator) (candidate instanceof GenericGeneratorGeneration generic
					? generic.getDelegate() : candidate);
			final boolean explicit = type == QualifierArchiveExplicit.class;
			final var expected = qualifierName(
					factory,
					explicit ? "archive_global_catalog" : defaultCatalog,
					explicit ? "archive_global_schema" : defaultSchema,
					(generator.getDatabaseStructure().isPhysicalSequence() ? "stored_" : "")
							+ (explicit ? "qualifier_archive_explicit_seq" : "qualifier_archive_default_seq")
			);
			assertThat( generator.getDatabaseStructure().getAllSqlForTests() )
					.isNotEmpty().allSatisfy( sql -> assertThat( sql ).contains( expected ) );
		}
		final var auxiliary = metadata.getDatabase().getAuxiliaryDatabaseObjects();
		assertThat( auxiliary ).hasSize( 1 );
		final var suffix = (context.getDefaultCatalog() == null ? "" : context.getDefaultCatalog().getText())
				+ "|" + (context.getDefaultSchema() == null ? "" : context.getDefaultSchema().getText());
		assertThat( auxiliary.iterator().next().sqlCreateStrings( context ) ).containsExactly( "create archive_aux " + suffix );
		assertThat( auxiliary.iterator().next().sqlDropStrings( context ) ).containsExactly( "drop archive_aux " + suffix );
	}

	private static String qualifierName(
			SessionFactoryImplementor factory,
			String catalog,
			String schema,
			String object
	) {
		final var environment = factory.getJdbcServices().getJdbcEnvironment();
		final var support = environment.getNameQualifierSupport();
		return environment.getQualifiedObjectNameFormatter().format(
				new QualifiedTableName(
						support.supportsCatalogs() ? Identifier.toIdentifier( catalog ) : null,
						support.supportsSchemas() ? Identifier.toIdentifier( schema ) : null,
						Identifier.toIdentifier( object )
				),
				factory.getJdbcServices().getDialect()
		);
	}

	private static String qualifierContext(SqlStringGenerationContext context) {
		return (context.getDefaultCatalog() == null ? "" : context.getDefaultCatalog().getText())
				+ "|" + (context.getDefaultSchema() == null ? "" : context.getDefaultSchema().getText());
	}

	public static class QualifierArchiveSequenceGenerator extends SequenceStyleGenerator {
		private static final AtomicInteger constructions = new AtomicInteger();
		private static final AtomicInteger configurations = new AtomicInteger();
		private static final AtomicInteger registrations = new AtomicInteger();
		private static final AtomicInteger initializations = new AtomicInteger();
		private static final List<String> contexts = new ArrayList<>();

		public QualifierArchiveSequenceGenerator() {
			constructions.incrementAndGet();
		}

		@Override
		public void configure(GeneratorCreationContext context, Properties parameters) {
			configurations.incrementAndGet();
			super.configure( context, parameters );
		}

		@Override
		public void registerExportables(Database database) {
			registrations.incrementAndGet();
			super.registerExportables( database );
		}

		@Override
		public void initialize(SqlStringGenerationContext context) {
			initializations.incrementAndGet();
			contexts.add( qualifierContext( context ) );
			super.initialize( context );
		}
	}

	public static class QualifierArchiveNamingStrategy extends PhysicalNamingStrategyStandardImpl {
		private final AtomicInteger calls = new AtomicInteger();
		private final AtomicInteger sequenceCalls = new AtomicInteger();
		private final AtomicInteger globalCatalogCalls = new AtomicInteger();
		private final AtomicInteger globalSchemaCalls = new AtomicInteger();

		@Override
		public PhysicalName toPhysicalCatalogName(LogicalName name, PhysicalNamingContext context) {
			calls.incrementAndGet();
			if ( name != null && !name.isExplicit() && name.getText().equals( "archive_global_catalog" ) ) {
				globalCatalogCalls.incrementAndGet();
			}
			return super.toPhysicalCatalogName( name, context );
		}

		@Override
		public PhysicalName toPhysicalSchemaName(LogicalName name, PhysicalNamingContext context) {
			calls.incrementAndGet();
			if ( name != null && !name.isExplicit() && name.getText().equals( "archive_global_schema" ) ) {
				globalSchemaCalls.incrementAndGet();
			}
			return super.toPhysicalSchemaName( name, context );
		}

		@Override
		public PhysicalName toPhysicalTableName(LogicalName name, PhysicalNamingContext context) {
			calls.incrementAndGet();
			return super.toPhysicalTableName( name, context );
		}

		@Override
		public PhysicalName toPhysicalSequenceName(LogicalName name, PhysicalNamingContext context) {
			calls.incrementAndGet();
			sequenceCalls.incrementAndGet();
			return context.getPhysicalNameFactory().create( "stored_" + name.getText(), name.isQuoted() );
		}

		@Override
		public PhysicalName toPhysicalColumnName(LogicalName name, PhysicalNamingContext context) {
			calls.incrementAndGet();
			return super.toPhysicalColumnName( name, context );
		}
	}

	@Entity(name = "QualifierArchiveSchemaOnly")
	@Table(name = "qualifier_archive_schema_only", schema = "archive_global_schema")
	public static class QualifierArchiveSchemaOnly {
		@Id Long id;
	}

	@Entity(name = "QualifierArchiveCatalogOnly")
	@Table(name = "qualifier_archive_catalog_only", catalog = "archive_global_catalog")
	public static class QualifierArchiveCatalogOnly {
		@Id Long id;
	}

	@Entity(name = "QualifierArchiveQuoted")
	@Table(name = "qualifier_archive_quoted", catalog = "`Archive Fixed Catalog`", schema = "`Archive Fixed Schema`")
	public static class QualifierArchiveQuoted {
		@Id Long id;
	}

	@Entity(name = "QualifierArchivePartialDocument")
	public static class QualifierArchivePartialDocument {
		@Id Long id;
	}

	@ArchiveTypeBinding
	@Entity(name = "QualifierArchiveDefault")
	@Table(name = "qualifier_archive_default")
	@SQLInsert(sql = "insert into {h-catalog}{h-schema}qualifier_archive_default (label, id) values (?, ?)")
	@SQLUpdate(
			sql = "update {h-domain}qualifier_archive_default set label=? where id=?",
			verify = Expectation.RowCount.class
	)
	public static class QualifierArchiveDefault {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE)
		@GenericGenerator(
				type = QualifierArchiveSequenceGenerator.class,
				parameters = @Parameter(name = SequenceStyleGenerator.SEQUENCE_PARAM, value = "qualifier_archive_default_seq")
		)
		Long id;
		@ArchiveAttributeBinding
		String label;
	}

	@Entity(name = "QualifierArchiveExplicit")
	@Table(name = "qualifier_archive_explicit", catalog = "archive_global_catalog", schema = "archive_global_schema")
	public static class QualifierArchiveExplicit {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "qualifier_archive_explicit_generator")
		@SequenceGenerator(
				name = "qualifier_archive_explicit_generator",
				sequenceName = "qualifier_archive_explicit_seq",
				catalog = "archive_global_catalog",
				schema = "archive_global_schema"
		)
		Long id;
		String label;
	}

	@Entity(name = "QualifierArchiveDocument")
	public static class QualifierArchiveDocument {
		@Id
		Long id;
		String label;
	}

	@Test
	void serializationRequiresFactoryReadyMetadata(DomainModelScope scope) {
		final var resolved = (ResolvedMappingImplementor) scope.getDomainModel();
		assertThatThrownBy( () -> MetadataSerialization.serialize( resolved.getResolvedMapping().metadata() ) )
				.isInstanceOf( IllegalArgumentException.class )
				.hasMessageContaining( "factory-ready" );
	}

	@Test
	void restorationRejectsMissingAndUnknownResolutionRoles(DomainModelScope scope) {
		final var resolved = (ResolvedMappingImplementor) scope.getDomainModel();
		final var product = resolved.getResolvedMapping();
		final var metadata = (MetadataImpl) product.metadata();
		final var snapshot = product.mappingResolutionDetailsCollector().freeze( metadata );

		final MappingRole existingRole = snapshot.basicValueRecipes().keySet().iterator().next();
		final var missingRecipe = new LinkedHashMap<>( snapshot.basicValueRecipes() );
		missingRecipe.remove( existingRole );
		assertThatThrownBy( () -> restoreSnapshot(
				new MappingResolutionSnapshot( missingRecipe, snapshot.environmentFingerprint() ),
				metadata
		) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessageContaining( existingRole.getFullPath() );

		final var unknownRole = new LinkedHashMap<>( snapshot.basicValueRecipes() );
		final MappingRole missingRole = MappingRole.entity( "missing" ).appendAttribute( "value" );
		unknownRole.put( missingRole, snapshot.basicValueRecipes().get( existingRole ) );
		assertThatThrownBy( () -> restoreSnapshot(
				new MappingResolutionSnapshot( unknownRole, snapshot.environmentFingerprint() ),
				metadata
		) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessageContaining( missingRole.getFullPath() );
	}

	@Test
	void restorationRejectsIncompatibleResolutionEnvironment(DomainModelScope scope) {
		final var product = ( (ResolvedMappingImplementor) scope.getDomainModel() ).getResolvedMapping();
		final var snapshot = product.mappingResolutionDetailsCollector().freeze( (MetadataImpl) product.metadata() );
		final var expected = snapshot.environmentFingerprint();
		final var incompatible = new MappingResolutionEnvironmentFingerprint(
				"org.example.IncompatibleDialect",
				expected.preferredBooleanJdbcType(),
				expected.preferredDurationJdbcType(),
				expected.preferredUuidJdbcType(),
				expected.preferredInstantJdbcType(),
				expected.preferredArrayJdbcType(),
				expected.preferJavaTimeJdbcTypes(),
				expected.preferNativeEnumTypes(),
				expected.preferLocaleLanguageTag(),
				expected.defaultTimeZoneStorage(),
				expected.wrapperArrayHandling(),
				expected.nationalizedCharacterData(),
				expected.legacyXmlFormat()
		);
		assertThatThrownBy( () -> restoreSnapshot(
				new MappingResolutionSnapshot( snapshot.basicValueRecipes(), incompatible ),
				(MetadataImpl) product.metadata()
		) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessageContaining( "Incompatible mapping-resolution environment" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void recipeTypeParametersAreDefensivelyCopied(DomainModelScope scope) {
		final var product = ((ResolvedMappingImplementor) scope.getDomainModel()).getResolvedMapping();
		final var original = product.mappingResolutionDetailsCollector().freeze( (MetadataImpl) product.metadata() )
				.basicValueRecipes().values().iterator().next();
		final var parameters = new Properties();
		parameters.setProperty( "archive_probe", "captured" );
		final var recipe = new BasicValueRestorationRecipe(
				original.source(),
				original.role(),
				original.ownerName(),
				original.propertyName(),
				original.softDelete(),
				original.softDeleteStrategy(),
				parameters,
				original.explicitTypeName(),
				original.converter(),
				original.timeZoneStorageType(),
				original.enumerationStyle(),
				original.temporalPrecision(),
				original.jdbcTypeCode(),
				original.resolvedJavaTypeName(),
				original.explicitJavaTypeDescriptorClassName(),
				original.explicitJdbcTypeDescriptorClassName(),
				original.explicitMutabilityPlanClassName(),
				original.attributeImmutable(),
				original.attributeMutabilityPlanClassName()
		);
		parameters.setProperty( "archive_probe", "mutated input" );
		recipe.typeParameters().setProperty( "archive_probe", "mutated result" );
		assertThat( recipe.typeParameters().getProperty( "archive_probe" ) ).isEqualTo( "captured" );
	}

	@Test
	void restorationReportsMissingConverterClassWithMappingRole(DomainModelScope scope) {
		final var product = ( (ResolvedMappingImplementor) scope.getDomainModel() ).getResolvedMapping();
		final var metadata = (MetadataImpl) product.metadata();
		final var snapshot = product.mappingResolutionDetailsCollector().freeze( metadata );
		final var recipes = new LinkedHashMap<>( snapshot.basicValueRecipes() );
		final var converterEntry = recipes.entrySet().stream()
				.filter( entry -> entry.getValue().converter() != null )
				.findFirst()
				.orElseThrow();
		final var recipe = converterEntry.getValue();
		recipes.put(
				converterEntry.getKey(),
				new org.hibernate.boot.serial.internal.BasicValueRestorationRecipe(
						recipe.source(),
						recipe.role(),
						recipe.ownerName(),
						recipe.propertyName(),
						recipe.softDelete(),
						recipe.softDeleteStrategy(),
						recipe.typeParameters(),
						recipe.explicitTypeName(),
						new org.hibernate.boot.serial.internal.AttributeConverterRestorationRecipe(
								"org.example.MissingConverter",
								null, null, null, false, null
						),
						recipe.timeZoneStorageType(),
						recipe.enumerationStyle(),
						recipe.temporalPrecision(),
						recipe.jdbcTypeCode(),
						recipe.resolvedJavaTypeName(),
						recipe.explicitJavaTypeDescriptorClassName(),
						recipe.explicitJdbcTypeDescriptorClassName(),
						recipe.explicitMutabilityPlanClassName(),
						recipe.attributeImmutable(),
						recipe.attributeMutabilityPlanClassName()
				)
		);

		assertThatThrownBy( () -> restoreSnapshot(
				new MappingResolutionSnapshot( recipes, snapshot.environmentFingerprint() ),
				metadata
		) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessageContaining( converterEntry.getKey().getFullPath() )
				.hasMessageContaining( "attribute converter" )
				.hasMessageContaining( "org.example.MissingConverter" );
	}

	private static void restoreSnapshot(MappingResolutionSnapshot snapshot, MetadataImpl metadata) {
		final var buildingContext = metadata.getTypeConfiguration().getMetadataBuildingContext();
		snapshot.restore(
				metadata,
				buildingContext.getServiceComponents(),
				new MappingResolutionState(
						metadata,
						metadata.getDatabase(),
						metadata.getMappingResolutionOptions(),
						buildingContext.getTypeDefinitionRegistry()
				),
				buildingContext
		);
	}

	@Test
	void restoredMetadataCanBuildSessionFactory(DomainModelScope scope) {
		final var archiveBytes = new ByteArrayOutputStream();
		MetadataSerialization.serialize( scope.getDomainModel() ).writeTo( archiveBytes );
		final var restored = MetadataSerialization.read( new ByteArrayInputStream( archiveBytes.toByteArray() ) ).restore(
				scope.getDomainModel().getMappingResolutionOptions().getServiceRegistry()
		);
		assertGenericValueResolution( restored.getMetadata(), GenericStringEntity.class );
		assertGenericValueResolution( restored.getMetadata(), GenericIntegerEntity.class );
		assertGenericMappedSuperclassResolution( restored.getMetadata() );

		try ( var sessionFactory = restored.buildSessionFactory() ) {
			final var genericEntityType = sessionFactory.getMetamodel().entity( GenericStringEntity.class );
			assertThat( ( (ManagedDomainType<?>) genericEntityType )
					.findConcreteGenericAttribute( "genericValue" ).getJavaType() ).isEqualTo( String.class );
			final var secondGenericEntityType = sessionFactory.getMetamodel().entity( GenericIntegerEntity.class );
			assertThat( ( (ManagedDomainType<?>) secondGenericEntityType )
					.findConcreteGenericAttribute( "genericValue" ).getJavaType() ).isEqualTo( Integer.class );
			final var genericIdType = sessionFactory.getMetamodel().entity( GenericIntegerIdEntity.class );
			assertThat( ( (ManagedDomainType<?>) genericIdType )
					.findConcreteGenericAttribute( "id" ).getJavaType() ).isEqualTo( Integer.class );
			final var genericAmountType = sessionFactory.getMetamodel().embeddable( GenericAmount.class );
			assertThat( ( (ManagedDomainType<?>) genericAmountType )
					.findConcreteGenericAttribute( "amount" ).getJavaType() ).isEqualTo( BigDecimal.class );
			assertThat( BootModelSerializationTest_.GenericMappedSuper_.id ).isNotNull();
			assertThat( BootModelSerializationTest_.GenericMappedSuper_.genericValue ).isNotNull();
			assertThat( BootModelSerializationTest_.GenericIdentifierMappedSuper_.id ).isNotNull();
			try ( var session = sessionFactory.openSession() ) {
				final var transaction = session.beginTransaction();
				final var publisher = new Publisher();
				publisher.id = 1;
				publisher.name = "Hibernate";
				final var book = new Book();
				book.title = "Hibernate ORM";
				book.slug = new Slug( "hibernate-orm" );
				book.author = new AuthorName( "Steve", "Ebersole" );
				book.publisher = publisher;
				book.isbn = new Isbn();
				book.isbn.groupCode = "978";
				book.isbn.publisherCode = "Red Hat";
				book.publicationDetails = new PublicationDetails();
				book.publicationDetails.imprint = "Hibernate";
				book.tags = new TreeSet<>( List.of( "orm", "java" ) );
				book.customTags = new HeadList<>();
				book.customTags.addAll( List.of( "archive", "type" ) );
				session.persist( publisher );
				session.persist( book );
				session.persist( new TableGeneratedEntity() );
				session.persist( new CustomGeneratedEntity() );
				session.persist( new GenericGeneratedEntity() );
				transaction.commit();
			}
			try ( var session = sessionFactory.openSession() ) {
				final Book book = session.createQuery( "from Book", Book.class ).getSingleResult();
				assertThat( book.title ).isEqualTo( "Hibernate ORM" );
				assertThat( book.slug ).isEqualTo( new Slug( "hibernate-orm" ) );
				assertThat( book.generatedValue ).isEqualTo( "archive-restored" );
				assertThat( book.generatedAt ).isNotNull();
				assertThat( book.author ).isEqualTo( new AuthorName( "Steve", "Ebersole" ) );
				assertThat( book.tags ).containsExactly( "orm", "java" );
				assertThat( book.customTags ).containsExactly( "archive", "type" );
			}
		}
	}

	private static void assertGenericMappedSuperclassResolution(Metadata metadata) {
		final var resolvedMapping = (ResolvedMappingImplementor) metadata;
		boolean found = false;
		for ( var mappedSuperclass : resolvedMapping.getResolvedMapping().metadata().getMappedSuperclassMappingsCopy() ) {
			for ( var property : mappedSuperclass.getDeclaredProperties() ) {
				if ( property.getName().equals( "genericValue" ) ) {
					found = true;
					assertThat( ( (BasicValue) property.getValue() ).getResolution() )
							.as(
									"mapped-superclass declaration resolution for %s on %s",
									mappedSuperclass.getClassName(),
									mappedSuperclass.getSuperPersistentClass()
							)
							.isNotNull();
				}
			}
		}
		assertThat( found ).isTrue();
	}

	private static void assertGenericValueResolution(Metadata metadata, Class<?> entityClass) {
		final var resolvedMapping = (ResolvedMappingImplementor) metadata;
		final var binding = resolvedMapping.getResolvedMapping().metadata().getEntityBinding( entityClass.getName() );
		final var property = binding.getProperty( "genericValue" );
		assertThat( ( (BasicValue) property.getValue() ).getResolution() )
				.as( "resolution for %s at %s", entityClass.getName(), property.getMappingRole() )
				.isNotNull();
		for ( var declaredProperty : binding.getDeclaredProperties() ) {
			if ( declaredProperty.getName().equals( "genericValue" ) ) {
				assertThat( ( (BasicValue) declaredProperty.getValue() ).getResolution() )
						.as(
								"declared resolution for %s at %s (generic=%s, specialization=%s)",
								entityClass.getName(),
								declaredProperty.getMappingRole(),
								declaredProperty.isGeneric(),
								declaredProperty.isGenericSpecialization()
						)
						.isNotNull();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void metadataCanBeRestoredFromExplicitSerialForm(DomainModelScope scope) {
		final MetadataImplementor domainModel = scope.getDomainModel();
		final int attributeBinderCalls = ArchiveAttributeBinder.callCount.get();
		final int typeBinderCalls = ArchiveTypeBinder.callCount.get();
		final int lateBinderCalls = ArchiveTypeBinder.lateCallCount.get();
		assertThat( lateBinderCalls ).isEqualTo( typeBinderCalls );
		assertThat( attributeBinderCalls ).isPositive();
		assertThat( typeBinderCalls ).isPositive();
		final var serialForm = MetadataSerialization.serialize( domainModel );
		final var archiveBytes = new ByteArrayOutputStream();
		serialForm.writeTo( archiveBytes );

		final var readSerialForm = MetadataSerialization.read(
				new ByteArrayInputStream( archiveBytes.toByteArray() )
		);
		final var restoredProduct = readSerialForm.restore(
				domainModel.getMappingResolutionOptions().getServiceRegistry()
		);
		final var restoredView = restoredProduct.getMetadata();
		assertThat( restoredView ).isInstanceOf( ResolvedMappingImplementor.class );
		final var restoredResolvedMapping = (ResolvedMappingImplementor) restoredView;
		final MetadataImpl restored = (MetadataImpl) restoredResolvedMapping.getResolvedMapping().metadata();
		assertThatThrownBy( () -> restored.getBootstrapContext().getTypeConfiguration()
				.getMetadataBuildingContext().getObjectNameNormalizer() )
				.isInstanceOf( IllegalStateException.class )
				.hasMessage( "Restored metadata has resolved names and does not support name normalization" );
		assertThat( MappingModelGraphIndex.from( restored ).basicValuesByRole().values() )
				.flatExtracting( values -> values )
				.allSatisfy( value -> assertThat( value.getResolution() ).isNotNull() );

		final PersistentClass originalBook = domainModel.getEntityBindings()
				.stream()
				.filter( binding -> binding.getClassName().equals( Book.class.getName() ) )
				.findFirst()
				.orElseThrow();
		final PersistentClass restoredBook = restored.getEntityBinding( originalBook.getEntityName() );
		assertThat( ArchiveAttributeBinder.callCount ).hasValue( attributeBinderCalls );
		assertThat( ArchiveTypeBinder.callCount ).hasValue( typeBinderCalls );
		assertThat( ArchiveTypeBinder.lateCallCount ).hasValue( lateBinderCalls );
		assertThat( restoredBook.getBatchSize() ).isEqualTo( 19 );
		assertThat( restoredBook.getProperty( "title" ).isUpdatable() ).isFalse();
		final var restoredTitle = (BasicValue) restoredBook.getProperty( "title" ).getValue();
		assertThat( restoredTitle.getJpaAttributeConverterDescriptor() ).isNull();
		assertThat( restoredTitle.resolve().getValueConverter() ).isNotNull();
		assertThat( restoredTitle.resolve().getDomainJavaType().getJavaTypeClass() ).isEqualTo( String.class );
		assertThat( restoredTitle.resolve().getRelationalJavaType().getJavaTypeClass() ).isEqualTo( String.class );
		assertThat( restoredBook.getTable().getName() ).isEqualTo( originalBook.getTable().getName() );
		assertThat( restoredBook.getClassDetails() ).isNotSameAs( originalBook.getClassDetails() );
		assertThat( restoredBook.getClassDetails().getClassName() )
				.isEqualTo( Book.class.getName() );
		assertThat( restored.getBootstrapContext().getModelsContext().getClassDetailsRegistry()
				.findClassDetails( Book.class.getName() ) )
				.isSameAs( restoredBook.getClassDetails() );
		assertThat( restored.getNamedHqlQueryMapping( "books" ).getRegistrationName() ).isEqualTo( "books" );
		assertThat( restored.getNamedNativeQueryMapping( "nativeBooks" ).getRegistrationName() ).isEqualTo( "nativeBooks" );
		assertThat( restored.getNamedProcedureCallMapping( "bookProcedure" ).getProcedureName() ).isEqualTo( "find_book" );
		assertThat( restored.getFetchProfile( "book.publisher" ).getFetches() ).hasSize( 1 );
		assertThat( restored.getFilterDefinition( "titleFilter" ).getParameterNames() )
				.containsExactlyInAnyOrder( "title", "slug" );
		assertThat( restored.getFilterDefinition( "titleFilter" ).getParameterResolver( "title" ).get() )
				.isEqualTo( "Hibernate" );
		assertThat( restored.getFilterDefinition( "titleFilter" ).getParameterJdbcMapping( "slug" ) )
				.isInstanceOfSatisfying(
						org.hibernate.type.CustomType.class,
						mapping -> assertThat( mapping.getJavaTypeDescriptor().getJavaTypeClass() )
								.isEqualTo( Slug.class )
				);
		assertThat( restored.getResultSetMapping( "book-title" ) ).isNotNull();
		assertThat( restored.getNamedEntityGraph( "book.graph" ) ).isNotNull();
		assertThat( restored.getCollectionBinding( Book.class.getName() + ".tags" ).getComparator() )
				.isInstanceOf( ReverseComparator.class );
		assertThat( restored.getCollectionBinding( Book.class.getName() + ".customTags" ).getCollectionType() )
				.isInstanceOfSatisfying(
						org.hibernate.type.CustomCollectionType.class,
						type -> assertThat( type.getUserType() ).isInstanceOf( HeadListType.class )
				);
		final var restoredPublicationDetails = restored.getComposites().stream()
				.filter( component -> PublicationDetails.class.getName().equals( component.getComponentClassName() ) )
				.findFirst()
				.orElseThrow();
		assertThat( restoredPublicationDetails.getDiscriminatorType() ).isNotNull();
		assertThat( restored.getEmbeddableDiscriminatorTypesMap() )
				.containsEntry( PublicationDetails.class, restoredPublicationDetails.getDiscriminatorType() );
		final var restoredCompositeUserType =
				( (org.hibernate.mapping.Component) restoredBook.getProperty( "author" ).getValue() )
						.getCompositeUserType();
		assertThat( restoredCompositeUserType ).isInstanceOf( AuthorNameCompositeUserType.class );
		assertThat( restored.getDatabase().getNamespaces() )
				.flatExtracting( namespace -> namespace.getTables() )
				.anyMatch( table -> table.getName().equals( "table_identifier" ) );
		final var customGeneratedBinding =
				(RootClass) restored.getEntityBinding( CustomGeneratedEntity.class.getName() );
		assertThat( customGeneratedBinding.getIdentifier() )
				.isInstanceOfSatisfying( org.hibernate.mapping.SimpleValue.class, identifier ->
						assertThat( identifier.getCustomIdGeneratorCreator() ).isNotNull() );
		final var genericGeneratedBinding =
				(RootClass) restored.getEntityBinding( GenericGeneratedEntity.class.getName() );
		assertThat( genericGeneratedBinding.getIdentifier() )
				.isInstanceOfSatisfying( org.hibernate.mapping.SimpleValue.class, identifier ->
						assertThat( identifier.getCustomIdGeneratorCreator() ).isNotNull() );

		assertThat( createIdentifierGenerator( customGeneratedBinding, restored ) )
				.isInstanceOf( CustomIdGenerator.class );
	}

	private static org.hibernate.generator.Generator createIdentifierGenerator(
			RootClass entityBinding,
			MetadataImpl metadata) {
		return GeneratorSettingsImpl.createIdentifierGenerator(
				entityBinding.getIdentifier(),
				metadata.getDatabase().getDialect(),
				entityBinding,
				entityBinding.getIdentifierProperty(),
				metadata
		);
	}

	@Entity(name = "Publisher")
	public static class Publisher {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "Book")
	@ArchiveTypeBinding
	@NamedQuery(name = "books", query = "from Book")
	@NamedNativeQuery(name = "nativeBooks", query = "select title from Book", resultSetMapping = "book-title")
	@NamedStoredProcedureQuery(
			name = "bookProcedure",
			procedureName = "find_book",
			parameters = @StoredProcedureParameter(name = "id", type = Integer.class, mode = ParameterMode.IN)
	)
	@NamedEntityGraph(name = "book.graph", attributeNodes = @NamedAttributeNode("publisher"))
	@SqlResultSetMapping(
			name = "book-title",
			columns = @ColumnResult(name = "title"),
			classes = @ConstructorResult(
					targetClass = TitleProjection.class,
					columns = @ColumnResult(name = "title")
			),
			entities = @EntityResult(
					entityClass = Book.class,
					fields = @FieldResult(name = "title", column = "title")
			)
	)
	@FetchProfile(name = "book.publisher", fetchOverrides = @FetchProfile.FetchOverride(
			entity = Book.class,
			association = "publisher",
			mode = FetchMode.JOIN
	))
	@FilterDef(name = "titleFilter", parameters = {
			@ParamDef(name = "title", type = String.class, resolver = TitleSupplier.class),
			@ParamDef(name = "slug", type = SlugUserType.class)
	})
	public static class Book {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE)
		private Integer id;
		@Convert(converter = TitleConverter.class)
		@ArchiveAttributeBinding
		private String title;
		@Type(SlugUserType.class)
		private Slug slug;
		@ArchiveGenerated("archive-restored")
		private String generatedValue;
		@DatabaseGenerated
		private Instant generatedAt;
		@CompositeType(AuthorNameCompositeUserType.class)
		private AuthorName author;
		@Embedded
		private Isbn isbn;
		@Embedded
		private PublicationDetails publicationDetails;
		@ManyToOne
		private Publisher publisher;
		@ElementCollection
		@SortComparator(ReverseComparator.class)
		private SortedSet<String> tags;
		@ElementCollection
		@CollectionType(type = HeadListType.class)
		private IHeadList<String> customTags;
	}

	public static class TitleSupplier implements Supplier<String> {
		@Override
		public String get() {
			return "Hibernate";
		}
	}

	public record TitleProjection(String title) {
	}

	@Target(java.lang.annotation.ElementType.FIELD)
	@Retention(RetentionPolicy.RUNTIME)
	@AttributeBinderType(binder = ArchiveAttributeBinder.class)
	public @interface ArchiveAttributeBinding {
	}

	public static class ArchiveAttributeBinder implements AttributeBinder<ArchiveAttributeBinding> {
		private static final AtomicInteger callCount = new AtomicInteger();

		@Override
		public void bind(ArchiveAttributeBinding annotation, AttributeBindingContext context) {
			callCount.incrementAndGet();
			context.getProperty().setUpdatable( false );
		}
	}

	@Target(java.lang.annotation.ElementType.TYPE)
	@Retention(RetentionPolicy.RUNTIME)
	@TypeBinderType(binder = ArchiveTypeBinder.class)
	public @interface ArchiveTypeBinding {
	}

	public static class ArchiveTypeBinder implements TypeBinder<ArchiveTypeBinding> {
		private static final AtomicInteger callCount = new AtomicInteger();
		private static final AtomicInteger lateCallCount = new AtomicInteger();

		@Override
		public void bind(ArchiveTypeBinding annotation, EntityBindingContext context) {
			callCount.incrementAndGet();
			context.getPersistentClass().setBatchSize( 19 );
			context.afterMappingBound( completed -> {
				assertThat( completed.getPersistentClass() ).isSameAs( context.getPersistentClass() );
				lateCallCount.incrementAndGet();
			} );
		}
	}

	public static class TitleConverter implements AttributeConverter<CharSequence, String> {
		@Override
		public String convertToDatabaseColumn(CharSequence attribute) {
			return attribute == null ? null : attribute.toString();
		}

		@Override
		public CharSequence convertToEntityAttribute(String dbData) {
			return dbData;
		}
	}

	public record Slug(String value) implements Serializable {
	}

	public static class SlugUserType implements UserType<Slug> {
		@Override
		public int getSqlType() {
			return Types.VARCHAR;
		}

		@Override
		public Class<Slug> returnedClass() {
			return Slug.class;
		}

		@Override
		public Slug nullSafeGet(
				java.sql.ResultSet resultSet,
				int position,
				WrapperOptions options) throws java.sql.SQLException {
			final String value = resultSet.getString( position );
			return value == null ? null : new Slug( value );
		}

		@Override
		public void nullSafeSet(
				java.sql.PreparedStatement statement,
				Slug value,
				int index,
				WrapperOptions options) throws java.sql.SQLException {
			if ( value == null ) {
				statement.setNull( index, Types.VARCHAR );
			}
			else {
				statement.setString( index, value.value() );
			}
		}

		@Override
		public Slug deepCopy(Slug value) {
			return value;
		}

		@Override
		public boolean isMutable() {
			return false;
		}
	}

	@ValueGenerationType(generatedBy = ArchiveValueGenerator.class)
	@Retention(RetentionPolicy.RUNTIME)
	@Target({ java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.METHOD })
	public @interface ArchiveGenerated {
		String value();
	}

	public static class ArchiveValueGenerator implements BeforeExecutionGenerator {
		private final String value;

		public ArchiveValueGenerator(ArchiveGenerated configuration) {
			value = configuration.value();
		}

		@Override
		public Object generate(
				SharedSessionContractImplementor session,
				Object owner,
				Object currentValue,
				EventType eventType) {
			return value;
		}

		@Override
		public EnumSet<EventType> getEventTypes() {
			return EventTypeSets.INSERT_ONLY;
		}
	}

	@ValueGenerationType(generatedBy = DatabaseValueGenerator.class)
	@Retention(RetentionPolicy.RUNTIME)
	@Target({ java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.METHOD })
	public @interface DatabaseGenerated {
	}

	public static class DatabaseValueGenerator implements OnExecutionGenerator {
		@Override
		public EnumSet<EventType> getEventTypes() {
			return EventTypeSets.INSERT_ONLY;
		}

		@Override
		public boolean referenceColumnsInSql(Dialect dialect) {
			return true;
		}

		@Override
		public boolean writePropertyValue() {
			return false;
		}

		@Override
		public String[] getReferencedColumnValues(Dialect dialect) {
			return new String[] { dialect.getCurrentTemporalSupport().currentTimestamp() };
		}
	}

	public static class ReverseComparator implements Comparator<String> {
		@Override
		public int compare(String first, String second) {
			return second.compareTo( first );
		}
	}

	public record AuthorName(String firstName, String lastName) implements Serializable {
	}

	public static class AuthorNameMapper {
		private String firstName;
		private String lastName;
	}

	public static class AuthorNameCompositeUserType implements CompositeUserType<AuthorName> {
		@Override
		public Object getPropertyValue(AuthorName component, int property) {
			return switch ( property ) {
				case 0 -> component.firstName();
				case 1 -> component.lastName();
				default -> throw new IllegalArgumentException( "Unexpected property index " + property );
			};
		}

		@Override
		public AuthorName instantiate(ValueAccess values) {
			return new AuthorName(
					values.getValue( 0, String.class ),
					values.getValue( 1, String.class )
			);
		}

		@Override
		public Class<?> embeddable() {
			return AuthorNameMapper.class;
		}

		@Override
		public Class<AuthorName> returnedClass() {
			return AuthorName.class;
		}

		@Override
		public boolean equals(AuthorName x, AuthorName y) {
			return java.util.Objects.equals( x, y );
		}

		@Override
		public int hashCode(AuthorName x) {
			return x.hashCode();
		}

		@Override
		public AuthorName deepCopy(AuthorName value) {
			return value;
		}

		@Override
		public boolean isMutable() {
			return false;
		}

		@Override
		public Serializable disassemble(AuthorName value) {
			return value;
		}

		@Override
		public AuthorName assemble(Serializable cached, Object owner) {
			return (AuthorName) cached;
		}

		@Override
		public AuthorName replace(AuthorName detached, AuthorName managed, Object owner) {
			return detached;
		}
	}

	@Embeddable
	public static class Isbn {
		private String groupCode;
		private String publisherCode;
	}

	@Entity(name = "TableGeneratedEntity")
	public static class TableGeneratedEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.TABLE, generator = "table-generator")
		@jakarta.persistence.TableGenerator(
				name = "table-generator",
				table = "table_identifier",
				pkColumnName = "table_name",
				valueColumnName = "next_id",
				allocationSize = 5
		)
		private Long id;
	}

	@Entity
	public static class CustomGeneratedEntity {
		@Id
		@CustomGenerated(41)
		private Long id;
	}

	@MappedSuperclass
	public static class GenericGeneratedBase {
		@Id
		@GenericGenerator(
				type = org.hibernate.id.IncrementGenerator.class,
				parameters = @Parameter(name = "initial_value", value = "5")
		)
		private Long id;
	}

	@Entity
	public static class GenericGeneratedEntity extends GenericGeneratedBase {
	}

	@MappedSuperclass
	public static class GenericMappedSuper<T> {
		@Id
		private Integer id;
		private T genericValue;
	}

	@Entity
	public static class GenericStringEntity extends GenericMappedSuper<String> {
	}

	@Entity
	public static class GenericIntegerEntity extends GenericMappedSuper<Integer> {
	}

	@MappedSuperclass
	public static class GenericIdentifierMappedSuper<T> {
		@Id
		private T id;
	}

	@Entity
	public static class GenericIntegerIdEntity extends GenericIdentifierMappedSuper<Integer> {
	}

	@Entity
	public static class GenericAmountEntity {
		@Id
		private Integer id;
		@Embedded
		private GenericAmount amount;
	}

	@MappedSuperclass
	public static class GenericAmountBase<T extends Number> {
		private T amount;
	}

	@Embeddable
	public static class GenericAmount extends GenericAmountBase<BigDecimal> {
	}

	@IdGeneratorType(CustomIdGenerator.class)
	@Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
	@Target({ java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.METHOD })
	public @interface CustomGenerated {
		long value();
	}

	public static class CustomIdGenerator implements BeforeExecutionGenerator {
		private final long value;

		public CustomIdGenerator(CustomGenerated configuration) {
			value = configuration.value();
		}

		@Override
		public Object generate(
				SharedSessionContractImplementor session,
				Object owner,
				Object currentValue,
				EventType eventType) {
			return value;
		}

		@Override
		public EnumSet<EventType> getEventTypes() {
			return EventTypeSets.INSERT_ONLY;
		}
	}

	@Embeddable
	@DiscriminatorValue("publication")
	@DiscriminatorColumn(name = "publication_type")
	public static class PublicationDetails {
		private String imprint;
	}

	@Embeddable
	@DiscriminatorValue("special")
	public static class SpecialPublicationDetails extends PublicationDetails {
		private String edition;
	}
}
