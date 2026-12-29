package org.hibernate.action.queue.internal.decompose.collection;

import jakarta.annotation.Nonnull;

import org.hibernate.action.queue.spi.decompose.collection.CollectionJdbcOperations;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.OneToManyPersister;

import java.util.function.Consumer;

/// Standard one-to-many decomposer for single-table and simple joined inheritance
/// @author Steve Ebersole
public class StandardOneToManyDecomposer extends AbstractOneToManyDecomposer {
	private final CollectionJdbcOperations jdbcOperations;

	public StandardOneToManyDecomposer(
			OneToManyPersister persister,
			SessionFactoryImplementor factory,
			CollectionMutationPlanContributor mutationPlanContributor) {
		super( persister, factory, mutationPlanContributor );
		this.jdbcOperations = buildJdbcOperations( persister.getCollectionTableDescriptor() );
	}

	@Override
	protected CollectionJdbcOperations selectJdbcOperations(Object entry, SharedSessionContractImplementor session) {
		return jdbcOperations;
	}

	@Override
	protected void planRemoveAll(
			@Nonnull Object key,
			int ordinalBase,
			@Nonnull Consumer<FlushOperation> operationConsumer
	) {
		planRemoveAll( jdbcOperations, key, ordinalBase, operationConsumer );
	}
}
