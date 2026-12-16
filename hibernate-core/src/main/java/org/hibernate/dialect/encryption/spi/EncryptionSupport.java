package org.hibernate.dialect.encryption.spi;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;

import static org.hibernate.type.SqlTypes.LONG32VARBINARY;

/** Binary storage and key rotation for {@link org.hibernate.annotations.Encrypted} attributes. */
@Incubating(since = "8.1")
@SPI({ SPI.Role.USE, SPI.Role.IMPLEMENT, SPI.Role.SUPPLY })
public interface EncryptionSupport {

	/** The first byte of every encrypted value, also used to derive encryption and MAC keys. */
	int FORMAT_VERSION = 1;

	/** The SQL type code of the column storing the ciphertext. */
	default int getColumnTypeCode() {
		return LONG32VARBINARY;
	}

	/** A predicate matching the two header bytes of a stored value during rotation. */
	String headerMatches(String column, int keyVersion);

	static String header(int keyVersion) {
		final var hex = HexFormat.of();
		return hex.toHexDigits( (byte) FORMAT_VERSION ) + hex.toHexDigits( (byte) keyVersion );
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

	/** Copy a batch of blind indexes and recheck the restriction on the target row. */
	default String keyRotationUpdate(KeyRotationBatch batch) {
		final var columns = batch.columns();
		final var key = batch.keys().size() == 1 ? columns : "(" + columns + ")";
		return batch.update() + batch.where() + " and " + key + " in (select " + columns + " from " + batch.table()
				+ batch.where() + batch.seek() + batch.orderBy() + " fetch first " + batch.size() + " rows only)";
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
}
