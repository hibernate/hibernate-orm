package org.hibernate.persister.state.internal;

import java.util.List;
import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.mapping.Collection;
import org.hibernate.mapping.RootClass;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.persister.state.spi.RowRestrictionCollector;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.collection.mutation.UpdateRowsCoordinator;
import org.hibernate.persister.collection.mutation.UpdateRowsCoordinatorNoOp;
import org.hibernate.persister.collection.mutation.UpdateRowsCoordinatorTemporal;
import org.hibernate.action.queue.spi.decompose.entity.EntityMutationPlanContributor;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.internal.decompose.collection.TemporalCollectionMutationPlanContributor;
import org.hibernate.action.queue.internal.decompose.entity.TemporalEntityMutationPlanContributor;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.DeleteCoordinator;
import org.hibernate.persister.entity.mutation.DeleteCoordinatorTemporal;
import org.hibernate.persister.entity.mutation.InsertCoordinator;
import org.hibernate.persister.entity.mutation.InsertCoordinatorTemporal;
import org.hibernate.persister.entity.mutation.MergeCoordinatorTemporal;
import org.hibernate.persister.entity.mutation.UpdateCoordinator;
import org.hibernate.persister.entity.mutation.UpdateCoordinatorTemporal;
import org.hibernate.persister.entity.mutation.EntityBulkTemporalSupport;
import org.hibernate.persister.state.spi.EntityMutationQuerySupport;
import org.hibernate.persister.state.spi.StateManagementGraphIntegration;
import org.hibernate.persister.state.spi.StateManagementMutationQueryIntegration;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.BasicType;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.temporal.TemporalTableStrategy;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.sql.ast.spi.query.SqlAstTreeHelper.combinePredicates;
import static org.hibernate.metamodel.mapping.internal.MappingModelCreationHelper.getTableIdentifierExpression;

/**
 * State management for temporal entities and collections in the
 * {@linkplain TemporalTableStrategy#SINGLE_TABLE
 * single table strategy}.
 *
 * @author Gavin King
 *
 * @since 7.4
 */
public final class TemporalStateManagement extends AbstractStateManagement {
	public static final TemporalStateManagement INSTANCE = new TemporalStateManagement();

	private final StateManagementGraphIntegration graphIntegration = new StateManagementGraphIntegration() {
		@Nonnull
		@Override
		public EntityMutationPlanContributor createEntityMutationPlanContributor(@Nonnull EntityPersister persister) {
			return new TemporalEntityMutationPlanContributor( persister, persister.getFactory() );
		}

		@Nonnull
		@Override
		public CollectionMutationPlanContributor createCollectionMutationPlanContributor(@Nonnull CollectionPersister persister) {
			return new TemporalCollectionMutationPlanContributor(
					castNonNull( persister.getAttributeMapping().getTemporalMapping() )
			);
		}
	};

	private TemporalStateManagement() {
	}

	@Override
	public void contributeRowRestrictions(
			@Nonnull EntityPersister persister,
			@Nonnull RowRestrictionCollector restrictions) {
		// the current row of an instance is the row whose period of validity has not ended
		final var temporal = castNonNull( persister.getTemporalMapping() );
		if ( temporal instanceof TemporalMappingImpl mapping && !mapping.getJoinedTableEndings().isEmpty() ) {
			mapping.getJoinedTableEndings().values().forEach( restrictions::addNullRestriction );
		}
		else {
			restrictions.addNullRestriction( temporal.getEndingColumnMapping() );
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
					return new EntityBulkTemporalSupport( rootEntityDescriptor, creationContext );
				}

				@Override
				public void interpretCollectionTableDelete(
						@Nonnull PluralAttributeMapping attributeMapping,
						@Nonnull DeleteStatement statement,
						@Nonnull Consumer<? super MutationStatement> statements) {
					final var temporalMapping = (TemporalMappingImpl) castNonNull( attributeMapping.getTemporalMapping() );
					final var table = statement.getTargetTable();
					final var startingMapping = temporalMapping.getStartingColumnMapping();
					final var startingColumn = new ColumnReference( table, startingMapping );
					final var endingColumn = new ColumnReference( table, temporalMapping.getEndingColumnMapping() );
					final var current =
							combinePredicates( new NullnessPredicate( endingColumn ), statement.getRestriction() );
					// Keep the restriction shared with the delete unchanged.
					final var older = new ComparisonPredicate(
							startingColumn,
							ComparisonOperator.NOT_EQUAL,
							castChangeset(
									temporalMapping,
									startingMapping,
									attributeMapping.getCollectionDescriptor().getFactory()
							)
					);
					statements.accept( new UpdateStatement(
							table,
							List.of( new Assignment( endingColumn, temporalMapping.createCurrentChangesetExpression() ) ),
							combinePredicates( older, current )
					) );
					// a row created and removed in one changeset has no period of validity
					statements.accept( new DeleteStatement( table, current ) );
				}
			};

