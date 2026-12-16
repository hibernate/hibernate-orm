package org.hibernate.dialect.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import jakarta.annotation.Nonnull;

import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.StandardCiphertextFormat;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;

/// Common header, authentication, and connection checks for native encryption.
///
/// The stored value is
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
abstract class AbstractEncryptionSupport implements EncryptionSupport {
	@Override
	public CiphertextFormat getCiphertextFormat() {
		return StandardCiphertextFormat.INSTANCE;
	}

	@Override
	public String decryptPattern(boolean binary, int keyVersion) {
		return "case when ?1 is null then null when " + headerMatchesPattern( keyVersion )
				+ " then " + decryptPattern( binary ) + " else " + failurePattern( binary ) + " end";
	}

	abstract String decryptPattern(boolean binary);

	/// The expression must depend on the column to avoid premature evaluation.
	abstract String failurePattern(boolean binary);

	/// The two header bytes as four hexadecimal digits
	static @Nonnull String header(int keyVersion, String prefix, String suffix) {
		if ( keyVersion == 0 ) {
			return "?header";
		}
		final var hex = HexFormat.of();
		return prefix + hex.toHexDigits( (byte) FORMAT_VERSION ) + hex.toHexDigits( (byte) keyVersion ) + suffix;
	}

	// Inspect the connection without changing settings or sending real key material.
	static Map<String, String> settings(Connection connection, String sql) throws SQLException {
		final var settings = new HashMap<String, String>();
		try ( var statement = connection.createStatement();
				var result = statement.executeQuery( sql ) ) {
			while ( result.next() ) {
				settings.put( result.getString( 1 ), result.getString( 2 ) );
			}
		}
		return settings;
	}

	static MappingException unsafe(String setting, String remedy) {
		return new MappingException( "@Encrypted key material may be recorded by " + setting
				+ ". Configure " + remedy + " for the application." );
	}
}
