package org.hibernate.dialect.encryption.spi;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;

import static org.hibernate.type.SqlTypes.LONG32VARBINARY;

/**
 * Native SQL encryption patterns: {@code ?1} is the value, and {@code ?2},
 * {@code ?3}, and so on are the {@linkplain #getKeyMaterial() key material}.
 * A pattern may refer to each of them more than once.
 * <p>
 * The stored value is the version of the key, a single byte, followed by the
 * ciphertext produced using the key with that version and any authentication tag.
 */
@Incubating(since = "8.1")
@SPI({ SPI.Role.USE, SPI.Role.IMPLEMENT, SPI.Role.SUPPLY })
public interface EncryptionSupport {

	/**
	 * Material derived from the configured master key and bound to a parameter of a pattern.
	 */
	enum KeyMaterial {
		/** The derived encryption key {@link #KEY} as Base64 text. */
		BASE64_KEY,
		/**
		 * The 32-byte encryption key derived by applying HMAC-SHA256 with the
		 * master key to the ASCII bytes of {@code org.hibernate.encryption.enc}.
		 */
		KEY,
		/**
		 * A 32-byte HMAC-SHA256 key: the HMAC-SHA256 of the ASCII bytes of
		 * {@code org.hibernate.encryption.mac}, keyed by the master key.
		 */
		MAC_KEY,
		/** The {@link #MAC_KEY} padded to 64 bytes and XORed with {@code 0x36}, the inner pad of HMAC. */
		MAC_INNER_KEY,
		/** The {@link #MAC_KEY} padded to 64 bytes and XORed with {@code 0x5c}, the outer pad of HMAC. */
		MAC_OUTER_KEY,
		/**
		 * A 32-byte HMAC-SHA256 key for the blind index of a column: the HMAC-SHA256
		 * of the UTF-8 bytes of {@code org.hibernate.encryption.index:}<em>table</em>{@code :}<em>column</em>,
		 * keyed by the master key, where <em>table</em> and <em>column</em> are the
		 * unquoted names of the table and of the column holding the ciphertext, in
		 * lowercase.
		 */
		INDEX_KEY,
		/** The {@link #INDEX_KEY} padded to 64 bytes and XORed with {@code 0x36}, the inner pad of HMAC. */
		INDEX_INNER_KEY,
		/** The {@link #INDEX_KEY} padded to 64 bytes and XORed with {@code 0x5c}, the outer pad of HMAC. */
		INDEX_OUTER_KEY
	}

	/** The {@linkplain org.hibernate.type.SqlTypes SQL type code} of the column storing the ciphertext. */
	default int getColumnTypeCode() {
		return LONG32VARBINARY;
	}

	/**
	 * Checks that the database, as configured for the given connection,
	 * supports encryption as required, throwing a
	 * {@link org.hibernate.MappingException} if it does not. Called once,
	 * when a {@code SessionFactory} with encrypted attributes is created,
	 * unless access to the database during bootstrap is
	 * {@linkplain org.hibernate.cfg.JdbcSettings#ALLOW_METADATA_ON_BOOT disallowed}.
	 */
	default void checkConnection(Connection connection) throws SQLException {
	}

	/**
	 * The pattern encrypting the value {@code ?1} using the key with the given
	 * version, between 1 and 255, the stored value being the version, as a
	 * single byte, followed by the ciphertext, or null for a null value.
	 */
	@Nonnull
	String encryptPattern(boolean binary, int version);

	/**
	 * An optional encryption pattern for bulk writes. The argument after the
	 * key material is a column identifying the outer row. Use it to correlate
	 * a scalar subquery when equal values require separate encryption.
	 */
	default @Nullable String bulkEncryptPattern(boolean binary, int version) {
		return null;
	}

	/**
	 * The pattern decrypting the entire stored value {@code ?1}, including
	 * its version byte, or raising an error if it is not authentic.
	 */
	String decryptPattern(boolean binary);

	/**
	 * The pattern evaluating to the version of the stored value {@code ?1},
	 * its first byte, as an integer.
	 */
	@Nonnull
	String versionPattern();

	/**
	 * A pattern raising an error, used for a stored value {@code ?1} with an
	 * unknown version. It must depend on the value, so that it is evaluated only
	 * when it is needed, and must not change the type of a {@code case}
	 * expression yielding a decrypted value.
	 */
	@Nonnull
	String failurePattern(boolean binary);

	/** The key material bound to the parameters {@code ?2}, {@code ?3}, and so on, in order. */
	default List<KeyMaterial> getKeyMaterial() {
		return List.of( KeyMaterial.BASE64_KEY );
	}

	/**
	 * The pattern computing the blind index of the value {@code ?1}, a not null
	 * HMAC-SHA256 of its bytes keyed by the
	 * {@link KeyMaterial#INDEX_KEY}, or null for a null value; or {@code null}
	 * if blind indexes are not supported.
	 */
	default @Nullable String indexPattern(boolean binary) {
		return null;
	}

	/**
	 * The key material bound to the parameters {@code ?2}, {@code ?3}, and so on,
	 * of the {@linkplain #indexPattern index pattern}, in order.
	 */
	default List<KeyMaterial> getIndexKeyMaterial() {
		return List.of( KeyMaterial.INDEX_KEY );
	}
}
