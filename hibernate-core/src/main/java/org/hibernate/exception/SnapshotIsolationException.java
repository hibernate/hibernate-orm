package org.hibernate.exception;

import org.hibernate.Incubating;
import org.hibernate.JDBCException;

import java.sql.SQLException;

/**
 * A {@link org.hibernate.JDBCException} indicating that a request failed due to snapshot isolation.
 * This is a condition which indicates an <em>optimistic</em> failure.
 *
 * @apiNote Represents {@code DB_RECORD_CHANGED} on MariaDB and Spanner transaction
 * retries which fail due to concurrent modifications.
 *
 * @see jakarta.persistence.OptimisticLockException
 */
@Incubating(since = "7.0")
public class SnapshotIsolationException extends JDBCException {
	public SnapshotIsolationException(String string, SQLException root, String sql) {
		super( string, root, sql );
	}
}
