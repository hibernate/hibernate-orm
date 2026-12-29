package org.hibernate.audit.spi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.Session;
import org.hibernate.annotations.Changelog;
import org.hibernate.audit.EntityTrackingChangesetListener;
import org.hibernate.audit.ModificationType;
import org.hibernate.audit.internal.BulkAuditReader;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.spi.Status;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.collection.mutation.CollectionAuditSupport;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.EntityAuditSupport;
import org.hibernate.persister.entity.mutation.EntityBulkAuditSupport;
import org.hibernate.persister.entity.mutation.EntityBulkChangeSupport;
import org.hibernate.persister.state.spi.MutationLog;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/**
 * Transaction-scoped queue for deferred audit row writes.
 * <p>
 * Mutation coordinators enqueue audit entries instead of writing
 * them inline during flush. An entry holds no entity state, since
 * an audit row is copied from a row which the database holds.
 * Entries are keyed by {@link EntityKey}. When the same entity
 * is modified multiple times within a transaction, entries are
 * merged according to the following merge rules:
 * <ul>
 *     <li>ADD + MOD -> ADD (with latest state)
 *     <li>ADD + DEL -> entries cancel out (no audit row)
 *     <li>MOD + MOD -> MOD (with latest state)
 *     <li>MOD + DEL -> DEL
 *     <li>DEL + ADD -> MOD (entity re-created with potentially different state)
 * </ul>
 * All audit rows (INSERT + optional REVEND UPDATE) are written by the
 * transaction owner after completion callbacks and shared-session flushes,
 * before the physical commit.
 *
 * @see EntityAuditSupport
 * @since 7.4
 */
public class AuditWorkQueue {
	private final AuditChangeSet<EntityAuditSupport, CollectionAuditWriter> changeSet = new AuditChangeSet<>();
	private @Nullable Map<CollectionKey, RemovalSnapshot> removalSnapshots;
	private @Nullable Map<CollectionKey, DereferencedCollection> dereferencedCollections;
	/// The entities of each audited hierarchy which mutation queries modified
	private final Map<EntityBulkAuditSupport, EntityBulkChangeSupport.Changes> bulkChanges = new LinkedHashMap<>();
	private Object changelog;
	private @Nullable Session changesetSession;

	/**
	 * Enqueue an audit entry for deferred writing. If an entry
	 * for the same entity already exists, the entries are merged.
	 *
	 * @param entityKey the entity key (reused from the persistence context)
	 * @param modificationType the modification type (ADD/MOD/DEL)
	 * @param support writes the audit rows of the entity
	 */
	public void enqueue(
			EntityKey entityKey,
			ModificationType modificationType,
			EntityAuditSupport support) {
		changeSet.addEntityChange( entityKey, modificationType, support );
	}

	/// The entities of the given audited hierarchy which mutation queries modified.
	@Internal
	public EntityBulkChangeSupport.Changes bulkChanges(EntityBulkAuditSupport support) {
		return bulkChanges.computeIfAbsent( support, s -> new EntityBulkChangeSupport.Changes() );
	}

	/// Log the changes to entities of the given hierarchy in its change log.
	private void logEntityChanges(
			EntityBulkAuditSupport support,
			EntityBulkChangeSupport.Changes bulkChanges,
			SharedSessionContractImplementor session) {
		final String rootEntityName = support.getRootPersister().getEntityName();
		final List<Object> ids = new ArrayList<>();
		final List<MutationLog.Change> kinds = new ArrayList<>();
		for ( var change : changeSet.removeEntityChanges(
				key -> key.getPersister().getRootEntityName().equals( rootEntityName ) ) ) {
			ids.add( change.entityKey().getIdentifier() );
			kinds.add( switch ( change.modificationType() ) {
				case ADD -> MutationLog.Change.CREATE;
				case MOD -> MutationLog.Change.UPDATE;
				case DEL -> MutationLog.Change.DELETE;
			} );
		}
		support.logEntityChanges( bulkChanges, ids, kinds, session );
	}

