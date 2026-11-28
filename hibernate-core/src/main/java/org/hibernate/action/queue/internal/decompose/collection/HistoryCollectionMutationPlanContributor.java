package org.hibernate.action.queue.internal.decompose.collection;

import java.util.function.Consumer;

import org.hibernate.action.queue.spi.MutationKind;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.plan.FlushOperation;

import static org.hibernate.action.queue.internal.decompose.collection.CollectionOrdinalSupport.Slot;
import static org.hibernate.action.queue.internal.decompose.collection.CollectionOrdinalSupport.calculateOrdinal;
import static org.hibernate.action.queue.internal.decompose.collection.DecompositionSupport.createNoOpCallbackCarrier;

/// Collection mutation contributor for temporal history-table state management.
///
/// A flush writes only the collection table. Each change to its rows is recorded
/// in the [org.hibernate.temporal.spi.HistoryWorkQueue] once the statement which
/// makes the change has been executed, and the work queue reconciles the history
/// table with the collection table before the transaction completes.
///
/// @author Steve Ebersole
public class HistoryCollectionMutationPlanContributor implements CollectionMutationPlanContributor {

	@Override
	public void contributeCollectionChange(CollectionChangeContext context, Consumer<FlushOperation> operations) {
		final var writer = context.persister().getHistoryWriter();
		if ( writer != null && writesRows( context ) ) {
			final Object key = context.key();
			operations.accept( createNoOpCallbackCarrier(
					context.tableDescriptor(),
					context.ordinalBase() * 1_000 + 900,
					session -> session.getHistoryWorkQueue().collectionRowsInserted( writer, key, session )
			) );
		}
	}

	/// Whether any planned operation inserts or rewrites a row.
	private static boolean writesRows(CollectionChangeContext context) {
		for ( var operation : context.plannedOperations() ) {
			final var kind = operation.getKind();
			if ( kind != MutationKind.DELETE && kind != MutationKind.NO_OP ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public void contributeAdditionalInsert(RowInsertContext context, Consumer<FlushOperation> operations) {
		final var writer = context.persister().getHistoryWriter();
		// a row with an identity is found by comparing the tables
		if ( writer != null && !writer.hasRowIdentity() ) {
			final var collection = context.collection();
			final Object key = context.key();
			final Object entry = context.rowValue();
			final int position = context.rowPosition();
			operations.accept( createNoOpCallbackCarrier(
					context.tableDescriptor(),
					calculateOrdinal( context.ordinalBase(), Slot.INSERT ) + 500,
					session -> session.getHistoryWorkQueue()
							.collectionRowInserted( writer, collection, key, entry, position, session )
			) );
		}
	}

	@Override
	public void contributeAdditionalDelete(RowDeleteContext context, Consumer<FlushOperation> operations) {
		final var writer = context.persister().getHistoryWriter();
		if ( writer != null ) {
			final Object key = context.key();
			final Object rowIdentity = CollectionMutationPlanSupport.rowIdentity( context.persister(), context.rowValue() );
			operations.accept( createNoOpCallbackCarrier(
					context.tableDescriptor(),
					calculateOrdinal( context.ordinalBase(), Slot.DELETE ) + 400,
					session -> session.getHistoryWorkQueue().collectionRowRemoved( writer, key, rowIdentity, session )
			) );
		}
	}

	/// A row which is rewritten is a new revision of the row.
	@Override
	public void contributeAdditionalUpdate(RowUpdateContext context, Consumer<FlushOperation> operations) {
		final var writer = context.persister().getHistoryWriter();
		if ( writer != null ) {
			final Object key = context.key();
			final Object rowIdentity = CollectionMutationPlanSupport.rowIdentity( context.persister(), context.oldRowValue() );
			operations.accept( createNoOpCallbackCarrier(
					context.tableDescriptor(),
					calculateOrdinal( context.ordinalBase(), Slot.DELETE ) + 400,
					session -> session.getHistoryWorkQueue().collectionRowRemoved( writer, key, rowIdentity, session )
			) );
		}
	}

	@Override
	public void contributeAdditionalRemove(RemoveContext context, Consumer<FlushOperation> operations) {
		final var writer = context.persister().getHistoryWriter();
		if ( writer != null ) {
			final Object key = context.key();
			operations.accept( createNoOpCallbackCarrier(
					context.tableDescriptor(),
					calculateOrdinal( context.ordinalBase(), Slot.DELETE ) + 400,
					session -> session.getHistoryWorkQueue().collectionRemoved( writer, key, session )
			) );
		}
	}
}
