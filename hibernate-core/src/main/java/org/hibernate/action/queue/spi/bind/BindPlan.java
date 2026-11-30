package org.hibernate.action.queue.spi.bind;

import jakarta.annotation.Nullable;
import org.hibernate.Incubating;
import org.hibernate.action.queue.internal.constraint.UniqueConstraint;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.spi.mutation.ValuesAnalysis;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Set;

/// Represents JDBC parameter binding for graph-based operation execution
///
/// @author Steve Ebersole
/// @since 8.0
@Incubating(since = "8.0", group = "action-queue")
public interface BindPlan {
	/// Access to the entity identifier associated with the FlushOperation
	/// that this BindPlan is associated with.  May be null.
	@Nullable
	default Object getEntityId() {
		return null;
	}

	/// Get the entity instance for this operation.
	/// Used for tracking entities that become managed during flush (for unresolved insert resolution).
	///
	/// @return the entity instance, or null if this operation doesn't have an associated entity instance
	@Nullable
	default Object getEntityInstance() {
		return null;
	}

	/// Get the loaded state for this operation.
	/// Used for extracting unique constraint values from DELETE operations.
	///
	/// @return the entity's loaded state, or null if not available
	@Nullable
	default Object[] getLoadedState() {
		return null;
	}

	/// Extract the values this operation assigns to a unique constraint.
	///
	/// Entity operations expose state through [#getEntityInstance()] and
	/// [#getLoadedState()]. Collection row operations do not represent an
	/// entity instance, but they still need to participate in unique slot ordering.
	@Nullable
	default Object[] getUniqueConstraintValues(
			UniqueConstraint constraint,
			SharedSessionContractImplementor session) {
		return null;
	}

	/// Extract the values this operation previously assigned to a unique constraint.
	///
	/// This is mainly used for non-entity UPDATE-style operations whose bind plan
	/// already knows both the old row locator and the new assigned values.
	@Nullable
	default Object[] getPreviousUniqueConstraintValues(
			UniqueConstraint constraint,
			SharedSessionContractImplementor session) {
		return null;
	}

	/// Bind JDBC values for the operation being executed.
	///
	/// @param valueBindings the JDBC value bindings to populate
	/// @param flushOperation the operation being executed
	/// @param session the session
	void bindValues(
			JdbcValueBindings valueBindings,
			FlushOperation flushOperation,
			SharedSessionContractImplementor session);

	default GeneratedValuesCollector getGeneratedValuesCollector() {
		return null;
	}

	default OperationResultChecker getOperationResultChecker() {
		return this instanceof OperationResultChecker checker ? checker : null;
	}

	default boolean hasOperationResultChecker() {
		return getOperationResultChecker() != null;
	}

	default boolean checkResult(
			FlushOperation flushOperation,
			int affectedRowCount,
			PreparedStatement statement,
			int batchPosition,
			String sqlString,
			SessionFactoryImplementor sessionFactory) throws SQLException {
		final OperationResultChecker resultChecker = getOperationResultChecker();
		return resultChecker == null
			|| resultChecker.checkResult( affectedRowCount, statement, batchPosition, sqlString, sessionFactory );
	}

	default ValuesAnalysis getValuesAnalysis() {
		return null;
	}

	/// Whether the statement affects a row only if rows it reads from exist, so
	/// that an execution which matched no row must have its result checked.
	default boolean requiresMatchedRow() {
		return false;
	}

	/// Check rows read by the statement before checking its mutation result.
	/// The optional set holds rows already verified in this JDBC batch only.
	default void checkReferencedRows(int affectedRowCount, @Nullable Set<EntityKey> verifiedRows) {
	}
}
