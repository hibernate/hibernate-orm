package org.hibernate.community.dialect;

import java.sql.Types;
import java.util.List;
import java.util.Map;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.tool.schema.extract.internal.ColumnInformationImpl;
import org.hibernate.tool.schema.extract.internal.IndexInformationImpl;
import org.hibernate.tool.schema.extract.spi.IndexInformation;
import org.hibernate.tool.schema.extract.spi.TableInformation;
import org.hibernate.tool.schema.internal.GroupedSchemaValidatorImpl;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.SchemaToolingSettings.UNIQUE_KEY_VALIDATION;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Tests that schema validation checks unique keys on SQLite, which supports them
/// in `create table`, but cannot add them to an existing table.
@BaseUnitTest
class SQLiteUniqueKeyValidationTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void validatesUniqueKeyWhichCannotBeAdded() {
		assertThatCode( () -> validate( true ) ).doesNotThrowAnyException();
		assertThatThrownBy( () -> validate( false ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessageContaining( "Missing unique constraint named `books_title_uk`" );
	}

	private static void validate(boolean indexExists) {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, SQLiteDialect.class )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.build() ) {
			final var metadata = new MetadataSources( registry ).buildMetadata();
			final var dialect = metadata.getDatabase().getDialect();
			final var table = new Table( "test", "books" );
			final var column = new Column( "title" );
			column.setSqlTypeCode( Types.VARCHAR );
			column.setSqlType( "varchar(255)" );
			table.addColumn( column );
			final var uniqueKey = table.getOrCreateUniqueKey( "books_title_uk" );
			uniqueKey.addColumn( column );
			assertThat( dialect.getUniqueDelegate().getAlterTableToAddUniqueKeyCommand( uniqueKey, metadata, null ) )
					.isEmpty();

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
			final List<IndexInformation> indexes = indexExists
					? List.of( new IndexInformationImpl(
							Identifier.toIdentifier( "sqlite_autoindex_books_1" ),
							List.of( title ),
							true,
							null
					) )
					: List.of();
			when( tableInformation.getName() ).thenReturn( table.getQualifiedTableName() );
			when( tableInformation.getColumn( any() ) ).thenReturn( title );
			when( tableInformation.getIndexes() ).thenReturn( indexes );
			final var options = mock( ExecutionOptions.class );
			when( options.getConfigurationValues() ).thenReturn( Map.of( UNIQUE_KEY_VALIDATION, "all" ) );
			new GroupedSchemaValidatorImpl( null, null ) {
				void validate() {
					validateTable( table, tableInformation, metadata, options, dialect );
				}
			}.validate();
		}
	}
}
