package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Nullable;

import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.audit.ModificationType;
import org.hibernate.audit.spi.CollectionAuditWriter;
import org.hibernate.collection.spi.PersistentArrayHolder;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.jdbc.batch.internal.BasicBatchKey;
import org.hibernate.engine.jdbc.mutation.spi.MutationExecutorService;
import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.mutation.EntityAuditSupport;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.type.Type;

import static org.hibernate.persister.collection.mutation.AuditCollectionHelper.isIndexedElementCollection;

/// Shared diffing, execution, and binding support for audited collection row mutations.
///
/// Like [EntityAuditSupport], this type keeps audit operation construction
/// queue-neutral. Both queues enqueue its [CollectionAuditWriter]s, which write
/// the rows at transaction completion through the normal mutation executor, so
/// the JDBC batch of each collection role is shared across collection owners.
/// This type also owns collection-row diffing and owner-entity audit-change
/// resolution because those are audit semantics shared by both queues.
///
/// The main invariants guarded here are:
///
/// - Collection audit rows are derived from the collection's original snapshot
/// and final in-memory state.
/// - Row identity is delegated to `AuditCollectionRowMutationHelper` so keyed,
/// indexed, identifier, element, and one-to-many join-column shapes bind
/// consistently.
/// - Validity-strategy transaction-end updates match the collection row identity
/// and restrict on `REVEND is null`. Indexed element values are not part of that identity.
/// - Owner entity `MOD` audit changes are resolved here as logical audit
/// changes, not by teaching collection coordinators about graph execution.
///
/// @author Steve Ebersole
/// @since 8.0
@org.hibernate.Internal
public class CollectionAuditSupport {

	/// One row-level collection audit change.
	///
	/// The raw entry is the collection entry used by the collection wrapper and
	/// row mutation helper. For snapshot-map deletes, such as identifier bags, it
	/// may be the snapshot `Map.Entry` so the original row identifier remains
	/// available for transaction-end binding.
	///
	/// The position is the collection-entry iteration position used by collection
	/// wrappers when resolving identifiers or indexes.
	public record AuditCollectionChange(
			Object rawEntry,
			int position,
			ModificationType modificationType) {
	}

	/// Owning entity audit change implied by a collection mutation.
	///
	/// Collection row audit changes are accompanied by a logical owner `MOD`
	/// audit change when the owner is itself audited and can be resolved from the
	/// session.
	public record OwnerAuditChange(
			EntityKey entityKey,
			EntityAuditSupport ownerMutationSupport) {
	}


	private final CollectionMutationTarget mutationTarget;
	private final AuditCollectionHelper auditHelper;
	private final MutationExecutorService mutationExecutorService;
	private final BasicBatchKey auditBatchKey;
	private final BasicBatchKey transactionEndBatchKey;
	private final CollectionAuditWriter changeWriter =
			(collection, ownerId, originalSnapshot, session) ->
					writeAuditRows( collection, ownerId, originalSnapshot, false, session );
	private final CollectionAuditWriter removalWriter =
			(collection, ownerId, originalSnapshot, session) ->
					writeAuditRows( collection, ownerId, originalSnapshot, true, session );

	public CollectionAuditSupport(
			@Nonnull CollectionMutationTarget mutationTarget,
			@Nonnull SessionFactoryImplementor sessionFactory,
			@Nullable boolean[] indexColumnIsSettable,
			@Nonnull boolean[] elementColumnIsSettable,
			@Nonnull AuditMapping auditMapping) {
		this.mutationTarget = mutationTarget;
		mutationExecutorService = sessionFactory.getServiceRegistry().getService( MutationExecutorService.class );
		auditBatchKey = new BasicBatchKey( mutationTarget.getRolePath() + "#AUDIT_INSERT" );
		transactionEndBatchKey = new BasicBatchKey( mutationTarget.getRolePath() + "#AUDIT_TRANSACTION_END" );
		this.auditHelper = new AuditCollectionHelper(
				mutationTarget,
				sessionFactory,
				indexColumnIsSettable,
				elementColumnIsSettable,
				auditMapping
		);
	}

