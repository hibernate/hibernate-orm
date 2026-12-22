package org.hibernate.persister.state.spi;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;

/// Records affected keys for reconciliation at transaction completion.
/// One log per hierarchy. Compiled statements may be shared across sessions.
@Incubating(since = "8.1")
public non-sealed interface MutationLog extends EntityMutationQuerySupport {
	enum Change {
		CREATE, UPDATE, DELETE,
		/// Refresh the current history row without opening a new revision.
		REFRESH,
		/// No state maintenance is needed for this assignment.
		NONE
	}

	/// Classify an update before choosing an execution plan.
	@Nonnull
	Change updateKind(@Nonnull EntityPersister target, @Nonnull int[] assignedAttributes);

	/// Build an insert from a fresh query projecting physical identifier columns
	/// in mapping order, recording the kind of change alongside each key.
	/// Takes ownership of the query. The caller may add CTEs to the returned
	/// statement. Each input row must produce exactly one log row.
	@Nonnull
	InsertSelectStatement append(@Nonnull QuerySpec keys, @Nonnull Change change);

	/// Allocate the statement identifier and ensure the log exists.
	void beginStatement(@Nonnull SharedSessionContractImplementor session);

	/// Register one successful nonempty mutation with the work queue.
	void recordChange(@Nonnull Change change, @Nonnull SharedSessionContractImplementor session);
}
