package org.hibernate.query.sqm.mutation.internal.temptable;

import jakarta.annotation.Nonnull;

import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.state.spi.MutationLog;

/// Optional optimization for the table strategy. The log itself may serve
/// as the table of matching identifiers, avoiding a separate copy.
public interface TableMutationLog extends MutationLog {
	@Nonnull
	TemporaryTable getTable();

	@Nonnull
	TemporaryTableStrategy getTableStrategy();

	@Nonnull
	String getStatementUid(@Nonnull SharedSessionContractImplementor session);
}
