package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.ArrayList;

import jakarta.annotation.Nullable;

import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper;
import org.hibernate.dialect.temptable.internal.TemporaryTableHelper.TemporaryTableCreationWork;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.query.sqm.mutation.spi.AfterUseAction;
import org.hibernate.query.sqm.mutation.spi.BeforeUseAction;
import org.hibernate.sql.exec.spi.ExecutionContext;

/// Lifecycle of the staging table for a single update or delete. A log used
/// directly as the id table owns its lifetime across statements.
record IdTableUse(TemporaryTableStrategy strategy, BeforeUseAction beforeUse, AfterUseAction afterUse) {
	static IdTableUse forMutation(
			TemporaryTableStrategy strategy,
			boolean forceDrop,
			@Nullable MutationLogPlan logPlan
	) {
		if ( logPlan != null && logPlan.writesDirectly() ) {
			return new IdTableUse( strategy, BeforeUseAction.NONE, AfterUseAction.NONE );
		}
		return new IdTableUse(
				strategy,
				strategy.getTemporaryTableBeforeUseAction(),
				forceDrop ? AfterUseAction.DROP : strategy.getTemporaryTableAfterUseAction()
		);
	}

	void prepare(TemporaryTable table, EntityMappingType target, ExecutionContext context) {
		final var session = context.getSession();
		final var services = session.getJdbcServices();
		final var dialect = services.getDialect();
		final var locking = dialect.getLockingSupport()
				.getMutationTableLocking( services.getJdbcEnvironment().getTransactionConcurrency() );
		if ( locking != null ) {
			final var tables = new ArrayList<String>();
			target.visitConstraintOrderedTables( (name, keys) -> tables.add( name ) );
			final var declaration = beforeUse == BeforeUseAction.CREATE
					? dialect.getTemporaryTableExporter().getSqlCreateCommand( table )
					: null;
			final var command = locking.render( tables, declaration );
			// A failed lock must never be treated as an already existing table.
			session.doWork( connection -> TemporaryTableHelper.executePreparationCommand( connection, command, services ) );
		}
		else if ( beforeUse == BeforeUseAction.CREATE ) {
			session.doReturningWork( new TemporaryTableCreationWork( table, session.getFactory() ) );
		}
	}
}
