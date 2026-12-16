package org.hibernate.dialect.rowsecurity.internal;

import java.util.Map;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.AbstractAuxiliaryDatabaseObject;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.dialect.rowsecurity.spi.RowLevelSecurity;
import org.hibernate.dialect.rowsecurity.spi.RowLevelSecurityDdl;
import org.hibernate.dialect.rowsecurity.spi.TenantIdentifierSource;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PhysicalTable;

/**
 * Adapts declarative row-level-security DDL to the internal schema model.
 *
 * @author Steve Ebersole
 */
public final class RowLevelSecurityDdlMaterializer {
	private RowLevelSecurityDdlMaterializer() {
	}

	public static void materialize(
			RowLevelSecurity strategy,
			TenantIdentifierSource tenantIdentifierSource,
			PhysicalTable table,
			Column tenantColumn,
			Metadata metadata,
			Map<String, Object> configurationValues) {
		final Database database = metadata.getDatabase();
		final SqlStringGenerationContext registrationContext =
				SqlStringGenerationContextImpl.fromConfigurationMap(
						database.getJdbcEnvironment(),
						database,
						configurationValues
				);
		final var tenantColumnSqlType = tenantColumn.getSqlType( metadata );
		final var tenantColumnSqlTypeCode = tenantColumn.getSqlTypeCode( metadata );
		final var request = new RowLevelSecurityDdlRequestAdapter(
				tenantIdentifierSource,
				table,
				tenantColumn,
				tenantColumnSqlType,
				tenantColumnSqlTypeCode,
				registrationContext
		);
		for ( var descriptor : strategy.getTenantTableDdl( request ) ) {
			database.addAuxiliaryDatabaseObject( new MaterializedDdl(
					tenantIdentifierSource,
					table,
					tenantColumn,
					tenantColumnSqlType,
					tenantColumnSqlTypeCode,
					descriptor
			) );
		}
	}

	private static final class MaterializedDdl extends AbstractAuxiliaryDatabaseObject {
		private final TenantIdentifierSource tenantIdentifierSource;
		private final PhysicalTable table;
		private final Column tenantColumn;
		private final String tenantColumnSqlType;
		private final int tenantColumnSqlTypeCode;
		private final String exportIdentifier;
		private final RowLevelSecurityDdl.Phase phase;

		private MaterializedDdl(
				TenantIdentifierSource tenantIdentifierSource,
				PhysicalTable table,
				Column tenantColumn,
				String tenantColumnSqlType,
				int tenantColumnSqlTypeCode,
				RowLevelSecurityDdl descriptor) {
			super(
					descriptor.phase() == RowLevelSecurityDdl.Phase.BEFORE_TABLES,
					descriptor.dialectScopes()
			);
			this.tenantIdentifierSource = tenantIdentifierSource;
			this.table = table;
			this.tenantColumn = tenantColumn;
			this.tenantColumnSqlType = tenantColumnSqlType;
			this.tenantColumnSqlTypeCode = tenantColumnSqlTypeCode;
			this.exportIdentifier = descriptor.exportIdentifier();
			this.phase = descriptor.phase();
		}

		@Override
		public String getExportIdentifier() {
			return exportIdentifier;
		}

		@Override
		public String[] sqlCreateStrings(SqlStringGenerationContext context) {
			return descriptor( context ).createCommands().toArray( String[]::new );
		}

		@Override
		public String[] sqlDropStrings(SqlStringGenerationContext context) {
			return descriptor( context ).dropCommands().toArray( String[]::new );
		}

		private RowLevelSecurityDdl descriptor(SqlStringGenerationContext context) {
			final var request = new RowLevelSecurityDdlRequestAdapter(
					tenantIdentifierSource,
					table,
					tenantColumn,
					tenantColumnSqlType,
					tenantColumnSqlTypeCode,
					context
			);
			for ( var descriptor : context.getDialect().getRowLevelSecurity().getTenantTableDdl( request ) ) {
				if ( descriptor.phase() == phase
						&& descriptor.exportIdentifier().equals( exportIdentifier ) ) {
					return descriptor;
				}
			}
			throw new IllegalStateException(
					"Row-level-security strategy no longer returned DDL descriptor '" + exportIdentifier + "'"
			);
		}
	}
}
