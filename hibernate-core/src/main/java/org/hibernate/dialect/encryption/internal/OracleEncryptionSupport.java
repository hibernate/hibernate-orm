package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.jdbc.Work;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;
import static org.hibernate.type.SqlTypes.VARBINARY;
import static org.hibernate.dialect.encryption.internal.EncryptionLogging.ENCRYPTION_LOGGER;

/// Encryption using Oracle DBMS_CRYPTO.
public final class OracleEncryptionSupport extends AbstractEncryptionSupport {
	public static final OracleEncryptionSupport INSTANCE = new OracleEncryptionSupport();

	private OracleEncryptionSupport() {
	}

	@Override
	public Work getConnectionCheck() {
		return OracleEncryptionSupport::checkConnection;
	}

	@Override
	public KeyRotationLock getKeyRotationLock() {
		return ROTATION_LOCK;
	}

	@Override
	public String keyRotationAssignments(
			String column,
			@Nullable String indexColumn,
			KeyRotationExpressions expressions
	) {
		// ROWNUM keeps the inline view from being merged. Correlate both
		// scalar subqueries with ROWID so Oracle cannot cache randomized
		// ciphertext across rows with the same plaintext.
		final Supplier<String> plaintext = () -> "p_.v_";
		final var target = indexColumn == null ? column : "(" + indexColumn + "," + column + ")";
		final var index = indexColumn == null ? "" : expressions.index( plaintext ) + ",";
		return target + "=(select " + index + expressions.encrypt( plaintext, "p_.rid_" )
				+ " from (select " + expressions.decrypt() + " v_," + expressions.qualifier()
				+ ".rowid rid_ from dual where rownum=1) p_)";
	}

	@Override
	public int getColumnTypeCode() {
		return VARBINARY;
	}

	@Override
	public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
		return encryptPattern( binary, keyVersion, "rownum=1" );
	}

	@Override
	public @Nonnull String bulkEncryptPattern(boolean binary, int keyVersion) {
		return encryptPattern( binary, keyVersion, "rownum<=length(?4)" );
	}

	private static String encryptPattern(boolean binary, int keyVersion, String restriction) {
		// ROWNUM prevents view merging. A bound depending on the outer row
		// also prevents scalar subquery caching for repeated plaintexts.
		final var value = binary ? "?1" : "utl_i18n.string_to_raw(?1,'AL32UTF8')";
		final var body = "utl_raw.concat(" + header( keyVersion, "hextoraw('", "')" ) + ",c_)";
		return "case when ?1 is null then null else (select utl_raw.concat(" + body + ","
				+ mac( body ) + ") from (select dbms_crypto.encrypt(utl_raw.concat("
				+ "dbms_crypto.randombytes(16)," + value + ")," + CIPHER + ",?2," + IV
				+ ") c_ from dual where " + restriction + ")) end";
	}

	@Override
	public String decryptPattern(boolean binary) {
		final var mac = mac( "utl_raw.substr(?1,1,utl_raw.length(?1)-32)" );
		final var ciphertext = "case when " + mac + "=utl_raw.substr(?1,-32)"
				+ " then utl_raw.substr(?1,3,utl_raw.length(?1)-34) else " + failurePattern( true ) + " end";
		final var value = "utl_raw.substr(dbms_crypto.decrypt(" + ciphertext + ","
				+ CIPHER + ",?2," + IV + "),17)";
		return binary ? value : "utl_i18n.raw_to_char(" + value + ",'AL32UTF8')";
	}

	@Override
	public @Nonnull String failurePattern(boolean binary) {
		// An invalid hex digit raises an error without decrypting anything.
		final var failure = "hextoraw('X'||rawtohex(utl_raw.substr(?1,1,1)))";
		return binary ? failure : "utl_i18n.raw_to_char(" + failure + ",'AL32UTF8')";
	}

	@Override
	public @Nonnull String headerMatchesPattern(int keyVersion) {
		return "utl_raw.substr(?1,1,2)=" + header( keyVersion, "hextoraw('", "')" );
	}

	@Override
	public List<KeyMaterial> getKeyMaterial() {
		return List.of( KEY, MAC_KEY );
	}

	@Override
	public String indexPattern(boolean binary) {
		final String value = binary ? "?1" : "utl_i18n.string_to_raw(?1,'AL32UTF8')";
		return "case when ?1 is null then null else dbms_crypto.mac(" + value + ",3,?2) end";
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

	// ENCRYPT_AES256 (8) + CHAIN_CBC (256) + PAD_PKCS5 (4096)
	private static final String CIPHER = "4360";
	private static final String IV = "hextoraw('00000000000000000000000000000000')";

	/// HMAC-SHA256, 3 being the value of `DBMS_CRYPTO.HMAC_SH256`
	private static String mac(String value) {
		return "dbms_crypto.mac(" + value + ",3,?3)";
	}

	private static void checkConnection(Connection connection) throws SQLException {
		// Access to one view does not imply access to the other.
		final var session = oracleSettings( connection, """
				select 'sql_trace_binds', case when sql_trace = 'ENABLED' then sql_trace_binds else 'FALSE' end
				from v$session where sid = sys_context('USERENV','SID')
				""" );
		final var traceBinds = session.get( "sql_trace_binds" );
		if ( "TRUE".equals( traceBinds ) ) {
			throw new MappingException( "@Encrypted requires Oracle SQL tracing with binds to be disabled" );
		}
		if ( traceBinds == null ) {
			ENCRYPTION_LOGGER.unableToVerifyOracleBindLogging( "V$SESSION" );
		}
		final var parameters = oracleSettings( connection, """
				select name, value from v$parameter
				where name in ('cursor_bind_capture_destination', 'statistics_level')
				""" );
		final var destination = parameters.get( "cursor_bind_capture_destination" );
		final var level = parameters.get( "statistics_level" );
		if ( !"off".equalsIgnoreCase( destination ) && !"basic".equalsIgnoreCase( level ) ) {
			if ( destination != null && level != null ) {
				throw unsafe( "cursor_bind_capture_destination", "cursor_bind_capture_destination=off" );
			}
			ENCRYPTION_LOGGER.unableToVerifyOracleBindLogging( "V$PARAMETER" );
		}
	}

	private static Map<String, String> oracleSettings(Connection connection, String sql) throws SQLException {
		try {
			return settings( connection, sql );
		}
		catch (SQLException e) {
			if ( e.getErrorCode() != 942 && e.getErrorCode() != 1031 ) {
				throw e;
			}
			return Map.of();
		}
	}
}
