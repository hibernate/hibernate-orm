package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HexFormat;
import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;
import org.hibernate.jdbc.Work;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.BASE64_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_OUTER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_OUTER_KEY;
import static org.hibernate.type.SqlTypes.VARBINARY;

/// The native encryption functions of the supported databases.
///
/// PostgreSQL uses its own authenticated ciphertext format. On the other
/// databases the stored value is
///
/// ```
/// header = formatVersion || keyVersion
/// header || ciphertext || HMAC-SHA256(MAC_KEY, header || ciphertext)
/// ```
///
/// The ciphertext encrypts a fresh random 16-byte block followed by the
/// value. With AES-CBC and a zero IV, the first ciphertext block acts as
/// an unpredictable IV for the rest. SQL Server's ENCRYPTBYPASSPHRASE has
/// its own IV, but still needs a random prefix evaluated for each row.
///
/// The MAC must cover exactly the bytes stored. Expose the result of the
/// randomized encryption as a column so we can use it twice. On read, make
/// the ciphertext argument to decryption depend on successful verification.
///
/// The [blind index][org.hibernate.annotations.Encrypted#indexColumn] of a
/// value is the HMAC-SHA256 of its bytes, keyed by the [index key][KeyMaterial#INDEX_KEY]
/// of its encryption context. The bytes of a string are its UTF-8 encoding, except on SQL Server,
/// whose `NVARCHAR` is UTF-16LE.
public enum NativeEncryptionSupport implements EncryptionSupport {
	POSTGRESQL {
		@Override
		public Work getConnectionCheck() {
			return EncryptionConnectionChecks::checkPostgreSQL;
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
			// Hibernate supplies a derived 256-bit key, so keep the random salt
			// but skip pgcrypto's password stretching for each value.
			return header( keyVersion, "decode('", "','hex')" ) + "||"
					+ ( binary ? "pgp_sym_encrypt_bytea(?1" : "pgp_sym_encrypt(cast(?1 as text)" )
					+ ",cast(?2 as text),'cipher-algo=aes256,s2k-mode=1')";
		}

		@Override
		public String decryptPattern(boolean binary) {
			return (binary ? "pgp_sym_decrypt_bytea" : "pgp_sym_decrypt") + "(substr(?1,3),cast(?2 as text))";
		}

		@Override
		public @Nonnull String headerMatchesPattern(int keyVersion) {
			return "substr(?1,1,2)=" + header( keyVersion, "decode('", "','hex')" );
		}

		@Override
		public @Nonnull String failurePattern(boolean binary) {
			// A single byte is not an OpenPGP message.
			return (binary ? "pgp_sym_decrypt_bytea" : "pgp_sym_decrypt") + "(substr(?1,1,1),'')";
		}

		@Override
		public String indexPattern(boolean binary) {
			return "hmac(" + (binary ? "?1" : "convert_to(?1,'UTF8')") + ",?2,'sha256')";
		}
	},
	MYSQL {
		@Override
		public Work getConnectionCheck() {
			return connection -> {
				checkEncryptionMode( connection );
				EncryptionConnectionChecks.checkMySQLLogging( connection );
			};
		}

		private void checkEncryptionMode(Connection connection) throws SQLException {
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
			return aesDecryptPattern( binary, "", failurePattern( true ) );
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
			return aesHeaderMatchesPattern( keyVersion );
		}

		@Override
		public String indexPattern(boolean binary) {
			return aesIndexPattern( binary );
		}

		@Override
		public List<KeyMaterial> getIndexKeyMaterial() {
			return List.of( INDEX_INNER_KEY, INDEX_OUTER_KEY );
		}
	},
	MARIADB {
		@Override
		public Work getConnectionCheck() {
			return EncryptionConnectionChecks::checkMySQLLogging;
		}

		@Override
		public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
			// JSON_TABLE gives both references to the ciphertext the same input.
			// With UNHEX directly on the LONGTEXT column, MariaDB 13.0 truncates
			// the result to 136 bytes in an insert-select from the target table.
			final var body = "concat(" + header( keyVersion, "unhex('", "')" ) + ",unhex(substr(cipher_.c_,1)))";
			return "case when ?1 is null then null else (select concat(" + body + "," + aesMac( body )
					+ ") from json_table(json_array(hex(aes_encrypt(concat(random_bytes(16),"
					+ aesValue( binary ) + "),?2,unhex(repeat('00',16)),'aes-256-cbc'"
					+ "))),'$[*]' columns (c_ longtext path '$')) cipher_) end";
		}

		@Override
		public String decryptPattern(boolean binary) {
			return aesDecryptPattern( binary, ",'aes-256-cbc'", failurePattern( true ) );
		}

		@Override
		public @Nonnull String failurePattern(boolean binary) {
			// The invalid dynamic column is an error. An invalid regular expression
			// which is not a constant is not an error, but null.
			// Its type must not change the type of the value.
			return "column_get(concat('invalid ciphertext',left(?1,0)),1 as " + (binary ? "binary" : "char") + ")";
		}

