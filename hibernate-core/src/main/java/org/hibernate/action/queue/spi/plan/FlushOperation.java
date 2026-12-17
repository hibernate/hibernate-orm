package org.hibernate.action.queue.spi.plan;

import org.hibernate.Incubating;
import org.hibernate.action.queue.spi.MutationKind;
import org.hibernate.action.queue.spi.CollectionMutationId;
import org.hibernate.action.queue.spi.StatementShapeKey;
import org.hibernate.action.queue.spi.bind.BindPlan;
import org.hibernate.action.queue.internal.cyclebreak.BindingPatch;
import org.hibernate.action.queue.internal.decompose.collection.CollectionMutationCompletion;
import org.hibernate.action.queue.spi.bind.ChainedPostExecutionCallback;
import org.hibernate.action.queue.spi.bind.OperationResultChecker;
import org.hibernate.action.queue.spi.bind.OperationExecutionMonitor;
import org.hibernate.action.queue.spi.bind.PostExecutionCallback;
import org.hibernate.action.queue.spi.bind.PreExecutionCallback;
import org.hibernate.action.queue.spi.meta.TableDescriptor;
import org.hibernate.engine.jdbc.batch.spi.BatchedResultChecker;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.ValuesAnalysis;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Represents a single SQL operation to be executed.
///
/// Uses standard [MutationOperation] from the SQL model package.
///
/// @author Steve Ebersole
/// @since 8.0
@Incubating(since = "8.0", group = "action-queue")
public class FlushOperation implements OperationResultChecker, BatchedResultChecker {
	private final TableDescriptor tableDescriptor;
	private final MutationKind kind;
	private StatementShapeKey shapeKey;

	// SINGLE operation (one table)
	private MutationOperation jdbcOperation;

	// The binder/executor plan for this mutation row
	private final BindPlan bindPlan;

	// Optional directive installed by planner for cycle-breaking (nullable FK null-in-insert)
	private BindingPatch bindingPatch;

	// Captured “intended” FK values when we cycle-break (used for fixup update synthesis)
	private Map<String, Object> intendedFkValues;

	// Captured “intended” unique constraint values when we cycle-break UPDATE swap cycles
	private Map<String, Object> intendedUniqueValues;

	// Cached analysis/checker from bind phase (optional)
	private ValuesAnalysis cachedValuesAnalysis;
	private Object cachedTableInclusionChecker;

	// Optional callback to execute immediately after this operation completes
	// Used to ensure post-execution callbacks run before subsequent operations that might
	// remove the entity from persistence context (e.g., DELETE operations)
	private PostExecutionCallback postExecutionCallback;
	private PreExecutionCallback preExecutionCallback;
	private List<FlushOperation> executionPrerequisites = List.of();
	private OperationExecutionMonitor executionMonitor;
	private boolean executionSkipped;
	private boolean batchingDisabled;
	private CollectionMutationCompletion collectionMutationCompletion;
	private boolean collectionMutationFixupReserved;

	// metadata
	private final boolean needsIdPrePhase;
	private int ordinal;
	private String origin;

	public FlushOperation(
			TableDescriptor tableDescriptor,
			MutationKind kind,
			MutationOperation jdbcOperation,
			BindPlan bindPlan,
			int ordinal,
			String origin) {
		this(tableDescriptor, kind, jdbcOperation, bindPlan, ordinal, origin, null, false);
	}

	public FlushOperation(
			TableDescriptor tableDescriptor,
			MutationKind kind,
			MutationOperation jdbcOperation,
			BindPlan bindPlan,
			int ordinal,
			String origin,
			boolean needsIdPrePhase) {
		this(tableDescriptor, kind, jdbcOperation, bindPlan, ordinal, origin, null, needsIdPrePhase);
	}

	public FlushOperation(
			TableDescriptor tableDescriptor,
			MutationKind kind,
			MutationOperation jdbcOperation,
			BindPlan bindPlan,
			int ordinal,
			String origin,
			StatementShapeKey shapeKey) {
		this(tableDescriptor, kind, jdbcOperation, bindPlan, ordinal, origin, shapeKey, false);
	}

