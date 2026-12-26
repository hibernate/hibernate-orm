package org.hibernate.action.queue.internal;

import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.action.queue.spi.MutationKind;
import org.hibernate.action.queue.spi.PlanningOptions;
import org.hibernate.action.queue.spi.StatementShapeKey;

import org.hibernate.action.internal.AbstractEntityInsertAction;
import org.hibernate.action.internal.ActionLogging;
import org.hibernate.action.internal.EntityDeleteAction;
import org.hibernate.action.internal.EntityUpdateAction;
import org.hibernate.action.internal.OrphanRemovalAction;
import org.hibernate.action.queue.internal.constraint.ConstraintModel;
import org.hibernate.action.queue.internal.constraint.DeferrableConstraintMode;
import org.hibernate.action.queue.internal.decompose.collection.DecompositionSupport;
import org.hibernate.action.queue.internal.exec.PlanStepExecutor;
import org.hibernate.action.queue.internal.exec.PlanStepExecutorFactory;
import org.hibernate.action.queue.internal.decompose.Decomposer;
import org.hibernate.action.queue.internal.graph.GraphBuilder;
import org.hibernate.action.queue.internal.graph.StandardGraphBuilder;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.action.queue.internal.plan.FlushPlan;
import org.hibernate.action.queue.internal.plan.FlushPlanner;
import org.hibernate.action.queue.internal.plan.PlanStep;
import org.hibernate.action.queue.internal.plan.FlushOperationGroup;
import org.hibernate.action.queue.internal.plan.StandardFlushPlanner;
import org.hibernate.action.queue.internal.support.GraphBasedActionQueueFactory;
import org.hibernate.action.queue.internal.support.OperationGroupKey;
import org.hibernate.action.spi.Executable;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.hibernate.action.queue.internal.decompose.collection.CollectionOrdinalSupport.extractCollectionOrdinal;

/// Orchestrates the steps needed to flush a Session, using a graph-based approach to
/// model mutation-operation scheduling that automatically handles foreign key dependencies,
/// cycle detection, and proper execution ordering.
///
/// Its responsibilities include -
///
/// - Manage decomposition → graph → planning → execution flow
/// - Tracks newly managed entities for unresolved insert resolution
/// - Handles recursive flush for resolved inserts
/// - Validates no unresolved inserts remain
/// - Manages post-execution callbacks
///
/// An important input to this process is the new [ConstraintModel] which describes
/// details about all foreign keys and unique keys defined by the domain model.  Flush
/// coordination leverages this at many points.
///
/// The basic flow is initiated by a call to [#executeFlush(List)] which is passed a
/// list of [actions][Executable].
///
/// - First, these actions (EntityInsertAction, etc.) are decomposed into low-level
/// 	[FlushOperation] references by the [Decomposer] delegate.
/// - The [FlushOperation] references are grouped by "shape" into [FlushOperationGroup] references.
/// - The [FlushOperationGroup] references are then arranged into a directed dependency `Graph`
/// 	(using the [ConstraintModel]) by [GraphBuilder].
/// - [FlushPlanner] then creates an executable plan from the `Graph`..
///
/// Some important concepts for this coordination include -
///
/// = `ConstraintModel` - Details about constraints defined on the domain model.
/// - `FlushOperation` - A single operation against a single table
/// - `FlushOperationGroup` - Multiple operations (of the same kind and shape) against a single table
/// - `GraphNode` - Wraps `FlushOperation` and acts as vertx for the graph.
/// - `GraphEdge` - Used to denote to/from dependencies in the graph.
/// - `CycleBreaker` - Used to find edges where we can break cycles in the graph (using fk-fixups e.g.).
/// - `BindingPatch` - When we do break an edge, we "install" one of these on to the corresponding `FlushOperation`.
/// - `PlanStep` - Grouping of independent `FlushOperation` references.
/// - `FlushPlan` - Group of `PlanStep`, indicates the overall groupings of operations to perform as part of the flush.
///
/// @author Steve Ebersole
public class FlushCoordinator {
	private final transient PlanningOptions planningOptions;
	private final transient SessionImplementor session;
	private final transient GraphBuilder graphBuilder;

