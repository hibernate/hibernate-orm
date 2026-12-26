package org.hibernate.orm.test.schemaupdate;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.tool.schema.extract.internal.ColumnInformationImpl;
import org.hibernate.tool.schema.extract.internal.IndexInformationImpl;
import org.hibernate.tool.schema.extract.internal.InformationExtractorJdbcDatabaseMetaDataImpl;
import org.hibernate.tool.schema.extract.internal.TableInformationImpl;
import org.hibernate.tool.schema.extract.spi.ExtractionContext;
import org.hibernate.tool.schema.extract.spi.IndexInformation;
import org.hibernate.tool.schema.extract.spi.TableInformation;
import org.hibernate.tool.schema.internal.GroupedSchemaValidatorImpl;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.SchemaToolingSettings.INDEX_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNIQUE_KEY_VALIDATION;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@BaseUnitTest
@JiraKey("HHH-15123")
class IndexInformationExtractionTest {
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void extractsExpressionIndexes(boolean namespace) throws SQLException {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, H2Dialect.class )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.build() ) {
			final var environment = registry.requireService( JdbcEnvironment.class );
			final var databaseAccess = mock( ExtractionContext.DatabaseObjectAccess.class );
			final var context = mock( ExtractionContext.class );
			final var jdbcMetadata = mock( DatabaseMetaData.class );
			when( context.getServiceRegistry() ).thenReturn( registry );
			when( context.getJdbcEnvironment() ).thenReturn( environment );
			when( context.getDatabaseObjectAccess() ).thenReturn( databaseAccess );
			when( context.getJdbcDatabaseMetaData() ).thenReturn( jdbcMetadata );

			final var extractor = new InformationExtractorJdbcDatabaseMetaDataImpl( context ) {
				@Override
				public boolean supportsBulkIndexRetrieval() {
					return true;
				}
			};
			final var table = new TableInformationImpl(
					extractor, environment.getIdentifierHelper(),
					new QualifiedTableName( null, null, Identifier.toIdentifier( "books" ) ), true, null );
			final var title = new ColumnInformationImpl(
					table, Identifier.toIdentifier( "title" ), Types.VARCHAR, "varchar", 255, 0, true );
			final var author = new ColumnInformationImpl(
					table, Identifier.toIdentifier( "author" ), Types.VARCHAR, "varchar", 255, 0, true );
			table.addColumn( title );
			table.addColumn( author );
			when( databaseAccess.locateTableInformation( any() ) ).thenReturn( table );

			final var rows = mock( ResultSet.class );
			when( rows.next() ).thenReturn( true, true, true, true, true, true, true, true, false );
			when( rows.getShort( "TYPE" ) ).thenReturn( DatabaseMetaData.tableIndexOther );
			when( rows.getString( "TABLE_NAME" ) ).thenReturn( "books" );
			when( rows.getString( "INDEX_NAME" ) )
					.thenReturn( "normal", "expression", "mixed", "mixed", "mixed", "named_expression", "Role", "role" );
			when( rows.getString( "COLUMN_NAME" ) )
					.thenReturn( "title", null, "title", null, "author", "lower(title)", "title", "author" );
			when( jdbcMetadata.getIndexInfo( anyString(), anyString(), nullable( String.class ), eq( false ), eq( true ) ) )
					.thenReturn( rows );

			final var indexes = namespace
					? extractor.getIndexes( null, null ).getIndexesInformation( "books" )
					: extractor.getIndexes( table );
			final var byName = new HashMap<String, IndexInformation>();
			indexes.forEach( index -> byName.put( index.getIndexIdentifier().getText(), index ) );
			assertThat( byName )
					.containsOnlyKeys( "normal", "expression", "mixed", "named_expression", "Role", "role" );
			assertThat( byName.get( "normal" ).getIndexedColumns() ).containsExactly( title );
			assertThat( byName.get( "expression" ).getIndexedColumns() ).containsExactly( (ColumnInformationImpl) null );
			assertThat( byName.get( "mixed" ).getIndexedColumns() ).containsExactly( title, null, author );
			assertThat( byName.get( "named_expression" ).getIndexedColumns() ).containsExactly( (ColumnInformationImpl) null );
			// distinct quoted names which differ only in case
			assertThat( byName.get( "Role" ).getIndexedColumns() ).containsExactly( title );
			assertThat( byName.get( "role" ).getIndexedColumns() ).containsExactly( author );
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void reportsExpressionColumnMismatch(boolean unique) {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, H2Dialect.class )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.build() ) {
			final var metadata = new MetadataSources( registry ).buildMetadata();
			final var table = new Table( "test", "books" );
			final var column = new Column( "title" );
			column.setSqlTypeCode( Types.VARCHAR );
			column.setSqlType( "varchar(255)" );
			table.addColumn( column );
			if ( unique ) {
				table.getOrCreateUniqueKey( "expression" ).addColumn( column );
			}
			else {
				table.getOrCreateIndex( "expression" ).addColumn( column );
			}
			final var tableInformation = mock( TableInformation.class );
			when( tableInformation.getName() ).thenReturn( table.getQualifiedTableName() );
			when( tableInformation.getColumn( any() ) ).thenReturn( new ColumnInformationImpl(
					tableInformation,
					Identifier.toIdentifier( "title" ),
					Types.VARCHAR,
					"varchar",
					255,
					0,
					true
			) );
			when( tableInformation.getIndex( any() ) ).thenReturn( new IndexInformationImpl(
					Identifier.toIdentifier( "expression" ), Collections.singletonList( null ) ) );
			final var options = mock( ExecutionOptions.class );
			when( options.getConfigurationValues() ).thenReturn( Map.of(
					INDEX_VALIDATION, "all", UNIQUE_KEY_VALIDATION, "all" ) );
			final var validator = new GroupedSchemaValidatorImpl( null, null ) {
				void validate() {
					validateTable( table, tableInformation, metadata, options, new H2Dialect() );
				}
			};
			assertThatThrownBy( validator::validate )
					.isInstanceOf( SchemaManagementException.class )
					.hasMessageContaining( unique ? "Unique-key mismatch" : "Index mismatch" );
		}
	}

	@ParameterizedTest
	@CsvSource(nullValues = "unknown", value = {
			// the index with the name of the unique key is assumed unique if this is unknown
			"uk_title, unknown, true",
			"uk_title, true, true",
			"uk_title, false, false",
			// an index matched by its columns alone must be known to be unique
			"other_index, unknown, false",
			"other_index, true, true",
			"other_index, false, false"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21460")
	void requiresConfirmedUniquenessOfDifferentlyNamedIndex(String indexName, Boolean unique, boolean valid) {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, H2Dialect.class )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.build() ) {
			final var metadata = new MetadataSources( registry ).buildMetadata();
			final var table = new Table( "test", "books" );
			final var column = new Column( "title" );
			column.setSqlTypeCode( Types.VARCHAR );
			column.setSqlType( "varchar(255)" );
			table.addColumn( column );
			table.getOrCreateUniqueKey( "uk_title" ).addColumn( column );
			final var tableInformation = mock( TableInformation.class );
			final var title = new ColumnInformationImpl(
					tableInformation,
					Identifier.toIdentifier( "title" ),
					Types.VARCHAR,
					"varchar",
					255,
					0,
					true
			);
			final var index = new IndexInformationImpl(
					Identifier.toIdentifier( indexName ),
					List.of( title ),
					unique,
					null
			);
			when( tableInformation.getName() ).thenReturn( table.getQualifiedTableName() );
			when( tableInformation.getColumn( any() ) ).thenReturn( title );
			when( tableInformation.getIndexes() ).thenReturn( List.of( index ) );
			when( tableInformation.getIndex( Identifier.toIdentifier( indexName ) ) ).thenReturn( index );
			final var options = mock( ExecutionOptions.class );
			when( options.getConfigurationValues() ).thenReturn( Map.of( UNIQUE_KEY_VALIDATION, "all" ) );
			final var validator = new GroupedSchemaValidatorImpl( null, null ) {
				void validate() {
					validateTable( table, tableInformation, metadata, options, new H2Dialect() );
				}
			};
			if ( valid ) {
				validator.validate();
			}
			else {
				assertThatThrownBy( validator::validate )
						.isInstanceOf( SchemaManagementException.class )
						.hasMessageContaining( "uk_title" );
			}
		}
	}
}
