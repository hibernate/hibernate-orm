package org.hibernate.action.queue.internal.decompose.collection;

import java.util.Set;

import org.hibernate.action.queue.spi.decompose.collection.CollectionJdbcOperations;

import org.hibernate.action.queue.internal.constraint.UniqueConstraint;
import org.hibernate.action.queue.internal.decompose.KeyLookup;
import org.hibernate.action.queue.spi.bind.BindPlan;
import org.hibernate.action.queue.spi.bind.OperationResultChecker;
import org.hibernate.action.queue.spi.bind.JdbcValueBindings;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;

/// Bind plan for a single collection row update.
///
/// @author Steve Ebersole
public class SingleRowUpdateBindPlan implements BindPlan {
	private final CollectionPersister persister;
	private final PersistentCollection<?> collection;
	private final Object key;
	private final Object entry;
	private final int entryIndex;
	private final CollectionJdbcOperations.Values updateRowValues;
	private final CollectionJdbcOperations.Restrictions updateRowRestrictions;
	private final KeyLookup.Reference[] keyReferences;

	public SingleRowUpdateBindPlan(
			CollectionPersister persister,
			PersistentCollection<?> collection,
			Object key,
			Object entry,
			int entryIndex,
			CollectionJdbcOperations.Values updateRowValues,
			CollectionJdbcOperations.Restrictions updateRowRestrictions) {
		this( persister, collection, key, entry, entryIndex, updateRowValues, updateRowRestrictions, null );
	}

	/// @param keyReferences the rows from which the statement reads foreign keys,
	/// or `null` if the given values and restrictions bind every key
	public SingleRowUpdateBindPlan(
			CollectionPersister persister,
			PersistentCollection<?> collection,
			Object key,
			Object entry,
			int entryIndex,
			CollectionJdbcOperations.Values updateRowValues,
			CollectionJdbcOperations.Restrictions updateRowRestrictions,
			KeyLookup.Reference[] keyReferences) {
		this.keyReferences = keyReferences;
		this.persister = persister;
		this.collection = collection;
		this.key = key;
		this.entry = entry;
		this.entryIndex = entryIndex;
		this.updateRowValues = updateRowValues;
		this.updateRowRestrictions = updateRowRestrictions;
	}

	@Override
	public Object getEntityInstance() {
		// Collection operations don't represent entity operations - they represent
		// the collection relationship (FK updates for one-to-many, join table rows for many-to-many).
		// Returning the element creates artificial dependencies that fragment batches.
		return null;
	}

	@Override
	public boolean requiresMatchedRow() {
		return keyReferences != null;
	}

	@Override
	public void checkReferencedRows(int affectedRowCount, Set<EntityKey> verifiedRows) {
		KeyLookup.verify( keyReferences, affectedRowCount, verifiedRows );
	}

	@Override
	public OperationResultChecker getOperationResultChecker() {
		// The statement matches no row when a row it reads is missing, which must not
		// pass. A collection row which is itself gone is accepted, as for any other
		// update of a collection row.
		return keyReferences == null ? null
				: (rowCount, statement, position, sql, factory) -> true;
	}

	@Override
	public Object[] getUniqueConstraintValues(
			UniqueConstraint constraint,
			SharedSessionContractImplementor session) {
		return CollectionUniqueKeyValueExtractor.extractValues(
				persister,
				collection,
				key,
				entry,
				entryIndex,
				constraint,
				session
		);
	}

	@Override
	public void bindValues(
			JdbcValueBindings valueBindings,
			FlushOperation flushOperation,
			SharedSessionContractImplementor session) {
		updateRowValues.applyValues( collection, key, entry, entryIndex, session, valueBindings );
		updateRowRestrictions.applyRestrictions( collection, key, entry, entryIndex, session, valueBindings );
	}

	@Override
	public String toString() {
		return "SingleRowUpdateBindPlan(" + collection.getRole() + ")";
	}
}
