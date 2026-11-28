package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/**
 * {@link RemoveCoordinator} implementation for temporal collection tables
 * in the {@link org.hibernate.temporal.TemporalTableStrategy#HISTORY_TABLE}
 * temporal table mapping strategy. Deletes the rows of the collection table,
 * and records the removal of the collection in the
 * {@link org.hibernate.temporal.spi.HistoryWorkQueue}.
 *
 * @author Gavin King
 */
public class RemoveCoordinatorHistory implements RemoveCoordinator {
	private final CollectionMutationTarget mutationTarget;
	private final RemoveCoordinator currentRemoveCoordinator;

	public RemoveCoordinatorHistory(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull RemoveCoordinator currentRemoveCoordinator) {
		this.mutationTarget = mutationTarget;
		this.currentRemoveCoordinator = currentRemoveCoordinator;
	}

	@Nonnull
	@Override
	public CollectionMutationTarget getMutationTarget() {
		return mutationTarget;
	}

	@Override
	public @Nullable String getSqlString() {
		return currentRemoveCoordinator.getSqlString();
	}

	@Override
	public void deleteAllRows(@Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
		currentRemoveCoordinator.deleteAllRows( key, session );

		final var writer = castNonNull( mutationTarget.getTargetPart().getCollectionDescriptor().getHistoryWriter() );
		final var queue = session.getHistoryWorkQueue();
		queue.collectionRemoved( writer, key, session );
		queue.currentRowsWritten( session );
	}
}