	/// The current changeset, converted to the type of the column it is compared
	/// with as it is when it is assigned to the column.
	private static Expression castChangeset(
			TemporalMappingImpl temporalMapping,
			SelectableMapping mapping,
			SessionFactoryImplementor factory) {
		final var cast = (FunctionRenderer)
				factory.getQueryEngine().getSqmFunctionRegistry().findFunctionDescriptor( "cast" );
		final var type = (BasicType<?>) mapping.getJdbcMapping();
		final Integer precision = mapping.getTemporalPrecision();
		return new SelfRenderingFunctionSqlAstExpression<>(
				"cast",
				castNonNull( cast ),
				List.of(
						temporalMapping.createCurrentChangesetExpression(),
						new CastTarget( type, mapping.getLength(),
								precision == null ? mapping.getPrecision() : precision, mapping.getScale() )
				),
				type,
				type
		);
	}

	@Nonnull
	@Override
	public StateManagementMutationQueryIntegration getMutationQueryIntegration() {
		return mutationQueryIntegration;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Legacy ActionQueue integration

	@Nonnull
	@Override
	public InsertCoordinator createInsertCoordinator(@Nonnull EntityPersister persister) {
		return new InsertCoordinatorTemporal( persister, persister.getFactory() );
	}

	@Nonnull
	@Override
	public UpdateCoordinator createUpdateCoordinator(@Nonnull EntityPersister persister) {
		return new UpdateCoordinatorTemporal( persister, persister.getFactory() );
	}

	@Nonnull
	@Override
	public UpdateCoordinator createMergeCoordinator(@Nonnull EntityPersister persister) {
		return new MergeCoordinatorTemporal( persister, persister.getFactory() );
	}

	@Nonnull
	@Override
	public DeleteCoordinator createDeleteCoordinator(@Nonnull EntityPersister persister) {
		return new DeleteCoordinatorTemporal( persister, persister.getFactory() );
	}

	@Nonnull
	@Override
	public UpdateRowsCoordinator createUpdateRowsCoordinator(@Nonnull CollectionPersister persister) {
		if ( !isUpdatePossible( persister ) ) {
			return new UpdateRowsCoordinatorNoOp( resolveMutationTarget( persister ) );
		}
		else if ( persister.isOneToMany() ) {
			throw new UnsupportedOperationException();
		}
		else {
			return new UpdateRowsCoordinatorTemporal(
					resolveMutationTarget( persister ),
					persister.getRowMutationOperations(),
					persister.getFactory()
			);
		}
	}

	@Nullable
	@Override
	public TemporalMapping createAuxiliaryMapping(
			@Nonnull EntityPersister persister,
			@Nonnull RootClass rootClass,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var temporalTable = rootClass.getAuxiliaryTable();
		final String tableName = temporalTable == null
				? persister.getIdentifierTableName()
				: ( (AbstractEntityPersister) persister )
						.determineTableName( temporalTable );
		return new TemporalMappingImpl( rootClass, tableName, creationProcess );
	}

	@Nullable
	@Override
	public TemporalMapping createAuxiliaryMapping(
			@Nonnull PluralAttributeMapping pluralAttributeMapping,
			@Nonnull Collection bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationProcess) {
		final var temporalTable = bootDescriptor.getAuxiliaryTable();
		final String tableName = temporalTable == null
				? pluralAttributeMapping.getSeparateCollectionTable()
				: getTableIdentifierExpression( temporalTable, creationProcess );
		return new TemporalMappingImpl( bootDescriptor, tableName, creationProcess );
	}
}
