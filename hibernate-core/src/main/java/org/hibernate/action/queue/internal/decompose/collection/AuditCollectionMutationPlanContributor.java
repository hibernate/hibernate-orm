package org.hibernate.action.queue.internal.decompose.collection;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;

import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.collection.spi.CollectionMutationInterpretation;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.collection.spi.PhysicalCollectionMutation;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.collection.mutation.CollectionAuditSupport;

/// Graph mutation plan contributor for audited basic collection mutations.
///
/// @author Steve Ebersole
public class AuditCollectionMutationPlanContributor implements CollectionMutationPlanContributor {
	private final CollectionPersister persister;
	private final CollectionAuditSupport auditSupport;

	public AuditCollectionMutationPlanContributor(
			CollectionPersister persister,
			SessionFactoryImplementor sessionFactory) {
		this.persister = persister;
		this.auditSupport = new CollectionAuditSupport( persister, sessionFactory );
	}

	@Override
	public boolean requiresUpdateWithoutSql(
			@Nonnull PersistentCollection<?> collection,
			@Nullable CollectionMutationInterpretation interpretation
	) {
		// With a non-nullable foreign key, the entity actions may delete orphans
		// without any collection SQL.
		if ( !persister.hasOrphanDelete() || !collection.wasInitialized() ) {
			return false;
		}
		// Reuse the removals already identified during flush, especially for bags.
		if ( interpretation != null
				&& interpretation.physicalMutation() instanceof PhysicalCollectionMutation.RowChanges rows ) {
			return !rows.changes().removals().isEmpty();
		}
		return collection.hasDeletes( persister );
	}

	@Override
	public void contributeCollectionChange(
			CollectionChangeContext context,
			Consumer<FlushOperation> operationConsumer) {
		operationConsumer.accept( DecompositionSupport.createNoOpCallbackCarrier(
				context.tableDescriptor(),
				context.ordinalBase() * 1_000 + 900,
				session -> session.getAuditWorkQueue().enqueueCollection(
						persister,
						context.collection(),
						context.key(),
						CollectionAuditSupport.resolveSnapshot( persister, context.collection(), context.key(), session ),
						auditSupport.getChangeWriter(),
						session
				)
		) );
	}

	@Override
	public boolean requiresRemoveWithoutSql() {
		// Deleting the owner or its children can end collection membership.
		return true;
	}

	@Override
	public void contributeAdditionalRemove(RemoveContext context, Consumer<FlushOperation> operations) {
		final var collection = context.collection();
		if ( collection != null && CollectionAuditSupport.shouldAuditRemoval( persister, collection ) ) {
			// Capture the snapshot while the current collection rows still exist.
			collection.forceInitialization();
			final var snapshot = collection.getStoredSnapshot();
			operations.accept( DecompositionSupport.createNoOpCallbackCarrier(
					context.tableDescriptor(), context.ordinalBase() * 1_000 + 900,
					session -> session.getAuditWorkQueue().enqueueCollection(
							persister, collection, context.key(), snapshot, auditSupport.getRemovalWriter(), session )
			) );
		}
	}
}
