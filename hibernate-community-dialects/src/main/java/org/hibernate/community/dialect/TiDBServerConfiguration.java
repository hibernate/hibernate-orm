package org.hibernate.community.dialect;

import java.sql.SQLException;

import org.hibernate.dialect.jdbc.spi.MySQLServerConfiguration;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;

import static org.hibernate.community.dialect.TiDBDialect.TIDB_FOREIGN_KEYS_ENFORCED;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

/// Utility class that extracts some initial configuration from the database
/// for [TiDBDialect].
public class TiDBServerConfiguration extends MySQLServerConfiguration {
	private final boolean foreignKeysEnforced;

	public TiDBServerConfiguration(
			int bytesPerCharacter,
			boolean noBackslashEscapesEnabled,
			String storageEngine,
			boolean foreignKeysEnforced) {
		super( bytesPerCharacter, noBackslashEscapesEnabled, storageEngine );
		this.foreignKeysEnforced = foreignKeysEnforced;
	}

	/// Whether newly created foreign keys, including their referential actions, are enforced.
	public boolean isForeignKeysEnforced() {
		return foreignKeysEnforced;
	}

	public static TiDBServerConfiguration fromDialectResolutionInfo(DialectResolutionInfo info) {
		final var mysqlConfiguration = MySQLServerConfiguration.fromDialectResolutionInfo( info );
		Boolean foreignKeysEnforced = foreignKeysEnforced( info );
		// default to the dialect-specific configuration setting
		if ( foreignKeysEnforced == null ) {
			foreignKeysEnforced = getBoolean( TIDB_FOREIGN_KEYS_ENFORCED, info.getConfigurationValues() );
		}
		return new TiDBServerConfiguration(
				mysqlConfiguration.getBytesPerCharacter(),
				mysqlConfiguration.isNoBackslashEscapesEnabled(),
				mysqlConfiguration.getConfiguredStorageEngine(),
				foreignKeysEnforced
		);
	}

	// TiDB enforces foreign keys since v6.6, but only those created while tidb_enable_foreign_key is ON
	// (the default since v6.6, also set by the upgrade to v6.6). A foreign key created while it is OFF,
	// or before v6.6, stays ineffective. Checks and referential actions at runtime are controlled by
	// foreign_key_checks, which, as with MySQL, is assumed to be ON.
	// See also: https://docs.pingcap.com/tidb/stable/foreign-key/
	private static Boolean foreignKeysEnforced(DialectResolutionInfo info) {
		final var databaseMetaData = info.getDatabaseMetadata();
		if ( databaseMetaData != null ) {
			try ( var statement = databaseMetaData.getConnection().createStatement();
					var resultSet = statement.executeQuery( "select @@global.tidb_enable_foreign_key" ) ) {
				if ( resultSet.next() ) {
					return resultSet.getBoolean( 1 );
				}
			}
			catch (SQLException ex) {
				// Ignore: TiDB before v6.6 does not have this variable
			}
		}
		return null;
	}
}
