package org.hibernate.tool.schema.extract.internal;

import java.sql.SQLException;

import jakarta.annotation.Nullable;
import org.hibernate.tool.schema.extract.spi.ExtractionContext;

/**
 * @since 7.2
 */
public class InformationExtractorOracleImpl extends InformationExtractorJdbcDatabaseMetaDataImpl {

	public InformationExtractorOracleImpl(ExtractionContext extractionContext) {
		super( extractionContext );
	}

	@Override
	public boolean supportsBulkPrimaryKeyRetrieval() {
		return true;
	}

	@Override
	public boolean supportsBulkForeignKeyRetrieval() {
		return true;
	}

	// Unfortunately, there is no support for table wildcard for indexes

	/**
	 * Query the data dictionary instead of {@link java.sql.DatabaseMetaData#getImportedKeys}:
	 * the Oracle driver only returns foreign keys referencing a primary key, and omits those
	 * referencing a unique key. Like the driver, ignore the catalog, and filter by schema and
	 * table only when they are given.
	 */
	@Override
	protected <T> T processImportedKeysResultSet(
			String catalog,
			String schema,
			@Nullable String table,
			ExtractionContext.ResultSetProcessor<T> processor
	) throws SQLException {
		final boolean filterSchema = schema != null && !schema.isEmpty();
		final boolean filterTable = table != null && !table.isEmpty();
		try ( var statement = getConnection().prepareStatement( importedKeysSql( filterSchema, filterTable ) ) ) {
			int position = 1;
			if ( filterSchema ) {
				statement.setString( position++, schema );
			}
			if ( filterTable ) {
				statement.setString( position, table );
			}
			try ( var resultSet = statement.executeQuery() ) {
				return processor.process( resultSet );
			}
		}
	}

	private static String importedKeysSql(boolean filterSchema, boolean filterTable) {
		return """
				select null as pktable_cat,
					p.owner as pktable_schem,
					p.table_name as pktable_name,
					pc.column_name as pkcolumn_name,
					null as fktable_cat,
					f.owner as fktable_schem,
					f.table_name as fktable_name,
					fc.column_name as fkcolumn_name,
					fc.position as key_seq,
					null as update_rule,
					decode(f.delete_rule, 'CASCADE', 0, 'SET NULL', 2, 1) as delete_rule,
					f.constraint_name as fk_name,
					p.constraint_name as pk_name,
					case
						when f.deferrable = 'NOT DEFERRABLE' then 7
						when f.deferred = 'DEFERRED' then 5
						else 6
					end as deferrability
				from sys.all_cons_columns pc, sys.all_constraints p,
					sys.all_cons_columns fc, sys.all_constraints f
				where f.constraint_type = 'R'
					and p.owner = f.r_owner
					and p.constraint_name = f.r_constraint_name
					and p.constraint_type in ('P', 'U')
					and pc.owner = p.owner
					and pc.constraint_name = p.constraint_name
					and pc.table_name = p.table_name
					and fc.owner = f.owner
					and fc.constraint_name = f.constraint_name
					and fc.table_name = f.table_name
					and fc.position = pc.position
				"""
				+ ( filterSchema ? " and f.owner = ?" : "" )
				+ ( filterTable ? " and f.table_name = ?" : "" )
				+ " order by pktable_schem, pktable_name, key_seq";
	}
}