	private final transient Decomposer decomposer;
	private final transient FlushPlanner flushPlanner;
	private transient DeferrableConstraintMode deferrableConstraintMode = DeferrableConstraintMode.DEFAULT;

	// Track entities that became managed during the current flush
	private final transient List<Object> newlyManagedEntities = new ArrayList<>();

	// Tables involved in self-referential associations (need ordinalBase separation to avoid false cycles)
	private final transient ConstraintModel constraintModel;

	public FlushCoordinator(ConstraintModel constraintModel, PlanningOptions planningOptions, SessionImplementor session) {
		this( constraintModel, planningOptions, Map.of(), session );
	}

	public FlushCoordinator(
			ConstraintModel constraintModel,
			PlanningOptions planningOptions,
			Map<String, EntityPersister> entityPersistersByTable,
			SessionImplementor session) {
		this.constraintModel = constraintModel;
		this.planningOptions = planningOptions;
		this.session = session;

		decomposer = new Decomposer( session );
		graphBuilder = new StandardGraphBuilder( constraintModel, planningOptions, session, entityPersistersByTable );
		flushPlanner = new StandardFlushPlanner( planningOptions );
	}

	/// Get the Decomposer (for accessing unresolved insert tracking).
	///
	/// @return the decomposer
	public Decomposer getDecomposer() {
		return decomposer;
	}

	public DeferrableConstraintMode getDeferrableConstraintMode() {
		return deferrableConstraintMode;
	}

	public void setDeferrableConstraintMode(DeferrableConstraintMode deferrableConstraintMode) {
		this.deferrableConstraintMode = deferrableConstraintMode == null
				? DeferrableConstraintMode.DEFAULT
				: deferrableConstraintMode;
	}

	public void executeInsertFlush(List<AbstractEntityInsertAction> insertActions) {
		executeFlush(
				List.of(),
				List.of(),
				insertActions,
				List.of(),
				List.of(),
				List.of(),
				List.of(),
				List.of(),
				List.of()
		);
	}

	/// Execute flush with separate action phases.
	/// Preserves phase boundaries to maintain execution order intent.
	public void executeFlush(
			List<PreparedCollectionMutation> orphanCollectionRemovals,
			List<OrphanRemovalAction> orphanRemovals,
			List<AbstractEntityInsertAction> insertions,
			List<EntityUpdateAction> updates,
			List<PreparedCollectionMutation> collectionQueuedOps,
			List<PreparedCollectionMutation> collectionRemovals,
			List<PreparedCollectionMutation> collectionUpdates,
			List<PreparedCollectionMutation> collectionCreations,
			List<EntityDeleteAction> deletions) {

		newlyManagedEntities.clear();
		try {
			executeFlushInternal(
					orphanCollectionRemovals,
					orphanRemovals,
					insertions,
					updates,
					collectionQueuedOps,
					collectionRemovals,
					collectionUpdates,
					collectionCreations,
					deletions
			);
		}
		finally {
			newlyManagedEntities.clear();
			decomposer.clearFlushState();
		}
	}

	/// Builds the flush plan without executing it.
	///
	/// This is an internal diagnostic and benchmarking entry point. The caller must
	/// discard the session after planning because physical execution and lifecycle
	/// completion are intentionally skipped.
	@Internal
	public @Nullable FlushPlan buildFlushPlan(
			List<PreparedCollectionMutation> orphanCollectionRemovals,
			List<OrphanRemovalAction> orphanRemovals,
			List<AbstractEntityInsertAction> insertions,
			List<EntityUpdateAction> updates,
			List<PreparedCollectionMutation> collectionQueuedOps,
			List<PreparedCollectionMutation> collectionRemovals,
			List<PreparedCollectionMutation> collectionUpdates,
			List<PreparedCollectionMutation> collectionCreations,
			List<EntityDeleteAction> deletions) {
		newlyManagedEntities.clear();
		try {
			return createFlushPlan(
					orphanCollectionRemovals,
					orphanRemovals,
					insertions,
					updates,
					collectionQueuedOps,
					collectionRemovals,
					collectionUpdates,
					collectionCreations,
					deletions
			);
		}
		finally {
			newlyManagedEntities.clear();
			decomposer.clearFlushState();
		}
	}