	@Nonnull
	public CollectionMutationTarget getMutationTarget() {
		return mutationTarget;
	}

	/// Writes the audit rows of a collection which still exists at transaction completion.
	@Nonnull
	public CollectionAuditWriter getChangeWriter() {
		return changeWriter;
	}

	/// Writes the audit rows of a removed collection, comparing its first snapshot
	/// with an empty final collection.
	@Nonnull
	public CollectionAuditWriter getRemovalWriter() {
		return removalWriter;
	}

	/// Resolve the collection snapshot before flush replaces it.
	@Nullable
	public static Object resolveSnapshot(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object id,
			@Nonnull SharedSessionContractImplementor session) {
		final var persistenceContext = session.getPersistenceContextInternal();
		final var collectionEntry = persistenceContext.getCollectionEntry( collection );
		if ( collectionEntry != null && collectionEntry.getLoadedPersister() != null ) {
			return collection.getStoredSnapshot();
		}
		else if ( collection instanceof PersistentArrayHolder<?> ) {
			// Array holders are newly wrapped references; retrieve the previous wrapper's snapshot.
			final var oldCollection = persistenceContext.getCollection( new CollectionKey( persister, id ) );
			return oldCollection != null ? oldCollection.getStoredSnapshot() : null;
		}
		return null;
	}

	/// Resolve the owning entity change implied by an audited collection change.
	///
	/// Collection audit rows record the row-level changes, while the
	/// owning entity receives a MOD audit row so revision queries can see that the
	/// association changed. The collection key can refer to a unique property of the owner.
	/// If the owner cannot be resolved, no owner MOD change is produced; the
	/// collection row audit work can still be recorded.
	@Nullable
	public static OwnerAuditChange resolveOwnerAuditChange(
			@Nonnull CollectionPersister persister,
			@Nonnull Object collectionKey,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull SharedSessionContractImplementor session) {
		final var declaringPersister = persister.getOwnerEntityPersister();
		if ( declaringPersister.getEntityAuditSupport() == null ) {
			return null;
		}
		final var context = session.getPersistenceContextInternal();
		final var managedOwner = context.getCollectionOwner( collectionKey, persister, collection );
		final var owner = managedOwner != null ? managedOwner : collection.getOwner();
		if ( owner == null ) {
			return null;
		}
		final var ownerEntry = context.getEntry( owner );
		if ( ownerEntry != null && ownerEntry.getStatus().isDeletedOrGone() ) {
			return null;
		}
		// The owner may be an instance of a subclass of the entity declaring the collection,
		// and the audit row must be written with that subclass's audit support
		final var ownerPersister = ownerEntry != null
				? ownerEntry.getPersister()
				: declaringPersister.getSubclassEntityPersister( owner, session.getFactory() );
		final var ownerMutationSupport = ownerPersister.getEntityAuditSupport();
		if ( ownerMutationSupport == null ) {
			return null;
		}
		final var ownerKey = session.generateEntityKey( ownerPersister.getIdentifier( owner, session ), ownerPersister );
		return new OwnerAuditChange( ownerKey, ownerMutationSupport );
	}

	@Nonnull
	AuditCollectionRowMutationHelper getRowMutationHelper() {
		return auditHelper.getRowMutationHelper();
	}

	@Nullable
	public MutationOperationGroup getAuditInsertOperationGroup() {
		return auditHelper.getAuditInsertOperationGroup();
	}

	@Nullable
	public MutationOperationGroup getTransactionEndUpdateGroup() {
		return auditHelper.getTransactionEndUpdateGroup();
	}

