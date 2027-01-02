package org.hibernate.orm.test.schemaupdate;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.tool.schema.extract.internal.ColumnInformationImpl;
import org.hibernate.tool.schema.extract.internal.InformationExtractorSybaseJtdsImpl;
import org.hibernate.tool.schema.extract.internal.TableInformationImpl;
import org.hibernate.tool.schema.extract.spi.ExtractionContext;
import org.hibernate.tool.schema.extract.spi.ForeignKeyInformation;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/// Tests the foreign keys extracted from `DatabaseMetaData.getImportedKeys()`, which
/// is the fallback for Sybase with jTDS, both for a single table and for a namespace.
@BaseUnitTest
@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
class ForeignKeyInformationExtractionTest {

	private record Row(String name, String column, String referencedTable, String referencedColumn, int position) {
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void distinguishesNamesDifferingInCase(boolean namespace) throws SQLException {
		assertThat( extract( namespace,
				new Row( "Role", "a", "parents", "id", 1 ),
				new Row( "role", "b", "parents", "id", 1 )
		) ).containsExactlyInAnyOrder( "Role: a->parents.id", "role: b->parents.id" );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void combinesColumnsOfNamedForeignKey(boolean namespace) throws SQLException {
		assertThat( extract( namespace,
				new Row( "one", "a", "parents", "id", 1 ),
				new Row( "two", "b", "parents", "id", 1 ),
				new Row( "one", "c", "parents", "id2", 2 ),
				new Row( "two", "d", "parents", "id2", 2 )
		) ).containsExactlyInAnyOrder(
				"one: a->parents.id, c->parents.id2",
				"two: b->parents.id, d->parents.id2"
		);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void separatesUnnamedSingleColumnForeignKeys(boolean namespace) throws SQLException {
		assertThat( extract( namespace,
				new Row( null, "a", "parents", "id", 1 ),
				new Row( null, "b", "parents", "id", 1 )
		) ).containsExactlyInAnyOrder( "null: a->parents.id", "null: b->parents.id" );
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void combinesColumnsOfUnnamedCompositeForeignKey(boolean namespace) throws SQLException {
		assertThat( extract( namespace,
				new Row( null, "c", "others", "id", 1 ),
				new Row( null, "a", "parents", "id", 1 ),
				new Row( null, "b", "parents", "id2", 2 )
		) ).containsExactlyInAnyOrder(
				"null: c->others.id",
				"null: a->parents.id, b->parents.id2"
		);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void separatesContiguousUnnamedCompositeForeignKeys(boolean namespace) throws SQLException {
		assertThat( extract( namespace,
				new Row( null, "a", "parents", "id", 1 ),
				new Row( null, "b", "parents", "id2", 2 ),
				new Row( null, "c", "parents", "id", 1 ),
				new Row( null, "d", "parents", "id2", 2 )
		) ).containsExactlyInAnyOrder(
				"null: a->parents.id, b->parents.id2",
				"null: c->parents.id, d->parents.id2"
		);
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void doesNotCombineAmbiguousUnnamedRows(boolean namespace) throws SQLException {
		// sorted by KEY_SEQ, so that either "c" or "d" may belong to the foreign key of "a"
		assertThat( extract( namespace,
				new Row( null, "a", "parents", "id", 1 ),
				new Row( null, "b", "parents", "id", 1 ),
				new Row( null, "c", "parents", "id2", 2 ),
				new Row( null, "d", "parents", "id2", 2 )
		) ).containsExactlyInAnyOrder(
				"null: a->parents.id",
				"null: b->parents.id",
				"null: c->parents.id2",
				"null: d->parents.id2"
		);
	}

	/// Extracts the foreign keys, and describes each by its name and column references.
	private static List<String> extract(boolean namespace, Row... rows) throws SQLException {
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, H2Dialect.class )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.build() ) {
			final var environment = registry.requireService( JdbcEnvironment.class );
			final var databaseAccess = mock( ExtractionContext.DatabaseObjectAccess.class );
			final var context = mock( ExtractionContext.class );
			when( context.getServiceRegistry() ).thenReturn( registry );
			when( context.getJdbcEnvironment() ).thenReturn( environment );
			when( context.getDatabaseObjectAccess() ).thenReturn( databaseAccess );
			// the Sybase procedure is unavailable
			final var connection = mock( Connection.class );
			when( connection.prepareCall( anyString() ) ).thenThrow( new SQLException( "Permission denied" ) );
			when( context.getJdbcConnection() ).thenReturn( connection );
			final var jdbcMetadata = mock( DatabaseMetaData.class );
			when( context.getJdbcDatabaseMetaData() ).thenReturn( jdbcMetadata );
			final var resultSet = resultSet( rows );
			when( jdbcMetadata.getImportedKeys( anyString(), anyString(), nullable( String.class ) ) )
					.thenReturn( resultSet );

			final var extractor = new InformationExtractorSybaseJtdsImpl( context ) {
				@Override
				public boolean supportsBulkForeignKeyRetrieval() {
					return true;
				}
			};
			final var children = table( extractor, environment, "children", "a", "b", "c", "d" );
			final var parents = table( extractor, environment, "parents", "id", "id2" );
			final var others = table( extractor, environment, "others", "id" );
			when( databaseAccess.locateTableInformation( any() ) ).thenAnswer( invocation -> {
				final QualifiedTableName name = invocation.getArgument( 0 );
				return switch ( name.getTableName().getText() ) {
					case "children" -> children;
					case "parents" -> parents;
					default -> others;
				};
			} );

			if ( namespace ) {
				// the table must keep the extracted foreign keys separate as well
				final var extracted = extractor.getForeignKeys( null, null ).getForeignKeysInformation( "children" );
				when( databaseAccess.isCaching() ).thenReturn( true );
				when( databaseAccess.locateForeignKeyInformation( any() ) ).thenReturn( extracted );
			}
			final var descriptions = new ArrayList<String>();
			children.getForeignKeys().forEach( foreignKey -> descriptions.add( describe( foreignKey ) ) );
			return descriptions;
		}
	}

	private static TableInformationImpl table(
			InformationExtractorSybaseJtdsImpl extractor,
			JdbcEnvironment environment,
			String name,
			String... columns) {
		final var table = new TableInformationImpl(
				extractor,
				environment.getIdentifierHelper(),
				new QualifiedTableName( null, null, Identifier.toIdentifier( name ) ),
				true,
				null
		);
		for ( var column : columns ) {
			table.addColumn( new ColumnInformationImpl(
					table,
					Identifier.toIdentifier( column ),
					Types.BIGINT,
					"bigint",
					19,
					0,
					true
			) );
		}
		return table;
	}

	private static ResultSet resultSet(Row... rows) throws SQLException {
		final var current = new AtomicInteger( -1 );
		final var resultSet = mock( ResultSet.class );
		when( resultSet.next() ).thenAnswer( invocation -> current.incrementAndGet() < rows.length );
		when( resultSet.getInt( "KEY_SEQ" ) ).thenAnswer( invocation -> rows[current.get()].position );
		when( resultSet.getString( anyString() ) ).thenAnswer( invocation -> {
			final var row = rows[current.get()];
			return switch ( invocation.<String>getArgument( 0 ) ) {
				case "FK_NAME" -> row.name;
				case "FKTABLE_NAME" -> "children";
				case "FKCOLUMN_NAME" -> row.column;
				case "PKTABLE_NAME" -> row.referencedTable;
				case "PKCOLUMN_NAME" -> row.referencedColumn;
				default -> null;
			};
		} );
		return resultSet;
	}

	private static String describe(ForeignKeyInformation foreignKey) {
		final var references = new ArrayList<String>();
		for ( var mapping : foreignKey.getColumnReferenceMappings() ) {
			final var referenced = mapping.getReferencedColumnMetadata();
			references.add( mapping.getReferencingColumnMetadata().getColumnIdentifier().getText()
					+ "->" + referenced.getContainingTableInformation().getName().getTableName().getText()
					+ "." + referenced.getColumnIdentifier().getText() );
		}
		return Objects.toString( foreignKey.getForeignKeyIdentifier() ) + ": " + String.join( ", ", references );
	}
}
