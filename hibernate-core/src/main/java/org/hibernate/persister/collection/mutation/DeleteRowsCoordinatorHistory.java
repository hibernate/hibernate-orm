package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/**
 * {@link DeleteRowsCoordinator} implementation for temporal collection tables
 * in the {@link org.hibernate.temporal.TemporalTableStrategy#HISTORY_TABLE}
 * temporal table mapping strategy. Deletes the rows of the collection table,
 * and records each deleted row in the
 * {@link org.hibernate.temporal.spi.HistoryWorkQueue}.
 *
 * @author Gavin King
 */
public class DeleteRowsCoordinatorHistory implements DeleteRowsCoordinator {
	private final CollectionMutationTarget mutationTarget;
	private final DeleteRowsCoordinator currentDeleteCoordinator;

	public DeleteRowsCoordinatorHistory(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull DeleteRowsCoordinator currentDeleteCoordinator) {
		this.mutationTarget = mutationTarget;
		this.currentDeleteCoordinator = currentDeleteCoordinator;
	}

	@Nonnull
	@Override
	public CollectionMutationTarget getMutationTarget() {
		return mutationTarget;
	}

	@Override
	public void deleteRows(@Nonnull PersistentCollection<?> collection, @Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
		currentDeleteCoordinator.deleteRows( collection, key, session );

		final var collectionDescriptor = mutationTarget.getTargetPart().getCollectionDescriptor();
		final var writer = castNonNull( collectionDescriptor.getHistoryWriter() );
		final var queue = session.getHistoryWorkQueue();
		// a deleted row is identified just as it was when it was deleted
		final var deletes = collection.getDeletes( collectionDescriptor, !mutationTarget.hasPhysicalIndexColumn() );
		while ( deletes.hasNext() ) {
			queue.collectionRowRemoved( writer, key, deletes.next(), session );
		}
		queue.currentRowsWritten( session );
	}
}
