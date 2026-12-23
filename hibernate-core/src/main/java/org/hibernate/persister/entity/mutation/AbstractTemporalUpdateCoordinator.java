package org.hibernate.persister.entity.mutation;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.OperationResultChecker;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.MutationType;

/**
 * @author Gavin King
 */
@Internal
abstract class AbstractTemporalUpdateCoordinator extends AbstractMutationCoordinator implements UpdateCoordinator {
	AbstractTemporalUpdateCoordinator(@Nonnull EntityPersister entityPersister, @Nonnull SessionFactoryImplementor factory) {
		super( entityPersister, factory );
	}

	@Nonnull
	MutationOperationGroup buildEndingUpdateGroup(@Nullable RowLocation rowLocation) {
		final var group = TemporalMutationHelper.createRevisionEndGroup(
				entityPersister(),
				MutationType.UPDATE,
				null,
				rowLocation
		);
		applyOptimisticLocking( group.getTableDetailsBuilder( entityPersister().getIdentifierTableName() ) );
		return createOperationGroup( null, group.buildMutationGroup() );
	}

	abstract void bindVersionRestriction(@Nullable Object oldVersion, @Nonnull JdbcValueBindings jdbcValueBindings, @Nonnull String temporalTableName);

	void registerUpdatedRevision(@Nonnull Object id, @Nonnull SharedSessionContractImplementor session) {
		if ( !session.isStateless() || session.getTransactionCoordinator().isTransactionActive() ) {
			session.getPersistenceContextInternal()
					.registerUpdatedTemporalRevision( session.generateEntityKey( id, entityPersister() ) );
		}
	}

	/**
	 * @param state the state of the row which is ended, from which its location
	 *              is taken: its loaded state, or its current state if there is no
	 *              snapshot, as in a stateless session
	 */
	void performRowEndUpdate(
			@Nonnull Object entity,
			@Nonnull Object id,
			@Nullable Object rowId,
			@Nullable Object oldVersion,
			@Nullable Object[] state,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull TemporalMapping temporalMapping,
			@Nonnull MutationOperationGroup staticEndUpdateGroup,
			@Nonnull String temporalTableName,
			@Nonnull OperationResultChecker resultChecker) {
		final var persister = entityPersister();
		final var rowLocation = persister.getRowLocator().locate( state, session );
		// a null or unknown key column cannot be bound to the static statement
		final boolean dynamicRowLocation = rowLocation.needsDynamicRestriction();
		final var endUpdateGroup = dynamicRowLocation
				? buildEndingUpdateGroup( rowLocation )
				: staticEndUpdateGroup;
		final var mutationExecutor =
				mutationExecutorService.createExecutor( resolveBatchKeyAccess( dynamicRowLocation, session ),
						endUpdateGroup, session );
		try {
			final var jdbcValueBindings = mutationExecutor.getJdbcValueBindings();
			for ( int i = 0; i < endUpdateGroup.getNumberOfOperations(); i++ ) {
				breakDownKeyJdbcValues( id, rowId, session, jdbcValueBindings,
						(EntityTableMapping) endUpdateGroup.getOperation( i ).getTableDetails() );
			}

			bindVersionRestriction( oldVersion, jdbcValueBindings, temporalTableName );
			persister.getRowLocator().bindRestrictions(
					rowLocation,
					jdbcValueBindings,
					endUpdateGroup::getOperation,
					session
			);

			TemporalMutationHelper.bindChangeset(
					persister,
					temporalMapping.getEndingColumnMapping(),
					jdbcValueBindings,
					session
			);

			mutationExecutor.execute(
					entity,
					null,
					null,
					resultChecker,
					session,
					staleStateException -> staleObjectStateException( id, staleStateException )
			);
		}
		finally {
			mutationExecutor.release();
		}
	}
}