	/// Write the net collection changes through the mutation executor.
	private void writeAuditRows(PersistentCollection<?> collection, Object ownerId, Object originalSnapshot,
			boolean removed, SharedSessionContractImplementor session) {
		final var operationGroup = getAuditInsertOperationGroup();
		if ( operationGroup == null ) {
			return;
		}
		final var changes = resolveChanges( collection, originalSnapshot, removed );
		final var updateGroup = getTransactionEndUpdateGroup();
		if ( updateGroup != null && !changes.isEmpty() ) {
			final var executor = mutationExecutorService.createExecutor( () -> transactionEndBatchKey, updateGroup, session );
			try {
				for ( var change : changes ) {
					bindTransactionEndValues( collection, ownerId, change, session, executor.getJdbcValueBindings() );
					// New elements have no previous audit row to close.
					executor.execute( null, null, null, (statement, count, position) -> true, session );
				}
			}
			finally {
				executor.release();
			}
		}
		if ( !changes.isEmpty() ) {
			final var executor = mutationExecutorService.createExecutor( () -> auditBatchKey, operationGroup, session );
			try {
				for ( var change : changes ) {
					bindAuditInsertValues( collection, ownerId, change, session, executor.getJdbcValueBindings() );
					executor.execute( change.rawEntry(), null, null, null, session );
				}
			}
			finally {
				executor.release();
			}
		}
	}

	/// Resolve a removal from the original snapshot, so intermediate additions cancel
	/// and elements removed by an earlier flush still receive a deletion audit row.
	public List<AuditCollectionChange> resolveChanges(
			PersistentCollection<?> collection, Object originalSnapshot, boolean removed) {
		return removed ? removedChanges( originalSnapshot ) : resolveChanges( collection, originalSnapshot );
	}

	private static List<AuditCollectionChange> removedChanges(@Nullable Object snapshot) {
		if ( snapshot == null ) {
			return List.of();
		}
		final List<AuditCollectionChange> changes = new ArrayList<>();
		if ( snapshot instanceof Map<?, ?> map ) {
			int position = 0;
			for ( var entry : map.entrySet() ) {
				if ( entry.getValue() != null ) {
					changes.add( new AuditCollectionChange( entry, position, ModificationType.DEL ) );
				}
				position++;
			}
		}
		else if ( snapshot instanceof Collection<?> entries ) {
			int position = 0;
			for ( var entry : entries ) {
				if ( entry != null ) {
					changes.add( new AuditCollectionChange( entry, position, ModificationType.DEL ) );
				}
				position++;
			}
		}
		else {
			for ( int position = 0; position < Array.getLength( snapshot ); position++ ) {
				final var entry = Array.get( snapshot, position );
				if ( entry != null ) {
					changes.add( new AuditCollectionChange( entry, position, ModificationType.DEL ) );
				}
			}
		}
		return changes;
	}

