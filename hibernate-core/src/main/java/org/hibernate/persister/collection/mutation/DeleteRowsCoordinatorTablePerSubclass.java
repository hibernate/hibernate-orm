package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.jdbc.batch.internal.BasicBatchKey;
import org.hibernate.engine.jdbc.mutation.MutationExecutor;
import org.hibernate.engine.jdbc.mutation.spi.BatchKeyAccess;
import org.hibernate.engine.jdbc.mutation.spi.MutationExecutorService;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.OneToManyPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.MutationType;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.sql.model.internal.MutationOperationGroupFactory.singleOperation;
import static org.hibernate.persister.collection.mutation.CollectionMutationLogging.COLLECTION_MUTATION_LOGGER;

/**
 * OneToMany delete coordinator if the element is a {@link org.hibernate.persister.entity.UnionSubclassEntityPersister}.
 */
public class DeleteRowsCoordinatorTablePerSubclass implements DeleteRowsCoordinator {
	private final OneToManyPersister mutationTarget;
	private final RowMutationOperations rowMutationOperations;
	private final boolean deleteByIndex;

	private final Map<EntityPersister, SubclassEntry> subclassEntries = new ConcurrentHashMap<>();
	private final MutationExecutorService mutationExecutorService;

	public DeleteRowsCoordinatorTablePerSubclass(
			@Nonnull OneToManyPersister mutationTarget,
			@Nonnull RowMutationOperations rowMutationOperations,
			boolean deleteByIndex,
			@Nonnull ServiceRegistry serviceRegistry) {
		this.mutationTarget = mutationTarget;
		this.rowMutationOperations = rowMutationOperations;
		this.deleteByIndex = deleteByIndex;
		mutationExecutorService = serviceRegistry.getService( MutationExecutorService.class );
	}

	@Nonnull
	@Override
	public CollectionMutationTarget getMutationTarget() {
		return mutationTarget;
	}

	@Override
	public void deleteRows(@Nonnull PersistentCollection<?> collection, @Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
		if ( COLLECTION_MUTATION_LOGGER.isTraceEnabled() ) {
			COLLECTION_MUTATION_LOGGER.deletingRemovedCollectionRows( mutationTarget.getRolePath(), key );
		}

		final var pluralAttribute = mutationTarget.getTargetPart();
		final var collectionDescriptor = pluralAttribute.getCollectionDescriptor();

		final var deletes = collection.getDeletes( collectionDescriptor, !deleteByIndex );
		if ( !deletes.hasNext() ) {
			COLLECTION_MUTATION_LOGGER.noCollectionRowsToDelete();
			return;
		}
		final Map<EntityPersister, MutationExecutor> executors = new HashMap<>();
		try {
			int deletionCount = 0;

			final RowMutationOperations.Restrictions restrictions = castNonNull( rowMutationOperations.getDeleteRowRestrictions() );

			while ( deletes.hasNext() ) {
				final Object removal = deletes.next();
				final var mutationExecutor = executors.computeIfAbsent(
						mutationTarget.getConcreteElementPersister( removal, session ),
						elementPersister -> createExecutor( elementPersister, session )
				);

				restrictions.applyRestrictions(
						collection,
						key,
						removal,
						deletionCount,
						session,
						mutationExecutor.getJdbcValueBindings()
				);

				mutationExecutor.execute( removal, null, null, null, session );

				deletionCount++;
			}

			COLLECTION_MUTATION_LOGGER.collectionRowDeletionSummary( deletionCount, mutationTarget.getRolePath() );
		}
		finally {
			executors.values().forEach( MutationExecutor::release );
		}
	}

	@Nonnull
	private MutationExecutor createExecutor(
			@Nonnull EntityPersister elementPersister,
			@Nonnull SharedSessionContractImplementor session) {
		final var subclassEntry = subclassEntries.computeIfAbsent( elementPersister, this::createSubclassEntry );
		return mutationExecutorService.createExecutor(
				subclassEntry.batchKeySupplier,
				subclassEntry.operationGroup,
				session
		);
	}

	@Nonnull
	private SubclassEntry createSubclassEntry(@Nonnull EntityPersister elementPersister) {
		final var basicBatchKey =
				new BasicBatchKey( mutationTarget.getRolePath() + "#DELETE#" + elementPersister.getSubclassId() );
		return new SubclassEntry(
				() -> basicBatchKey,
				createOperationGroup( elementPersister )
		);
	}

	@Nonnull
	private MutationOperationGroup createOperationGroup(@Nonnull EntityPersister elementPersister) {
		assert mutationTarget.getTargetPart() != null
			&&  mutationTarget.getTargetPart().getKeyDescriptor() != null;

		final var collectionTableMapping = mutationTarget.getCollectionTableMapping();
		final var operation = rowMutationOperations.getDeleteRowOperation(
				new CollectionTableMapping(
						elementPersister.getMappedTableDetails().getTableName(),
						collectionTableMapping.getSpaces(),
						collectionTableMapping.isJoinTable(),
						collectionTableMapping.isInverse(),
						collectionTableMapping.getInsertDetails(),
						collectionTableMapping.getUpdateDetails(),
						collectionTableMapping.isCascadeDeleteEnabled(),
						collectionTableMapping.getDeleteDetails(),
						collectionTableMapping.getDeleteRowDetails()
				)
		);
		return singleOperation( MutationType.DELETE, mutationTarget, operation );
	}

	private static class SubclassEntry {

		private final BatchKeyAccess batchKeySupplier;

		private final MutationOperationGroup operationGroup;

		public SubclassEntry(@Nonnull BatchKeyAccess batchKeySupplier, @Nonnull MutationOperationGroup operationGroup) {
			this.batchKeySupplier = batchKeySupplier;
			this.operationGroup = operationGroup;
		}
	}
}
