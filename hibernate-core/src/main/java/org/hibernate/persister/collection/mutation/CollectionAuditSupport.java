package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.mutation.CollectionAuditRemoval;
import org.hibernate.persister.entity.mutation.EntityAuditSupport;
import org.hibernate.sql.model.MutationOperationGroup;
import org.hibernate.type.Type;

import static org.hibernate.engine.internal.Collections.isOwnerDeletedOrGone;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.internal.util.collections.CollectionHelper.linkedMapOfSize;
import static org.hibernate.metamodel.CollectionClassification.BAG;
import static org.hibernate.persister.collection.mutation.AuditCollectionHelper.isIndexedElementCollection;

/// Computes and executes audit mutations for collection rows.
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
/// - Row identity is delegated to [AuditCollectionHelper] so keyed,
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

	public CollectionAuditSupport(@Nonnull CollectionPersister persister, @Nonnull SessionFactoryImplementor factory) {
		this(
				(CollectionMutationTarget) persister,
				factory,
				persister.getIndexColumnIsSettable(),
				persister.getElementColumnIsSettable(),
				castNonNull( persister.getAttributeMapping().getAuditMapping() )
		);
	}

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

	/// With a non-nullable foreign key the collection cannot clear the key.
	/// Membership still ends when orphans are deleted or the owner is removed.
	public static boolean shouldAuditRemoval(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection
	) {
		return persister.needsRemove() || persister.hasOrphanDelete() || isOwnerDeletedOrGone( collection );
	}

	/// Clearing or replacing a collection with a non-nullable foreign key may
	/// discard the original snapshot without issuing any collection SQL. Save it
	/// in case the owner is later deleted, without initializing a lazy collection.
	/// Return whether a removal must be audited even if the current snapshot is empty.
	public static boolean prepareRemovalSnapshot(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nullable Object id,
			boolean dereferenced,
			@Nonnull SharedSessionContractImplementor session
	) {
		if ( id != null && persister.isOneToMany() && !persister.isInverse()
				&& persister.isRowInsertEnabled() && !persister.isRowDeleteEnabled()
				&& !persister.hasOrphanDelete() && persister.getAttributeMapping().getAuditMapping() != null ) {
			final var owner = collection.getOwner();
			final var entry = owner == null ? null : session.getPersistenceContextInternal().getEntry( owner );
			return session.getAuditWorkQueue().prepareRemovalSnapshot( persister, id, collection, entry, dereferenced );
		}
		return false;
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

	/// Write the net collection changes through the mutation executor.
	private void writeAuditRows(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object ownerId,
			@Nullable Object originalSnapshot,
			boolean removed,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var operationGroup = auditHelper.getAuditInsertOperationGroup();
		if ( operationGroup == null ) {
			return;
		}
		final var persister = mutationTarget.getTargetPart().getCollectionDescriptor();
		final var removal = session.getAuditWorkQueue().getRemovalSnapshot( persister, ownerId );
		final var snapshot = removal == null ? originalSnapshot : removal.snapshot();
		final var changes = resolveChanges( collection, snapshot, removed );
		final boolean hasChanges = !changes.isEmpty();
		if ( hasChanges ) {
			writeChanges( collection, ownerId, changes, persister, operationGroup, session );
		}
		if ( removal != null && snapshot == null ) {
			// The original collection was never loaded. Write any recreated memberships
			// first so that only the remaining old memberships receive a DEL.
			CollectionAuditRemoval.remove(
					persister,
					ownerId,
					hasChanges,
					auditHelper.getCurrentTimestampFunctionName(),
					session
			);
		}
	}

	private void writeChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object ownerId,
			@Nonnull List<AuditCollectionChange> changes,
			@Nonnull CollectionPersister persister,
			@Nonnull MutationOperationGroup operationGroup,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var updateGroup = auditHelper.getTransactionEndUpdateGroup();
		if ( updateGroup != null ) {
			final var closed = isBag( persister ) ? new HashSet<AuditKey>() : null;
			final var executor = mutationExecutorService.createExecutor( () -> transactionEndBatchKey, updateGroup, session );
			try {
				for ( var change : changes ) {
					// The first update closes every occurrence of this value.
					if ( closed != null && !closed.add( elementKey( persister, change.rawEntry() ) ) ) {
						continue;
					}
					auditHelper.bindTransactionEndValues(
							collection,
							ownerId,
							change,
							session,
							executor.getJdbcValueBindings()
					);
					// New elements have no previous audit row to close.
					executor.execute( null, null, null, (statement, count, position) -> true, session );
				}
			}
			finally {
				executor.release();
			}
		}
		final var executor = mutationExecutorService.createExecutor( () -> auditBatchKey, operationGroup, session );
		try {
			for ( var change : changes ) {
				auditHelper.bindInsertValues(
						collection,
						ownerId,
						change,
						session,
						executor.getJdbcValueBindings()
				);
				executor.execute( change.rawEntry(), null, null, null, session );
			}
		}
		finally {
			executor.release();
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
			int position = 0;
			while ( entries.hasNext() ) {
				final var entry = entries.next();
				if ( collection.entryExists( entry, position ) ) {
					changes.add( new AuditCollectionChange( entry, position, ModificationType.ADD ) );
				}
				position++;
			}
			return changes;
		}
		return computeCollectionChanges( collection, collectionDescriptor, originalSnapshot );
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
		if ( collectionDescriptor.hasIndex() ) {
			return snapshot instanceof Map<?, ?> ?
					computeMapChanges( collection, collectionDescriptor, (Map<?, ?>) snapshot ) :
					computeListChanges( collection, collectionDescriptor, snapshot );
		}
		else if ( snapshot instanceof Map<?, ?> snapshotMap ) {
			return collectionDescriptor.getAttributeMapping().getIdentifierDescriptor() != null
					? computeIdBagChanges( collection, collectionDescriptor, snapshotMap )
					: computeUnindexedChanges( collection, collectionDescriptor, snapshotMap.values() );
		}
		return isBag( collectionDescriptor )
				? computeBagChanges( collection, collectionDescriptor, (Collection<?>) snapshot )
				: computeUnindexedChanges( collection, collectionDescriptor, (Collection<?>) snapshot );
	}

	private static boolean isBag(@Nonnull CollectionPersister persister) {
		return persister.getCollectionSemantics().getCollectionClassification() == BAG;
	}

	/// After a flush and clear, the same entity may have different Java instances
	/// in the snapshot and the collection, even inside an embeddable.
	private static boolean isSameElement(
			@Nonnull CollectionPersister persister,
			@Nonnull Object element,
			@Nonnull Object other
	) {
		return persister.getElementType().isEqual( element, other, persister.getFactory() );
	}

	private record AuditKey(
			@Nonnull Type type,
			@Nonnull Object value,
			@Nonnull SessionFactoryImplementor factory
	) {
		@Override
		public boolean equals(@Nullable Object other) {
			return other instanceof AuditKey that
					&& type == that.type
					&& type.isEqual( value, that.value, factory );
		}

		@Override
		public int hashCode() {
			return type.getHashCode( value, factory );
		}
	}

	@Nonnull
	private static AuditKey elementKey(@Nonnull CollectionPersister persister, @Nonnull Object element) {
		return new AuditKey( persister.getElementType(), element, persister.getFactory() );
	}

	@Nullable
	private static Object mapEntryKey(@Nonnull CollectionPersister persister, @Nonnull Map.Entry<?, ?> entry) {
		// A derived @MapKey belongs to the element and may change without changing the association.
		if ( persister.getAttributeMapping().getIndexMetadata().getIndexPropertyName() != null ) {
			return elementKey( persister, entry.getValue() );
		}
		final var key = entry.getKey();
		final var type = persister.getIndexType();
		return key != null && type != null && ( type.isEntityType() || type.isComponentType() )
				? new AuditKey( type, key, persister.getFactory() )
				: key;
	}

	private static class Multiplicity {
		int before;
		int after;
	}

	/// The latest revision of a bag element must contain all its occurrences.
	/// When the count changes, replace the whole group of equal elements, leaving
	/// the history of every other element untouched.
	@Nonnull
	private static List<AuditCollectionChange> computeBagChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister persister,
			@Nonnull Collection<?> snapshot
	) {
		final var counts = new LinkedHashMap<AuditKey, Multiplicity>();
		for ( var element : snapshot ) {
			if ( element != null ) {
				counts.computeIfAbsent( elementKey( persister, element ), key -> new Multiplicity() ).before++;
			}
		}
		final var entries = collection.entries( persister );
		while ( entries.hasNext() ) {
			final var element = collection.getElement( entries.next() );
			if ( element != null ) {
				counts.computeIfAbsent( elementKey( persister, element ), key -> new Multiplicity() ).after++;
			}
		}
		final var changes = new ArrayList<AuditCollectionChange>();
		counts.forEach( (element, count) -> {
			if ( count.before != count.after ) {
				for ( int i = 0; i < count.before; i++ ) {
					changes.add( new AuditCollectionChange( element.value(), i, ModificationType.DEL ) );
				}
				for ( int i = 0; i < count.after; i++ ) {
					changes.add( new AuditCollectionChange( element.value(), i, ModificationType.ADD ) );
				}
			}
		} );
		return changes;
	}

	@Nonnull
	private List<AuditCollectionChange> computeMapChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister collectionDescriptor,
			@Nonnull Map<?, ?> snapshot) {
		final List<AuditCollectionChange> changes = new ArrayList<>();
		final boolean indexedElements = isIndexedElementCollection( collectionDescriptor.getAttributeMapping() );
		// Keep the original entries for deletes, matching entity keys by their mapped identity.
		final Map<Object, Map.Entry<?, ?>> remaining = linkedMapOfSize( snapshot.size() );
		for ( var entry : snapshot.entrySet() ) {
			if ( entry.getValue() != null ) {
				remaining.put( mapEntryKey( collectionDescriptor, entry ), entry );
			}
		}

		final var entries = collection.entries( collectionDescriptor );
		int i = 0;
		while ( entries.hasNext() ) {
			final var entry = (Map.Entry<?, ?>) entries.next();
			if ( entry.getValue() != null ) {
				final var key = mapEntryKey( collectionDescriptor, entry );
				final var previous = remaining.get( key );
				final boolean same = previous != null
						&& isSameElement( collectionDescriptor, entry.getValue(), previous.getValue() );
				if ( !same ) {
					final var action = previous != null && indexedElements ? ModificationType.MOD : ModificationType.ADD;
					changes.add( new AuditCollectionChange( entry, i, action ) );
				}
				if ( previous != null && ( same || indexedElements ) ) {
					remaining.remove( key );
				}
			}
			i++;
		}

		for ( var entry : remaining.values() ) {
			changes.add( new AuditCollectionChange( entry, i++, ModificationType.DEL ) );
		}

		return changes;
	}

	@Nonnull
	private List<AuditCollectionChange> computeListChanges(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull CollectionPersister collectionDescriptor,
			@Nonnull Object snapshot) {
		final List<AuditCollectionChange> changes = new ArrayList<>();
		final List<?> snapshotList = snapshot instanceof List<?> list ? list : null;
		final int snapshotSize = snapshotList != null ? snapshotList.size() : Array.getLength( snapshot );
		final boolean indexedElements = isIndexedElementCollection( collectionDescriptor.getAttributeMapping() );

		final var entries = collection.entries( collectionDescriptor );
		int i = 0;
		while ( entries.hasNext() ) {
			final Object current = collection.getElement( entries.next() );
			final Object old = i < snapshotSize ? ( snapshotList != null ? snapshotList.get( i ) : Array.get( snapshot, i ) ) : null;
			final boolean same = current != null && old != null && isSameElement( collectionDescriptor, current, old );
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
			@Nonnull Collection<?> snapshotElements) {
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
					if ( isSameElement( collectionDescriptor, element, it.next() ) ) {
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
			@Nonnull Map<?, ?> snapshot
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
				if ( previous != null && isSameElement( collectionDescriptor, element, previous ) ) {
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
