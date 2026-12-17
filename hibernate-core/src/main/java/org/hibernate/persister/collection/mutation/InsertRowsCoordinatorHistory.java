package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/**
 * {@link InsertRowsCoordinator} implementation for temporal collection tables
 * in the {@link org.hibernate.temporal.TemporalTableStrategy#HISTORY_TABLE}
 * temporal table mapping strategy. Inserts the rows of the collection table,
 * and records the collection in the
 * {@link org.hibernate.temporal.spi.HistoryWorkQueue}.
 *
 * @author Gavin King
 */
public class InsertRowsCoordinatorHistory implements InsertRowsCoordinator {
	private final CollectionMutationTarget mutationTarget;
	private final InsertRowsCoordinator currentInsertCoordinator;

	public InsertRowsCoordinatorHistory(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull InsertRowsCoordinator currentInsertCoordinator) {
		this.mutationTarget = mutationTarget;
		this.currentInsertCoordinator = currentInsertCoordinator;
	}

	@Nonnull
	@Override
	public CollectionMutationTarget getMutationTarget() {
		return mutationTarget;
	}

	@Override
	public void insertRows(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id,
			@Nullable EntryFilter entryChecker,
			@Nonnull SharedSessionContractImplementor session) {
		currentInsertCoordinator.insertRows( collection, id, entryChecker, session );

		final var pluralAttribute = mutationTarget.getTargetPart();
		final var collectionDescriptor = pluralAttribute.getCollectionDescriptor();
		final var writer = castNonNull( collectionDescriptor.getHistoryWriter() );
		final var queue = session.getHistoryWorkQueue();
		final var entries = collection.entries( collectionDescriptor );
		int position = 0;
		while ( entries.hasNext() ) {
			final Object entry = entries.next();
			if ( entryChecker == null || entryChecker.include( entry, position, collection, pluralAttribute ) ) {
				if ( writer.hasRowIdentity() ) {
					// the inserted rows are found by comparing the tables
					queue.collectionRowsInserted( writer, id, session );
					break;
				}
				else {
					queue.collectionRowInserted( writer, collection, id, entry, position, session );
				}
			}
			position++;
		}
		queue.currentRowsWritten( session );
	}
}
