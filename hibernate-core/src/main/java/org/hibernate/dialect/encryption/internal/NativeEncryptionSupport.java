package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.BASE64_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.INDEX_OUTER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_OUTER_KEY;
import static java.nio.charset.StandardCharsets.UTF_16LE;
import static org.hibernate.type.SqlTypes.VARBINARY;

/// The native encryption functions of the supported databases.
///
/// PostgreSQL uses its own authenticated ciphertext format. MySQL, MariaDB,
/// and Oracle provide only unauthenticated AES-CBC, so Hibernate authenticates
/// the value using MAC-then-encrypt. The column holds the AES-256-CBC encryption,
/// with a zero IV and PKCS#7 padding, of
///
/// ```
/// random 16 bytes || value || HMAC-SHA256(MAC_KEY, value)
/// ```
///
/// where `MAC_KEY` is [derived from the key][KeyMaterial#MAC_KEY]. The encryption
/// of the random first block is in effect a random IV for the rest. A single SQL
/// expression cannot refer to a random ciphertext twice, which encrypt-then-MAC
/// would need. Decryption fails with the same error when either the padding or the
/// MAC is invalid, including when the key is wrong, so that a reader cannot tell
/// which check failed, as a padding oracle would require.
///
/// SQL Server's `ENCRYPTBYPASSPHRASE` uses a random IV, but is likewise
/// unauthenticated, so its plaintext has the same form, with the bytes of a
/// string being its UTF-16LE encoding.
///
/// The stored value is the version of the key, a single byte, followed by the
/// ciphertext.
///
/// The [blind index][org.hibernate.annotations.Encrypted#indexColumn] of a
/// value is the HMAC-SHA256 of its bytes, keyed by the [index key][KeyMaterial#INDEX_KEY]
/// of the column. The bytes of a string are its UTF-8 encoding, except on SQL Server,
/// whose `NVARCHAR` is UTF-16LE.
public enum NativeEncryptionSupport implements EncryptionSupport {
	POSTGRESQL {
		@Override
		public @Nonnull String encryptPattern(boolean binary, int version) {
			return "decode('" + hex( version ) + "','hex')||" + ( binary
					? "pgp_sym_encrypt_bytea(?1,cast(?2 as text),'cipher-algo=aes256')"
					: "pgp_sym_encrypt(cast(?1 as text),cast(?2 as text),'cipher-algo=aes256')" );
		}

		@Override
		public String decryptPattern(boolean binary) {
			return (binary ? "pgp_sym_decrypt_bytea" : "pgp_sym_decrypt") + "(?1,cast(?2 as text))";
		}

		@Override
		public @Nonnull String versionPattern() {
			return "get_byte(?1,0)";
		}

		@Override
		public @Nonnull String unversionedPattern() {
			return "substr(?1,2)";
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
		public void checkConnection(Connection connection) throws SQLException {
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
		public @Nonnull String encryptPattern(boolean binary, int version) {
			return aesEncryptPattern( binary, version, "" );
		}

		@Override
		public String decryptPattern(boolean binary) {
			return aesDecryptPattern( binary, "", failurePattern( binary ) );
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
		public @Nonnull String versionPattern() {
			return aesVersionPattern();
		}

		@Override
		public @Nonnull String unversionedPattern() {
			return aesUnversionedPattern();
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
		public @Nonnull String encryptPattern(boolean binary, int version) {
			return aesEncryptPattern( binary, version, ",'aes-256-cbc'" );
		}

		@Override
		public String decryptPattern(boolean binary) {
			return aesDecryptPattern( binary, ",'aes-256-cbc'", failurePattern( binary ) );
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
		public @Nonnull String versionPattern() {
			return aesVersionPattern();
		}

		@Override
		public @Nonnull String unversionedPattern() {
			return aesUnversionedPattern();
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
	ORACLE {
		@Override
		public int getColumnTypeCode() {
			return VARBINARY;
		}

		@Override
		public @Nonnull String encryptPattern(boolean binary, int version) {
			// PL/SQL package constants cannot be referenced from SQL.
			// CONCAT does not propagate nulls in Oracle, so guard the input explicitly.
			final String value = binary ? "?1" : "utl_i18n.string_to_raw(?1,'AL32UTF8')";
			return "case when ?1 is null then null else utl_raw.concat(hextoraw('" + hex( version ) + "'),"
					+ "dbms_crypto.encrypt(utl_raw.concat(dbms_crypto.randombytes(16)," + value + ","
					+ oracleMac( value ) + ")," + ORACLE_CIPHER + ",?2," + ORACLE_IV + ")) end";
		}

		@Override
		public String decryptPattern(boolean binary) {
			// DBMS_CRYPTO reports invalid padding as an error itself.
			final String decrypted = "dbms_crypto.decrypt(?1," + ORACLE_CIPHER + ",?2," + ORACLE_IV + ")";
			final String value = "utl_raw.substr(" + decrypted + ",17,utl_raw.length(" + decrypted + ")-48)";
			final String tag = "utl_raw.substr(" + decrypted + ",-32)";
			return "case when ?1 is null then null when " + oracleMac( value ) + "=" + tag + " then "
					+ (binary ? value : "utl_i18n.raw_to_char(" + value + ",'AL32UTF8')")
					+ " else " + failurePattern( binary ) + " end";
		}

		@Override
		public @Nonnull String failurePattern(boolean binary) {
			// An invalid MAC raises the same DBMS_CRYPTO error as invalid padding,
			// since a ciphertext shorter than a block cannot be decrypted.
			final String failure = "dbms_crypto.decrypt(utl_raw.substr(?1,1,15)," + ORACLE_CIPHER
					+ ",hextoraw('" + "00".repeat( 32 ) + "')," + ORACLE_IV + ")";
			return binary ? failure : "utl_i18n.raw_to_char(" + failure + ",'AL32UTF8')";
		}

		@Override
		public @Nonnull String versionPattern() {
			return "to_number(rawtohex(utl_raw.substr(?1,1,1)),'XX')";
		}

		@Override
		public @Nonnull String unversionedPattern() {
			return "utl_raw.substr(?1,2)";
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
		public @Nullable byte[] indexedBytes(@Nonnull String value) {
			// Oracle stores an empty string as null
			return value.isEmpty() ? null : super.indexedBytes( value );
		}

		@Override
		public @Nullable byte[] indexedBytes(@Nonnull byte[] value) {
			return value.length == 0 ? null : value;
		}
	},
	SQL_SERVER {
		@Override
		public @Nonnull String encryptPattern(boolean binary, int version) {
			// NEWID prevents SQL Server from evaluating encryption of a constant
			// just once for a whole bulk statement. CRYPT_GEN_RANDOM supplies the
			// prefix; the GUID is only an additional seed, not an encryption key.
			final String value = sqlServerValue( binary );
			return "0x" + hex( version ) + "+encryptbypassphrase(cast(?2 as nvarchar(44)),"
					+ "crypt_gen_random(16,convert(varbinary(16),newid()))+" + value + "+"
					+ sqlServerHmac( value, "?3", "?4" ) + ")";
		}

		@Override
		public String decryptPattern(boolean binary) {
			// DECRYPTBYPASSPHRASE returns null for invalid padding or a wrong key,
			// which fails the comparison, but does not detect other modifications.
			final String decrypted = "decryptbypassphrase(cast(?2 as nvarchar(44)),?1)";
			final String value = "substring(" + decrypted + ",17,datalength(" + decrypted + ")-48)";
			final String tag = "substring(" + decrypted + ",datalength(" + decrypted + ")-31,32)";
			return "case when ?1 is null then null when " + sqlServerHmac( value, "?3", "?4" ) + "=" + tag + " then "
					+ "convert(" + sqlServerType( binary ) + "," + value + ") else " + failurePattern( binary ) + " end";
		}

		@Override
		public @Nonnull String failurePattern(boolean binary) {
			// The failed conversion is an error naming the given text. Its type
			// must not change the type of the value.
			return "convert(" + sqlServerType( binary ) + ",cast(concat('invalid ciphertext',left(?1,0)) as int))";
		}

		@Override
		public @Nonnull String versionPattern() {
			return "cast(substring(?1,1,1) as int)";
		}

		@Override
		public @Nonnull String unversionedPattern() {
			return "substring(?1,2,datalength(?1))";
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

		@Override
		public @Nullable byte[] indexedBytes(@Nonnull String value) {
			return value.getBytes( UTF_16LE );
		}
	};

	// ENCRYPT_AES256 (8) + CHAIN_CBC (256) + PAD_PKCS5 (4096)
	private static final String ORACLE_CIPHER = "4360";
	private static final String ORACLE_IV = "hextoraw('00000000000000000000000000000000')";

	/// HMAC-SHA256, 3 being the value of `DBMS_CRYPTO.HMAC_SH256`
	private static String oracleMac(String value) {
		return "dbms_crypto.mac(" + value + ",3,?3)";
	}

	/// The given version of the key as two hexadecimal digits
	private static @Nonnull String hex(int version) {
		return HexFormat.of().toHexDigits( (byte) version );
	}

	private static @Nonnull String sqlServerType(boolean binary) {
		return binary ? "varbinary(max)" : "nvarchar(max)";
	}

	private static String sqlServerValue(boolean binary) {
		return "convert(varbinary(max)," + (binary ? "?1" : "cast(?1 as nvarchar(max))") + ")";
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

	private static @Nonnull String aesEncryptPattern(boolean binary, int version, @Nonnull String modeArgument) {
		final String value = aesValue( binary );
		return "concat(unhex('" + hex( version ) + "'),aes_encrypt(concat(random_bytes(16)," + value + ","
				+ aesMac( value ) + "),?2,unhex(repeat('00',16))" + modeArgument + "))";
	}

	private static @Nonnull String aesVersionPattern() {
		return "ascii(?1)";
	}

	private static @Nonnull String aesUnversionedPattern() {
		return "substring(?1,2)";
	}

	/// @param failure an expression raising an error, which must depend on the value,
	///                so that it is not evaluated before it is needed
	private static String aesDecryptPattern(boolean binary, String modeArgument, String failure) {
		// AES_DECRYPT returns null for invalid padding, which fails the comparison.
		final String decrypted = "aes_decrypt(?1,?2,unhex(repeat('00',16))" + modeArgument + ")";
		final String value = "substring(" + decrypted + ",17,length(" + decrypted + ")-48)";
		return "case when ?1 is null then null when " + aesMac( value ) + "=right(" + decrypted + ",32) then "
				+ (binary ? value : "convert(" + value + " using utf8mb4)")
				+ " else " + failure + " end";
	}
}