	private void executeFlushInternal(
			List<PreparedCollectionMutation> orphanCollectionRemovals,
			List<OrphanRemovalAction> orphanRemovals,
			List<AbstractEntityInsertAction> insertions,
			List<EntityUpdateAction> updates,
			List<PreparedCollectionMutation> collectionQueuedOps,
			List<PreparedCollectionMutation> collectionRemovals,
			List<PreparedCollectionMutation> collectionUpdates,
			List<PreparedCollectionMutation> collectionCreations,
			List<EntityDeleteAction> deletions) {

		final var plan = createFlushPlan(
				orphanCollectionRemovals,
				orphanRemovals,
				insertions,
				updates,
				collectionQueuedOps,
				collectionRemovals,
				collectionUpdates,
				collectionCreations,
				deletions
		);
		if ( plan == null ) {
			decomposer.flushSucceeded();
			finalizeQueuedOperations( collectionQueuedOps );
			return;
		}

		// Execute the plan - post-execution callbacks will run inline as operations complete
		executePlan( plan );

		// After execution, try to resolve any deferred inserts
		resolveUnresolvedInserts();

		// Final validation - any remaining unresolved inserts are an error
		decomposer.validateNoUnresolvedInserts();
		decomposer.flushSucceeded();

		// A queued command may be realized by entity-owned foreign-key work rather
		// than a collection operation.  Finalize its live log only after every part
		// of the flush has completed successfully.
		finalizeQueuedOperations( collectionQueuedOps );
	}

	private void finalizeQueuedOperations(List<PreparedCollectionMutation> collectionQueuedOps) {
		for ( var mutation : collectionQueuedOps ) {
			DecompositionSupport.afterQueuedOperationsProcessed( mutation, session );
		}
	}

	private @Nullable FlushPlan createFlushPlan(
			List<PreparedCollectionMutation> orphanCollectionRemovals,
			List<OrphanRemovalAction> orphanRemovals,
			List<AbstractEntityInsertAction> insertions,
			List<EntityUpdateAction> updates,
			List<PreparedCollectionMutation> collectionQueuedOps,
			List<PreparedCollectionMutation> collectionRemovals,
			List<PreparedCollectionMutation> collectionUpdates,
			List<PreparedCollectionMutation> collectionCreations,
			List<EntityDeleteAction> deletions) {
		final int totalActions = orphanCollectionRemovals.size() + orphanRemovals.size() + insertions.size()
				+ updates.size() + collectionQueuedOps.size() + collectionRemovals.size()
				+ collectionUpdates.size() + collectionCreations.size() + deletions.size();
		if ( totalActions == 0 ) {
			return null;
		}

		final var operationGroups = decomposeExecutablePhases(
				orphanCollectionRemovals,
				orphanRemovals,
				insertions,
				updates,
				collectionQueuedOps,
				collectionRemovals,
				collectionUpdates,
				collectionCreations,
				deletions
		);
		if ( operationGroups.isEmpty() ) {
			decomposer.validateNoUnresolvedInserts();
			return null;
		}

		if ( canSkipGraphBuilding( operationGroups ) ) {
			// Fast path triggered - skip expensive graph building and planning
			ActionLogging.ACTION_LOGGER.skippingGraphBuilding();
			return createSimplePlan( operationGroups );
		}
		else {
			// Complex scenario - use full graph-based planning
			ActionLogging.ACTION_LOGGER.buildingDependencyGraph();
			final var graph = graphBuilder.build( operationGroups, deferrableConstraintMode );
			return flushPlanner.plan( graph, deferrableConstraintMode );
		}
	}