	public FlushOperation(
			TableDescriptor tableDescriptor,
			MutationKind kind,
			MutationOperation jdbcOperation,
			BindPlan bindPlan,
			int ordinal,
			String origin,
			StatementShapeKey shapeKey,
			boolean needsIdPrePhase) {
		this.tableDescriptor = tableDescriptor;
		this.kind = kind;
		this.jdbcOperation = jdbcOperation;
		this.bindPlan = bindPlan;
		this.ordinal = ordinal;
		this.origin = origin;
		this.needsIdPrePhase = needsIdPrePhase;
		this.shapeKey = shapeKey == null ? determineShapeKey( tableDescriptor, kind, jdbcOperation ) : shapeKey;
	}

	private static StatementShapeKey determineShapeKey(
			TableDescriptor tableDescriptor,
			MutationKind kind,
			MutationOperation jdbcOperation) {
		return switch (kind) {
			case INSERT -> StatementShapeKey.forMutation( tableDescriptor.name(), MutationKind.INSERT, tableDescriptor, jdbcOperation );
			case UPDATE -> StatementShapeKey.forMutation( tableDescriptor.name(), MutationKind.UPDATE, tableDescriptor, jdbcOperation );
			case UPDATE_ORDER -> StatementShapeKey.forMutation( tableDescriptor.name(), MutationKind.UPDATE_ORDER, tableDescriptor, jdbcOperation );
			case DELETE -> StatementShapeKey.forMutation( tableDescriptor.name(), MutationKind.DELETE, tableDescriptor, jdbcOperation );
			case NO_OP -> StatementShapeKey.forNoOp(tableDescriptor.name());
		};
	}

	public TableDescriptor getMutatingTableDescriptor() {
		return tableDescriptor;
	}

	public String getTableExpression() {
		return tableDescriptor.name();
	}

	public MutationKind getKind() {
		return kind;
	}

	public StatementShapeKey getShapeKey() {
		return shapeKey;
	}

	public void disableBatching() {
		batchingDisabled = true;
	}

	public boolean isBatchingDisabled() {
		return batchingDisabled;
	}

	public MutationOperation getJdbcOperation() {
		return jdbcOperation;
	}

	/// Replace the statement before binding, when values captured during planning
	/// no longer permit its use. Subsequent batching uses the replacement's shape.
	public void setJdbcOperation(MutationOperation jdbcOperation, StatementShapeKey shapeKey) {
		this.jdbcOperation = jdbcOperation;
		this.shapeKey = shapeKey == null ? determineShapeKey( tableDescriptor, kind, jdbcOperation ) : shapeKey;
	}

	public BindPlan getBindPlan() {
		return bindPlan;
	}

	public OperationResultChecker getOperationResultChecker() {
		return bindPlan.hasOperationResultChecker() ? this : null;
	}

	@Override
	public boolean checkResult(
			int affectedRowCount,
			PreparedStatement statement,
			int batchPosition,
			String sqlString,
			SessionFactoryImplementor sessionFactory) throws SQLException {
		return checkResult( affectedRowCount, statement, batchPosition, sqlString, sessionFactory, null );
	}

	@Override
	public boolean checkResult(
			int affectedRowCount,
			PreparedStatement statement,
			int batchPosition,
			String sqlString,
			SessionFactoryImplementor sessionFactory,
			Set<EntityKey> verifiedRows) throws SQLException {
		bindPlan.checkReferencedRows( affectedRowCount, verifiedRows );
		return bindPlan.checkResult( this, affectedRowCount, statement, batchPosition, sqlString, sessionFactory );
	}

	@Override
	public boolean requiresMatchedRow() {
		return bindPlan.requiresMatchedRow();
	}

	public BindingPatch getBindingPatch() {
		return bindingPatch;
	}

	public Map<String, Object> getIntendedFkValues() {
		return intendedFkValues == null ? Map.of() : intendedFkValues;
	}

	public Map<String, Object> getIntendedUniqueValues() {
		return intendedUniqueValues == null ? Map.of() : intendedUniqueValues;
	}

	public boolean hasIntendedFkValues() {
		return intendedFkValues != null && !intendedFkValues.isEmpty();
	}

	public boolean hasIntendedUniqueValues() {
		return intendedUniqueValues != null && !intendedUniqueValues.isEmpty();
	}

	public boolean hasIntendedFkValue(String column) {
		return intendedFkValues != null && intendedFkValues.containsKey( column );
	}

