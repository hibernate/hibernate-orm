package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;


import jakarta.annotation.Nullable;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;

/**
 * RemoveCoordinator for audited collections.
 * Delegates the bulk removal to the standard coordinator, then writes
 * DEL audit rows to the collection's audit table for each entry that
 * was in the collection.
 */
public class RemoveCoordinatorAudit implements RemoveCoordinator {
	private final RemoveCoordinator standardCoordinator;
	private final CollectionMutationTarget mutationTarget;
	private final SessionFactoryImplementor sessionFactory;
	@Nullable
	private final boolean[] indexColumnIsSettable;
	private final boolean[] elementColumnIsSettable;

	@Nullable
	private CollectionAuditSupport auditHelper;

	public RemoveCoordinatorAudit(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull RemoveCoordinator standardCoordinator,
			@Nullable boolean[] indexColumnIsSettable,
			@Nonnull boolean[] elementColumnIsSettable,
			@Nonnull SessionFactoryImplementor sessionFactory) {
		this.mutationTarget = mutationTarget;
		this.standardCoordinator = standardCoordinator;
		this.sessionFactory = sessionFactory;
		this.indexColumnIsSettable = indexColumnIsSettable;
		this.elementColumnIsSettable = elementColumnIsSettable;
	}

	@Nonnull
	@Override
	public CollectionMutationTarget getMutationTarget() {
		return mutationTarget;
	}

	@Override
	public @Nullable String getSqlString() {
		return standardCoordinator.getSqlString();
	}

	@Override
	public void deleteAllRows(@Nonnull Object key, @Nonnull SharedSessionContractImplementor session) {
		final var collectionDescriptor = mutationTarget.getTargetPart().getCollectionDescriptor();

		// Get the collection from the persistence context BEFORE bulk removal
		final var collectionKey = new CollectionKey( collectionDescriptor, key );
		final var collection = session.getPersistenceContextInternal().getCollection( collectionKey );
		final boolean auditRemoval = collection != null
				&& CollectionAuditSupport.shouldAuditRemoval( collectionDescriptor, collection );
		if ( auditRemoval && !collection.wasInitialized() ) {
			collection.forceInitialization();
		}

		// Delegate to standard coordinator
		standardCoordinator.deleteAllRows( key, session );

		// A subsequent recreation replaces the removal writer while retaining the first snapshot.
		if ( auditRemoval ) {
			session.getAuditWorkQueue().enqueueCollection(
					collectionDescriptor,
					collection,
					key,
					collection.getStoredSnapshot(),
					getAuditHelper().getRemovalWriter(),
					session
			);
		}
	}

	@Nonnull
	private CollectionAuditSupport getAuditHelper() {
		if ( auditHelper == null ) {
			auditHelper = new CollectionAuditSupport(
					mutationTarget,
					sessionFactory,
					indexColumnIsSettable,
					elementColumnIsSettable,
					mutationTarget.getTargetPart().getAuditMapping()
			);
		}
		return auditHelper;
	}
}
