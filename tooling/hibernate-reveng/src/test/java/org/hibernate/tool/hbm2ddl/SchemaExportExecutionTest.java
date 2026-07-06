package org.hibernate.tool.hbm2ddl;

import java.io.File;
import java.nio.file.Files;
import java.sql.DriverManager;
import java.util.EnumSet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Encrypted;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.spi.SchemaManagementException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SchemaExportExecutionTest {

	private static final String ORM_XML = """
			<?xml version="1.0" encoding="UTF-8"?>
			<entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="3.2">
				<entity class="org.hibernate.tool.hbm2ddl.HelloWorld" metadata-complete="true" access="FIELD">
					<table name="HELLO_WORLD"/>
					<attributes>
						<id name="id"><column length="10"/></id>
						<basic name="hello"><column length="5"/></basic>
						<basic name="world"/>
					</attributes>
				</entity>
			</entity-mappings>
			""";

	private StandardServiceRegistry serviceRegistry;
	private Metadata metadata;

	@BeforeEach
	public void setUp() {
		serviceRegistry = new StandardServiceRegistryBuilder()
				.applySetting("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.applySetting("hibernate.connection.driver_class", "org.h2.Driver")
				.applySetting("hibernate.connection.url", "jdbc:h2:mem:schema_export_test;DB_CLOSE_DELAY=-1")
				.applySetting("hibernate.connection.username", "sa")
				.applySetting("hibernate.connection.password", "")
				.applySetting("hibernate.default_schema", "")
				.applySetting("hibernate.default_catalog", "")
				.build();
		metadata = MetadataBuildingHelper.buildMetadata(
				serviceRegistry,
				new MappingSources().addManagedClass(HelloWorld.class)
		);
	}

	@AfterEach
	public void tearDown() {
		if (serviceRegistry != null) {
			new SchemaExport().drop(EnumSet.of(TargetType.DATABASE), metadata);
			StandardServiceRegistryBuilder.destroy(serviceRegistry);
		}
	}

	@Test
	public void testCreateAndDropToDatabase() {
		SchemaExport export = new SchemaExport();
		export.createOnly(EnumSet.of(TargetType.DATABASE), metadata);
		assertTrue(export.getExceptions().isEmpty());

		export.drop(EnumSet.of(TargetType.DATABASE), metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testCreateBothToDatabase() {
		SchemaExport export = new SchemaExport();
		export.create(EnumSet.of(TargetType.DATABASE), metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testExecuteWithActionNone() {
		SchemaExport export = new SchemaExport();
		export.execute(EnumSet.of(TargetType.DATABASE), SchemaExport.Action.NONE, metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testExecuteWithEmptyTargets() {
		SchemaExport export = new SchemaExport();
		export.execute(EnumSet.noneOf(TargetType.class), SchemaExport.Action.CREATE, metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testExportToScript(@TempDir File tempDir) throws Exception {
		File scriptFile = new File(tempDir, "export.sql");
		SchemaExport export = new SchemaExport();
		export.setOutputFile(scriptFile.getAbsolutePath());
		export.setDelimiter(";");
		export.setFormat(true);
		export.execute(EnumSet.of(TargetType.SCRIPT), SchemaExport.Action.BOTH, metadata);

		assertTrue(export.getExceptions().isEmpty());
		assertTrue(scriptFile.exists());
		String content = Files.readString(scriptFile.toPath());
		assertFalse(content.isEmpty());
	}

	@Test
	public void testExportToScriptAndDatabase(@TempDir File tempDir) throws Exception {
		File scriptFile = new File(tempDir, "export.sql");
		SchemaExport export = new SchemaExport();
		export.setOutputFile(scriptFile.getAbsolutePath());
		export.setOverrideOutputFileContent();
		export.execute(EnumSet.of(TargetType.DATABASE, TargetType.SCRIPT), SchemaExport.Action.BOTH, metadata);

		assertTrue(export.getExceptions().isEmpty());
		assertTrue(scriptFile.exists());
	}

	@Test
	public void testExportToStdout() {
		SchemaExport export = new SchemaExport();
		export.execute(EnumSet.of(TargetType.STDOUT), SchemaExport.Action.BOTH, metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testGetExceptions() {
		SchemaExport export = new SchemaExport();
		assertNotNull(export.getExceptions());
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testSetManageNamespaces() {
		SchemaExport export = new SchemaExport();
		export.setManageNamespaces(true);
		export.execute(EnumSet.of(TargetType.DATABASE), SchemaExport.Action.BOTH, metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testSetHaltOnError() {
		SchemaExport export = new SchemaExport();
		export.setHaltOnError(true);
		export.createOnly(EnumSet.of(TargetType.DATABASE), metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testDropAndRecreate() {
		SchemaExport export = new SchemaExport();
		// First create
		export.createOnly(EnumSet.of(TargetType.DATABASE), metadata);
		assertTrue(export.getExceptions().isEmpty());
		// Drop and recreate
		export.create(EnumSet.of(TargetType.DATABASE), metadata);
		assertTrue(export.getExceptions().isEmpty());
	}

	@Test
	public void testSetImportFiles() {
		SchemaExport export = new SchemaExport();
		export.setImportFiles("nonexistent.sql");
		export.createOnly(EnumSet.of(TargetType.DATABASE), metadata);
		// Import file not found is not a hard error
		assertNotNull(export.getExceptions());
	}

	@Entity(name = "Customer")
	public static class Customer {
		@Id
		int id;
		@Column(unique = true)
		@Encrypted(indexColumn = "email_idx")
		String email;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void exportPersistenceUnit(@TempDir File directory) throws Exception {
		final var script = directory.toPath().resolve( "schema.sql" );
		SchemaExport.main( new String[] {
				"--unit=customers", "--action=create", "--target=script", "--output=" + script, "--delimiter=;"
		} );
		final var ddl = Files.readString( script );
		assertTrue( ddl.contains( "Customer" ), ddl );
		assertTrue( ddl.contains( "email_idx" ), ddl );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void beginKeyRotationForPersistenceUnit(@TempDir File directory) throws Exception {
		final var url = "jdbc:h2:mem:rotation";
		final var overrides = directory.toPath().resolve( "hibernate.properties" );
		Files.writeString(
				overrides,
				"hibernate.connection.url=" + url + "\n"
						+ "hibernate.encryption.key_management_service=unavailable.KeyManagementService\n"
		);
		try ( var connection = DriverManager.getConnection( url, "sa", "" );
				var statement = connection.createStatement() ) {
			statement.execute( "create table Customer (id integer primary key, email varbinary, email_idx varbinary(32) unique)" );
			SchemaExport.main( new String[] {
					"--unit=customers", "--properties=" + overrides, "--action=begin-key-rotation"
			} );
			try ( var columns = connection.getMetaData().getColumns( null, null, "CUSTOMER", "EMAIL_IDX_OLD" ) ) {
				assertTrue( columns.next() );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectInvalidPersistenceUnit() {
		assertThrows(
				SchemaManagementException.class,
				() -> SchemaExport.main( new String[] { "--unit=missing", "--action=begin-key-rotation" } )
		);
		final var conflicts = new String[] {
				"--unit=other", "--class=Customer", "--config=test.xml", "mappings.xml", "app.jar"
		};
		for ( var argument : conflicts ) {
			assertThrows(
					IllegalArgumentException.class,
					() -> SchemaExport.main( new String[] { "--unit=customers", argument, "--action=create" } )
			);
		}
		assertThrows(
				IllegalArgumentException.class,
				() -> SchemaExport.main( new String[] { "--unit=", "--action=create" } )
		);
	}

	@Test
	public void testBuildMetadataFromMainArgs(@TempDir File tempDir) throws Exception {
		File propsFile = new File(tempDir, "hibernate.properties");
		Files.writeString(propsFile.toPath(),
				"hibernate.dialect=org.hibernate.dialect.H2Dialect\n" +
				"hibernate.connection.driver_class=org.h2.Driver\n" +
				"hibernate.connection.url=jdbc:h2:mem:main_args_test\n" +
				"hibernate.connection.username=sa\n" +
				"hibernate.connection.password=\n" +
				"hibernate.default_schema=\n" +
				"hibernate.default_catalog=\n");

		File ormFile = new File(tempDir, "HelloWorld.orm.xml");
		Files.writeString(ormFile.toPath(), ORM_XML);

		MetadataImplementor md = SchemaExport.buildMetadataFromMainArgs(new String[]{
				"--properties=" + propsFile.getAbsolutePath(),
				ormFile.getAbsolutePath()
		});
		assertNotNull(md);
	}

	@Test
	public void testMainWithCommandLineArgs(@TempDir File tempDir) throws Exception {
		File propsFile = new File(tempDir, "hibernate.properties");
		Files.writeString(propsFile.toPath(),
				"hibernate.dialect=org.hibernate.dialect.H2Dialect\n" +
				"hibernate.connection.driver_class=org.h2.Driver\n" +
				"hibernate.connection.url=jdbc:h2:mem:main_test\n" +
				"hibernate.connection.username=sa\n" +
				"hibernate.connection.password=\n" +
				"hibernate.default_schema=\n" +
				"hibernate.default_catalog=\n");

		File ormFile = new File(tempDir, "HelloWorld.orm.xml");
		Files.writeString(ormFile.toPath(), ORM_XML);

		File outputFile = new File(tempDir, "output.sql");
		SchemaExport.main(new String[]{
				"--properties=" + propsFile.getAbsolutePath(),
				"--output=" + outputFile.getAbsolutePath(),
				"--format",
				"--delimiter=;",
				"--action=drop-and-create",
				"--target=script",
				ormFile.getAbsolutePath()
		});
	}

	@Test
	public void testMainWithLegacyFlags(@TempDir File tempDir) throws Exception {
		File propsFile = new File(tempDir, "hibernate.properties");
		Files.writeString(propsFile.toPath(),
				"hibernate.dialect=org.hibernate.dialect.H2Dialect\n" +
				"hibernate.connection.driver_class=org.h2.Driver\n" +
				"hibernate.connection.url=jdbc:h2:mem:main_legacy_test\n" +
				"hibernate.connection.username=sa\n" +
				"hibernate.connection.password=\n" +
				"hibernate.default_schema=\n" +
				"hibernate.default_catalog=\n");

		File ormFile = new File(tempDir, "HelloWorld.orm.xml");
		Files.writeString(ormFile.toPath(), ORM_XML);

		File outputFile = new File(tempDir, "output.sql");
		SchemaExport.main(new String[]{
				"--properties=" + propsFile.getAbsolutePath(),
				"--output=" + outputFile.getAbsolutePath(),
				"--text",
				"--drop",
				"--haltonerror",
				"--schemas",
				ormFile.getAbsolutePath()
		});
	}
}