	/// Check if we can skip graph building and use a simple direct execution plan.
	///
	/// Graph building has overhead - we can skip it when there are no dependencies:
	/// - Single operation group → no inter-group dependencies possible
	/// - Only INSERT operations with no relevant FKs → order doesn't matter
	/// - Only DELETE operations with no relevant FKs → order doesn't matter
	/// - Only UPDATE operations → no FK ordering needed (FKs already set)
	///
	/// This optimization provides 20-30% improvement on simple scenarios.
	///
	/// @param groups the operation groups to check
	/// @return true if we can skip graph building
	private boolean canSkipGraphBuilding(List<FlushOperationGroup> groups) {
		// Single group - check for intra-group dependencies
		if (groups.size() == 1) {
			FlushOperationGroup singleGroup = groups.get(0);

			// Single operation - definitely no dependencies
			if (singleGroup.operations().size() <= 1) {
				return true;
			}

		// Multiple UPDATEs on table with unique constraints might have cycles (swaps)
		if (singleGroup.kind() == MutationKind.UPDATE
				&& planningOptions.orderByUniqueKeySlots()
				&& hasNonPrimaryUniqueConstraints( singleGroup.tableExpression() )) {
			return false;  // Need graph to detect swaps within the group
		}

			// Otherwise, single group has no inter-group dependencies
			return true;
		}

		// Check if all groups are the same kind and have no relevant dependencies
		MutationKind firstKind = groups.get(0).kind();

		// Mixed kinds or UPDATE_ORDER (collection operations) need graph
		for (FlushOperationGroup group : groups) {
			if (group.kind() != firstKind || group.kind() == MutationKind.UPDATE_ORDER) {
				return false;
			}
		}

		// For INSERTs: Check if any operation group has foreign keys to another group's table
		// For DELETEs: Check if any operation group is referenced by another group's table
		if (firstKind == MutationKind.INSERT || firstKind == MutationKind.DELETE) {
			return !hasInterGroupDependencies(groups, firstKind);
		}

		// For UPDATEs: If unique constraint ordering is enabled, need graph for swap detection
		if (firstKind == MutationKind.UPDATE && planningOptions.orderByUniqueKeySlots()) {
			return !hasUniqueConstraintConflicts(groups);
		}

		// UPDATEs and NO_OPs can be executed in any order
		return firstKind == MutationKind.UPDATE || firstKind == MutationKind.NO_OP;
	}

	/// Check if operation groups have foreign key dependencies between them.
	///
	/// @param groups the operation groups
	/// @param kind the mutation kind (INSERT or DELETE)
	/// @return true if there are inter-group dependencies
	private boolean hasInterGroupDependencies(List<FlushOperationGroup> groups, MutationKind kind) {
		// Build set of tables involved in this flush
		final java.util.Set<String> involvedTables = new java.util.HashSet<>();
		for (FlushOperationGroup group : groups) {
			if ( group.needsIdPrePhase()
					&& !constraintModel.getGeneratedIdentifierReferences( group.tableExpression() ).isEmpty() ) {
				// Let the graph order references whose values are produced by an insert.
				return true;
			}
			involvedTables.add(group.tableExpression());
		}

		// For each foreign key, check if it creates a dependency between groups
		for (var fk : constraintModel.foreignKeys()) {
			final String keyTable = fk.keyTable();
			final String targetTable = fk.targetTable();

			// Check if this FK creates a dependency between two groups in this flush
			if (kind == MutationKind.INSERT) {
				// For INSERT: keyTable depends on targetTable (must insert target first)
				// Even nullable FKs create dependencies because we don't know at this point
				// whether the FK value will be null or not. The graph builder will handle
				// breaking nullable FK edges if there's a cycle.
				if (involvedTables.contains(keyTable) && involvedTables.contains(targetTable)) {
					return true;
				}
			}
			else if (kind == MutationKind.DELETE) {
				// For DELETE: targetTable depends on keyTable (must delete key holders first)
				if (involvedTables.contains(keyTable) && involvedTables.contains(targetTable)) {
					return true;
				}
			}
		}

		return false;
	}

	/// Check if UPDATE operation groups have potential unique constraint conflicts.
	/// If any UPDATEs are on tables with unique constraints, we need graph building
	/// to detect and handle swaps.
	///
	/// @param groups the UPDATE operation groups
	/// @return true if there are potential unique constraint conflicts
	private boolean hasUniqueConstraintConflicts(List<FlushOperationGroup> groups) {
		// Check if any group operates on a table with unique constraints
		for (FlushOperationGroup group : groups) {
			if ( hasNonPrimaryUniqueConstraints( group.tableExpression() ) ) {
				// This table has unique constraints - need graph to detect swaps
				return true;
			}
		}
		return false;
	}

