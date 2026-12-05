package org.hibernate.dialect.encryption.internal;

import java.util.List;

import org.hibernate.dialect.encryption.spi.EncryptionSupport;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_INNER_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_KEY;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial.MAC_OUTER_KEY;
import static org.hibernate.type.SqlTypes.VARBINARY;

/// The native encryption functions of the supported databases.
///
/// PostgreSQL and SQL Server use their own ciphertext formats. MySQL, MariaDB,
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
public enum NativeEncryptionSupport implements EncryptionSupport {
	POSTGRESQL {
		@Override
		public String encryptPattern(boolean binary) {
			return binary
					? "pgp_sym_encrypt_bytea(?1,cast(?2 as text),'cipher-algo=aes256')"
					: "pgp_sym_encrypt(cast(?1 as text),cast(?2 as text),'cipher-algo=aes256')";
		}

		@Override
		public String decryptPattern(boolean binary) {
			return (binary ? "pgp_sym_decrypt_bytea" : "pgp_sym_decrypt") + "(?1,cast(?2 as text))";
		}
	},
	MYSQL {
		@Override
		public String encryptPattern(boolean binary) {
			return aesEncryptPattern( binary, "" );
		}

		@Override
		public String decryptPattern(boolean binary) {
			// The invalid UUID is an error naming the given text.
			return aesDecryptPattern( binary, "", "uuid_to_bin(concat('invalid ciphertext',left(?1,0)))" );
		}

		@Override
		public List<KeyMaterial> getKeyMaterial() {
			return List.of( KEY, MAC_INNER_KEY, MAC_OUTER_KEY );
		}
	},
	MARIADB {
		@Override
		public String encryptPattern(boolean binary) {
			return aesEncryptPattern( binary, ",'aes-256-cbc'" );
		}

		@Override
		public String decryptPattern(boolean binary) {
			// The invalid dynamic column is an error. An invalid regular expression
			// which is not a constant is not an error, but null.
			// Its type must not change the type of the value.
			return aesDecryptPattern( binary, ",'aes-256-cbc'",
					"column_get(concat('invalid ciphertext',left(?1,0)),1 as " + (binary ? "binary" : "char") + ")" );
		}

		@Override
		public List<KeyMaterial> getKeyMaterial() {
			return List.of( KEY, MAC_INNER_KEY, MAC_OUTER_KEY );
		}
	},
	ORACLE {
		@Override
		public int getColumnTypeCode() {
			return VARBINARY;
		}

		@Override
		public String encryptPattern(boolean binary) {
			// PL/SQL package constants cannot be referenced from SQL.
			// CONCAT does not propagate nulls in Oracle, so guard the input explicitly.
			final String value = binary ? "?1" : "utl_i18n.string_to_raw(?1,'AL32UTF8')";
			return "case when ?1 is null then null else dbms_crypto.encrypt(utl_raw.concat("
					+ "dbms_crypto.randombytes(16)," + value + "," + oracleMac( value ) + "),"
					+ ORACLE_CIPHER + ",?2," + ORACLE_IV + ") end";
		}

		@Override
		public String decryptPattern(boolean binary) {
			// DBMS_CRYPTO reports invalid padding as an error itself.
			final String decrypted = "dbms_crypto.decrypt(?1," + ORACLE_CIPHER + ",?2," + ORACLE_IV + ")";
			final String value = "utl_raw.substr(" + decrypted + ",17,utl_raw.length(" + decrypted + ")-48)";
			final String tag = "utl_raw.substr(" + decrypted + ",-32)";
			// An invalid MAC raises the same DBMS_CRYPTO error as invalid padding,
			// since a ciphertext shorter than a block cannot be decrypted.
			final String failure = "dbms_crypto.decrypt(utl_raw.substr(?1,1,15)," + ORACLE_CIPHER + ",?2," + ORACLE_IV + ")";
			return "case when ?1 is null then null when " + oracleMac( value ) + "=" + tag + " then "
					+ (binary ? value : "utl_i18n.raw_to_char(" + value + ",'AL32UTF8')")
					+ " else " + (binary ? failure : "utl_i18n.raw_to_char(" + failure + ",'AL32UTF8')")
					+ " end";
		}

		@Override
		public List<KeyMaterial> getKeyMaterial() {
			return List.of( KEY, MAC_KEY );
		}
	},
	SQL_SERVER {
		@Override
		public String encryptPattern(boolean binary) {
			// NEWID prevents SQL Server from evaluating encryption of a constant
			// just once for a whole bulk statement. CRYPT_GEN_RANDOM supplies the
			// prefix; the GUID is only an additional seed, not an encryption key.
			return "encryptbypassphrase(cast(?2 as nvarchar(44)),"
					+ "crypt_gen_random(16,convert(varbinary(16),newid()))+convert(varbinary(max),"
					+ (binary ? "?1" : "cast(?1 as nvarchar(max))") + "))";
		}

		@Override
		public String decryptPattern(boolean binary) {
			final String decrypted = "substring(decryptbypassphrase(cast(?2 as nvarchar(44)),?1),17,8000)";
			return binary ? decrypted : "convert(nvarchar(max)," + decrypted + ")";
		}
	};

	// ENCRYPT_AES256 (8) + CHAIN_CBC (256) + PAD_PKCS5 (4096)
	private static final String ORACLE_CIPHER = "4360";
	private static final String ORACLE_IV = "hextoraw('00000000000000000000000000000000')";

	/// HMAC-SHA256, 3 being the value of `DBMS_CRYPTO.HMAC_SH256`
	private static String oracleMac(String value) {
		return "dbms_crypto.mac(" + value + ",3,?3)";
	}

	/// HMAC-SHA256 computed from padded keys, since MySQL and MariaDB have no HMAC function
	private static String aesMac(String value) {
		return "unhex(sha2(concat(?4,unhex(sha2(concat(?3," + value + "),256))),256))";
	}

	private static String aesEncryptPattern(boolean binary, String modeArgument) {
		final String value = "cast(" + (binary ? "?1" : "convert(?1 using utf8mb4)") + " as binary)";
		return "aes_encrypt(concat(random_bytes(16)," + value + "," + aesMac( value ) + "),"
				+ "?2,unhex(repeat('00',16))" + modeArgument + ")";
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
