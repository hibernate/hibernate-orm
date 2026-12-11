package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;

import java.util.function.UnaryOperator;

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
	private final UnaryOperator<Object> indexIncrementer;

	@Nullable
	private CollectionAuditSupport auditHelper;

	public RemoveCoordinatorAudit(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull RemoveCoordinator standardCoordinator,
			@Nullable boolean[] indexColumnIsSettable,
			@Nonnull boolean[] elementColumnIsSettable,
			@Nonnull UnaryOperator<Object> indexIncrementer,
			@Nonnull SessionFactoryImplementor sessionFactory) {
		this.mutationTarget = mutationTarget;
		this.standardCoordinator = standardCoordinator;
		this.sessionFactory = sessionFactory;
		this.indexColumnIsSettable = indexColumnIsSettable;
		this.elementColumnIsSettable = elementColumnIsSettable;
		this.indexIncrementer = indexIncrementer;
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
		if ( collection != null && !collection.wasInitialized() ) {
			collection.forceInitialization();
		}

		// Delegate to standard coordinator
		standardCoordinator.deleteAllRows( key, session );

		// A subsequent recreation replaces the removal writer while retaining the first snapshot.
		if ( collection != null ) {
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
					indexIncrementer,
					mutationTarget.getTargetPart().getAuditMapping()
			);
		}
		return auditHelper;
	}
}