	private boolean hasNonPrimaryUniqueConstraints(String tableExpression) {
		for ( var constraint : constraintModel.getUniqueConstraintsForTable( tableExpression ) ) {
			if ( !constraint.isPrimaryKey() ) {
				return true;
			}
		}
		return false;
	}

	/// Create a simple execution plan without graph building.
	/// All operation groups are independent, so we can execute them in a single step.
	///
	/// @param groups the operation groups
	/// @return a simple flush plan
	private FlushPlan createSimplePlan(List<FlushOperationGroup> groups) {
		if ( groups.size() == 1 ) {
			return new FlushPlan( List.of( new SimplePlanStep( groups.get( 0 ).operations() ) ) );
		}

		// Collect all operations from all groups, maintaining their order
		final List<FlushOperation> allOperations = new ArrayList<>();
		for (FlushOperationGroup group : groups) {
			allOperations.addAll(group.operations());
		}

		// Create a single step with all operations
		final PlanStep step = new SimplePlanStep(allOperations);
		return new FlushPlan(List.of(step));
	}

	/// Simple implementation of PlanStep for fast path execution.
	private static class SimplePlanStep implements PlanStep {
		private final List<FlushOperation> operations;

		SimplePlanStep(List<FlushOperation> operations) {
			this.operations = operations;
		}

		@Override
		public List<FlushOperation> operations() {
			return operations;
		}

	}

	/// Decompose executables from separate phases, preserving phase boundaries.
	private List<FlushOperationGroup> decomposeExecutablePhases(
			List<PreparedCollectionMutation> orphanCollectionRemovals,
			List<OrphanRemovalAction> orphanRemovals,
			List<AbstractEntityInsertAction> insertions,
			List<EntityUpdateAction> updates,
			List<PreparedCollectionMutation> collectionQueuedOps,
			List<PreparedCollectionMutation> collectionRemovals,
			List<PreparedCollectionMutation> collectionUpdates,
			List<PreparedCollectionMutation> collectionCreations,
			List<EntityDeleteAction> deletions) {

		final boolean orderUpdates = session.getFactory().getSessionFactoryOptions().isOrderUpdatesEnabled();
		final List<EntityUpdateAction> orderedUpdates;
		if ( orderUpdates && updates.size() > 1 ) {
			orderedUpdates = new ArrayList<>( updates );
			orderedUpdates.sort( EntityUpdateAction::compareTo );
		}
		else {
			orderedUpdates = updates;
		}
		decomposer.beginFlush( insertions, orderedUpdates, orphanRemovals, deletions );

		final ArrayList<FlushOperation> operations = new ArrayList<>();
		final Consumer<FlushOperation> operationCollector = operations::add;
		int ordinalBase = 0;

		// Decompose each phase separately, maintaining ordinal ordering
		ordinalBase = decomposeCollectionPhase( orphanCollectionRemovals, ordinalBase, operationCollector );
		ordinalBase = decomposePhase( orphanRemovals, ordinalBase, operationCollector );
		ordinalBase = decomposePhase( insertions, ordinalBase, operationCollector );
		final int orderedUpdateStart = operations.size();
		ordinalBase = decomposePhase( orderedUpdates, ordinalBase, operationCollector );
		final int orderedUpdateEnd = operations.size();
		ordinalBase = decomposeCollectionPhase( collectionQueuedOps, ordinalBase, operationCollector );
		ordinalBase = decomposeCollectionPhase( collectionRemovals, ordinalBase, operationCollector );
		ordinalBase = decomposeCollectionPhase( collectionUpdates, ordinalBase, operationCollector );
		ordinalBase = decomposeCollectionPhase( collectionCreations, ordinalBase, operationCollector );
		ordinalBase = decomposePhase( deletions, ordinalBase, operationCollector );

		decomposer.endFlush();

		// Group operations by shape
		return orderUpdates
				? groupOperations( operations, orderedUpdateStart, orderedUpdateEnd )
				: groupOperations( operations );
	}

