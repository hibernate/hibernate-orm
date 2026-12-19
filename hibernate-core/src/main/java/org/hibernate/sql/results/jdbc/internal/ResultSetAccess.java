package org.hibernate.sql.results.jdbc.internal;

import java.sql.ResultSet;

import jakarta.annotation.Nullable;

import org.hibernate.sql.results.jdbc.spi.JdbcValuesMetadata;

/**
 * Access to a JDBC {@link ResultSet} and information about it.
 *
 * @author Steve Ebersole
 */
public interface ResultSetAccess extends JdbcValuesMetadata {
	/**
	 * The JDBC {@link ResultSet}
	 */
	ResultSet getResultSet();

	/**
	 * The metadata needed to repeat type discovery without a result set,
	 * or null if this result set cannot supply it.
	 */
	default @Nullable JdbcColumnType getColumnTypeForCache(int position) {
		return null;
	}

	/**
	 * Release the JDBC {@link ResultSet}
	 */
	void release();

	/**
	 * An estimate for the number of results that can be expected for pre-sizing collections.
	 * May return zero or negative values if the count cannot be reasonably estimated.
	 *
	 * @since 6.6
	 */
	int getResultCountEstimate();
}
