package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.jdbc.Work;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;

/// Encryption using PostgreSQL pgcrypto.
public class PostgreSQLEncryptionSupport extends AbstractEncryptionSupport {
	public static final PostgreSQLEncryptionSupport INSTANCE = new PostgreSQLEncryptionSupport();

	protected PostgreSQLEncryptionSupport() {
	}

	@Override
	public Work getConnectionCheck() {
		return PostgreSQLEncryptionSupport::checkConnection;
	}

	@Override
	public String keyRotationAssignments(
			String column,
			@Nullable String indexColumn,
			KeyRotationExpressions expressions
	) {
		if ( indexColumn == null ) {
			return super.keyRotationAssignments( column, null, expressions );
		}
		// Materialize just one row so the optimizer cannot duplicate the
		// authentication and decryption when inlining the two references.
		final Supplier<String> plaintext = () -> "p_.v_";
		return "(" + indexColumn + "," + column + ")=(with p_ as materialized (select "
				+ expressions.decrypt() + " as v_) select " + expressions.index( plaintext )
				+ "," + expressions.encrypt( plaintext ) + " from p_)";
	}

	@Override
	public String keyRotationTableQuery() {
		return "select to_regclass(?) is not null";
	}

	@Override
	public String keyRotationLockQuery(boolean release) {
		// A transaction holding a row lock can itself prevent CREATE
		// INDEX CONCURRENTLY from finishing its wait for old snapshots.
		return "select pg_advisory_" + ( release ? "unlock" : "lock" )
				+ "(cast(to_regclass(?) as oid)::bigint)";
	}

	@Override
	public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
		return encryptPattern( binary, keyVersion, "" );
	}

	@Override
	public @Nonnull String bulkEncryptPattern(boolean binary, int keyVersion) {
		// A scalar subquery with constant plaintext would run just once per statement.
		return encryptPattern( binary, keyVersion, " where ?4 is not null" );
	}

	private static String encryptPattern(boolean binary, int keyVersion, String restriction) {
		final var value = binary ? "cast(?1 as bytea)" : "convert_to(cast(?1 as text),'UTF8')";
		return "(select body_||hmac(body_,?3,'sha256') from (select " + header( keyVersion, "decode('", "','hex')" )
				+ "||encrypt(gen_random_bytes(16)||" + value + ",?2,'aes-cbc') as body_"
				+ restriction + ") cipher_)";
	}

	@Override
	public String decryptPattern(boolean binary) {
		final var mac = "hmac(substr(?1,1,length(?1)-32),?3,'sha256')";
		final var ciphertext = "case when " + mac + "=substr(?1,length(?1)-31) then substr(?1,3,length(?1)-34)"
				+ " else " + failurePattern( true ) + " end";
		final var value = "substr(decrypt(" + ciphertext + ",?2,'aes-cbc'),17)";
		return binary ? value : "convert_from(" + value + ",'UTF8')";
	}

	@Override
	public @Nonnull String headerMatchesPattern(int keyVersion) {
		return "substr(?1,1,2)=" + header( keyVersion, "decode('", "','hex')" );
	}

	@Override
	public @Nonnull String failurePattern(boolean binary) {
		// An invalid hex digit raises an error without decrypting anything.
		final var failure = "decode('xx'||encode(substr(?1,1,1),'hex'),'hex')";
		return binary ? failure : "convert_from(" + failure + ",'UTF8')";
	}

	@Override
	public List<KeyMaterial> getKeyMaterial() {
		return List.of( KEY, MAC_KEY );
	}

	@Override
	public String indexPattern(boolean binary) {
		return "hmac(" + (binary ? "?1" : "convert_to(?1,'UTF8')") + ",?2,'sha256')";
	}

	private static void checkConnection(Connection connection) throws SQLException {
		// In simple query mode the driver substitutes literals before sending the SQL.
		// Bind logging limits can't protect these, even in error reports.
		try ( var statement = connection.prepareStatement( "select pg_catalog.current_query(), ?" ) ) {
			statement.setInt( 1, 1 );
			try ( var result = statement.executeQuery() ) {
				if ( result.next() && !result.getString( 1 ).contains( "$1" ) ) {
					throw new MappingException( "@Encrypted requires the PostgreSQL extended query protocol"
							+ " (use preferQueryMode=extended)" );
				}
			}
		}

		// pg_settings reports durations in base units and omits unloaded extensions.
		final var settings = settings( connection, """
				select name, setting from pg_catalog.pg_settings
				where name in ('log_parameter_max_length', 'log_parameter_max_length_on_error',
							'log_statement', 'log_min_duration_statement', 'log_min_duration_sample',
							'log_statement_sample_rate', 'log_transaction_sample_rate',
							'auto_explain.log_min_duration', 'auto_explain.sample_rate',
							'pgaudit.log_parameter')
				""" );
		if ( !"0".equals( settings.get( "log_parameter_max_length_on_error" ) ) ) {
			throw unsafe( "log_parameter_max_length_on_error", "log_parameter_max_length_on_error=0" );
		}
		if ( !"0".equals( settings.get( "log_parameter_max_length" ) ) ) {
			final String remedy = "log_parameter_max_length=0";
			final var statements = settings.get( "log_statement" );
			if ( "mod".equals( statements ) || "all".equals( statements ) ) {
				throw unsafe( "log_statement", remedy );
			}
			if ( !"-1".equals( settings.get( "log_min_duration_statement" ) ) ) {
				throw unsafe( "log_min_duration_statement", remedy );
			}
			if ( !"-1".equals( settings.get( "log_min_duration_sample" ) )
					&& !"0".equals( settings.get( "log_statement_sample_rate" ) ) ) {
				throw unsafe( "log_min_duration_sample", remedy );
			}
			if ( !"0".equals( settings.get( "log_transaction_sample_rate" ) ) ) {
				throw unsafe( "log_transaction_sample_rate", remedy );
			}
		}
		// Custom plans may contain the values even when the parameter list is omitted.
		if ( !"-1".equals( settings.getOrDefault( "auto_explain.log_min_duration", "-1" ) )
				&& !"0".equals( settings.get( "auto_explain.sample_rate" ) ) ) {
			throw unsafe( "auto_explain", "auto_explain.log_min_duration=-1" );
		}
		if ( "on".equals( settings.get( "pgaudit.log_parameter" ) ) ) {
			throw unsafe( "pgaudit.log_parameter", "pgaudit.log_parameter=off" );
		}
	}
}
