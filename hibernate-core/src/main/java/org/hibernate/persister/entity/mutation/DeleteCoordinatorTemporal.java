package org.hibernate.persister.entity.mutation;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.jdbc.batch.internal.BasicBatchKey;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.MutationExecutor;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.MutationType;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.TemporalMutationHelper.isRevisionFromCurrentTransaction;

/**
 * Delete coordinator for
 * {@link org.hibernate.temporal.TemporalTableStrategy#SINGLE_TABLE}
 * temporal strategy.
 *
 * @author Gavin King
 */
@org.hibernate.Internal
public class DeleteCoordinatorTemporal extends AbstractDeleteCoordinator {
	private final TemporalMapping temporalMapping;
	private final DeleteCoordinator currentRevisionDelete;

	public DeleteCoordinatorTemporal(@Nonnull EntityPersister entityPersister, @Nonnull SessionFactoryImplementor factory) {
		super( entityPersister, factory );
		this.temporalMapping = castNonNull( entityPersister.getTemporalMapping() );
		// the row locator restricts the delete to the row whose period of validity has not ended
		this.currentRevisionDelete = new DeleteCoordinatorStandard( entityPersister, factory ) {
			private final BasicBatchKey deleteKey = new BasicBatchKey( entityPersister.getEntityName() + "#TEMPORAL_DELETE" );

			@Override
			public BasicBatchKey getBatchKey() {
				return deleteKey;
			}
		};
	}

	@Override
	public void delete(
			@Nullable Object entity,
			@Nonnull Object id,
			@Nullable Object version,
			@Nonnull SharedSessionContractImplementor session) {
		if ( isRevisionFromCurrentTransaction( entityPersister(), id, session ) ) {
			currentRevisionDelete.delete( entity, id, version, session );
		}
		else {
			super.delete( entity, id, version, session );
		}
	}

	@Override
	protected void applyStaticDeleteTableDetails(
			@Nonnull Object id,
			@Nullable Object rowId,
			@Nonnull RowLocation rowLocation,
			@Nullable Object version,
			boolean applyVersion,
			@Nonnull MutationExecutor mutationExecutor,
			@Nonnull SharedSessionContractImplementor session) {
		super.applyStaticDeleteTableDetails( id, rowId, rowLocation, version, applyVersion, mutationExecutor, session );
		bindTemporalEndingValue( session, mutationExecutor.getJdbcValueBindings() );
	}

	@Override
	protected void applyDynamicDeleteTableDetails(
			@Nonnull Object id,
			@Nullable Object rowId,
			@Nullable Object[] loadedState,
			@Nonnull RowLocation rowLocation,
			@Nullable Object version,
			@Nonnull MutationExecutor mutationExecutor,
			@Nonnull MutationOperationGroup operationGroup,
			@Nonnull SharedSessionContractImplementor session) {
		super.applyDynamicDeleteTableDetails(
				id, rowId, loadedState, rowLocation, version, mutationExecutor, operationGroup, session );
		bindTemporalEndingValue( session, mutationExecutor.getJdbcValueBindings() );
	}

	private void bindTemporalEndingValue(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull JdbcValueBindings jdbcValueBindings) {
		TemporalMutationHelper.bindChangeset(
				entityPersister(),
				temporalMapping.getEndingColumnMapping(),
				jdbcValueBindings,
				session
		);
	}

	@Nonnull
	@Override
	protected MutationOperationGroup generateOperationGroup(
			@Nullable Object rowId,
			@Nullable Object[] loadedState,
			@Nullable RowLocation rowLocation,
			boolean applyVersion,
			@Nullable SharedSessionContractImplementor session) {
		final var group = TemporalMutationHelper.createRevisionEndGroup(
				entityPersister(),
				MutationType.DELETE,
				rowId,
				rowLocation
		);
		if ( applyVersion ) {
			applyOptimisticLocking(
					entityPersister().optimisticLockStyle(),
					group::findTableDetailsBuilder,
					loadedState,
					session
			);
		}
		return createOperationGroup( null, group.buildMutationGroup() );
	}
}
