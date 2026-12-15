package org.hibernate.orm.test.schemaupdate.idgenerator;

import java.io.File;
import java.nio.file.Files;
import java.util.EnumSet;

import org.hibernate.annotations.GenericGenerator;
import org.hibernate.annotations.Parameter;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.id.enhanced.LegacyNamingStrategy;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;

import org.hibernate.testing.ServiceRegistryBuilder;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;

@BaseUnitTest
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSequences.class)
@RequiresDialectFeature( feature = DialectFeatureChecks.SupportPooledSequences.class )
public class SequenceGeneratorIncrementTest {
	private File output;
	private StandardServiceRegistry ssr;
	private MetadataImplementor metadata;

	@BeforeEach
	public void setUp() throws Exception {
		output = File.createTempFile( "update_script", ".sql" );
		output.deleteOnExit();
	}

	@AfterEach
	public void tearDown() {
		new SchemaExport().drop( EnumSet.of( TargetType.DATABASE ), metadata );
		ServiceRegistryBuilder.destroy( ssr );
	}

	@Test
	public void testSequence() throws Exception {
		buildMetadata( TestEntity.class );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 50" ) );
	}

	@Test
	public void testSequenceLegacy() throws Exception {
		buildMetadata( TestEntity.class, LegacyNamingStrategy.class.getName() );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 1" ) );
	}

	@Test
	public void testSequenceNoMatchingGenerator() throws Exception {
		buildMetadata( TestEntity2.class );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 50" ) );
	}

	@Test
	public void testSequenceNoMatchingGeneratorLegacy() throws Exception {
		buildMetadata( TestEntity2.class, LegacyNamingStrategy.class.getName() );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 1" ) );
	}

	@Test
	public void testSequenceGeneratorWithDefaultAllocationSize() throws Exception {
		buildMetadata( TestEntity3.class );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 50" ) );
	}

	@Test
	public void testSequenceGeneratorWithDefaultAllocationSizeLegacy() throws Exception {
		buildMetadata( TestEntity3.class, LegacyNamingStrategy.class.getName() );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 50" ) );
	}

	@Test
	public void testSequenceGeneratorWithAllocationSize() throws Exception {
		buildMetadata( TestEntity4.class );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 20" ) );
	}

	@Test
	public void testSequenceGeneratorWithAllocationSizeLegacy() throws Exception {
		buildMetadata( TestEntity4.class, LegacyNamingStrategy.class.getName() );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 20" ) );
	}

	@Test
	public void testSequenceGenericGeneratorWithDefaultAllocationSize() throws Exception {
		buildMetadata( TestEntity5.class );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 50" ) );
	}

	@Test
	public void testSequenceGenericGeneratorWithDefaultAllocationSizeLegacy() throws Exception {
		buildMetadata( TestEntity5.class, LegacyNamingStrategy.class.getName() );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 1" ) );
	}

	@Test
	public void testSequenceGenericGeneratorWithAllocationSize() throws Exception {
		buildMetadata( TestEntity6.class );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 10" ) );
	}

	@Test
	public void testSequenceGenericGeneratorWithAllocationSizeLegacy() throws Exception {
		buildMetadata( TestEntity6.class , LegacyNamingStrategy.class.getName());

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 10" ) );
	}

	@Test
	public void testSequenceXmlMapping() throws Exception {
		buildMetadata( "org/hibernate/orm/test/schemaupdate/idgenerator/sequence.orm.xml" );

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 50" ) );
	}

