package org.hibernate.tool.schema.extract.internal;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.StringTokenizer;

import jakarta.annotation.Nullable;
import org.hibernate.boot.model.naming.DatabaseIdentifier;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.dialect.Dialect;
import org.hibernate.tool.schema.extract.spi.ExtractionContext;
import org.hibernate.tool.schema.extract.spi.ForeignKeyMetadataPolicy;
import org.hibernate.tool.schema.extract.spi.TableInformation;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static java.sql.DatabaseMetaData.columnNoNulls;
import static java.sql.DatabaseMetaData.columnNullable;

/**
 * Implementation of the InformationExtractor contract which uses the standard JDBC {@link java.sql.DatabaseMetaData}
 * API for extraction.
 *
 * @author Steve Ebersole
 * @author Gail Badner
 */
public class InformationExtractorJdbcDatabaseMetaDataImpl extends AbstractInformationExtractorImpl {

	public InformationExtractorJdbcDatabaseMetaDataImpl(ExtractionContext extractionContext) {
		super( extractionContext );
	}

	public InformationExtractorJdbcDatabaseMetaDataImpl(
			ExtractionContext extractionContext,
			ForeignKeyMetadataPolicy foreignKeyMetadataPolicy) {
		super( extractionContext, foreignKeyMetadataPolicy );
	}

	protected DatabaseMetaData getJdbcDatabaseMetaData() {
		return getExtractionContext().getJdbcDatabaseMetaData();
	}

	@Override
	protected boolean areQuotedColumnNamesCaseSensitive() {
		final var metadata = getJdbcDatabaseMetaData();
		if ( metadata == null ) {
			return false;
		}
		try {
			return getJdbcEnvironment().getDialect().areQuotedColumnNamesCaseSensitive( metadata );
		}
		catch (SQLException e) {
			return false;
		}
	}

	Connection getConnection() {
		return getExtractionContext().getJdbcConnection();
	}

	@Override
	protected String getResultSetTableTypesPhysicalTableConstant() {
		return "TABLE";
	}

	@Override
	public <T> T processCatalogsResultSet(ExtractionContext.ResultSetProcessor<T> processor)
			throws SQLException {
		try ( var resultSet = getJdbcDatabaseMetaData().getCatalogs() ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processSchemaResultSet(
			String catalog,
			String schemaPattern,
			ExtractionContext.ResultSetProcessor<T> processor)
					throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getSchemas( catalog, schemaPattern ) ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processTableResultSet(
			String catalog,
			String schemaPattern,
			String tableNamePattern,
			String[] types,
			ExtractionContext.ResultSetProcessor<T> processor)
					throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getTables( catalog, schemaPattern, tableNamePattern, types) ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processColumnsResultSet(
			String catalog,
			String schemaPattern,
			String tableNamePattern,
			String columnNamePattern,
			ExtractionContext.ResultSetProcessor<T> processor)
					throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getColumns( catalog, schemaPattern, tableNamePattern, columnNamePattern ) ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processPrimaryKeysResultSet(
			String catalogFilter,
			String schemaFilter,
			Identifier tableName,
			ExtractionContext.ResultSetProcessor<T> processor)
					throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getPrimaryKeys( catalogFilter, schemaFilter, tableName.getText() ) ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processPrimaryKeysResultSet(
			String catalogFilter,
			String schemaFilter,
			@Nullable String tableName,
			ExtractionContext.ResultSetProcessor<T> processor)
			throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getPrimaryKeys( catalogFilter, schemaFilter, tableName ) ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processIndexInfoResultSet(
			String catalog,
			String schema,
			@Nullable String table,
			boolean unique,
			boolean approximate,
			ExtractionContext.ResultSetProcessor<T> processor)
					throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getIndexInfo( catalog, schema, table, unique, approximate ) ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processImportedKeysResultSet(
			String catalog,
			String schema,
			@Nullable String table,
			ExtractionContext.ResultSetProcessor<T> processor)
					throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getImportedKeys( catalog, schema, table ) ) {
			return processor.process( resultSet );
		}
	}

	@Override
	protected <T> T processCrossReferenceResultSet(
			String parentCatalog,
			String parentSchema,
			String parentTable,
			String foreignCatalog,
			String foreignSchema,
			String foreignTable,
			ExtractionContext.ResultSetProcessor<T> processor)
					throws SQLException {
		try ( var resultSet =
					getJdbcDatabaseMetaData()
							.getCrossReference( parentCatalog, parentSchema, parentTable,
									foreignCatalog, foreignSchema, foreignTable) ) {
			return processor.process( resultSet );
		}
	}

	protected void addColumns(TableInformation tableInformation) {
		final var dialect = getJdbcEnvironment().getDialect();
		final var extractionContext = getExtractionContext();
		// We use this dummy query to retrieve the table information through the ResultSetMetaData
		// Significantly better than using DatabaseMetaData especially on Oracle with synonyms enabled
		final var qualifiedTableName = tableInformation.getName();
		final String tableName =
				extractionContext.getSqlStringGenerationContext()
						// The name comes from the database, so the case is correct,
						// but we quote here to avoid issues with reserved words
						.format( qualifiedTableName.quote() );
		try {
			extractionContext.getQueryResults(
					"select * from " + tableName + " where 1=0",
					null,
					resultSet -> {
						final var metaData = resultSet.getMetaData();
						final int columnCount = metaData.getColumnCount();
						for ( int i = 1; i <= columnCount; i++ ) {
							tableInformation.addColumn( columnInformation( tableInformation, metaData, i, dialect ) );
						}
						return null;
					}
			);
		}
		catch (SQLException e) {
			throw convertSQLException( e, "Error accessing column metadata: " + qualifiedTableName );
		}
	}

	private static Boolean interpretNullable(int nullable) {
		return switch ( nullable ) {
			case columnNullable -> TRUE;
			case columnNoNulls -> FALSE;
			default -> null;
		};
	}

	private static ColumnInformationImpl columnInformation(
			TableInformation tableInformation, ResultSetMetaData metaData, int i, Dialect dialect)
					throws SQLException {
		final String columnName = metaData.getColumnName( i );
		final int columnType = metaData.getColumnType( i );
		final String typeName =
				new StringTokenizer( metaData.getColumnTypeName( i ), "()" )
						.nextToken();
		final int scale = metaData.getScale( i );
		return new ColumnInformationImpl(
				tableInformation,
				DatabaseIdentifier.toIdentifier( columnName ),
				columnType,
				typeName,
				dialect.resolveSqlTypeLength(
						typeName,
						columnType,
						metaData.getPrecision( i ),
						scale,
						metaData.getColumnDisplaySize( i )
				),
				scale,
				interpretNullable( metaData.isNullable( i ) )
		);
	}
}