	public void indexedElementChanged(EntityEntry entry) {
		changeSet.addIndexedElementChange( entry, EntityPersister::getEntityAuditSupport );
	}

	/// A null snapshot means that the original collection was never loaded.
	public record RemovalSnapshot(@Nullable Object snapshot, boolean ownerDeleted) {
	}

	private record DereferencedCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull EntityEntry owner
	) {
		boolean ownerDeleted() {
			return owner.getStatus() == Status.GONE;
		}
	}

	/// Keep the first snapshot without recording a change to the collection or its owner.
	/// An owner deletion makes it relevant even if the owner is subsequently recreated.
	public boolean prepareRemovalSnapshot(
			@Nonnull CollectionPersister persister,
			@Nonnull Object id,
			@Nonnull PersistentCollection<?> collection,
			@Nullable EntityEntry owner,
			boolean dereferenced
	) {
		final var key = new CollectionKey( persister, id );
		if ( owner != null && owner.getStatus().isDeletedOrGone() ) {
			return markOwnerDeleted( key ) || changeSet.hasCollectionChange( key );
		}
		if ( !changeSet.hasCollectionChange( key ) ) {
			if ( removalSnapshots == null ) {
				removalSnapshots = new HashMap<>();
			}
			removalSnapshots.putIfAbsent( key, new RemovalSnapshot( collection.getStoredSnapshot(), false ) );
		}
		if ( dereferenced && owner != null ) {
			// A replacement supersedes this entry when its own change is enqueued.
			// A null reference leaves no wrapper for a later removal to act on.
			if ( dereferencedCollections == null ) {
				dereferencedCollections = new HashMap<>();
			}
			dereferencedCollections.put( key, new DereferencedCollection( persister, collection, owner ) );
		}
		return false;
	}

	private boolean markOwnerDeleted(@Nonnull CollectionKey key) {
		return removalSnapshots != null && removalSnapshots.computeIfPresent(
				key,
				(k, previous) -> new RemovalSnapshot( previous.snapshot(), true )
		) != null;
	}

	/// Both queues mark the owner's entry GONE once the delete has executed.
	/// A dereference alone must not produce a change to the collection or its owner.
	private void auditDereferencedCollections() {
		dereferencedCollections.forEach( (key, previous) -> {
			if ( previous.ownerDeleted() ) {
				markOwnerDeleted( key );
				final var persister = previous.persister();
				changeSet.addCollectionChange(
						persister,
						previous.collection(),
						key.getKey(),
						null,
						new CollectionAuditSupport( persister, persister.getFactory() ).getRemovalWriter()
				);
			}
		} );
	}

	@Nullable
	public RemovalSnapshot getRemovalSnapshot(@Nonnull CollectionPersister persister, @Nonnull Object ownerId) {
		if ( removalSnapshots == null ) {
			return null;
		}
		final var previous = removalSnapshots.get( new CollectionKey( persister, ownerId ) );
		return previous != null && previous.ownerDeleted() ? previous : null;
	}

	/**
	 * Enqueue a collection for deferred audit row writing.
	 * On first enqueue, the current snapshot is captured. Subsequent
	 * enqueues retain the latest collection wrapper; the diff is computed
	 * at transaction completion against the original snapshot.
	 *
	 * @param collectionPersister the collection persister
	 * @param collection the persistent collection
	 * @param collectionKey the value of the collection's foreign key
	 * @param originalSnapshot the collection snapshot before this flush
	 * @param writer callback to compute diff and write audit rows
	 * @param session the current session
	 */
	public void enqueueCollection(
			CollectionPersister collectionPersister,
			PersistentCollection<?> collection,
			Object collectionKey,
			Object originalSnapshot,
			CollectionAuditWriter writer,
			SharedSessionContractImplementor session) {
		if ( dereferencedCollections != null ) {
			final var key = new CollectionKey( collectionPersister, collectionKey );
			final var previous = dereferencedCollections.remove( key );
			if ( previous != null && previous.ownerDeleted() ) {
				// A new owner with the same key supersedes the removal.
				markOwnerDeleted( key );
			}
		}
		// Retain the first snapshot and the last wrapper, including across shared sessions.
		changeSet.addCollectionChange( collectionPersister, collection, collectionKey, originalSnapshot, writer );

		final var ownerChange = CollectionAuditSupport.resolveOwnerAuditChange(
				collectionPersister, collectionKey, collection, session );
		if ( ownerChange != null ) {
			changeSet.addEntityChange( ownerChange.entityKey(), ModificationType.MOD, ownerChange.ownerMutationSupport() );
		}
	}

	/**
	 * Store the changelog entity and the child session used to
	 * persist it. The child session is kept open for deferred
	 * flush of {@code @ElementCollection} changes (e.g.
	 * {@link Changelog.ModifiedEntities @ModifiedEntities}).
	 * Called from {@link ChangelogSupplier#generateIdentifier}.
	 */
	public void setChangesetContext(Object changelog, Session changesetSession) {
		this.changelog = changelog;
		this.changesetSession = changesetSession;
	}

	/// Write the merged audit changes after all participating sessions have flushed.
	public void writeAuditRows(SharedSessionContractImplementor session) {
		try {
			if ( dereferencedCollections != null ) {
				auditDereferencedCollections();
			}
			if ( !bulkChanges.isEmpty() ) {
				bulkChanges.entrySet().removeIf( entry -> entry.getKey().discardIfEmpty( entry.getValue(), session ) );
			}
			if ( changeSet.isEmpty() && bulkChanges.isEmpty() ) {
				return;
			}
			// Resolve once at execution, independently of which kind of work was enqueued first.
			final var trackingListener = resolveTrackingListener( session );
			// The changes to entities of hierarchies which mutation queries modified
			// are written with the entities in their change logs.
			for ( var entry : bulkChanges.entrySet() ) {
				logEntityChanges( entry.getKey(), entry.getValue(), session );
			}
			final var entityChanges = changeSet.entityChanges();
			// Entity audit rows first
			for ( var entry : entityChanges ) {
				final var entityKey = entry.entityKey();
				entry.entityAuditHandler().writeModification(
						entityKey.getIdentifier(),
						entry.modificationType(),
						session
				);
			}
			// Collection audit rows (diff original snapshot vs final state)
			final var collectionChanges = changeSet.collectionChanges();
			for ( var entry : collectionChanges ) {
				entry.collectionAuditHandler().writeCollectionAuditRows(
						entry.collection(),
						entry.ownerId(),
						entry.originalSnapshot(),
						session
				);
			}
			final var bulkEntityChanges = writeBulkAuditRows(
					trackingListener != null,
					!collectionChanges.isEmpty(),
					session
			);
			if ( trackingListener != null ) {
				// Complete every audit write before notifying listeners, including the final JDBC batch.
				session.getJdbcCoordinator().executeBatch();
				for ( var entry : entityChanges ) {
					final var entityKey = entry.entityKey();
					trackingListener.entityChanged(
							entityKey.getPersister().getMappedClass(),
							entityKey.getIdentifier(),
							entry.modificationType(),
							changelog
					);
				}
				for ( var change : bulkEntityChanges.changes() ) {
					trackingListener.entityChanged(
							change.entity().getMappedClass(),
							change.id(),
							change.modificationType(),
							changelog
					);
				}
			}
			// Populate @ModifiedEntities on the changelog entity
			populateModifiedEntityNames( bulkEntityChanges.entityNames(), session );
			for ( var entry : bulkChanges.entrySet() ) {
				entry.getKey().clear( entry.getValue(), session );
			}
		}
		catch (RuntimeException | Error failure) {
			EntityBulkChangeSupport.dropLocalLogsAfterFailure( bulkChanges, session, failure );
			throw failure;
		}
		finally {
			clear();
		}
	}

	private record BulkAuditResult(List<BulkAuditReader.Change> changes, Set<String> entityNames) {
		private static final BulkAuditResult EMPTY = new BulkAuditResult( List.of(), Set.of() );
	}

	/// Write the audit rows of the hierarchies modified by mutation queries.
	private BulkAuditResult writeBulkAuditRows(
			boolean tracking,
			boolean hasCollectionChanges,
			SharedSessionContractImplementor session
	) {
		if ( bulkChanges.isEmpty() ) {
			return BulkAuditResult.EMPTY;
		}
		// The audit rows of the collections of removed entities are replaced.
		session.getJdbcCoordinator().executeBatch();
		for ( var entry : bulkChanges.entrySet() ) {
			entry.getKey().writeAuditRows( entry.getValue(), hasCollectionChanges, session );
		}
		final boolean names = hasModifiedEntitiesProperty( session );
		return tracking || names ? readBulkEntityChanges( tracking, names, session ) : BulkAuditResult.EMPTY;
	}

	/// Only a tracking listener needs the identity and modification type of every
	/// entity. For @ModifiedEntities alone, ask the database for distinct types.
	private BulkAuditResult readBulkEntityChanges(
			boolean tracking,
			boolean names,
			SharedSessionContractImplementor session) {
		session.getJdbcCoordinator().executeBatch();
		final Object changesetId = session.getCurrentChangesetIdentifier();
		final List<BulkAuditReader.Change> changes = tracking ? new ArrayList<>() : List.of();
		final Set<String> entityNames = names ? new HashSet<>() : Set.of();
		for ( var support : bulkChanges.keySet() ) {
			final var reader = new BulkAuditReader( support.getRootPersister(), tracking );
			final var rows = reader.read( changesetId, session );
			if ( tracking ) {
				changes.addAll( rows );
			}
			if ( names ) {
				for ( var row : rows ) {
					entityNames.add( row.entity().getEntityName() );
				}
			}
		}
		return new BulkAuditResult( changes, entityNames );
	}

	private static boolean hasModifiedEntitiesProperty(SharedSessionContractImplementor session) {
		final var supplier = ChangelogSupplier.resolve( session.getFactory().getServiceRegistry() );
		return supplier != null && supplier.getModifiedEntitiesProperty() != null;
	}

	/// Discard pending work when writing finishes or the owning transaction completes.
	@Internal
	public void clear() {
		changeSet.clear();
		removalSnapshots = null;
		dereferencedCollections = null;
		bulkChanges.clear();
		changelog = null;
		changesetSession = null;
	}

	private void populateModifiedEntityNames(
			Set<String> bulkEntityNames,
			SharedSessionContractImplementor session) {
		// All entity changes may have canceled, leaving only empty collection work.
		if ( changelog == null ) {
			return;
		}
		final var supplier = ChangelogSupplier.resolve( session.getFactory().getServiceRegistry() );
		if ( supplier != null && supplier.getModifiedEntitiesProperty() != null ) {
			final var persister = session.getEntityPersister(
					supplier.getChangelogClass().getName(),
					changelog
			);
			final var attr = persister.findAttributeMapping( supplier.getModifiedEntitiesProperty() );
			//noinspection unchecked
			var entityNames = (Set<String>) persister.getValue( changelog, attr.getStateArrayPosition() );
			if ( entityNames == null ) {
				entityNames = new HashSet<>();
				persister.setValue( changelog, attr.getStateArrayPosition(), entityNames );
			}
			for ( var change : changeSet.entityChanges() ) {
				entityNames.add( change.entityKey().getEntityName() );
			}
			entityNames.addAll( bulkEntityNames );
			castNonNull( changesetSession ).flush();
		}
	}

	private static EntityTrackingChangesetListener resolveTrackingListener(
			SharedSessionContractImplementor session) {
		final var supplier = ChangelogSupplier.resolve( session.getFactory().getServiceRegistry() );
		if ( supplier != null && supplier.getListener() instanceof EntityTrackingChangesetListener etrl ) {
			return etrl;
		}
		return null;
	}
}
