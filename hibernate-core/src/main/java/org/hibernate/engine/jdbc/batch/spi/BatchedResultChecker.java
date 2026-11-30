package org.hibernate.engine.jdbc.batch.spi;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Set;

import org.hibernate.Incubating;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;

/// Checks the result for one row in a JDBC batch.
///
/// The checker gives higher-level mutation code a row-specific hook for handling
/// optimistic-lock and stale-state outcomes after JDBC batch execution.  It is
/// associated with a row when that row is added to a [SingleStatementBatch].
///
/// Implementations return `true` when the observed outcome is acceptable and
/// `false` when the batch should keep treating the row as a stale-state failure.
/// A thrown [SQLException] is converted by the owning batch.
///
/// @see SingleStatementBatch#addToBatch(StatementBinder, BatchedResultChecker)
///
/// @author Steve Ebersole
/// @since 8.0
@Incubating(since = "8.0")
@FunctionalInterface
public interface BatchedResultChecker {
	/// Whether the row's statement affects a row only if rows it reads from exist.
	/// The batch then asks this checker about a row which JDBC reports matched
	/// nothing, or for which it reports no count, whatever table the row is in.
	default boolean requiresMatchedRow() {
		return false;
	}

	/// Check the result for one row of a JDBC batch.
	///
	/// @param affectedRowCount the row count reported for this batch entry
	/// @param statement the executed batch statement
	/// @param batchPosition zero-based position of the row within the executed JDBC batch
	/// @param sqlString SQL string for the batch statement
	/// @param sessionFactory the session factory associated with execution
	///
	/// @return `true` if the result is acceptable, `false` to keep treating it as
	/// a stale-state failure
	///
	/// @throws SQLException if result checking needs to report a JDBC failure
	boolean checkResult(
			int affectedRowCount,
			PreparedStatement statement,
			int batchPosition,
			String sqlString,
			SessionFactoryImplementor sessionFactory) throws SQLException;

	/// Check a result, sharing successful referenced-row checks within this batch.
	/// The set must not be reused for a subsequent execution of the batch.
	default boolean checkResult(
			int affectedRowCount,
			PreparedStatement statement,
			int batchPosition,
			String sqlString,
			SessionFactoryImplementor sessionFactory,
			Set<EntityKey> verifiedRows) throws SQLException {
		return checkResult( affectedRowCount, statement, batchPosition, sqlString, sessionFactory );
	}
}