	private int decomposePhase(
			List<? extends Executable> executables,
			int ordinalBase,
			Consumer<FlushOperation> operationConsumer) {
		for ( int i = 0, size = executables.size(); i < size; i++ ) {
			decomposer.decompose( executables.get( i ), ordinalBase++, operationConsumer );
		}
		return ordinalBase;
	}

	private int decomposeCollectionPhase(
			List<PreparedCollectionMutation> mutations,
			int ordinalBase,
			Consumer<FlushOperation> operationConsumer) {
		for ( int i = 0, size = mutations.size(); i < size; i++ ) {
			decomposer.decompose( mutations.get( i ), ordinalBase++, operationConsumer );
		}
		return ordinalBase;
	}

	/// Groups Flush operations by their StatementShapeKey (table + kind + SQL shape).
	///
	/// Uses a hybrid grouping strategy:
	/// - For tables with self-referential associations: groups are split by ordinalBase
	/// 	to avoid creating false cycles in the dependency graph.
	/// - For other tables: operations from different entities are merged for better JDBC batching
	///
	/// This optimizes batching while preventing unnecessary cycle breaking and fixup UPDATEs
	/// for self-referential foreign keys.
	///
	/// Example with self-referential FK (person.parent_id → person.id):
	/// - Parent person (ordinalBase=0) and child person (ordinalBase=1) stay in separate groups
	/// - Graph has edge Group0→Group1 (no cycle, FK preserved in INSERT)
	/// - If merged: self-edge → cycle → null FK + fixup UPDATE (worse performance)
	///
	/// @param operations the raw operations from decomposition
	/// @return grouped operations
	List<FlushOperationGroup> groupOperations(List<FlushOperation> operations) {
		return groupOperations( operations, 0, 0 );
	}

	private List<FlushOperationGroup> groupOperations(
			List<FlushOperation> operations,
			int orderedUpdateStart,
			int orderedUpdateEnd) {
		if (operations.isEmpty()) {
			return List.of();
		}
		final FlushOperationGroup singleGroup = orderedUpdateStart == orderedUpdateEnd
				|| ( orderedUpdateStart == 0 && orderedUpdateEnd == operations.size() )
				? tryBuildSingleOperationGroup( operations )
				: null;
		if ( singleGroup != null ) {
			return List.of( singleGroup );
		}

		// Group operations by their shape, optionally including ordinalBase for self-referential tables
		// Also separate by cascade source to preserve cascade metadata fidelity
		final Map<OperationGroupKey, OperationGroupBuilder> builders = new LinkedHashMap<>();

		OperationGroupKey previousOrderedKey = null;
		int orderedGroupStart = -1;
		for ( int i = 0; i < operations.size(); i++ ) {
			final FlushOperation operation = operations.get( i );
			final StatementShapeKey shapeKey = operation.getShapeKey();
			final OperationGroupKey baseKey = groupKey( operation, shapeKey );
			final OperationGroupKey key;
			if ( i >= orderedUpdateStart && i < orderedUpdateEnd && operation.getKind() == MutationKind.UPDATE ) {
				// Only combine adjacent ordered entity updates; otherwise A, B, A becomes A, A, B.
				if ( !baseKey.equals( previousOrderedKey ) ) {
					orderedGroupStart = i;
				}
				previousOrderedKey = baseKey;
				key = new OrderedUpdateGroupKey( baseKey, orderedGroupStart );
			}
			else {
				previousOrderedKey = null;
				key = baseKey;
			}

			var builder = builders.get(key);
			if (builder == null) {
				// First operation for this key - create new builder (which adds the operation in constructor)
				builder = new OperationGroupBuilder(operation, shapeKey);
				builders.put(key, builder);
			}
			else {
				// Subsequent operation for this key - add to existing builder
				builder.addOperation(operation);
			}
		}

		// Build groups
		final List<FlushOperationGroup> groups = new ArrayList<>(builders.size());
		for (OperationGroupBuilder builder : builders.values()) {
			groups.add(builder.build());
		}

		return groups;
	}