		@Override
		public List<KeyMaterial> getKeyMaterial() {
			return List.of( KEY, MAC_INNER_KEY, MAC_OUTER_KEY );
		}

		@Override
		public @Nonnull String headerMatchesPattern(int keyVersion) {
			return aesHeaderMatchesPattern( keyVersion );
		}

		@Override
		public String indexPattern(boolean binary) {
			return aesIndexPattern( binary );
		}

		@Override
		public List<KeyMaterial> getIndexKeyMaterial() {
			return List.of( INDEX_INNER_KEY, INDEX_OUTER_KEY );
		}
	},
	COCKROACHDB {
		@Override
		public String keyRotationTableQuery() {
			return POSTGRESQL.keyRotationTableQuery();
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
			final var value = binary ? "cast(?1 as bytes)" : "convert_to(cast(?1 as string),'UTF8')";
			return "(select body_||hmac(body_,?3,'sha256') from (select " + header( keyVersion, "decode('", "','hex')" )
					+ "||encrypt(gen_random_bytes(16)||" + value + ",?2,'aes-cbc') as body_"
					+ restriction + ") cipher_)";
		}

		@Override
		public String decryptPattern(boolean binary) {
			final var mac = "hmac(substr(?1,1,length(?1)-32),?3,'sha256')";
			final var ciphertext = "case when " + mac + "=right(?1,32) then substr(?1,3,length(?1)-34)"
					+ " else " + failurePattern( true ) + " end";
			final var value = "substr(decrypt(" + ciphertext + ",?2,'aes-cbc'),17)";
			return binary ? value : "convert_from(" + value + ",'UTF8')";
		}

		@Override
		public @Nonnull String headerMatchesPattern(int keyVersion) {
			return POSTGRESQL.headerMatchesPattern( keyVersion );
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
			return POSTGRESQL.indexPattern( binary );
		}
	},
	ORACLE {
		@Override
		public Work getConnectionCheck() {
			return EncryptionConnectionChecks::checkOracle;
		}

		@Override
		public KeyRotationLock getKeyRotationLock() {
			return ORACLE_ROTATION_LOCK;
		}

		@Override
		public int getColumnTypeCode() {
			return VARBINARY;
		}

		@Override
		public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
			return oracleEncryptPattern( binary, keyVersion, "rownum=1" );
		}

		@Override
		public @Nonnull String bulkEncryptPattern(boolean binary, int keyVersion) {
			return oracleEncryptPattern( binary, keyVersion, "rownum<=length(?4)" );
		}

		private static String oracleEncryptPattern(boolean binary, int keyVersion, String restriction) {
			// ROWNUM prevents view merging. A bound depending on the outer row
			// also prevents scalar subquery caching for repeated plaintexts.
			final var value = binary ? "?1" : "utl_i18n.string_to_raw(?1,'AL32UTF8')";
			final var body = "utl_raw.concat(" + header( keyVersion, "hextoraw('", "')" ) + ",c_)";
			return "case when ?1 is null then null else (select utl_raw.concat(" + body + ","
					+ oracleMac( body ) + ") from (select dbms_crypto.encrypt(utl_raw.concat("
					+ "dbms_crypto.randombytes(16)," + value + ")," + ORACLE_CIPHER + ",?2," + ORACLE_IV
					+ ") c_ from dual where " + restriction + ")) end";
		}

		@Override
		public String decryptPattern(boolean binary) {
			final var mac = oracleMac( "utl_raw.substr(?1,1,utl_raw.length(?1)-32)" );
			final var ciphertext = "case when " + mac + "=utl_raw.substr(?1,-32)"
					+ " then utl_raw.substr(?1,3,utl_raw.length(?1)-34) else " + failurePattern( true ) + " end";
			final var value = "utl_raw.substr(dbms_crypto.decrypt(" + ciphertext + ","
					+ ORACLE_CIPHER + ",?2," + ORACLE_IV + "),17)";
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
	},
	SQL_SERVER {
		@Override
		public Work getConnectionCheck() {
			return EncryptionConnectionChecks::checkSQLServer;
		}

		@Override
		public @Nonnull String encryptPattern(boolean binary, int keyVersion) {
			// NEWID prevents SQL Server from evaluating encryption of a constant
			// just once for a whole bulk statement. CRYPT_GEN_RANDOM supplies the
			// prefix; the GUID is only an additional seed, not an encryption key.
			final var body = "cast(" + header( keyVersion, "0x", "" ) + " as varbinary(max))+c_";
			return "(select " + body + "+" + sqlServerMac( body )
					+ " from (select encryptbypassphrase(cast(?2 as nvarchar(44)),"
					+ "crypt_gen_random(16,convert(varbinary(16),newid()))+" + sqlServerValue( binary )
					+ ") c_) cipher_)";
		}

		@Override
		public String decryptPattern(boolean binary) {
			final var mac = sqlServerMac( "substring(?1,1,datalength(?1)-32)" );
			final var ciphertext = "case when " + mac + "=substring(?1,datalength(?1)-31,32)"
					+ " then substring(?1,3,datalength(?1)-34) else " + failurePattern( true ) + " end";
			return "convert(" + sqlServerType( binary ) + ",substring(decryptbypassphrase("
					+ "cast(?2 as nvarchar(44))," + ciphertext + "),17,8000))";
		}

		@Override
		public @Nonnull String failurePattern(boolean binary) {
			// The failed conversion is an error naming the given text. Its type
			// must not change the type of the value.
			return "convert(" + sqlServerType( binary ) + ",cast(concat('invalid ciphertext',left(?1,0)) as int))";
		}

		@Override
		public @Nonnull String headerMatchesPattern(int keyVersion) {
			return "substring(?1,1,2)=" + header( keyVersion, "0x", "" );
		}

		@Override
		public List<KeyMaterial> getKeyMaterial() {
			return List.of( BASE64_KEY, MAC_INNER_KEY, MAC_OUTER_KEY );
		}

		@Override
		public String indexPattern(boolean binary) {
			return sqlServerHmac( sqlServerValue( binary ), "?2", "?3" );
		}

		@Override
		public List<KeyMaterial> getIndexKeyMaterial() {
			return List.of( INDEX_INNER_KEY, INDEX_OUTER_KEY );
		}
	};

	@Override
	public String decryptPattern(boolean binary, int keyVersion) {
		return "case when ?1 is null then null when " + headerMatchesPattern( keyVersion )
				+ " then " + decryptPattern( binary ) + " else " + failurePattern( binary ) + " end";
	}

	abstract String decryptPattern(boolean binary);

	@Override
	public abstract String headerMatchesPattern(int keyVersion);

	/// The expression must depend on the column to avoid premature evaluation.
	abstract String failurePattern(boolean binary);

	// Keep the lock and its statement in one round trip. In particular, the
	// schema tool runs the switch on an auto-commit connection.
	private static final KeyRotationLock ORACLE_ROTATION_LOCK = new KeyRotationLock() {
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
	private static final String ORACLE_CIPHER = "4360";
	private static final String ORACLE_IV = "hextoraw('00000000000000000000000000000000')";

	/// HMAC-SHA256, 3 being the value of `DBMS_CRYPTO.HMAC_SH256`
	private static String oracleMac(String value) {
		return "dbms_crypto.mac(" + value + ",3,?3)";
	}

	/// The two header bytes as four hexadecimal digits
	private static @Nonnull String header(int keyVersion, String prefix, String suffix) {
		if ( keyVersion == 0 ) {
			return "?header";
		}
		final var hex = HexFormat.of();
		return prefix + hex.toHexDigits( (byte) FORMAT_VERSION ) + hex.toHexDigits( (byte) keyVersion ) + suffix;
	}

	private static @Nonnull String sqlServerType(boolean binary) {
		return binary ? "varbinary(max)" : "nvarchar(max)";
	}

	private static String sqlServerValue(boolean binary) {
		return "convert(varbinary(max)," + (binary ? "?1" : "cast(?1 as nvarchar(max))") + ")";
	}

	// Include the full ciphertext even when adding the key pad exceeds 8000 bytes.
	private static String sqlServerMac(String body) {
		return sqlServerHmac( body, "cast(?3 as varbinary(max))", "cast(?4 as varbinary(max))" );
	}

	/// HMAC-SHA256 computed from padded keys, since SQL Server has no HMAC function
	private static String sqlServerHmac(String value, String innerKey, String outerKey) {
		return "hashbytes('SHA2_256'," + outerKey + "+hashbytes('SHA2_256'," + innerKey + "+" + value + "))";
	}

	/// HMAC-SHA256 computed from padded keys, since MySQL and MariaDB have no HMAC function
	private static String hmac(String value, String innerKey, String outerKey) {
		return "unhex(sha2(concat(" + outerKey + ",unhex(sha2(concat(" + innerKey + "," + value + "),256))),256))";
	}

	private static String aesMac(String value) {
		return hmac( value, "?3", "?4" );
	}

	private static String aesValue(boolean binary) {
		return "cast(" + (binary ? "?1" : "convert(?1 using utf8mb4)") + " as binary)";
	}

	private static String aesIndexPattern(boolean binary) {
		return hmac( aesValue( binary ), "?2", "?3" );
	}

	private static @Nonnull String aesHeaderMatchesPattern(int keyVersion) {
		return "left(?1,2)=" + header( keyVersion, "unhex('", "')" );
	}

	/// @param failure an expression raising an error, which must depend on the value,
	///                so that it is not evaluated before it is needed
	private static String aesDecryptPattern(boolean binary, String modeArgument, String failure) {
		final var mac = aesMac( "left(?1,length(?1)-32)" );
		final var ciphertext = "case when " + mac + "=right(?1,32)"
				+ " then substring(?1,3,length(?1)-34) else " + failure + " end";
		final var value = "substring(aes_decrypt(" + ciphertext
				+ ",?2,unhex(repeat('00',16))" + modeArgument + "),17)";
		return binary ? value : "convert(" + value + " using utf8mb4)";
	}
}
