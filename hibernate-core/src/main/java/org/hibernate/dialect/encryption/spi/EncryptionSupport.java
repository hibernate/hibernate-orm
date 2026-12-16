package org.hibernate.dialect.encryption.spi;

import java.nio.charset.Charset;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.jdbc.Work;

import static org.hibernate.type.SqlTypes.LONG32VARBINARY;

/**
 * Native SQL encryption patterns: {@code ?1} is the value, and {@code ?2},
 * {@code ?3}, and so on are the {@linkplain #getKeyMaterial() key material}.
 * A pattern may refer to each of them more than once.
 * <p>
 * The stored value begins with two bytes, the format version followed by the
 * key version. The ciphertext and any authentication tag follow this header.
 */
@Incubating(since = "8.1")
@SPI({ SPI.Role.USE, SPI.Role.IMPLEMENT, SPI.Role.SUPPLY })
public interface EncryptionSupport {

	/** JVM operations compatible with this database's ciphertext and string encoding. */
	interface CiphertextFormat {
		Charset charset();
		byte[] encrypt(byte[] value, byte[] key, byte[] macKey, int version);
		byte[] decrypt(byte[] stored, byte[] key, byte[] macKey, int version);
	}

	/** The format to use for JVM encryption, or null if only database encryption is supported. */
	default @Nullable CiphertextFormat getCiphertextFormat() {
		return null;
	}

	/**
	 * SQL expressions operating on the original plaintext bytes during key rotation.
	 * Invoke these methods in SQL order since they also register JDBC parameters.
	 */
	interface KeyRotationExpressions {
		String table();
		String qualifier();
		String decrypt();
		String index(Supplier<String> plaintext);

		/** Use the bulk encryption pattern if a row identifier is supplied. */
		String encrypt(Supplier<String> plaintext, @Nullable String row);

		default String encrypt(Supplier<String> plaintext) {
			return encrypt( plaintext, null );
		}
	}

	/** Assign the new ciphertext and optional blind index for a single column. */
	default String keyRotationAssignments(
			String column,
			@Nullable String indexColumn,
			KeyRotationExpressions expressions
	) {
		if ( indexColumn == null ) {
			return column + "=" + expressions.encrypt( expressions::decrypt );
		}
		// MySQL evaluates assignments from left to right. Compute the new
		// index before overwriting the ciphertext from which it is derived.
		return indexColumn + "=" + expressions.index( expressions::decrypt )
				+ "," + column + "=" + expressions.encrypt( expressions::decrypt );
	}

	/** The SQL fragments of a bounded update, in primary key order. */
	record KeyRotationBatch(
			String table,
			String qualifier,
			List<String> keys,
			String assignments,
			String restriction,
			String seek,
			int size
	) {
		public String update() {
			return "update " + table + " set " + assignments;
		}

		public String where() {
			return " where " + restriction;
		}

		public String columns() {
			return String.join( ",", keys );
		}

		public String orderBy() {
			return " order by " + columns();
		}
	}

	/**
	 * A batch update and the number of occurrences of the restriction,
	 * so the tenant parameter may be bound for each occurrence.
	 */
	record KeyRotationUpdate(String sql, int restrictionCount) {}

	/**
	 * Select a batch inside the update. Recheck the version and tenant on
	 * the target row since a writer might have replaced a selected value.
	 */
	default KeyRotationUpdate keyRotationUpdate(KeyRotationBatch batch) {
		final var columns = batch.columns();
		final var key = batch.keys().size() == 1 ? columns : "(" + columns + ")";
		return new KeyRotationUpdate(
				batch.update() + batch.where() + " and " + key + " in (select " + columns + " from " + batch.table()
						+ batch.where() + batch.seek() + batch.orderBy() + " fetch first " + batch.size() + " rows only)",
				2
		);
	}

	/** Options for keeping the local temporary table of batch starting keys across commits. */
	default String keyRotationBookmarkTableOptions() {
		return "";
	}

