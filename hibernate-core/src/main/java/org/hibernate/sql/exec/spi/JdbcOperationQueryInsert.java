package org.hibernate.sql.exec.spi;

import org.hibernate.Incubating;

/**
 * Basic contract for an insert operation
 *
 * @author Steve Ebersole
 */
@Incubating(since = "6.0", group = "sql-execution")
public interface JdbcOperationQueryInsert extends JdbcOperationQueryMutation {
	String getUniqueConstraintNameThatMayFail();

	/**
	 * Whether a callable insert reports its row count in a trailing
	 * integer OUT parameter instead of the JDBC update count.
	 */
	default boolean returnsRowCountViaParameter() {
		return false;
	}
}
