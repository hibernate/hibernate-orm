package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;

import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.header;
import static org.hibernate.type.SqlTypes.VARBINARY;

public final class OracleEncryptionSupport implements EncryptionSupport {
	public static final OracleEncryptionSupport INSTANCE = new OracleEncryptionSupport();

	private OracleEncryptionSupport() {
	}

	@Override
	public String headerMatches(String column, int keyVersion) {
		return "utl_raw.substr(" + column + ",1,2)=hextoraw('" + header( keyVersion ) + "')";
	}

	@Override
	public KeyRotationLock getKeyRotationLock() {
		return ROTATION_LOCK;
	}

	@Override
	public int getColumnTypeCode() {
		return VARBINARY;
	}

	@Override
	public String keyRotationBookmarkTableOptions() {
		return " on commit preserve definition";
	}

	// Keep the lock and its statement in one round trip. In particular, the
	// schema tool runs the switch on an auto-commit connection.
	private static final KeyRotationLock ROTATION_LOCK = new KeyRotationLock() {
		@Override
		public String readPhase(Connection connection, String lockTable, String query) throws SQLException {
			// MAX returns null for a version mismatch instead of raising NO_DATA_FOUND.
			final var sql = "begin lock table " + lockTable + " in share mode; "
					+ "select max(upgrade_phase) into ? from (" + query + "); end;";
			try ( var statement = connection.prepareCall( sql ) ) {
				statement.registerOutParameter( 1, Types.VARCHAR );
				statement.execute();
				return statement.getString( 1 );
			}
		}

		@Override
		public int switchPhase(Connection connection, String lockTable, String update) throws SQLException {
			final var sql = "begin lock table " + lockTable + " in exclusive mode; "
					+ update + "; ? := sql%rowcount; end;";
			try ( var statement = connection.prepareCall( sql ) ) {
				statement.registerOutParameter( 1, Types.INTEGER );
				statement.execute();
				return statement.getInt( 1 );
			}
		}
	};
}
