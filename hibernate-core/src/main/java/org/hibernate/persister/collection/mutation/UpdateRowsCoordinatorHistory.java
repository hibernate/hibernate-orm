package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/**
 * {@link UpdateRowsCoordinator} implementation for temporal collection tables
 * in the {@link org.hibernate.temporal.TemporalTableStrategy#HISTORY_TABLE}
 * temporal table mapping strategy. Updates the rows of the collection table,
 * and records each updated row in the
 * {@link org.hibernate.temporal.spi.HistoryWorkQueue}, since a row which is
 * rewritten is a new revision of the row.
 *
 * @author Gavin King
 */
public class UpdateRowsCoordinatorHistory implements UpdateRowsCoordinator {
	private final CollectionMutationTarget mutationTarget;
	private final UpdateRowsCoordinator currentUpdateCoordinator;

	public UpdateRowsCoordinatorHistory(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull UpdateRowsCoordinator currentUpdateCoordinator) {
		this.mutationTarget = mutationTarget;
		this.currentUpdateCoordinator = currentUpdateCoordinator;
	}

	@Nonnull
	@Override
	public CollectionMutationTarget getMutationTarget() {
		return mutationTarget;
	}

	@Override
	public void updateRows(@Nonnull Object key, @Nonnull PersistentCollection<?> collection, @Nonnull SharedSessionContractImplementor session) {
		currentUpdateCoordinator.updateRows( key, collection, session );

		final var pluralAttribute = mutationTarget.getTargetPart();
		final var collectionDescriptor = pluralAttribute.getCollectionDescriptor();
		final var writer = castNonNull( collectionDescriptor.getHistoryWriter() );
		final var queue = session.getHistoryWorkQueue();
		final var entries = collection.entries( collectionDescriptor );
		int position = 0;
		boolean updated = false;
		while ( entries.hasNext() ) {
			final Object entry = entries.next();
			if ( collection.needsUpdating( entry, position, pluralAttribute ) ) {
				queue.collectionRowRemoved( writer, key, writer.getRowIdentity( collection, entry, position ), session );
				updated = true;
			}
			position++;
		}
		if ( updated ) {
			queue.collectionRowsInserted( writer, key, session );
		}
		queue.currentRowsWritten( session );
	}
}
