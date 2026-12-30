package org.hibernate.persister.state.internal;

import java.util.List;
import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.mapping.Collection;
import org.hibernate.mapping.RootClass;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.internal.decompose.collection.HistoryCollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.decompose.entity.EntityMutationPlanContributor;
import org.hibernate.action.queue.internal.decompose.entity.HistoryEntityMutationPlanContributor;
import org.hibernate.metamodel.mapping.AuxiliaryMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.collection.HistoryElementMutationSupport;
import org.hibernate.persister.collection.OneToManyPersister;
import org.hibernate.persister.collection.mutation.DeleteRowsCoordinator;
import org.hibernate.persister.collection.mutation.DeleteRowsCoordinatorHistory;
import org.hibernate.persister.collection.mutation.DeleteRowsCoordinatorNoOp;
import org.hibernate.persister.collection.mutation.InsertRowsCoordinator;
import org.hibernate.persister.collection.mutation.InsertRowsCoordinatorHistory;
import org.hibernate.persister.collection.mutation.InsertRowsCoordinatorNoOp;
import org.hibernate.persister.collection.mutation.RemoveCoordinator;
import org.hibernate.persister.collection.mutation.RemoveCoordinatorHistory;
import org.hibernate.persister.collection.mutation.RemoveCoordinatorNoOp;
import org.hibernate.persister.collection.mutation.UpdateRowsCoordinator;
import org.hibernate.persister.collection.mutation.UpdateRowsCoordinatorHistory;
import org.hibernate.persister.collection.mutation.UpdateRowsCoordinatorNoOp;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.DeleteCoordinator;
import org.hibernate.persister.entity.mutation.DeleteCoordinatorHistory;
import org.hibernate.persister.entity.mutation.EntityBulkHistorySupport;
import org.hibernate.persister.entity.mutation.InsertCoordinator;
import org.hibernate.persister.entity.mutation.InsertCoordinatorHistory;
import org.hibernate.persister.entity.mutation.MergeCoordinatorHistory;
import org.hibernate.persister.entity.mutation.UpdateCoordinator;
import org.hibernate.persister.entity.mutation.UpdateCoordinatorHistory;
import org.hibernate.persister.state.spi.ElementMutationSupport;
import org.hibernate.persister.state.spi.RowRestrictionCollector;
import org.hibernate.persister.state.spi.StateManagement;
import org.hibernate.persister.state.spi.StateManagementGraphIntegration;
import org.hibernate.persister.state.spi.StateManagementLegacyIntegration;
import org.hibernate.persister.state.spi.StateManagementMutationQueryIntegration;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;

import static org.hibernate.boot.model.internal.TemporalHelper.ROW_END;
import static org.hibernate.boot.model.internal.TemporalHelper.ROW_START;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.getTableIdentifierExpression;
import static org.hibernate.sql.ast.spi.query.SqlAstTreeHelper.combinePredicates;
import static org.hibernate.persister.state.internal.AbstractStateManagement.isInsertAllowed;
import static org.hibernate.persister.state.internal.AbstractStateManagement.isUpdatePossible;
import static org.hibernate.persister.state.internal.AbstractStateManagement.resolveMutationTarget;

/**
 * State management for temporal entities and collections with
 * {@linkplain org.hibernate.annotations.Temporal.HistoryTable
 * history tables}.
 *
 * @author Gavin King
 *
 * @since 7.4
 */
public final class HistoryStateManagement implements StateManagement, StateManagementLegacyIntegration {
	public static final HistoryStateManagement INSTANCE = new HistoryStateManagement();

	private final StateManagementLegacyIntegration standardLegacyIntegration =
			StandardStateManagement.INSTANCE.getLegacyIntegration();