	/**
	 * SQL to test for the coordination table, given its rendered name.
	 * By default the schema tool uses JDBC metadata.
	 */
	default @Nullable String keyRotationTableQuery() {
		return null;
	}

	/**
	 * SQL to acquire or release a session lock on the named coordination table.
	 * By default Hibernate holds a row lock on a second connection.
	 */
	default @Nullable String keyRotationLockQuery(boolean release) {
		return null;
	}

	/**
	 * Optional locking strategy for databases without shared row locks.
	 * The schema tool creates a separate, empty lock table for this strategy.
	 * By default, writers lock the phase row directly.
	 */
	default @Nullable KeyRotationLock getKeyRotationLock() {
		return null;
	}

	interface KeyRotationLock {
		/** Take a shared transaction lock before running the query. Return null if no row matches. */
		@Nullable String readPhase(Connection connection, String lockTable, String query) throws SQLException;

		/** Take an exclusive transaction lock before running the update. Return its row count. */
		int switchPhase(Connection connection, String lockTable, String update) throws SQLException;
	}

	/** The first byte of the stored value, also used to derive encryption and MAC keys. */
	int FORMAT_VERSION = 1;

	/**
	 * Material derived from the configured master key and bound to a parameter of a pattern.
	 * Each key is the HMAC-SHA256 of the UTF-8 bytes of its label followed by the
	 * {@linkplain org.hibernate.annotations.Encrypted#context encryption context},
	 * keyed by the master key.
	 */
	enum KeyMaterial {
		/** A complete two-byte header for a version selected at execution time. */
		HEADER,
		/** The unsigned version used by a database encryption function. */
		KEY_VERSION,
		/** The derived encryption key {@link #KEY} as Base64 text. */
		BASE64_KEY,
		/** The 32-byte encryption key with label {@code org.hibernate.encryption.enc.v1:}. */
		KEY,
		/** The 32-byte authentication key with label {@code org.hibernate.encryption.mac.v1:}. */
		MAC_KEY,
		/** The {@link #MAC_KEY} padded to 64 bytes and XORed with {@code 0x36}, the inner pad of HMAC. */
		MAC_INNER_KEY,
		/** The {@link #MAC_KEY} padded to 64 bytes and XORed with {@code 0x5c}, the outer pad of HMAC. */
		MAC_OUTER_KEY,
		/** The 32-byte blind index key with label {@code org.hibernate.encryption.index:}. */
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
	 * An optional check of the database configuration, performed once when
	 * building a {@code SessionFactory} with encrypted attributes, unless
	 * access to the database during bootstrap is
	 * {@linkplain org.hibernate.cfg.JdbcSettings#ALLOW_METADATA_ON_BOOT disallowed}.
	 * The check should throw {@link org.hibernate.MappingException} if the
	 * configuration is unsuitable. Return {@code null} if no check is needed.
	 */
	default @Nullable Work getConnectionCheck() {
		return null;
	}

	/**
	 * Encrypt the value {@code ?1} and produce the complete stored value
	 * including the header, or null for a null value. Versions range from
	 * 1 to 255. For a version determined at execution time, Hibernate passes
	 * zero and binds {@code ?header} or {@code ?version} as a parameter.
	 */
	@Nonnull
	String encryptPattern(boolean binary, int keyVersion);

	/**
	 * An optional encryption pattern for bulk writes. The argument after the
	 * key material is a column identifying the outer row. Use it to correlate
	 * a scalar subquery when equal values require separate encryption.
	 */
	default @Nullable String bulkEncryptPattern(boolean binary, int keyVersion) {
		return null;
	}

	/**
	 * The pattern decrypting the entire stored value {@code ?1}, returning null
	 * for null input and raising an error for an unknown format or key version
	 * or an invalid authentication tag.
	 */
	String decryptPattern(boolean binary, int keyVersion);

	/** A predicate matching the two header bytes of {@code ?1}. */
	String headerMatchesPattern(int keyVersion);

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