	public boolean hasIntendedUniqueValue(String column) {
		return intendedUniqueValues != null && intendedUniqueValues.containsKey( column );
	}

	public void addIntendedFkValue(String column, Object value) {
		if ( intendedFkValues == null ) {
			intendedFkValues = new LinkedHashMap<>();
		}
		intendedFkValues.put( column, value );
	}

	public void addIntendedUniqueValue(String column, Object value) {
		if ( intendedUniqueValues == null ) {
			intendedUniqueValues = new LinkedHashMap<>();
		}
		intendedUniqueValues.put( column, value );
	}

	public Object getCachedInsertValuesAnalysis() {
		return cachedValuesAnalysis;
	}

	public Object getCachedTableInclusionChecker() {
		return cachedTableInclusionChecker;
	}

	public int getOrdinal() {
		return ordinal;
	}

	public String getOrigin() {
		return origin;
	}

	public boolean needsIdPrePhase() {
		return needsIdPrePhase;
	}

	public void setBindingPatch(BindingPatch bindingPatch) {
		this.bindingPatch = bindingPatch;
	}

	public void setCachedInsertValuesAnalysis(ValuesAnalysis cachedInsertValuesAnalysis) {
		// todo (GraphBasedActionQueue) : does this ever change after we calculate them in the decomposer?
		this.cachedValuesAnalysis = cachedInsertValuesAnalysis;
	}

	public void setCachedTableInclusionChecker(Object cachedTableInclusionChecker) {
		// todo (GraphBasedActionQueue) : does this ever change after we calculate them in the decomposer?
		this.cachedTableInclusionChecker = cachedTableInclusionChecker;
	}

	public void setOrdinal(int ordinal) {
		this.ordinal = ordinal;
	}

	public void setOrigin(String origin) {
		this.origin = origin;
	}

	public PostExecutionCallback getPostExecutionCallback() {
		return postExecutionCallback;
	}

	public PreExecutionCallback getPreExecutionCallback() {
		return preExecutionCallback;
	}

	/// Operations whose execution and result checking must precede this operation.
	public List<FlushOperation> getExecutionPrerequisites() {
		return executionPrerequisites;
	}

	public void addExecutionPrerequisite(FlushOperation prerequisite) {
		if ( prerequisite != null && !executionPrerequisites.contains( prerequisite ) ) {
			if ( executionPrerequisites.isEmpty() ) {
				executionPrerequisites = new ArrayList<>( 2 );
			}
			executionPrerequisites.add( prerequisite );
		}
	}

	public OperationExecutionMonitor getExecutionMonitor() {
		return executionMonitor;
	}

	public void setExecutionMonitor(OperationExecutionMonitor executionMonitor) {
		this.executionMonitor = executionMonitor;
	}

	public CollectionMutationCompletion getCollectionMutationCompletion() {
		return collectionMutationCompletion;
	}

	public CollectionMutationId getCollectionMutationId() {
		return collectionMutationCompletion == null ? null : collectionMutationCompletion.getId();
	}

	public void setCollectionMutationCompletion(CollectionMutationCompletion collectionMutationCompletion) {
		this.collectionMutationCompletion = collectionMutationCompletion;
	}

	public boolean isCollectionMutationFixupReserved() {
		return collectionMutationFixupReserved;
	}

	public void setCollectionMutationFixupReserved(boolean collectionMutationFixupReserved) {
		this.collectionMutationFixupReserved = collectionMutationFixupReserved;
	}

	public void setPreExecutionCallback(PreExecutionCallback preExecutionCallback) {
		this.preExecutionCallback = preExecutionCallback;
	}

	public boolean isExecutionSkipped() {
		return executionSkipped;
	}

	public void setExecutionSkipped(boolean executionSkipped) {
		this.executionSkipped = executionSkipped;
	}

	public void setPostExecutionCallback(PostExecutionCallback postExecutionCallback) {
		if ( this.postExecutionCallback == null ) {
			this.postExecutionCallback = postExecutionCallback;
		}
		else {
			this.postExecutionCallback = new ChainedPostExecutionCallback(
					this.postExecutionCallback,
					postExecutionCallback
			);
		}
	}

	/// Removes and returns the callback currently attached to this operation.
	public PostExecutionCallback takePostExecutionCallback() {
		final var callback = postExecutionCallback;
		postExecutionCallback = null;
		return callback;
	}
}