	@Test
	public void testSequenceXmlMappingLegacy() throws Exception {
		buildMetadata(
				"org/hibernate/orm/test/schemaupdate/idgenerator/sequence.orm.xml",
				LegacyNamingStrategy.class.getName()
		);

		createSchema();

		final String fileContent = new String( Files.readAllBytes( output.toPath() ) );
		assertThat( fileContent, containsString( "increment by 1" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"legacy",
			"single",
			"org.hibernate.id.enhanced.LegacyNamingStrategy",
			"org.hibernate.id.enhanced.SingleNamingStrategy"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void implicitSequenceUsesLegacyAllocationDefault(String namingStrategy) throws Exception {
		buildMetadata( TestEntity.class, namingStrategy );
		createSchema();
		assertThat( Files.readString( output.toPath() ), containsString( "increment by 1" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"legacy",
			"single",
			"org.hibernate.id.enhanced.LegacyNamingStrategy",
			"org.hibernate.id.enhanced.SingleNamingStrategy"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void implicitAutoUsesLegacyAllocationDefault(String namingStrategy) throws Exception {
		buildMetadata( TestEntity2.class, namingStrategy );
		createSchema();
		assertThat( Files.readString( output.toPath() ), containsString( "increment by 1" ) );
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"legacy",
			"single",
			"org.hibernate.id.enhanced.LegacyNamingStrategy",
			"org.hibernate.id.enhanced.SingleNamingStrategy"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void declaredSequenceKeepsJpaDefaultAllocation(String namingStrategy) throws Exception {
		buildMetadata( TestEntity3.class, namingStrategy );
		createSchema();
		assertThat( Files.readString( output.toPath() ), containsString( "increment by 50" ) );
	}

	private void buildMetadata(Class annotatedClass) {
		buildMetadata( annotatedClass, null, null );
	}

	private void buildMetadata(String xml) {
		buildMetadata( null, xml, null );
	}


	private void buildMetadata(Class annotatedClass, String namingStrategy) {
		buildMetadata( annotatedClass, null, namingStrategy );
	}

	private void buildMetadata(String xml, String namingStrategy) {
		buildMetadata( null, xml, namingStrategy );
	}

	private void buildMetadata(Class annotatedClass, String xml, String namingStrategy) {
		StandardServiceRegistryBuilder standardServiceRegistryBuilder = ServiceRegistryUtil.serviceRegistryBuilder();
		standardServiceRegistryBuilder.applySetting( AvailableSettings.FORMAT_SQL, "false" );

		if ( namingStrategy != null ) {
			standardServiceRegistryBuilder.applySetting(
					AvailableSettings.ID_DB_STRUCTURE_NAMING_STRATEGY,
					namingStrategy
			);
		}

		ssr = standardServiceRegistryBuilder.build();
		final MappingSources mappingSources = new MappingSources();
		if ( annotatedClass != null ) {
			mappingSources.addManagedClass( annotatedClass );
		}
		if ( xml != null ) {
			mappingSources.addMappingResource( xml );
		}
		metadata = MetadataBuildingTestHelper.buildValidatedMetadata( ssr, mappingSources );
	}

	private void createSchema() {
		final SchemaExport schemaExport = new SchemaExport();
		schemaExport.setOutputFile( output.getAbsolutePath() );
		schemaExport.create( EnumSet.of( TargetType.DATABASE, TargetType.SCRIPT ), metadata );
	}

	@Entity(name = "TestEntity")
	public static class TestEntity {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE)
		private Long id;

		private String name;
	}

	@Entity(name = "TestEntity2")
	public static class TestEntity2 {
		@Id
		@GeneratedValue(generator = "no_seq_gen")
		private Long id;

		private String name;
	}

	@Entity(name = "TestEntity3")
	public static class TestEntity3 {
		@Id
		@GeneratedValue(generator = "seq_gen")
		@SequenceGenerator(name = "seq_gen")
		private Long id;

		private String name;
	}

	@Entity(name = "TestEntity4")
	public static class TestEntity4 {
		@Id
		@GeneratedValue(generator = "seq_gen")
		@SequenceGenerator(name = "seq_gen", allocationSize = 20)
		private Long id;

		private String name;
	}

	@Entity(name = "TestEntity5")
	public static class TestEntity5 {
		@Id
		@GenericGenerator(type = SequenceStyleGenerator.class)
		private Long id;

		private String name;
	}

	@Entity(name = "TestEntity6")
	public static class TestEntity6 {
		@Id
		@GenericGenerator(type = SequenceStyleGenerator.class, parameters = @Parameter(
				name = "increment_size",
				value = "10"
		)
		)
		private Long id;

		private String name;
	}

}
