package org.hibernate.action.queue.internal.decompose.collection;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;

import java.util.function.Consumer;

import org.hibernate.action.queue.spi.plan.FlushOperation;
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
		this.auditSupport = new CollectionAuditSupport(
				(CollectionMutationTarget) persister,
				sessionFactory,
				persister.getIndexColumnIsSettable(),
				persister.getElementColumnIsSettable(),
				persister.getIndexIncrementer(),
				persister.getAttributeMapping().getAuditMapping()
		);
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
	public void contributeAdditionalRemove(RemoveContext context, Consumer<FlushOperation> operations) {
		final var collection = context.collection();
		if ( collection != null ) {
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
