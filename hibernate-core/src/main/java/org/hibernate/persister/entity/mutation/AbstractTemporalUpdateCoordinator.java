package org.hibernate.persister.entity.mutation;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;


import org.hibernate.Internal;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.OperationResultChecker;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.TableMapping;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.sql.spi.mutation.MutationType;
import org.hibernate.sql.ast.spi.model.builder.TableUpdateBuilderStandard;
import org.hibernate.sql.model.internal.MutationGroupSingle;

import static org.hibernate.persister.entity.mutation.TemporalMutationHelper.applyTemporalEnding;
import static org.hibernate.sql.model.internal.MutationOperationGroupFactory.singleOperation;

/**
 * @author Gavin King
 */
@Internal
abstract class AbstractTemporalUpdateCoordinator extends AbstractMutationCoordinator implements UpdateCoordinator {
	AbstractTemporalUpdateCoordinator(@Nonnull EntityPersister entityPersister, @Nonnull SessionFactoryImplementor factory) {
		super( entityPersister, factory );
	}

	@Nonnull
	MutationOperationGroup buildEndingUpdateGroup(@Nonnull EntityTableMapping tableMapping, @Nonnull TemporalMapping temporalMapping) {
		return buildEndingUpdateGroup( tableMapping, temporalMapping, null );
	}

	/**
	 * @param rowLocation the location of the row, or {@code null} for
	 *                    a parameter for each of its key columns
	 */
	@Nonnull
	private MutationOperationGroup buildEndingUpdateGroup(
			@Nonnull EntityTableMapping tableMapping,
			@Nonnull TemporalMapping temporalMapping,
			@Nullable RowLocation rowLocation) {
		final var tableUpdateBuilder =
				new TableUpdateBuilderStandard<>( entityPersister(), tableMapping, factory() );

		applyKeyRestriction( null, entityPersister(), tableUpdateBuilder, tableMapping );
		applyTemporalEnding( tableUpdateBuilder, temporalMapping );
		applyOptimisticLocking( tableUpdateBuilder );
		// the row locator restricts the update to the row whose period of validity has not ended
		entityPersister().getRowLocator().applyRestrictions(
				tableMapping.getTableName(),
				tableUpdateBuilder,
				rowLocation,
				TableMapping::getUpdateDetails
		);

		return createMutationOperationGroup( tableUpdateBuilder );
	}

	@Nonnull
	MutationOperationGroup createMutationOperationGroup(@Nonnull TableUpdateBuilderStandard<MutationOperation> tableUpdateBuilder) {
		final var tableMutation = tableUpdateBuilder.buildMutation();
		return singleOperation(
				new MutationGroupSingle( MutationType.UPDATE, entityPersister(), tableMutation ),
				tableMutation.createMutationOperation( null, factory() )
		);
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
				? buildEndingUpdateGroup(
						(EntityTableMapping) staticEndUpdateGroup.getSingleOperation().getTableDetails(),
						temporalMapping, rowLocation )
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
					endUpdateGroup.getSingleOperation(),
					session
			);

			if ( TemporalMutationHelper.isUsingParameters( session ) ) {
				jdbcValueBindings.bindValue(
						session.getCurrentChangesetIdentifier(),
						temporalTableName,
						temporalMapping.getEndingColumnMapping().getSelectionExpression(),
						ParameterUsage.SET
				);
			}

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