	@Nonnull
	public List<AuditCollectionChange> resolveChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nullable Object originalSnapshot) {
		final var collectionDescriptor = mutationTarget.getTargetPart().getCollectionDescriptor();
		if ( originalSnapshot == null ) {
			final List<AuditCollectionChange> changes = new ArrayList<>();
			final var entries = collection.entries( collectionDescriptor );
			int entryCount = 0;
			while ( entries.hasNext() ) {
				changes.add( new AuditCollectionChange( entries.next(), entryCount++, ModificationType.ADD ) );
			}
			return changes;
		}
		return computeCollectionChanges( collection, collectionDescriptor, originalSnapshot );
	}

	/// Bind values for one legacy collection audit INSERT.
	///
	/// The [AuditCollectionChange#rawEntry()] is passed through unchanged so
	/// the row mutation helper can use the collection wrapper's normal row access
	/// methods for list, map, id-bag, element, and association rows.
	public void bindAuditInsertValues(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object ownerId,
			@Nonnull AuditCollectionChange change,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull JdbcValueBindings jdbcValueBindings) {
		getRowMutationHelper().bindInsertValues(
				collection,
				ownerId,
				change.rawEntry(),
				change.position(),
				change.modificationType(),
				session,
				jdbcValueBindings
		);
	}

	/// Bind values for one legacy validity-strategy transaction-end UPDATE.
	///
	/// The UPDATE closes the previous audit row for the same collection row
	/// identity. Zero affected rows are tolerated by callers because a row being
	/// added for the first time has no previous audit row to close.
	public void bindTransactionEndValues(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object ownerId,
			@Nonnull AuditCollectionChange change,
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull JdbcValueBindings jdbcValueBindings) {
		final var tableName = auditHelper.getAuditTableMapping().getTableName();
		final var txId = session.getCurrentChangesetIdentifier();
		final var auditMapping = mutationTarget.getTargetPart().getAuditMapping();
		final var collectionTableName = mutationTarget.getCollectionTableMapping().getTableName();
		final var revEndMapping = auditMapping.getInvalidatingChangesetIdMapping( collectionTableName );

		if ( !auditHelper.useServerTransactionTimestamps() ) {
			jdbcValueBindings.bindValue( txId, tableName, revEndMapping.getSelectionExpression(), ParameterUsage.SET );
		}

		getRowMutationHelper().bindRestrictValues(
				collection,
				ownerId,
				change.rawEntry(),
				change.position(),
				session,
				jdbcValueBindings
		);
	}

	/// Compute row-level audit changes for an existing collection.
	///
	/// Indexed collections compare by index/key, identifier bags by row id,
	/// and other collections by element type equality. The resulting
	/// changes describe audit rows, independently of SQL DML operations. Indexed
	/// element collections record MOD for changed slot values; other replacements
	/// are represented as both a DEL of the old row and an ADD of the new row.
	@Nonnull
	private List<AuditCollectionChange> computeCollectionChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister collectionDescriptor,
			@Nonnull Object snapshot) {
		final Type elementType = collectionDescriptor.getElementType();
		if ( collectionDescriptor.hasIndex() ) {
			return snapshot instanceof Map<?, ?> ?
					computeMapChanges( collection, collectionDescriptor, (Map<?, ?>) snapshot, elementType ) :
					computeListChanges( collection, collectionDescriptor, snapshot, elementType );
		}
		else if ( snapshot instanceof Map<?, ?> snapshotMap ) {
			return collectionDescriptor.getAttributeMapping().getIdentifierDescriptor() != null
					? computeIdBagChanges( collection, collectionDescriptor, snapshotMap, elementType )
					: computeUnindexedChanges( collection, collectionDescriptor, snapshotMap.values(), elementType );
		}
		return computeUnindexedChanges( collection, collectionDescriptor, (Collection<?>) snapshot, elementType );
	}

	@Nonnull
	private List<AuditCollectionChange> computeMapChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister collectionDescriptor,
			@Nonnull Map<?, ?> snapshot,
			@Nonnull Type elementType) {
		final List<AuditCollectionChange> changes = new ArrayList<>();
		final var currentMap = (Map<?, ?>) collection;
		final boolean indexedElements = isIndexedElementCollection( collectionDescriptor.getAttributeMapping() );

		final var entries = collection.entries( collectionDescriptor );
		int i = 0;
		while ( entries.hasNext() ) {
			final var entry = (Map.Entry<?, ?>) entries.next();
			if ( entry.getValue() != null ) {
				final Object snapshotValue = snapshot.get( entry.getKey() );
				if ( snapshotValue == null || !elementType.isSame( entry.getValue(), snapshotValue ) ) {
					changes.add( new AuditCollectionChange( entry, i,
							snapshotValue != null && indexedElements ? ModificationType.MOD : ModificationType.ADD ) );
				}
			}
			i++;
		}

		for ( var entry : snapshot.entrySet() ) {
			if ( entry.getValue() != null ) {
				final Object currentValue = currentMap.get( entry.getKey() );
				if ( currentValue == null || !indexedElements && !elementType.isSame( entry.getValue(), currentValue ) ) {
					changes.add( new AuditCollectionChange( entry, i++, ModificationType.DEL ) );
				}
			}
		}

		return changes;
	}

	@Nonnull
	private List<AuditCollectionChange> computeListChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister collectionDescriptor,
			@Nonnull Object snapshot,
			@Nonnull Type elementType) {
		final List<AuditCollectionChange> changes = new ArrayList<>();
		final List<?> snapshotList = snapshot instanceof List<?> list ? list : null;
		final int snapshotSize = snapshotList != null ? snapshotList.size() : Array.getLength( snapshot );
		final boolean indexedElements = isIndexedElementCollection( collectionDescriptor.getAttributeMapping() );

		final var entries = collection.entries( collectionDescriptor );
		int i = 0;
		while ( entries.hasNext() ) {
			final Object current = collection.getElement( entries.next() );
			final Object old = i < snapshotSize ? ( snapshotList != null ? snapshotList.get( i ) : Array.get( snapshot, i ) ) : null;
			final boolean same = current != null && old != null && elementType.isSame( current, old );
			if ( current != null && !same ) {
				changes.add( new AuditCollectionChange( current, i,
						old != null && indexedElements ? ModificationType.MOD : ModificationType.ADD ) );
			}
			if ( old != null && !same && ( current == null || !indexedElements ) ) {
				changes.add( new AuditCollectionChange( old, i, ModificationType.DEL ) );
			}
			i++;
		}

		for ( ; i < snapshotSize; i++ ) {
			final Object old = snapshotList != null ? snapshotList.get( i ) : Array.get( snapshot, i );
			if ( old != null ) {
				changes.add( new AuditCollectionChange( old, i, ModificationType.DEL ) );
			}
		}

		return changes;
	}

	@Nonnull
	private List<AuditCollectionChange> computeUnindexedChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister collectionDescriptor,
			@Nonnull Collection<?> snapshotElements,
			@Nonnull Type elementType) {
		final var remaining = new ArrayList<>( snapshotElements );
		final List<AuditCollectionChange> changes = new ArrayList<>();

		final var entries = collection.entries( collectionDescriptor );
		int i = 0;
		while ( entries.hasNext() ) {
			final Object entry = entries.next();
			final Object element = collection.getElement( entry );
			if ( element != null ) {
				boolean matched = false;
				for ( var it = remaining.iterator(); it.hasNext(); ) {
					if ( elementType.isSame( element, it.next() ) ) {
						it.remove();
						matched = true;
						break;
					}
				}
				if ( !matched ) {
					changes.add( new AuditCollectionChange( entry, i, ModificationType.ADD ) );
				}
			}
			i++;
		}

		for ( var element : remaining ) {
			changes.add( new AuditCollectionChange( element, i++, ModificationType.DEL ) );
		}

		return changes;
	}

	@Nonnull
	private List<AuditCollectionChange> computeIdBagChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister collectionDescriptor,
			@Nonnull Map<?, ?> snapshot,
			@Nonnull Type elementType
	) {
		// Equal elements may belong to different rows. Keep each unmatched id for its deletion.
		final var remaining = new HashMap<>( snapshot );
		final var changes = new ArrayList<AuditCollectionChange>();
		final var entries = collection.entries( collectionDescriptor );
		int i = 0;
		while ( entries.hasNext() ) {
			final var entry = entries.next();
			final var element = collection.getElement( entry );
			if ( element != null ) {
				final var id = collection.getIdentifier( entry, i );
				final var previous = remaining.get( id );
				if ( previous != null && elementType.isSame( element, previous ) ) {
					remaining.remove( id );
				}
				else {
					changes.add( new AuditCollectionChange( entry, i, ModificationType.ADD ) );
				}
			}
			i++;
		}

		for ( var entry : remaining.entrySet() ) {
			changes.add( new AuditCollectionChange( entry, i++, ModificationType.DEL ) );
		}

		return changes;
	}
}
