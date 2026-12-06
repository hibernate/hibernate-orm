package org.hibernate.engine.jdbc.mutation.internal;

import java.util.Map;

import org.hibernate.engine.jdbc.batch.spi.BatchKey;
import org.hibernate.engine.jdbc.mutation.MutationExecutor;
import org.hibernate.engine.jdbc.mutation.spi.BatchKeyAccess;
import org.hibernate.engine.jdbc.mutation.spi.JdbcValueBindingsFactory;
import org.hibernate.engine.jdbc.mutation.spi.JdbcValueBindingsImplementor;
import org.hibernate.engine.jdbc.mutation.spi.JdbcValueDescriptorAccess;
import org.hibernate.engine.jdbc.mutation.spi.MutationExecutorService;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.jdbc.PreparableMutationOperation;
import org.hibernate.sql.spi.mutation.SelfExecutingUpdateOperation;

/**
 * Standard {@link MutationExecutorService} implementation
 *
 * @see MutationExecutorServiceInitiator
 *
 * @author Steve Ebersole
 */
public class StandardMutationExecutorService implements MutationExecutorService {
	private final Integer explicitBatchSize;

	public StandardMutationExecutorService(Map<String, Object> configurationValues) {
		// Resolve the default from the session factory, including dialect defaults.
		explicitBatchSize = null;
	}

	public StandardMutationExecutorService(int globalBatchSize) {
		explicitBatchSize = globalBatchSize;
	}

	@Override
	public MutationExecutor createExecutor(
			BatchKeyAccess batchKeySupplier,
			MutationOperationGroup operationGroup,
			JdbcValueBindingsFactory bindingsFactory,
			SharedSessionContractImplementor session) {
		// decide whether to use batching - any number > one means to batch
		final var batchSizeToUse = explicitBatchSize != null && session.getJdbcBatchSize() == null
				? explicitBatchSize
				: session.getConfiguredJdbcBatchSize();

		if ( operationGroup.getNumberOfOperations() == 1 ) {
			final MutationOperation singleOperation = operationGroup.getSingleOperation();
			if ( singleOperation instanceof SelfExecutingUpdateOperation selfExecutingUpdateOperation ) {
				return new MutationExecutorSingleSelfExecuting( selfExecutingUpdateOperation, session );
			}

			final PreparableMutationOperation jdbcOperation = (PreparableMutationOperation) singleOperation;
			final BatchKey batchKey = batchKeySupplier.getBatchKey();
			if ( jdbcOperation.canBeBatched( batchKey, batchSizeToUse ) ) {
				return new MutationExecutorSingleBatched( jdbcOperation, batchKey, batchSizeToUse, session );
			}

			return new MutationExecutorSingleNonBatched(
					jdbcOperation,
					operationGroup.asEntityMutationOperationGroup() != null ?
							operationGroup.asEntityMutationOperationGroup().getMutationDelegate() :
							null,
					session
			);
		}

		return new MutationExecutorStandard( operationGroup, batchKeySupplier, batchSizeToUse, session );
	}

	@Override
	public MutationExecutor createExecutor(
			BatchKeyAccess batchKeySupplier,
			MutationOperationGroup operationGroup,
			SharedSessionContractImplementor session) {
		return createExecutor(
				batchKeySupplier,
				operationGroup,
				StandardMutationExecutorService::jdbcValueBindingsFactory,
				session
		);
	}

	private static JdbcValueBindingsImplementor jdbcValueBindingsFactory(
			MutationOperation mutationOperation,
			JdbcValueDescriptorAccess jdbcValueDescriptorAccess,
			SharedSessionContractImplementor session) {
		return new JdbcValueBindingsImpl(
				mutationOperation.getMutationType(),
				mutationOperation.getMutationTarget(),
				jdbcValueDescriptorAccess,
				session
		);
	}
}