	private FlushOperationGroup tryBuildSingleOperationGroup(List<FlushOperation> operations) {
		final FlushOperation firstOperation = operations.get( 0 );
		final StatementShapeKey shapeKey = firstOperation.getShapeKey();
		final OperationGroupKey key = groupKey( firstOperation, shapeKey );
		boolean needsIdPrePhase = firstOperation.needsIdPrePhase();
		int ordinal = firstOperation.getOrdinal();

		for ( int i = 1; i < operations.size(); i++ ) {
			final FlushOperation operation = operations.get( i );
			if ( !key.equals( groupKey( operation, operation.getShapeKey() ) ) ) {
				return null;
			}
			needsIdPrePhase = needsIdPrePhase || operation.needsIdPrePhase();
			ordinal = Math.min( ordinal, operation.getOrdinal() );
		}

		return new FlushOperationGroup(
				firstOperation.getTableExpression(),
				firstOperation.getKind(),
				shapeKey,
				operations,
				needsIdPrePhase,
				firstOperation.getMutatingTableDescriptor().hasUniqueConstraints(),
				ordinal,
				firstOperation.getOrigin()
		);
	}

	private OperationGroupKey groupKey(FlushOperation operation, StatementShapeKey shapeKey) {
		// Build composite key considering:
		// 1. Self-referential tables: include ordinal to avoid false cycles
		// 2. DELETE to tables with cyclic FKs: include ordinal to preserve cascade chain distinction
		if ( operation.getKind() == MutationKind.NO_OP
				|| operation.getMutatingTableDescriptor().isSelfReferential()
				|| (operation.getKind() == MutationKind.DELETE
					&& constraintModel.hasTableCyclicForeignKeys( operation.getTableExpression() )) ) {
			return new OrdinalAwareOperationGroupKey(
					shapeKey,
					extractCollectionOrdinal( operation.getOrdinal() )
			);
		}

		// Normal case: use simple shape key for batching
		return shapeKey;
	}

	/// Helper class to build a FlushOperationGroup from multiple Flush operations.
	/// When merging operations from multiple entities, tracks the minimum ordinal for proper ordering.
	private static class OperationGroupBuilder {
		private final String tableExpression;
		private final MutationKind kind;
		private final StatementShapeKey shapeKey;
		private int ordinal;
		private final String origin;
		private final boolean hasUniqueConstraints;
		private final List<FlushOperation> operations = new ArrayList<>();
		private boolean needsIdPrePhase;

		OperationGroupBuilder(FlushOperation firstOperation, StatementShapeKey shapeKey) {
			this.tableExpression = firstOperation.getTableExpression();
			this.kind = firstOperation.getKind();
			this.shapeKey = shapeKey;
			this.ordinal = firstOperation.getOrdinal();
			this.origin = firstOperation.getOrigin();
			this.needsIdPrePhase = firstOperation.needsIdPrePhase();
			this.operations.add(firstOperation);

			hasUniqueConstraints = firstOperation.getMutatingTableDescriptor().hasUniqueConstraints();
		}

		void addOperation(FlushOperation op) {
			this.operations.add(op);
			// When merging operations from different entities, use the minimum ordinal
			// to ensure the group executes at the earliest required point
			this.ordinal = Math.min(this.ordinal, op.getOrdinal());
			this.needsIdPrePhase = this.needsIdPrePhase || op.needsIdPrePhase();
		}

		FlushOperationGroup build() {
			return new FlushOperationGroup(
					tableExpression,
					kind,
					shapeKey,
					operations,
					needsIdPrePhase,
					hasUniqueConstraints,
					ordinal,
					origin
			);
		}
	}

	/// Executes planned operations in order. Handles fixups emitted from cycle breaks.
	private void executePlan(FlushPlan plan) {
		reserveCollectionMutationFixups( plan );
		final PlanStepExecutor executor = PlanStepExecutorFactory.create( session );
		final Consumer<Object> newlyManagedEntityConsumer = decomposer.hasUnresolvedInserts()
				? newlyManagedEntities::add
				: null;
		final Consumer<FlushOperation> fixupOperationConsumer = plan::enqueueFixup;
		for ( PlanStep step : plan.steps() ) {
			executeStep( step, executor, newlyManagedEntityConsumer, fixupOperationConsumer );
		}

		// Batched execution emits cycle-break fixups from post-batch callbacks.
		// Make sure any open batch has executed before draining the fixup queue.
		executor.finishUp();

		// Execute all fixups after all regular operations
		final List<FlushOperation> fixups = plan.drainFixupsInOrder();
		if (!fixups.isEmpty()) {
			executor.execute( fixups, null, null );
		}
	}

