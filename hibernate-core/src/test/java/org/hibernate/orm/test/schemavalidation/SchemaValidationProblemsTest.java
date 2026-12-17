package org.hibernate.orm.test.schemavalidation;

import java.math.BigDecimal;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringTokenizer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.MappingException;
import org.hibernate.annotations.Immutable;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.SybaseDialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.service.spi.ServiceRegistryImplementor;
import org.hibernate.testing.jdbc.JdbcUtils;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.JdbcMetadataAccessStrategy;
import org.hibernate.tool.schema.NullabilityValidation;
import org.hibernate.tool.schema.internal.HibernateSchemaManagementTool;
import org.hibernate.tool.schema.spi.CommandAcceptanceException;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExceptionHandler;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;
import org.hibernate.tool.schema.spi.SchemaValidationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.hibernate.cfg.SchemaToolingSettings.FOREIGN_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY;
import static org.hibernate.cfg.SchemaToolingSettings.INDEX_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.LENGTH_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.NULLABILITY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.PRIMARY_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNIQUE_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNMAPPED_OBJECT_VALIDATION;

/// Tests that schema validation reports every difference between the existing schema
/// and the mapped schema, and the checks which are enabled separately.
/// Runs with both strategies for reading JDBC metadata, since they load tables,
/// columns, and indexes differently.
@ParameterizedClass
@EnumSource(JdbcMetadataAccessStrategy.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
@ServiceRegistry
public class SchemaValidationProblemsTest {

	private final JdbcMetadataAccessStrategy strategy;
	private HibernateSchemaManagementTool tool;
	private Metadata existingModel;
	private Metadata changedModel;
	private Metadata codeIndexModel;
	private Metadata codeUniqueKeyModel;
	private Metadata codeSameNameUniqueKeyModel;
	private Metadata keyedBeforeModel;
	private Metadata keyedAfterModel;
	private Metadata sequencedBeforeModel;
	private Metadata sequencedAfterModel;
	private Metadata pairModel;
	private Metadata pairReorderedModel;
	private Metadata pairUnknownColumnModel;
	private Metadata viewModel;
	private Metadata unconstrainedItemModel;
	private Metadata constrainedItemModel;
	private Metadata otherSchemaOwnerModel;
	private Metadata quotedItemModel;
	private Metadata quotedItemLowerModel;
	private Metadata quotedItemUnconstrainedModel;
	private Metadata quotedOwnerLowerKeyModel;
	private Metadata quotedOwnerUpperOnlyModel;
	private Metadata quotedOwnerLowerOnlyModel;
	private Metadata unconstrainedProbeModel;
	private Metadata constrainedProbeModel;
	private Metadata indexedProbeModel;
	private Metadata uniqueCodeProbeModel;
	private Metadata expressionProbeModel;
	private Metadata probeWithUnknownColumnModel;

	public SchemaValidationProblemsTest(JdbcMetadataAccessStrategy strategy) {
		this.strategy = strategy;
	}

	@BeforeEach
	void createExistingSchema(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		tool = new HibernateSchemaManagementTool();
		tool.injectServices( registry );
		existingModel = new MetadataSources( registry )
				.addAnnotatedClasses( Owner.class, ExistingItem.class )
				.buildMetadata();
		changedModel = new MetadataSources( registry )
				.addAnnotatedClasses( Owner.class, ChangedItem.class, MissingEntity.class )
				.buildMetadata();
		codeIndexModel = new MetadataSources( registry )
				.addAnnotatedClass( CodeWithIndex.class )
				.buildMetadata();
		codeUniqueKeyModel = new MetadataSources( registry )
				.addAnnotatedClass( CodeWithUniqueKey.class )
				.buildMetadata();
		codeSameNameUniqueKeyModel = new MetadataSources( registry )
				.addAnnotatedClass( CodeWithSameNameUniqueKey.class )
				.buildMetadata();
		keyedBeforeModel = new MetadataSources( registry )
				.addAnnotatedClass( KeyedBefore.class )
				.buildMetadata();
		keyedAfterModel = new MetadataSources( registry )
				.addAnnotatedClass( KeyedAfter.class )
				.buildMetadata();
		sequencedBeforeModel = new MetadataSources( registry )
				.addAnnotatedClass( SequencedBefore.class )
				.buildMetadata();
		sequencedAfterModel = new MetadataSources( registry )
				.addAnnotatedClasses( SequencedAfter.class, OtherSequenced.class )
				.buildMetadata();
		pairModel = new MetadataSources( registry )
				.addAnnotatedClass( Pair.class )
				.buildMetadata();
		pairReorderedModel = new MetadataSources( registry )
				.addAnnotatedClass( PairReordered.class )
				.buildMetadata();
		pairUnknownColumnModel = new MetadataSources( registry )
				.addAnnotatedClass( PairUnknownColumn.class )
				.buildMetadata();
		viewModel = new MetadataSources( registry )
				.addAnnotatedClasses( Owner.class, ItemView.class )
				.buildMetadata();
		unconstrainedItemModel = new MetadataSources( registry )
				.addAnnotatedClasses( FkOwner.class, UnconstrainedItem.class )
				.buildMetadata();
		constrainedItemModel = new MetadataSources( registry )
				.addAnnotatedClasses( FkOwner.class, ConstrainedItem.class )
				.buildMetadata();
		otherSchemaOwnerModel = new MetadataSources( registry )
				.addAnnotatedClass( OtherSchemaOwner.class )
				.buildMetadata();
		quotedItemModel = new MetadataSources( registry )
				.addAnnotatedClasses( QuotedOwner.class, QuotedItem.class )
				.buildMetadata();
		quotedItemLowerModel = new MetadataSources( registry )
				.addAnnotatedClasses( QuotedOwner.class, QuotedItemLower.class )
				.buildMetadata();
		quotedItemUnconstrainedModel = new MetadataSources( registry )
				.addAnnotatedClasses( QuotedOwner.class, QuotedItemUnconstrained.class )
				.buildMetadata();
		quotedOwnerLowerKeyModel = new MetadataSources( registry )
				.addAnnotatedClass( QuotedOwnerLowerKey.class )
				.buildMetadata();
		quotedOwnerUpperOnlyModel = new MetadataSources( registry )
				.addAnnotatedClass( QuotedOwnerUpperOnly.class )
				.buildMetadata();
		quotedOwnerLowerOnlyModel = new MetadataSources( registry )
				.addAnnotatedClass( QuotedOwnerLowerOnly.class )
				.buildMetadata();
		unconstrainedProbeModel = new MetadataSources( registry )
				.addAnnotatedClass( UnconstrainedProbe.class )
				.buildMetadata();
		constrainedProbeModel = new MetadataSources( registry )
				.addAnnotatedClass( ConstrainedProbe.class )
				.buildMetadata();
		indexedProbeModel = new MetadataSources( registry )
				.addAnnotatedClass( IndexedProbe.class )
				.buildMetadata();
		uniqueCodeProbeModel = new MetadataSources( registry )
				.addAnnotatedClass( UniqueCodeProbe.class )
				.buildMetadata();
		expressionProbeModel = new MetadataSources( registry )
				.addAnnotatedClass( ExpressionProbe.class )
				.buildMetadata();
		probeWithUnknownColumnModel = new MetadataSources( registry )
				.addAnnotatedClass( ProbeWithUnknownColumn.class )
				.buildMetadata();
		dropAll( registry );
		perform( Action.CREATE_ONLY, existingModel, registry, false );
	}

	@AfterEach
	void dropSchema(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		// a test which failed or was aborted released the registry the tool was given
		tool.injectServices( registry );
		dropAll( registry );
	}

	/// Drops every object the tests may have created. Objects which do not exist are
	/// skipped rather than dropped with errors ignored, so that a failure to drop an
	/// existing object, which would break the following tests, is reported.
	private void dropAll(ServiceRegistryImplementor registry) {
		if ( viewExists( registry, "fsv_item_view" ) ) {
			execute( registry, "drop view fsv_item_view" );
		}
		dropModels( registry );
		final var remainingTables = remainingTestTables( registry );
		if ( !remainingTables.isEmpty() ) {
			// Spanner refuses to drop a table which still has indexes, and dropping a model
			// only drops the indexes it maps, not those created by SQL or by another model
			dropSpannerIndexes( registry, remainingTables );
			dropModels( registry );
		}
		if ( schemaExists( registry, "fsv_other" ) ) {
			execute( registry, dialect( registry ).getNamespaceSupport().getDropSchemaCommands( "fsv_other" ) );
		}
	}

	/// The models which together map every table the tests may create.
	private List<Metadata> droppedModels() {
		return List.of( changedModel, codeUniqueKeyModel, keyedAfterModel, sequencedAfterModel, pairModel,
				constrainedItemModel, otherSchemaOwnerModel, quotedItemModel, quotedOwnerLowerKeyModel,
				constrainedProbeModel );
	}

	private void dropModels(ServiceRegistryImplementor registry) {
		for ( var model : droppedModels() ) {
			perform( Action.DROP, model, registry, true );
		}
	}

	/// The tables of the current schema which the tests may create, and which still exist.
	private Set<String> remainingTestTables(ServiceRegistryImplementor registry) {
		final var testTables = new HashSet<String>();
		for ( var model : droppedModels() ) {
			for ( var table : model.collectTableMappings() ) {
				if ( table.getSchema() == null ) {
					testTables.add( table.getName().toLowerCase( Locale.ROOT ) );
				}
			}
		}
		final var remainingTables = new HashSet<String>();
		for ( var table : tableNames( registry, "TABLE" ) ) {
			if ( testTables.contains( table.toLowerCase( Locale.ROOT ) ) ) {
				remainingTables.add( table.toLowerCase( Locale.ROOT ) );
			}
		}
		return remainingTables;
	}

	private static Dialect dialect(ServiceRegistryImplementor registry) {
		return registry.requireService( JdbcEnvironment.class ).getDialect();
	}

	/// The current schema as named by the JDBC metadata, or `null` if it is unknown. Not
	/// [java.sql.Connection#getSchema()], which some drivers, such as jConnect, lack.
	private static String currentSchema(ServiceRegistryImplementor registry) {
		final var schema = registry.requireService( JdbcEnvironment.class ).getIdentifierHelper()
				.toMetaDataSchemaName( null );
		return schema == null || schema.isEmpty() ? null : schema;
	}

	/// Whether a view with the given name exists in the current schema, in any case.
	private static boolean viewExists(ServiceRegistryImplementor registry, String name) {
		return tableNames( registry, "VIEW" ).stream().anyMatch( name::equalsIgnoreCase );
	}

	/// The names of the tables of the given type in the current schema.
	private static List<String> tableNames(ServiceRegistryImplementor registry, String type) {
		final var names = new ArrayList<String>();
		JdbcUtils.withConnection( registry, connection -> {
			try ( var tables = connection.getMetaData()
					.getTables( connection.getCatalog(), currentSchema( registry ), null, new String[] { type } ) ) {
				while ( tables.next() ) {
					names.add( tables.getString( "TABLE_NAME" ) );
				}
			}
		} );
		return names;
	}

	/// Drops the secondary indexes of the given tables of the current schema, as Spanner
	/// describes them, except those Spanner manages itself, such as the indexes backing
	/// foreign keys, which it drops along with their tables.
	private static void dropSpannerIndexes(ServiceRegistryImplementor registry, Set<String> tables) {
		final var schema = Objects.requireNonNullElse( currentSchema( registry ), "" );
		final var indexes = new ArrayList<String>();
		JdbcUtils.withConnection( registry, connection -> {
			try ( var statement = connection.createStatement();
					var resultSet = statement.executeQuery(
							"select table_schema, table_name, index_name, spanner_is_managed "
									+ "from information_schema.indexes where index_type <> 'PRIMARY_KEY'" ) ) {
				while ( resultSet.next() ) {
					final var managed = String.valueOf( resultSet.getObject( 4 ) );
					if ( schema.equalsIgnoreCase( Objects.requireNonNullElse( resultSet.getString( 1 ), "" ) )
							&& tables.contains( resultSet.getString( 2 ).toLowerCase( Locale.ROOT ) )
							&& !"true".equalsIgnoreCase( managed ) && !"yes".equalsIgnoreCase( managed ) ) {
						indexes.add( resultSet.getString( 3 ) );
					}
				}
			}
		} );
		for ( var index : indexes ) {
			execute( registry, "drop index " + index );
		}
	}

	/// With [JdbcMetadataAccessStrategy#INDIVIDUALLY], Hibernate reads the columns of a table
	/// from the metadata of a query result. Skip unless it reports the nullability, and the
	/// given length if any, of the column, which the Spanner driver, for example, does not.
	private void assumeColumnDescribedByQueryMetadata(
			ServiceRegistryImplementor registry,
			String table,
			String column,
			Integer length
	) {
		if ( strategy != JdbcMetadataAccessStrategy.INDIVIDUALLY ) {
			return;
		}
		final var dialect = dialect( registry );
		final var described = new boolean[1];
		JdbcUtils.withConnection( registry, connection -> {
			try ( var statement = connection.createStatement();
					var resultSet = statement.executeQuery( "select * from " + table + " where 1=0" ) ) {
				final var metaData = resultSet.getMetaData();
				for ( int i = 1; i <= metaData.getColumnCount(); i++ ) {
					if ( column.equalsIgnoreCase( metaData.getColumnName( i ) ) ) {
						final String typeName = new StringTokenizer( metaData.getColumnTypeName( i ), "()" ).nextToken();
						final int reportedLength = dialect.resolveSqlTypeLength(
								typeName,
								metaData.getColumnType( i ),
								metaData.getPrecision( i ),
								metaData.getScale( i ),
								metaData.getColumnDisplaySize( i )
						);
						described[0] = metaData.isNullable( i ) != ResultSetMetaData.columnNullableUnknown
								&& ( length == null || reportedLength == length );
					}
				}
			}
		} );
		assumeTrue( described[0], "the query metadata does not describe column [" + column + "]" );
	}

	/// The SQL type of a mapped column.
	private static String sqlType(Metadata metadata, String table, String column) {
		for ( var mappedTable : metadata.collectTableMappings() ) {
			if ( mappedTable.getName().equals( table ) ) {
				return mappedTable.getColumn( Identifier.toIdentifier( column ) ).getSqlType( metadata );
			}
		}
		throw new IllegalArgumentException( "No table [" + table + "]" );
	}

	/// Whether the DDL which creates a sequence declares its increment, which it does not
	/// on Spanner, for example.
	private static boolean declaresSequenceIncrement(Dialect dialect) {
		final var sequenceSupport = dialect.getSequenceSupport();
		try {
			return !Arrays.equals(
					sequenceSupport.getCreateSequenceStrings( "fsv_seq", 1, 10 ),
					sequenceSupport.getCreateSequenceStrings( "fsv_seq", 1, 50 )
			);
		}
		catch (MappingException e) {
			// the dialect does not support the increment
			return false;
		}
	}

	/// Whether a schema with the given name exists, in any case.
	private static boolean schemaExists(ServiceRegistryImplementor registry, String name) {
		final var exists = new boolean[1];
		JdbcUtils.withConnection( registry, connection -> {
			try ( var schemas = connection.getMetaData().getSchemas() ) {
				while ( schemas.next() ) {
					exists[0] |= name.equalsIgnoreCase( schemas.getString( "TABLE_SCHEM" ) );
				}
			}
		} );
		return exists[0];
	}

	/// Executes SQL which the mappings cannot express, such as a view, or a foreign key
	/// which differs from the mapped one.
	private static void execute(ServiceRegistryImplementor registry, String... statements) {
		JdbcUtils.withConnection( registry, connection -> {
			for ( var sql : statements ) {
				try ( var statement = connection.createStatement() ) {
					statement.execute( sql );
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsAllDifferences(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		try {
			perform( Action.VALIDATE, changedModel, registry, false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			final var problems = e.getProblems();
			assertThat( problems ).anyMatch( p -> p.contains( "missing table" ) && p.contains( "fsv_missing" ) );
			assertThat( problems ).anyMatch( p -> p.contains( "missing column [added]" ) );
			assertThat( problems ).anyMatch( p -> p.contains( "wrong column type" ) && p.contains( "[code]" ) );
			// the optional checks are disabled by default
			assertThat( problems ).noneMatch( p -> p.contains( "Missing index" ) );
			assertThat( problems ).noneMatch( p -> p.contains( "missing foreign key" ) );
			assertThat( problems ).noneMatch( p -> p.contains( "wrong column size" ) );
			assertThat( problems ).noneMatch( p -> p.contains( "wrong nullability" ) );
			assertThat( e.getMessage() ).startsWith( "Schema validation found " + problems.size() + " problems:" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsIndexesAndForeignKeysWhenEnabled(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		final var settings = Map.<String, Object>of( INDEX_VALIDATION, "all", FOREIGN_KEY_VALIDATION, "all" );
		try {
			performWithSettings( Action.VALIDATE, changedModel, registry, settings, false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			final var problems = e.getProblems();
			assertThat( problems ).anyMatch( p -> p.contains( "Missing index" ) );
			final var dialect = registry.requireService( JdbcEnvironment.class ).getDialect();
			if ( dialect.getForeignKeySupport().supportsAlterTableConstraints() ) {
				assertThat( problems ).anyMatch( p -> p.contains( "missing foreign key" ) );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsUnexpectedDatabaseObjects(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.DROP, existingModel, registry, true );
		perform( Action.CREATE_ONLY, changedModel, registry, false );
		try {
			performWithSettings( Action.VALIDATE, existingModel, registry, settings( UNMAPPED_OBJECT_VALIDATION, true ), false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			final var problems = e.getProblems().stream().map( p -> p.toLowerCase( Locale.ROOT ) ).toList();
			assertThat( problems ).anyMatch( p -> p.contains( "unexpected column [added]" ) );
			assertThat( problems ).anyMatch( p -> p.contains( "unexpected index [item_name_idx]" ) );
			final var dialect = registry.requireService( JdbcEnvironment.class ).getDialect();
			if ( dialect.getForeignKeySupport().supportsAlterTableConstraints() ) {
				// the referenced table is not qualified, since it is in the schema of the referencing table
				assertThat( problems ).anyMatch( p -> p.contains( "unexpected foreign key" )
						&& p.contains( "in table [fsv_item] referencing table [fsv_owner]" ) );
			}
			// unmapped tables are not reported
			assertThat( problems ).noneMatch( p -> p.contains( "fsv_missing" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void unmappedObjectsAreNotReportedByDefault(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.DROP, existingModel, registry, true );
		perform( Action.CREATE_ONLY, changedModel, registry, false );
		try {
			perform( Action.VALIDATE, existingModel, registry, false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			// the column types still differ, but nothing unmapped is reported
			assertThat( e.getProblems() ).noneMatch( p -> p.contains( "unexpected" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void lengthValidationReportsColumnSize(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		try {
			performWithSettings( Action.VALIDATE, changedModel, registry, settings( LENGTH_VALIDATION, true ), false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			assertThat( e.getProblems() ).anyMatch( p -> p.contains( "wrong column size" ) && p.contains( "[name]" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void nullabilityValidationReportsOnlyTheConfiguredDirection(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeColumnDescribedByQueryMetadata( registry, "fsv_item", "description", null );
		// the existing schema has a nullable [description] which the changed mapping declares not null
		assertThat( nullabilityProblems( changedModel, registry, NullabilityValidation.MAPPING ) )
				.anyMatch( p -> p.contains( "[description]" ) && p.contains( "found [null], but expecting [not null]" ) );
		assertThat( nullabilityProblems( changedModel, registry, NullabilityValidation.DATABASE ) )
				.noneMatch( p -> p.contains( "[description]" ) );

		// the other way round: [description] is not null in the database, but nullable in the mapping
		perform( Action.DROP, existingModel, registry, true );
		perform( Action.CREATE_ONLY, changedModel, registry, false );
		assertThat( nullabilityProblems( existingModel, registry, NullabilityValidation.DATABASE ) )
				.anyMatch( p -> p.contains( "[description]" ) && p.contains( "found [not null], but expecting [null]" ) );
		assertThat( nullabilityProblems( existingModel, registry, NullabilityValidation.MAPPING ) )
				.noneMatch( p -> p.contains( "[description]" ) );
		assertThat( nullabilityProblems( existingModel, registry, NullabilityValidation.BOTH ) )
				.anyMatch( p -> p.contains( "[description]" ) );
	}

	private List<String> nullabilityProblems(
			Metadata metadata,
			ServiceRegistryImplementor registry,
			NullabilityValidation nullabilityValidation) {
		try {
			performWithSettings(
					Action.VALIDATE,
					metadata,
					registry,
					settings( NULLABILITY_VALIDATION, nullabilityValidation ),
					false
			);
			return List.of();
		}
		catch (SchemaValidationException e) {
			return e.getProblems().stream().filter( p -> p.contains( "wrong nullability" ) ).toList();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void singleDifferenceIsReportedByItsOwnMessage(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		execute( registry, "drop table fsv_owner" );
		try {
			perform( Action.VALIDATE, existingModel, registry, false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			// a single difference is reported just as before validation reported all of them
			assertThat( e.getProblems() ).singleElement()
					.satisfies( p -> assertThat( p ).contains( "missing table" ) );
			assertThat( e.getMessage() ).isEqualTo( e.getProblems().get( 0 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationPassesForMatchingSchema(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assertThatCode( () -> performWithSettings( Action.VALIDATE, existingModel, registry, allChecks(), false ) )
				.doesNotThrowAnyException();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationPassesForMatchingSchemaWithConstraints(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.DROP, existingModel, registry, true );
		perform( Action.CREATE_ONLY, changedModel, registry, false );
		assumeColumnDescribedByQueryMetadata( registry, "fsv_item", "name", 100 );
		assertThatCode( () -> performWithSettings( Action.VALIDATE, changedModel, registry, allChecks(), false ) )
				.doesNotThrowAnyException();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	@SkipForDialect(dialectClass = SybaseDialect.class, matchSubTypes = true,
			reason = "Sybase does not create unique keys on nullable columns")
	void plainIndexDoesNotSatisfyUniqueKey(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, codeIndexModel, registry, false );
		try {
			performWithSettings( Action.VALIDATE, codeUniqueKeyModel, registry, settings( UNIQUE_KEY_VALIDATION, "all" ), false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			final var problems = e.getProblems().stream().map( p -> p.toLowerCase( Locale.ROOT ) ).toList();
			assertThat( problems ).anyMatch( p -> p.contains( "missing unique constraint named `fsv_code_uk`" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	@SkipForDialect(dialectClass = SybaseDialect.class, matchSubTypes = true,
			reason = "Sybase does not create unique keys on nullable columns")
	void plainIndexWithUniqueKeyNameIsReported(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, codeIndexModel, registry, false );
		final var settings = Map.<String, Object>of( UNIQUE_KEY_VALIDATION, "all" );
		assertThatThrownBy( () -> performWithSettings( Action.VALIDATE, codeSameNameUniqueKeyModel, registry, settings, false ) )
				.isInstanceOf( SchemaValidationException.class )
				.hasMessageContainingAll( "Unique-key mismatch", "is not unique" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@SkipForDialect(dialectClass = SybaseDialect.class, matchSubTypes = true,
			reason = "Sybase does not create unique keys on nullable columns")
	void validationReportsUnexpectedUniqueIndex(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, codeUniqueKeyModel, registry, false );
		try {
			performWithSettings( Action.VALIDATE, codeIndexModel, registry, settings( UNMAPPED_OBJECT_VALIDATION, true ), false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			final var problems = e.getProblems().stream().map( p -> p.toLowerCase( Locale.ROOT ) ).toList();
			assertThat( problems ).anyMatch( p -> p.contains( "unexpected unique index" ) && p.contains( "[code]" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsPrimaryKeyAndPrecisionDifferences(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, keyedBeforeModel, registry, false );
		try {
			final var settings = Map.<String, Object>of( PRIMARY_KEY_VALIDATION, true, LENGTH_VALIDATION, true );
			performWithSettings( Action.VALIDATE, keyedAfterModel, registry, settings, false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			final var problems = e.getProblems().stream().map( p -> p.toLowerCase( Locale.ROOT ) ).toList();
			assertThat( problems ).anyMatch( p -> p.contains( "primary key mismatch" )
					&& p.contains( "found columns [id]" ) && p.contains( "expecting [alt_id]" ) );
			// a dialect may not declare the precision of a numeric column, as Spanner does not
			if ( !sqlType( keyedBeforeModel, "fsv_keyed", "amount" )
					.equals( sqlType( keyedAfterModel, "fsv_keyed", "amount" ) ) ) {
				assertThat( problems ).anyMatch( p -> p.contains( "wrong column size" ) && p.contains( "[amount]" ) );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsSequences.class)
	void validationReportsSequenceDifferences(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, sequencedBeforeModel, registry, false );
		try {
			perform( Action.VALIDATE, sequencedAfterModel, registry, false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			final var problems = e.getProblems().stream().map( p -> p.toLowerCase( Locale.ROOT ) ).toList();
			assertThat( problems ).anyMatch( p -> p.contains( "missing sequence [fsv_other_seq]" ) );
			if ( declaresSequenceIncrement( dialect( registry ) ) ) {
				assertThat( problems ).anyMatch( p -> p.contains( "sequence [fsv_seq] defined inconsistent increment-size" )
						&& p.contains( "found [50] but expecting [10]" ) );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void validationIgnoresColumnOrderOfUniqueKeys(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, pairModel, registry, false );
		assertThatCode( () -> performWithSettings( Action.VALIDATE, pairReorderedModel, registry, allChecks(), false ) )
				.doesNotThrowAnyException();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void validationReportsUniqueKeyOnUnknownColumn(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, pairModel, registry, false );
		try {
			performWithSettings( Action.VALIDATE, pairUnknownColumnModel, registry, settings( UNIQUE_KEY_VALIDATION, "all" ), false );
			fail( "Expecting a SchemaValidationException" );
		}
		catch (SchemaValidationException e) {
			assertThat( e.getProblems() )
					.anyMatch( p -> p.contains( "refers to columns [pairfirst]" ) )
					.noneMatch( p -> p.contains( "Missing unique constraint" ) );
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "fsv_probe_uk", "fsv_unrelated" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void validationReportsUnexpectedIndexDespiteUnknownColumn(String indexName, ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedProbeModel, registry, false );
		execute( registry, "create unique index " + indexName + " on fsv_probe (tag)" );
		for ( var mode : List.of( "none", "named", "all" ) ) {
			final var problems = unmappedObjectProblems(
					registry,
					probeWithUnknownColumnModel,
					UNIQUE_KEY_VALIDATION,
					mode,
					""
			);
			assertThat( problems ).as( "with %s unique key validation", mode )
					.hasSize( mode.equals( "none" ) ? 1 : 2 )
					.anyMatch( p -> p.contains( "unexpected index [" + indexName + "]" ) );
			if ( !mode.equals( "none" ) ) {
				assertThat( problems ).anyMatch( p -> p.contains( "refers to columns [missing_code]" ) );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationPassesForEntityMappedToView(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		// a view has no primary key or foreign keys, and does not declare the nullability of its columns
		final var query = " as select fsv_item.id, fsv_item.owner_id from fsv_item";
		try {
			execute( registry, "create view fsv_item_view" + query );
		}
		catch (RuntimeException e) {
			// Spanner's GoogleSQL dialect requires the security mode of a view
			execute( registry, "create view fsv_item_view sql security invoker" + query );
		}
		assertThatCode( () -> performWithSettings( Action.VALIDATE, viewModel, registry, allChecks(), false ) )
				.doesNotThrowAnyException();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationMatchesForeignKeyByDefinitionNotName(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		execute( registry,
				"alter table fsv_fk_item add constraint fsv_fk_item_other_name foreign key (owner_id) references fsv_fk_owner (id)" );
		assertThat( foreignKeyProblems( registry ) ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsForeignKeyWithMappedNameButOtherDefinition(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		execute( registry,
				"alter table fsv_fk_item add constraint fsv_fk_item_owner_fk foreign key (other_owner_id) references fsv_fk_owner (id)" );
		assertThat( foreignKeyProblems( registry ) )
				.singleElement()
				.satisfies( p -> assertThat( p.toLowerCase( Locale.ROOT ) ).contains(
						"wrong definition of foreign key [fsv_fk_item_owner_fk]",
						"found columns [other_owner_id -> id]",
						"expecting columns [owner_id -> id]"
				) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsForeignKeyReferencingOtherColumn(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		execute( registry,
				"alter table fsv_fk_item add constraint fsv_fk_item_alt_fk foreign key (owner_id) references fsv_fk_owner (alt_id)" );
		assertThat( foreignKeyProblems( registry ) )
				.singleElement()
				.satisfies( p -> assertThat( p.toLowerCase( Locale.ROOT ) ).contains(
						"missing foreign key [fsv_fk_item_owner_fk]" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportSchemaCreation.class)
	void validationReportsForeignKeyReferencingTableInOtherSchema(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		execute( registry, dialect( registry ).getNamespaceSupport().getCreateSchemaCommands( "fsv_other" ) );
		perform( Action.CREATE_ONLY, otherSchemaOwnerModel, registry, false );
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		execute( registry,
				"alter table fsv_fk_item add constraint fsv_fk_item_other_fk foreign key (owner_id) references fsv_other.fsv_fk_owner (id)" );
		assertThat( foreignKeyProblems( registry ) )
				.singleElement()
				.satisfies( p -> assertThat( p.toLowerCase( Locale.ROOT ) ).contains(
						"missing foreign key [fsv_fk_item_owner_fk]" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void namedForeignKeyValidationReportsOnlyExplicitlyNamedForeignKeys(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		// the foreign key of ChangedItem has a generated name
		assertThat( foreignKeyProblems( registry, changedModel, "named" ) ).isEmpty();
		assertThat( foreignKeyProblems( registry, changedModel, "all" ) )
				.anyMatch( p -> p.contains( "missing foreign key" ) );
		// the foreign key of ConstrainedItem is explicitly named
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		assertThat( foreignKeyProblems( registry, constrainedItemModel, "named" ) )
				.singleElement()
				.satisfies( p -> assertThat( p.toLowerCase( Locale.ROOT ) ).contains(
						"missing foreign key [fsv_fk_item_owner_fk]" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(DB2Dialect.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner column names are case-insensitive, even when quoted")
	void validationDistinguishesQuotedColumnsOfPrimaryKey(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, quotedItemModel, registry, false );
		final var settings = settings( PRIMARY_KEY_VALIDATION, true );
		// the primary key is on "Code"
		assertThatCode( () -> performWithSettings( Action.VALIDATE, quotedItemModel, registry, settings, false ) )
				.doesNotThrowAnyException();
		// the primary key is mapped on "code"
		assertThatThrownBy( () -> performWithSettings( Action.VALIDATE, quotedOwnerLowerKeyModel, registry, settings, false ) )
				.isInstanceOfSatisfying( SchemaValidationException.class, e -> assertThat( e.getProblems() )
						.singleElement()
						.satisfies( p -> assertThat( p ).contains(
								"primary key mismatch in table [fsv_quoted_owner]",
								"found columns [Code]",
								"expecting [code]"
						) ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(DB2Dialect.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner column names are case-insensitive, even when quoted")
	void validationDistinguishesQuotedReferencingColumnsOfForeignKey(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		// the foreign key is on "Owner", referencing "Code"
		perform( Action.CREATE_ONLY, quotedItemModel, registry, false );
		assertThat( foreignKeyProblems( registry, quotedItemModel, "all" ) ).isEmpty();
		// the foreign key is mapped on "owner"
		assertThat( foreignKeyProblems( registry, quotedItemLowerModel, "all" ) )
				.singleElement()
				.satisfies( p -> assertThat( p ).contains(
						"wrong definition of foreign key [fsv_quoted_item_fk]",
						"found columns [Owner -> Code]",
						"expecting columns [owner -> Code]"
				) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(DB2Dialect.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner column names are case-insensitive, even when quoted")
	void validationDistinguishesQuotedReferencedColumnsOfForeignKey(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		perform( Action.CREATE_ONLY, quotedItemUnconstrainedModel, registry, false );
		// the foreign key on "Owner" references "code", the unique key, instead of "Code", the primary key
		execute( registry,
				"alter table fsv_quoted_item add constraint fsv_quoted_item_fk "
						+ "foreign key (\"Owner\") references fsv_quoted_owner (\"code\")" );
		assertThat( foreignKeyProblems( registry, quotedItemModel, "all" ) )
				.singleElement()
				.satisfies( p -> assertThat( p ).contains(
						"wrong definition of foreign key [fsv_quoted_item_fk]",
						"found columns [Owner -> code]",
						"expecting columns [Owner -> Code]"
				) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(DB2Dialect.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner column names are case-insensitive, even when quoted")
	void validationReportsUnmappedQuotedColumnDifferingOnlyInCase(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, quotedItemModel, registry, false );
		final var settings = settings( UNMAPPED_OBJECT_VALIDATION, true );
		// both "Code" and "code" are mapped
		assertThat( unexpectedColumns( registry, quotedItemModel, settings ) ).isEmpty();
		// only "Code" is mapped
		assertThat( unexpectedColumns( registry, quotedOwnerUpperOnlyModel, settings ) )
				.singleElement()
				.satisfies( p -> assertThat( p ).contains(
						"unexpected column [code] in table [fsv_quoted_owner]" ) );
		// only "code" is mapped
		assertThat( unexpectedColumns( registry, quotedOwnerLowerOnlyModel, settings ) )
				.singleElement()
				.satisfies( p -> assertThat( p ).contains(
						"unexpected column [Code] in table [fsv_quoted_owner]" ) );
	}

	/// Run on databases verified to retain both constraints. Others may reject the
	/// second constraint or ignore it as a duplicate, as Db2 does with SQL0541W.
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false)
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	void validationAcceptsEquivalentForeignKeysWithDifferentNames(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		execute(
				registry,
				"alter table fsv_fk_item add constraint fsv_fk_first foreign key (owner_id) references fsv_fk_owner (id)",
				"alter table fsv_fk_item add constraint fsv_fk_second foreign key (owner_id) references fsv_fk_owner (id)"
		);
		// verify that the metadata exposes both keys before matching them against a single mapping
		final var unexpected = unmappedObjectProblems(
				registry,
				unconstrainedItemModel,
				FOREIGN_KEY_VALIDATION,
				"none",
				"unexpected foreign key"
		);
		assertThat( unexpected ).hasSize( 2 )
				.anyMatch( p -> p.contains( "[fsv_fk_first]" ) )
				.anyMatch( p -> p.contains( "[fsv_fk_second]" ) );
		for ( var mode : List.of( "none", "named", "all" ) ) {
			assertThat( unmappedObjectProblems( registry, constrainedItemModel, FOREIGN_KEY_VALIDATION, mode, "foreign key" ) )
					.as( "with %s foreign key validation", mode )
					.isEmpty();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsIndexWithMappedNameButOtherColumnsOnce(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedProbeModel, registry, false );
		execute(
				registry,
				"create index fsv_probe_other on fsv_probe (code)",
				"create index fsv_probe_idx on fsv_probe (tag)"
		);
		// an explicitly mapped index is looked up by name, unlike a unique key's backing index
		for ( var mode : List.of( "none", "named", "all" ) ) {
			final var expected = mode.equals( "none" )
					? "unexpected index [fsv_probe_idx] on columns [tag]"
					: "index mismatch - `fsv_probe_idx`";
			assertThat( unmappedObjectProblems( registry, indexedProbeModel, INDEX_VALIDATION, mode, "" ) )
					.as( "with %s index validation", mode )
					.singleElement()
					.satisfies( p -> assertThat( p ).contains( expected ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsIndexWithUniqueColumnKeyName(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedProbeModel, registry, false );
		// @Column(unique = true) stores the generated key name on the column itself
		final var name = uniqueCodeProbeModel.getEntityBinding( UniqueCodeProbe.class.getName() )
				.getTable().getColumn( Identifier.toIdentifier( "code" ) ).getUniqueKeyName();
		assertThat( name ).isNotBlank();
		execute(
				registry,
				"create unique index fsv_probe_code on fsv_probe (code)",
				"create unique index " + name + " on fsv_probe (tag)"
		);
		assertThat( unmappedObjectProblems( registry, uniqueCodeProbeModel, UNIQUE_KEY_VALIDATION, "none", "" ) )
				.singleElement()
				.satisfies( p -> assertThat( p ).contains(
						"unexpected index [" + name.toLowerCase( Locale.ROOT ) + "] on columns [tag]"
				) );
	}

	/// Exercise unmapped-object validation in isolation. JDBC metadata does not
	/// supply a column name that forward validation can compare for the expression.
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(value = MySQLDialect.class, matchSubTypes = false, majorVersion = 8, minorVersion = 0, microVersion = 13)
	@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
	void validationChecksExpressionIndexPosition(boolean matchingPosition, ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedProbeModel, registry, false );
		final var columns = matchingPosition ? "code, (lower(tag))" : "(lower(tag)), code";
		execute( registry, "create index fsv_probe_expr on fsv_probe (" + columns + ")" );
		final var problems = unmappedObjectProblems( registry, expressionProbeModel, INDEX_VALIDATION, "none", "" );
		if ( matchingPosition ) {
			assertThat( problems ).isEmpty();
		}
		else {
			assertThat( problems ).singleElement()
					.satisfies( p -> assertThat( p ).contains( "unexpected expression index [fsv_probe_expr]" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsUnmappedForeignKeyWithMappedName(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		// the foreign key with another name has the mapped definition, so the one
		// with the mapped name is an additional constraint, which is not mapped
		execute( registry,
				"alter table fsv_fk_item add constraint fsv_fk_item_other_name foreign key (owner_id) references fsv_fk_owner (id)",
				"alter table fsv_fk_item add constraint fsv_fk_item_owner_fk foreign key (other_owner_id) references fsv_fk_owner (id)" );
		for ( var foreignKeyValidation : List.of( "none", "named", "all" ) ) {
			assertThat( unmappedObjectProblems( registry, constrainedItemModel, FOREIGN_KEY_VALIDATION, foreignKeyValidation, "foreign key" ) )
					.as( "with %s foreign key validation", foreignKeyValidation )
					.singleElement()
					.satisfies( p -> assertThat( p ).contains(
							"unexpected foreign key [fsv_fk_item_owner_fk] on columns [other_owner_id]" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsUnmappedForeignKeyWithOtherName(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		execute( registry,
				"alter table fsv_fk_item add constraint fsv_fk_item_other_name foreign key (owner_id) references fsv_fk_owner (id)",
				"alter table fsv_fk_item add constraint fsv_fk_item_unrelated foreign key (other_owner_id) references fsv_fk_owner (id)" );
		for ( var foreignKeyValidation : List.of( "none", "named", "all" ) ) {
			assertThat( unmappedObjectProblems( registry, constrainedItemModel, FOREIGN_KEY_VALIDATION, foreignKeyValidation, "foreign key" ) )
					.as( "with %s foreign key validation", foreignKeyValidation )
					.singleElement()
					.satisfies( p -> assertThat( p ).contains(
							"unexpected foreign key [fsv_fk_item_unrelated] on columns [other_owner_id]" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validationReportsForeignKeyWithMappedNameButOtherDefinitionOnce(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		assumeForeignKeysAlterable( registry );
		perform( Action.CREATE_ONLY, unconstrainedItemModel, registry, false );
		execute( registry,
				"alter table fsv_fk_item add constraint fsv_fk_item_owner_fk foreign key (other_owner_id) references fsv_fk_owner (id)" );
		// validation of the mapped foreign key reports it, so it is not reported as unexpected
		for ( var foreignKeyValidation : List.of( "named", "all" ) ) {
			assertThat( unmappedObjectProblems( registry, constrainedItemModel, FOREIGN_KEY_VALIDATION, foreignKeyValidation, "foreign key" ) )
					.as( "with %s foreign key validation", foreignKeyValidation )
					.singleElement()
					.satisfies( p -> assertThat( p ).contains( "wrong definition of foreign key [fsv_fk_item_owner_fk]" ) );
		}
		assertThat( unmappedObjectProblems( registry, constrainedItemModel, FOREIGN_KEY_VALIDATION, "none", "foreign key" ) )
				.singleElement()
				.satisfies( p -> assertThat( p ).contains( "unexpected foreign key [fsv_fk_item_owner_fk]" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void validationReportsUnmappedUniqueIndexWithMappedName(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedProbeModel, registry, false );
		// the unique constraint with another name backs the mapped unique key, so the
		// unique index with the mapped name is an additional constraint, which is not mapped
		execute( registry,
				"alter table fsv_probe add constraint fsv_probe_real_uk unique (code, tag)",
				"create unique index fsv_probe_uk on fsv_probe (tag)" );
		for ( var uniqueKeyValidation : List.of( "none", "named", "all" ) ) {
			assertThat( unmappedObjectProblems( registry, constrainedProbeModel, UNIQUE_KEY_VALIDATION, uniqueKeyValidation, "" ) )
					.as( "with %s unique key validation", uniqueKeyValidation )
					.singleElement()
					.satisfies( p -> assertThat( p ).contains( "unexpected index [fsv_probe_uk] on columns [tag]" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void validationReportsUnmappedUniqueIndexWithOtherName(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedProbeModel, registry, false );
		execute( registry,
				"alter table fsv_probe add constraint fsv_probe_real_uk unique (code, tag)",
				"create unique index fsv_probe_unrelated on fsv_probe (tag)" );
		for ( var uniqueKeyValidation : List.of( "none", "named", "all" ) ) {
			assertThat( unmappedObjectProblems( registry, constrainedProbeModel, UNIQUE_KEY_VALIDATION, uniqueKeyValidation, "" ) )
					.as( "with %s unique key validation", uniqueKeyValidation )
					.singleElement()
					.satisfies( p -> assertThat( p ).contains( "unexpected index [fsv_probe_unrelated] on columns [tag]" ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialectFeature(feature = RepresentsUniqueKeysAsConstraints.class)
	void validationReportsUniqueIndexWithMappedNameButOtherDefinitionOnce(ServiceRegistryScope scope) {
		final var registry = (ServiceRegistryImplementor) scope.getRegistry();
		perform( Action.CREATE_ONLY, unconstrainedProbeModel, registry, false );
		execute( registry, "create unique index fsv_probe_uk on fsv_probe (tag)" );
		// validation of the mapped unique key reports it, so it is not reported as unexpected
		for ( var uniqueKeyValidation : List.of( "named", "all" ) ) {
			assertThat( unmappedObjectProblems( registry, constrainedProbeModel, UNIQUE_KEY_VALIDATION, uniqueKeyValidation, "" ) )
					.as( "with %s unique key validation", uniqueKeyValidation )
					.singleElement()
					.satisfies( p -> assertThat( p ).contains( "unique-key mismatch - `fsv_probe_uk`" ) );
		}
		assertThat( unmappedObjectProblems( registry, constrainedProbeModel, UNIQUE_KEY_VALIDATION, "none", "" ) )
				.singleElement()
				.satisfies( p -> assertThat( p ).contains( "unexpected index [fsv_probe_uk] on columns [tag]" ) );
	}

	/// The problems reported by validation of the unmapped objects, and of the mapped
	/// constraints with the given setting, which contain the given text, in lower case,
	/// since some databases change the case of unquoted names.
	private List<String> unmappedObjectProblems(
			ServiceRegistryImplementor registry,
			Metadata metadata,
			String setting,
			String value,
			String text) {
		final var settings = Map.<String, Object>of( UNMAPPED_OBJECT_VALIDATION, true, setting, value );
		try {
			performWithSettings( Action.VALIDATE, metadata, registry, settings, false );
			return List.of();
		}
		catch (SchemaValidationException e) {
			return e.getProblems().stream()
					.map( p -> p.toLowerCase( Locale.ROOT ) )
					.filter( p -> p.contains( text ) )
					.toList();
		}
	}

	private List<String> unexpectedColumns(
			ServiceRegistryImplementor registry,
			Metadata metadata,
			Map<String, Object> settings) {
		try {
			performWithSettings( Action.VALIDATE, metadata, registry, settings, false );
			return List.of();
		}
		catch (SchemaValidationException e) {
			return e.getProblems().stream().filter( p -> p.contains( "unexpected column" ) ).toList();
		}
	}

	private static void assumeForeignKeysAlterable(ServiceRegistryImplementor registry) {
		assumeTrue( dialect( registry ).getForeignKeySupport().supportsAlterTableConstraints() );
	}

	private List<String> foreignKeyProblems(ServiceRegistryImplementor registry) {
		return foreignKeyProblems( registry, constrainedItemModel, "all" );
	}

	private List<String> foreignKeyProblems(
			ServiceRegistryImplementor registry,
			Metadata metadata,
			String foreignKeyValidation) {
		try {
			performWithSettings(
					Action.VALIDATE,
					metadata,
					registry,
					settings( FOREIGN_KEY_VALIDATION, foreignKeyValidation ),
					false
			);
			return List.of();
		}
		catch (SchemaValidationException e) {
			return e.getProblems().stream().filter( p -> p.contains( "foreign key" ) ).toList();
		}
	}

	private static Map<String, Object> settings(String setting, Object value) {
		return Map.of( setting, value );
	}

	private static Map<String, Object> allChecks() {
		return Map.of(
				INDEX_VALIDATION, "all",
				UNIQUE_KEY_VALIDATION, "all",
				PRIMARY_KEY_VALIDATION, true,
				FOREIGN_KEY_VALIDATION, "all",
				NULLABILITY_VALIDATION, NullabilityValidation.BOTH,
				LENGTH_VALIDATION, true,
				UNMAPPED_OBJECT_VALIDATION, true
		);
	}

	private void perform(
			Action action,
			Metadata metadata,
			ServiceRegistryImplementor registry,
			boolean ignoreErrors) {
		performWithSettings( action, metadata, registry, Map.of(), ignoreErrors );
	}

	private void performWithSettings(
			Action action,
			Metadata metadata,
			ServiceRegistryImplementor registry,
			Map<String, Object> extraSettings,
			boolean ignoreErrors) {
		final var settings = new HashMap<>( registry.requireService( ConfigurationService.class ).getSettings() );
		settings.put( HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY, strategy );
		settings.putAll( extraSettings );
		SchemaManagementToolCoordinator.performDatabaseAction(
				action,
				metadata,
				tool,
				registry,
				new Options( settings, ignoreErrors ),
				ContributableMatcher.ALL
		);
	}

	@Entity(name = "Owner")
	@Table(name = "fsv_owner")
	public static class Owner {
		@Id
		private Long id;
	}

	@Entity(name = "ExistingItem")
	@Table(name = "fsv_item")
	public static class ExistingItem {
		@Id
		private Long id;
		@Column(name = "code")
		private Integer code;
		@Column(name = "name", length = 255)
		private String name;
		@Column(name = "description")
		private String description;
		@Column(name = "owner_id")
		private Long ownerId;
	}

	@Entity(name = "ChangedItem")
	@Table(name = "fsv_item", indexes = @Index(name = "item_name_idx", columnList = "name"))
	public static class ChangedItem {
		@Id
		private Long id;
		@Column(name = "code")
		private String code;
		@Column(name = "name", length = 100)
		private String name;
		@Column(name = "description", nullable = false)
		private String description;
		@ManyToOne
		@JoinColumn(name = "owner_id")
		private Owner owner;
		@Column(name = "added", unique = true)
		private String added;
	}

	@Entity(name = "CodeWithIndex")
	@Table(name = "fsv_code", indexes = @Index(name = "fsv_code_key", columnList = "code"))
	public static class CodeWithIndex {
		@Id
		private Long id;
		@Column(name = "code")
		private String code;
	}

	@Entity(name = "CodeWithUniqueKey")
	@Table(name = "fsv_code", uniqueConstraints = @UniqueConstraint(name = "fsv_code_uk", columnNames = "code"))
	public static class CodeWithUniqueKey {
		@Id
		private Long id;
		@Column(name = "code")
		private String code;
	}

	@Entity(name = "CodeWithSameNameUniqueKey")
	@Table(name = "fsv_code", uniqueConstraints = @UniqueConstraint(name = "fsv_code_key", columnNames = "code"))
	public static class CodeWithSameNameUniqueKey {
		@Id
		private Long id;
		@Column(name = "code")
		private String code;
	}

	@Entity(name = "KeyedBefore")
	@Table(name = "fsv_keyed")
	public static class KeyedBefore {
		@Id
		@Column(name = "id")
		private Long id;
		@Column(name = "alt_id")
		private Long altId;
		@Column(name = "amount", precision = 10, scale = 2)
		private BigDecimal amount;
	}

	@Entity(name = "KeyedAfter")
	@Table(name = "fsv_keyed")
	public static class KeyedAfter {
		@Id
		@Column(name = "alt_id")
		private Long altId;
		@Column(name = "id")
		private Long id;
		@Column(name = "amount", precision = 12, scale = 4)
		private BigDecimal amount;
	}

	@Entity(name = "SequencedBefore")
	@Table(name = "fsv_sequenced")
	public static class SequencedBefore {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "fsv_gen")
		@SequenceGenerator(name = "fsv_gen", sequenceName = "fsv_seq", allocationSize = 50)
		private Long id;
	}

	@Entity(name = "SequencedAfter")
	@Table(name = "fsv_sequenced")
	public static class SequencedAfter {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "fsv_gen")
		@SequenceGenerator(name = "fsv_gen", sequenceName = "fsv_seq", allocationSize = 10)
		private Long id;
	}

	@Entity(name = "OtherSequenced")
	@Table(name = "fsv_other_sequenced")
	public static class OtherSequenced {
		@Id
		@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "fsv_other_gen")
		@SequenceGenerator(name = "fsv_other_gen", sequenceName = "fsv_other_seq")
		private Long id;
	}

	@Entity(name = "Pair")
	@Table(name = "fsv_pair",
			uniqueConstraints = @UniqueConstraint(name = "fsv_pair_uk", columnNames = {"pair_first", "pair_second"}))
	public static class Pair {
		@Id
		private Long id;
		@Column(name = "pair_first")
		private String first;
		@Column(name = "pair_second")
		private String second;
	}

	@Entity(name = "PairReordered")
	@Table(name = "fsv_pair",
			uniqueConstraints = @UniqueConstraint(name = "fsv_pair_reordered_uk", columnNames = {"pair_second", "pair_first"}))
	public static class PairReordered {
		@Id
		private Long id;
		@Column(name = "pair_first")
		private String first;
		@Column(name = "pair_second")
		private String second;
	}

	@Entity(name = "PairUnknownColumn")
	@Table(name = "fsv_pair",
			uniqueConstraints = @UniqueConstraint(name = "fsv_pair_uk", columnNames = {"pairfirst", "pair_second"}))
	public static class PairUnknownColumn {
		@Id
		private Long id;
		@Column(name = "pair_first")
		private String first;
		@Column(name = "pair_second")
		private String second;
	}

	/// An entity mapped to a view, which has neither a primary key nor a foreign key.
	@Entity(name = "ItemView")
	@Table(name = "fsv_item_view")
	@Immutable
	public static class ItemView {
		@Id
		private Long id;
		@ManyToOne
		@JoinColumn(name = "owner_id")
		private Owner owner;
	}

	@Entity(name = "FkOwner")
	@Table(name = "fsv_fk_owner")
	public static class FkOwner {
		@Id
		private Long id;
		@Column(name = "alt_id", unique = true, nullable = false)
		private Long altId;
	}

	/// Creates the referencing table without a foreign key, which each test adds by hand.
	@Entity(name = "UnconstrainedItem")
	@Table(name = "fsv_fk_item")
	public static class UnconstrainedItem {
		@Id
		private Long id;
		@Column(name = "owner_id")
		private Long ownerId;
		@Column(name = "other_owner_id")
		private Long otherOwnerId;
	}

	@Entity(name = "ConstrainedItem")
	@Table(name = "fsv_fk_item")
	public static class ConstrainedItem {
		@Id
		private Long id;
		@ManyToOne
		@JoinColumn(name = "owner_id", foreignKey = @ForeignKey(name = "fsv_fk_item_owner_fk"))
		private FkOwner owner;
		@Column(name = "other_owner_id")
		private Long otherOwnerId;
	}

	@MappedSuperclass
	public static class Probe {
		@Id
		private Long id;
		@Column(name = "code", nullable = false)
		private String code;
		@Column(name = "tag", nullable = false)
		private String tag;
	}

	/// Creates the probe table without the indexes or unique keys added by individual tests.
	@Entity(name = "UnconstrainedProbe")
	@Table(name = "fsv_probe")
	public static class UnconstrainedProbe extends Probe {
	}

	@Entity(name = "IndexedProbe")
	@Table(name = "fsv_probe", indexes = @Index(name = "fsv_probe_idx", columnList = "code"))
	public static class IndexedProbe extends Probe {
	}

	@Entity(name = "ExpressionProbe")
	@Table(name = "fsv_probe", indexes = @Index(name = "fsv_probe_expr", columnList = "code, (lower(tag))"))
	public static class ExpressionProbe extends Probe {
	}

	@Entity(name = "UniqueCodeProbe")
	@Table(name = "fsv_probe")
	public static class UniqueCodeProbe {
		@Id
		private Long id;
		@Column(name = "code", nullable = false, unique = true)
		private String code;
		@Column(name = "tag", nullable = false)
		private String tag;
	}

	@Entity(name = "ConstrainedProbe")
	@Table(name = "fsv_probe",
			uniqueConstraints = @UniqueConstraint(name = "fsv_probe_uk", columnNames = { "code", "tag" }))
	public static class ConstrainedProbe extends Probe {
	}

	@Entity(name = "ProbeWithUnknownColumn")
	@Table(name = "fsv_probe",
			uniqueConstraints = @UniqueConstraint(name = "fsv_probe_uk", columnNames = { "missing_code", "tag" }))
	public static class ProbeWithUnknownColumn extends Probe {
	}

	@Entity(name = "OtherSchemaOwner")
	@Table(name = "fsv_fk_owner", schema = "fsv_other")
	public static class OtherSchemaOwner {
		@Id
		private Long id;
	}

	/// A table with distinct quoted columns whose names differ only in case.
	@Entity(name = "QuotedOwner")
	@Table(name = "fsv_quoted_owner")
	public static class QuotedOwner {
		@Id
		@Column(name = "`Code`")
		private Long upperCode;
		@Column(name = "`code`", unique = true, nullable = false)
		private Long lowerCode;
	}

	@Entity(name = "QuotedOwnerLowerKey")
	@Table(name = "fsv_quoted_owner")
	public static class QuotedOwnerLowerKey {
		@Column(name = "`Code`")
		private Long upperCode;
		@Id
		@Column(name = "`code`")
		private Long lowerCode;
	}

	@Entity(name = "QuotedOwnerUpperOnly")
	@Table(name = "fsv_quoted_owner")
	public static class QuotedOwnerUpperOnly {
		@Id
		@Column(name = "`Code`")
		private Long upperCode;
	}

	@Entity(name = "QuotedOwnerLowerOnly")
	@Table(name = "fsv_quoted_owner")
	public static class QuotedOwnerLowerOnly {
		@Id
		@Column(name = "`code`")
		private Long lowerCode;
	}

	@Entity(name = "QuotedItem")
	@Table(name = "fsv_quoted_item")
	public static class QuotedItem {
		@Id
		private Long id;
		@ManyToOne
		@JoinColumn(name = "`Owner`", foreignKey = @ForeignKey(name = "fsv_quoted_item_fk"))
		private QuotedOwner owner;
		@Column(name = "`owner`")
		private Long lowerOwner;
	}

	@Entity(name = "QuotedItemLower")
	@Table(name = "fsv_quoted_item")
	public static class QuotedItemLower {
		@Id
		private Long id;
		@Column(name = "`Owner`")
		private Long upperOwner;
		@ManyToOne
		@JoinColumn(name = "`owner`", foreignKey = @ForeignKey(name = "fsv_quoted_item_fk"))
		private QuotedOwner owner;
	}

	/// Creates the referencing table without a foreign key, which the test adds by hand.
	@Entity(name = "QuotedItemUnconstrained")
	@Table(name = "fsv_quoted_item")
	public static class QuotedItemUnconstrained {
		@Id
		private Long id;
		@Column(name = "`Owner`")
		private Long upperOwner;
		@Column(name = "`owner`")
		private Long lowerOwner;
	}

	@Entity(name = "MissingEntity")
	@Table(name = "fsv_missing")
	public static class MissingEntity {
		@Id
		private Long id;
	}

	private record Options(Map<String, Object> settings, boolean ignoreErrors)
			implements ExecutionOptions, ExceptionHandler {
		@Override
		public void handleException(CommandAcceptanceException exception) {
			if ( !ignoreErrors ) {
				throw exception;
			}
		}

		@Override
		public Map<String, Object> getConfigurationValues() {
			return settings;
		}

		@Override
		public boolean shouldManageNamespaces() {
			return false;
		}

		@Override
		public ExceptionHandler getExceptionHandler() {
			return this;
		}
	}
}
