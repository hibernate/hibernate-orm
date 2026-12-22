package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nullable;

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
 * OneToMany insert coordinator if the element is a {@link org.hibernate.persister.entity.UnionSubclassEntityPersister}.
 */
public class InsertRowsCoordinatorTablePerSubclass implements InsertRowsCoordinator {
	private final OneToManyPersister mutationTarget;
	private final RowMutationOperations rowMutationOperations;

	private final Map<EntityPersister, SubclassEntry> subclassEntries = new ConcurrentHashMap<>();
	private final MutationExecutorService mutationExecutorService;

	public InsertRowsCoordinatorTablePerSubclass(
			@Nonnull OneToManyPersister mutationTarget,
			@Nonnull RowMutationOperations rowMutationOperations,
			@Nonnull ServiceRegistry serviceRegistry) {
		this.mutationTarget = mutationTarget;
		this.rowMutationOperations = rowMutationOperations;
		mutationExecutorService = serviceRegistry.getService( MutationExecutorService.class );
	}

	@Nonnull
	@Override
	public String toString() {
		return "InsertRowsCoordinator(" + mutationTarget.getRolePath() + ")";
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
		if ( COLLECTION_MUTATION_LOGGER.isTraceEnabled() ) {
			COLLECTION_MUTATION_LOGGER.insertingCollectionRows( mutationTarget.getRolePath(), id );
		}

		final var pluralAttribute = mutationTarget.getTargetPart();
		final var collectionDescriptor = pluralAttribute.getCollectionDescriptor();

		final var entries = collection.entries( collectionDescriptor );
		collection.preInsert( collectionDescriptor );
		if ( !entries.hasNext() ) {
			COLLECTION_MUTATION_LOGGER.noCollectionRowsToInsert( mutationTarget.getRolePath(), id );
			return;
		}
		final Map<EntityPersister, MutationExecutor> executors = new HashMap<>();
		try {
			int entryCount = 0;
			while ( entries.hasNext() ) {
				final Object entry = entries.next();

				if ( entryChecker == null || entryChecker.include( entry, entryCount, collection, pluralAttribute ) ) {
					final var mutationExecutor = executors.computeIfAbsent(
							mutationTarget.getConcreteElementPersister( collection.getElement( entry ), session ),
							elementPersister -> createExecutor( elementPersister, session )
					);
					// if the entry is included, perform the "insert"
					castNonNull( rowMutationOperations.getInsertRowValues() ).applyValues(
							collection,
							id,
							entry,
							entryCount,
							session,
							mutationExecutor.getJdbcValueBindings()
					);
					mutationExecutor.execute( entry, null, null, null, session );
				}

				entryCount++;
			}

			COLLECTION_MUTATION_LOGGER.collectionInsertEntriesExamined( entryCount, mutationTarget.getRolePath() );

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
				new BasicBatchKey( mutationTarget.getRolePath() + "#INSERT#" + elementPersister.getSubclassId() );
		return new SubclassEntry(
				() -> basicBatchKey,
				createOperationGroup( elementPersister )
		);
	}

	@Nonnull
	private MutationOperationGroup createOperationGroup(@Nonnull EntityPersister elementPersister) {
		assert mutationTarget.getTargetPart() != null
			&& mutationTarget.getTargetPart().getKeyDescriptor() != null;

		final var collectionTableMapping = mutationTarget.getCollectionTableMapping();
		final var operation = rowMutationOperations.getInsertRowOperation(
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
		return singleOperation( MutationType.INSERT, mutationTarget, operation );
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