	private static void reserveCollectionMutationFixups(FlushPlan plan) {
		for ( var step : plan.steps() ) {
			for ( var operation : step.operations() ) {
				final var collectionMutationCompletion = operation.getCollectionMutationCompletion();
				if ( collectionMutationCompletion != null && operation.getBindingPatch() != null ) {
					collectionMutationCompletion.reserveFixup( operation );
				}
			}
		}
	}

	private void executeStep(
			PlanStep step,
			PlanStepExecutor executor,
			Consumer<Object> newlyManagedEntityConsumer,
			Consumer<FlushOperation> fixupOperationConsumer) {
		executor.execute(
				step.operations(),
				newlyManagedEntityConsumer,
				fixupOperationConsumer
		);
	}

	/// After executing a flush, check if any unresolved inserts can now be resolved.
	/// This handles the case where an entity is persisted after another entity that references it.
	private void resolveUnresolvedInserts() {
		if (!decomposer.hasUnresolvedInserts()) {
			return;
		}

		// Try to resolve inserts for each entity that became managed
		for (Object managedEntity : newlyManagedEntities) {
			var resolvedOperations = new ArrayList<FlushOperation>();
			final Consumer<FlushOperation> operationCollector = resolvedOperations::add;
			decomposer.resolveAndDecompose( managedEntity, operationCollector );

			if (!resolvedOperations.isEmpty()) {
				// Group resolved operations and recursively flush
				final var resolvedGroups = groupOperations(resolvedOperations);
				final var graph = graphBuilder.build(resolvedGroups, deferrableConstraintMode);
				final var plan = flushPlanner.plan(graph, deferrableConstraintMode);
				executePlan(plan);

				// After recursive execution, try again (might have resolved more dependencies)
				resolveUnresolvedInserts();
				return;
			}
		}

		// Clear the list for the next flush
		newlyManagedEntities.clear();
	}

	/// Composite key for grouping operations by shape and ordinalBase.
	private record CompositeOperationGroupKey(
			StatementShapeKey shapeKey,
			int ordinalBase) implements OperationGroupKey {
	}

	/// Operation group key preserving a contiguous run of ordered entity updates.
	private record OrderedUpdateGroupKey(OperationGroupKey baseKey, int start) implements OperationGroupKey {
	}

	/// Operation group key that includes ordinal information for self-referential tables.
	private record OrdinalAwareOperationGroupKey(
			StatementShapeKey shapeKey,
			Integer ordinalBase) implements OperationGroupKey {
	}


	public void serialize(ObjectOutputStream oos) throws IOException {
		decomposer.serialize(oos);
	}

	public static FlushCoordinator deserialize(
			ObjectInputStream ois,
			GraphBasedActionQueueFactory actionQueueFactory,
			SessionImplementor session) throws IOException, ClassNotFoundException {
		var decomposer = Decomposer.deserialize(  ois, actionQueueFactory, session );
		return new FlushCoordinator( decomposer, actionQueueFactory, session );
	}

	/// Deserialization constructor.
	/// See [GraphBasedActionQueue#deserialize(ObjectInputStream, org.hibernate.action.queue.internal.support.GraphBasedActionQueueFactory, SessionImplementor)].
	public FlushCoordinator(
			Decomposer decomposer,
			GraphBasedActionQueueFactory actionQueueFactory,
			SessionImplementor session) {
		this.constraintModel = actionQueueFactory.getConstraintModel();
		planningOptions = actionQueueFactory.getPlanningOptions();
		this.decomposer = decomposer;
		this.session = session;

		graphBuilder = new StandardGraphBuilder(
				actionQueueFactory.getConstraintModel(),
				actionQueueFactory.getPlanningOptions(),
				session,
				actionQueueFactory.getEntityPersistersByTable()
		);
		flushPlanner = new StandardFlushPlanner( actionQueueFactory.getPlanningOptions() );
	}
}
