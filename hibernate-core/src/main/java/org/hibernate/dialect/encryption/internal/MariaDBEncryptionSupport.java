package org.hibernate.dialect.encryption.internal;

import jakarta.annotation.Nonnull;

import org.hibernate.jdbc.Work;

/// MariaDB specifies the AES mode as a function argument instead of a session setting.
public final class MariaDBEncryptionSupport extends MySQLEncryptionSupport {
	public static final MariaDBEncryptionSupport INSTANCE = new MariaDBEncryptionSupport();

	private MariaDBEncryptionSupport() {
	}

	@Override
	public Work getConnectionCheck() {
		return MySQLEncryptionSupport::checkLogging;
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
		return decryptPattern( binary, ",'aes-256-cbc'" );
	}

	@Override
	public @Nonnull String failurePattern(boolean binary) {
		// The invalid dynamic column is an error. An invalid regular expression
		// which is not a constant is not an error, but null.
		// Its type must not change the type of the value.
		return "column_get(concat('invalid ciphertext',left(?1,0)),1 as " + (binary ? "binary" : "char") + ")";
	}
}
