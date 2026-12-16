package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.MappingException;
import org.hibernate.jdbc.Work;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_OUTER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_OUTER_KEY;

/// Encryption using AES_ENCRYPT and AES_DECRYPT on MySQL.
public class MySQLEncryptionSupport extends AbstractEncryptionSupport {
	public static final MySQLEncryptionSupport INSTANCE = new MySQLEncryptionSupport();

	protected MySQLEncryptionSupport() {
	}

	@Override
	public Work getConnectionCheck() {
		return connection -> {
			checkEncryptionMode( connection );
			checkLogging( connection );
		};
	}

	private static void checkEncryptionMode(Connection connection) throws SQLException {
		// AES_ENCRYPT() has no argument specifying the mode, and in another mode
		// silently ignores the IV. Only one connection can be checked.
		try ( var statement = connection.createStatement();
				var resultSet = statement.executeQuery( "select @@session.block_encryption_mode" ) ) {
			if ( resultSet.next() ) {
				final String mode = resultSet.getString( 1 );
				if ( !"aes-256-cbc".equalsIgnoreCase( mode ) ) {
					throw new MappingException( "@Encrypted requires block_encryption_mode='aes-256-cbc'"
							+ " on every connection, but a connection obtained during bootstrap has '"
							+ mode + "'" );
				}
			}
		}
	}

	@Override
	public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
		// A plain derived table can reuse one ciphertext for a whole bulk update.
		// LATERAL evaluates encryption for each input row and LIMIT prevents
		// merging the derived table into the query that uses the ciphertext twice.
		final var body = "concat(" + header( keyVersion, "unhex('", "')" ) + ",cipher_.c_)";
		return "(select concat(" + body + "," + aesMac( body )
				+ ") from (select " + aesValue( binary ) + " v_) input_,"
				+ " lateral (select aes_encrypt(concat(random_bytes(16),input_.v_),?2,unhex(repeat('00',16))) c_"
				+ " limit 1) cipher_)";
	}

	@Override
	public String decryptPattern(boolean binary) {
		return decryptPattern( binary, "" );
	}

	@Override
	public @Nonnull String failurePattern(boolean binary) {
		// The invalid UUID is an error naming the given text.
		return "uuid_to_bin(concat('invalid ciphertext',left(?1,0)))";
	}

	@Override
	public List<KeyMaterial> getKeyMaterial() {
		return List.of( KEY, MAC_INNER_KEY, MAC_OUTER_KEY );
	}

	@Override
	public @Nonnull String headerMatchesPattern(int keyVersion) {
		return "left(?1,2)=" + header( keyVersion, "unhex('", "')" );
	}

	@Override
	public String indexPattern(boolean binary) {
		return hmac( aesValue( binary ), "?2", "?3" );
	}

	@Override
	public List<KeyMaterial> getIndexKeyMaterial() {
		return List.of( INDEX_INNER_KEY, INDEX_OUTER_KEY );
	}

	@Override
	public KeyRotationUpdate keyRotationUpdate(KeyRotationBatch batch) {
		return new KeyRotationUpdate(
				batch.update() + batch.where() + batch.seek() + batch.orderBy() + " limit " + batch.size(),
				1
		);
	}

	/// HMAC-SHA256 computed from padded keys, since MySQL and MariaDB have no HMAC function
	private static String hmac(String value, String innerKey, String outerKey) {
		return "unhex(sha2(concat(" + outerKey + ",unhex(sha2(concat(" + innerKey + "," + value + "),256))),256))";
	}

	static String aesMac(String value) {
		return hmac( value, "?3", "?4" );
	}

	static String aesValue(boolean binary) {
		return "cast(" + (binary ? "?1" : "convert(?1 using utf8mb4)") + " as binary)";
	}

	String decryptPattern(boolean binary, String modeArgument) {
		final var mac = aesMac( "left(?1,length(?1)-32)" );
		final var ciphertext = "case when " + mac + "=right(?1,32)"
				+ " then substring(?1,3,length(?1)-34) else " + failurePattern( true ) + " end";
		final var value = "substring(aes_decrypt(" + ciphertext
				+ ",?2,unhex(repeat('00',16))" + modeArgument + "),17)";
		return binary ? value : "convert(" + value + " using utf8mb4)";
	}

	// SHOW returns the global value for variables without a session value.
	// Only MariaDB has binlog_annotate_row_events, and only MySQL has binlog_rows_query_log_events.
	static void checkLogging(Connection connection) throws SQLException {
		final var settings = settings( connection, """
				show session variables where Variable_name in
					('general_log', 'sql_log_off', 'slow_query_log', 'log_output',
					'log_bin', 'sql_log_bin', 'binlog_format',
					'binlog_rows_query_log_events', 'binlog_annotate_row_events',
					'server_audit_logging', 'server_audit_events')
				""" );
		// NONE takes precedence even when combined with TABLE or FILE.
		if ( !settings.getOrDefault( "log_output", "" ).contains( "NONE" ) ) {
			if ( "ON".equals( settings.get( "general_log" ) ) && !"ON".equals( settings.get( "sql_log_off" ) ) ) {
				throw unsafe( "general_log", "general_log=OFF or sql_log_off=ON" );
			}
			if ( "ON".equals( settings.get( "slow_query_log" ) ) ) {
				throw unsafe( "slow_query_log", "slow_query_log=OFF" );
			}
		}
		// The MariaDB audit plugin logs SQL independently of log_output and sql_log_off.
		if ( "ON".equals( settings.get( "server_audit_logging" ) )
				&& auditsDml( settings.get( "server_audit_events" ) ) ) {
			throw unsafe(
					"server_audit_logging",
					"a nonempty server_audit_events list without QUERY, QUERY_DML or QUERY_DML_NO_SELECT"
			);
		}
		if ( "ON".equals( settings.get( "log_bin" ) ) && !"OFF".equals( settings.get( "sql_log_bin" ) ) ) {
			if ( !"ROW".equals( settings.get( "binlog_format" ) ) ) {
				throw unsafe( "binlog_format", "binlog_format=ROW" );
			}
			if ( "ON".equals( settings.get( "binlog_rows_query_log_events" ) ) ) {
				throw unsafe( "binlog_rows_query_log_events", "binlog_rows_query_log_events=OFF" );
			}
			if ( "ON".equals( settings.get( "binlog_annotate_row_events" ) ) ) {
				throw unsafe( "binlog_annotate_row_events", "binlog_annotate_row_events=OFF" );
			}
		}
	}

	private static boolean auditsDml(String events) {
		// An empty list selects all events.
		if ( events == null || events.isBlank() ) {
			return true;
		}
		for ( var event : events.split( "," ) ) {
			final var name = event.trim();
			if ( "QUERY".equalsIgnoreCase( name )
					|| "QUERY_DML".equalsIgnoreCase( name )
					|| "QUERY_DML_NO_SELECT".equalsIgnoreCase( name ) ) {
				return true;
			}
		}
		return false;
	}
}
