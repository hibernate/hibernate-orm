package org.hibernate.orm.test.schemavalidation;

import java.sql.Types;
import java.util.Arrays;
import java.util.List;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Formula;
import org.hibernate.mapping.Table;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.tool.schema.extract.internal.ColumnInformationImpl;
import org.hibernate.tool.schema.extract.internal.IndexInformationImpl;
import org.hibernate.tool.schema.extract.spi.ColumnInformation;
import org.hibernate.tool.schema.extract.spi.IndexInformation;
import org.hibernate.tool.schema.extract.spi.TableInformation;
import org.hibernate.tool.schema.internal.GroupedSchemaValidatorImpl;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Tests that full schema validation reports an unmapped index on an expression as an
/// expression index. Its JDBC metadata names no column for the expression, so the index
/// would otherwise be reported as an index on a `null` column. The index metadata is
/// built by hand, since not every database supports indexes on expressions.
@BaseUnitTest
@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
class UnexpectedExpressionIndexTest {
	private Table table;

	@BeforeEach
	void setUp() {
		table = new Table( "test", "books" );
		table.addColumn( new Column( "title" ) );
	}

	@Test
	void matchesExpressionOnlyAtTheMappedPosition() {
		final var index = table.getOrCreateIndex( "books_idx" );
		index.addColumn( new Column( "title" ) );
		index.addColumn( new Formula( "lower(title)" ) );

		assertThatCode( () -> validateUnexpectedIndex( "books_idx", "title", null ) )
				.doesNotThrowAnyException();
		assertThatThrownBy( () -> validateUnexpectedIndex( "books_idx", null, "title" ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessageContaining( "unexpected expression index [books_idx]" );
	}

	@Test
	void reportsIndexOnExpression() {
		assertThatThrownBy( () -> validateUnexpectedIndex( "books_title_lower_idx", (String) null ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessage( "Schema validation: unexpected expression index [books_title_lower_idx] in table [books]" );
	}

	@Test
	void reportsIndexOnColumnAndExpression() {
		assertThatThrownBy( () -> validateUnexpectedIndex( "books_title_author_idx", "title", null ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessage( "Schema validation: unexpected expression index [books_title_author_idx] in table [books]" );
	}

	@Test
	void reportsIndexOnColumns() {
		assertThatThrownBy( () -> validateUnexpectedIndex( "books_title_idx", "title" ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessage( "Schema validation: unexpected index [books_title_idx] on columns [title] in table [books]" );
	}

	/// Validates the mapped table against an index whose `null` columns are expressions.
	private void validateUnexpectedIndex(String indexName, String... indexedColumns) {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, H2Dialect.class )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.build() ) {
			final var metadata = new MetadataSources( registry ).buildMetadata();
			final var tableInformation = mock( TableInformation.class );
			when( tableInformation.getName() ).thenReturn( table.getQualifiedTableName() );
			final List<ColumnInformation> columns = Arrays.stream( indexedColumns )
					.map( name -> name == null
							? null
							: (ColumnInformation) new ColumnInformationImpl( tableInformation,
									Identifier.toIdentifier( name ), Types.VARCHAR, "varchar", 255, 0, true ) )
					.toList();
			final List<IndexInformation> indexes =
					List.of( new IndexInformationImpl( Identifier.toIdentifier( indexName ), columns, false, null ) );
			when( tableInformation.getIndexes() ).thenReturn( indexes );
			when( tableInformation.getIndex( Identifier.toIdentifier( indexName ) ) ).thenReturn( indexes.get( 0 ) );
			for ( var column : columns ) {
				if ( column != null ) {
					when( tableInformation.getColumn( column.getColumnIdentifier() ) ).thenReturn( column );
				}
			}

			final var options = mock( ExecutionOptions.class );
			new GroupedSchemaValidatorImpl( null, null ) {
				void validate() {
					validateUnexpectedIndexes( table, tableInformation, metadata, options );
				}
			}.validate();
		}
	}
}
