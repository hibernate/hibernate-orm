package org.hibernate.tool.schema.extract.internal;

import java.sql.SQLException;

import jakarta.annotation.Nullable;
import org.hibernate.tool.schema.extract.spi.ExtractionContext;

/// jTDS uses `sp_fkeys`, which omits the constraint name on Sybase ASE.
/// The server's JDBC metadata procedure also returns `FK_NAME`, allowing
/// distinct foreign keys on the same table to be identified separately.
public class InformationExtractorSybaseJtdsImpl extends InformationExtractorJdbcDatabaseMetaDataImpl {
	public InformationExtractorSybaseJtdsImpl(ExtractionContext extractionContext) {
		super( extractionContext );
	}

	@Override
	protected <T> T processImportedKeysResultSet(
			@Nullable String catalog,
			@Nullable String schema,
			@Nullable String table,
			ExtractionContext.ResultSetProcessor<T> processor
	) throws SQLException {
		boolean processing = false;
		try ( var statement = getConnection().prepareCall( "{call sp_jdbc_importkey(?, ?, ?)}" ) ) {
			// JDBC distinguishes an empty catalog or schema from an unrestricted search.
			statement.setString( 1, catalog );
			statement.setString( 2, schema );
			statement.setString( 3, table );
			try ( var result = statement.executeQuery() ) {
				processing = true;
				return processor.process( result );
			}
		}
		catch (SQLException e) {
			if ( processing ) {
				// The processor may already have added foreign keys to the table.
				throw e;
			}
			// The procedure may be unavailable or reject the requested catalog or schema.
			return super.processImportedKeysResultSet( catalog, schema, table, processor );
		}
	}
}