	private final StateManagementGraphIntegration graphIntegration = new StateManagementGraphIntegration() {
		@Nonnull
		@Override
		public EntityMutationPlanContributor createEntityMutationPlanContributor(@Nonnull EntityPersister persister) {
			return new HistoryEntityMutationPlanContributor( persister, persister.getFactory() );
		}

		@Nonnull
		@Override
		public CollectionMutationPlanContributor createCollectionMutationPlanContributor(@Nonnull CollectionPersister persister) {
			return new HistoryCollectionMutationPlanContributor();
		}
	};

	private HistoryStateManagement() {
	}

	@Nonnull
	@Override
	public StateManagementLegacyIntegration getLegacyIntegration() {
		return this;
	}

	@Nonnull
	@Override
	public ElementMutationSupport createElementMutationSupport(
			@Nonnull CollectionPersister collection,
			@Nonnull Collection bootDescriptor
	) {
		return HistoryElementMutationSupport.create( (OneToManyPersister) collection, bootDescriptor );
	}

	@Override
	public void contributeRowRestrictions(
			@Nonnull EntityPersister persister,
			@Nonnull RowRestrictionCollector restrictions) {
		// the open revision of an instance is the row of the history table whose period of validity has not ended
		final var temporal = castNonNull( persister.getTemporalMapping() );
		for ( var table : persister.getTableMappings() ) {
			if ( !temporal.getCopiedColumns( table.getTableName() ).isEmpty() ) {
				restrictions.addAuxiliaryNullRestriction( table.getTableName(), temporal.getEndingColumnMapping() );
			}
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Graph ActionQueue integration

	@Nonnull
	@Override
	public StateManagementGraphIntegration getGraphIntegration() {
		return graphIntegration;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Mutation query integration

	private final StateManagementMutationQueryIntegration mutationQueryIntegration =
			new StateManagementMutationQueryIntegration() {
				@Nonnull
				@Override
				public EntityMutationQuerySupport createEntityMutationQuerySupport(
						@Nonnull EntityPersister rootEntityDescriptor,
						@Nonnull RuntimeModelCreationContext creationContext) {
					return new EntityBulkHistorySupport( rootEntityDescriptor, creationContext );
				}

				@Override
				public void interpretCollectionTableDelete(
						@Nonnull PluralAttributeMapping attributeMapping,
						@Nonnull DeleteStatement statement,
						@Nonnull Consumer<? super MutationStatement> statements) {
					final var temporalMapping = (TemporalMappingImpl) castNonNull( attributeMapping.getTemporalMapping() );
					// the history table copies the columns which the restriction refers to,
					// so the restriction applies to the history table under the same alias
					final var historyTable = new NamedTableReference(
							temporalMapping.getTableName(),
							statement.getTargetTable().getIdentificationVariable()
					);
					final var endingColumn = new ColumnReference( historyTable, temporalMapping.getEndingColumnMapping() );
					// end the open revisions of the rows
					statements.accept( new UpdateStatement(
							historyTable,
							List.of( new Assignment( endingColumn, temporalMapping.createCurrentChangesetExpression() ) ),
							combinePredicates( statement.getRestriction(), new NullnessPredicate( endingColumn ) )
					) );
					statements.accept( statement );
				}
			};

	@Nonnull
	@Override
	public StateManagementMutationQueryIntegration getMutationQueryIntegration() {
		return mutationQueryIntegration;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Legacy ActionQueue integration

	@Nonnull
	@Override
	public UpdateCoordinator createMergeCoordinator(@Nonnull EntityPersister persister) {
		return new MergeCoordinatorHistory( persister, persister.getFactory(),
				standardLegacyIntegration.createMergeCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public InsertCoordinator createInsertCoordinator(@Nonnull EntityPersister persister) {
		return new InsertCoordinatorHistory( persister, persister.getFactory(),
				standardLegacyIntegration.createInsertCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public UpdateCoordinator createUpdateCoordinator(@Nonnull EntityPersister persister) {
		return new UpdateCoordinatorHistory( persister, persister.getFactory(),
				standardLegacyIntegration.createUpdateCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public DeleteCoordinator createDeleteCoordinator(@Nonnull EntityPersister persister) {
		return new DeleteCoordinatorHistory( persister, persister.getFactory(),
				standardLegacyIntegration.createDeleteCoordinator( persister ) );
	}

	@Nonnull
	@Override
	public InsertRowsCoordinator createInsertRowsCoordinator(@Nonnull CollectionPersister persister) {
		final var mutationTarget = resolveMutationTarget( persister );
		if ( !isInsertAllowed( persister ) ) {
			return new InsertRowsCoordinatorNoOp( mutationTarget );
		}
		else if ( persister.isOneToMany() ) {
			throw new UnsupportedOperationException();
		}
		else {
			return new InsertRowsCoordinatorHistory( mutationTarget,
					standardLegacyIntegration.createInsertRowsCoordinator( persister ) );
		}
	}

	@Nonnull
	@Override
	public UpdateRowsCoordinator createUpdateRowsCoordinator(@Nonnull CollectionPersister persister) {
		final var mutationTarget = resolveMutationTarget( persister );
		if ( !isUpdatePossible( persister ) ) {
			return new UpdateRowsCoordinatorNoOp( mutationTarget );
		}
		else if ( persister.isOneToMany() ) {
			throw new UnsupportedOperationException();
		}
		else {
			return new UpdateRowsCoordinatorHistory( mutationTarget,
					standardLegacyIntegration.createUpdateRowsCoordinator( persister ) );
		}
	}

	@Nonnull
	@Override
	public DeleteRowsCoordinator createDeleteRowsCoordinator(@Nonnull CollectionPersister persister) {
		final var mutationTarget = resolveMutationTarget( persister );
		if ( !persister.needsRemove() ) {
			return new DeleteRowsCoordinatorNoOp( mutationTarget );
		}
		else if ( persister.isOneToMany() ) {
			throw new UnsupportedOperationException();
		}
		else {
			return new DeleteRowsCoordinatorHistory( mutationTarget,
					standardLegacyIntegration.createDeleteRowsCoordinator( persister ) );
		}
	}

	@Nonnull
	@Override
	public RemoveCoordinator createRemoveCoordinator(@Nonnull CollectionPersister persister) {
		final var mutationTarget = resolveMutationTarget( persister );
		if ( !persister.needsRemove() ) {
			return new RemoveCoordinatorNoOp( mutationTarget );
		}
		else if ( persister.isOneToMany() ) {
			throw new UnsupportedOperationException();
		}
		else {
			return new RemoveCoordinatorHistory( mutationTarget,
					standardLegacyIntegration.createRemoveCoordinator( persister ) );
		}
	}

	@Nullable
	@Override
	public AuxiliaryMapping createAuxiliaryMapping(
			@Nonnull EntityPersister persister,
			@Nonnull RootClass rootClass,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var temporalTable = rootClass.getAuxiliaryTable();
		final var entityPersister = (AbstractEntityPersister) persister;
		final String tableName = temporalTable == null
				? persister.getIdentifierTableName()
				: entityPersister.determineTableName( temporalTable );
		final var dialect = creationProcess.getCreationContext().getDialect();
		final var temporalColumns = List.of( rootClass.getAuxiliaryColumn( ROW_START ).getQuotedName( dialect ),
				rootClass.getAuxiliaryColumn( ROW_END ).getQuotedName( dialect ) );
		return new TemporalMappingImpl( rootClass, tableName,
				entityPersister.auxiliaryTableExpressions( rootClass, temporalColumns, creationProcess ), creationProcess );
	}

	@Nullable
	@Override
	public AuxiliaryMapping createAuxiliaryMapping(
			@Nonnull PluralAttributeMapping pluralAttributeMapping,
			@Nonnull Collection bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var temporalTable = bootDescriptor.getAuxiliaryTable();
		String tableName = temporalTable == null
				? pluralAttributeMapping.getSeparateCollectionTable()
				: getTableIdentifierExpression( temporalTable, creationProcess );
		return new TemporalMappingImpl( bootDescriptor, tableName, creationProcess );
	}
}
