package org.hibernate.audit.spi;

import java.util.ArrayList;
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
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.CollectionAuditRemoval;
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

	/// The key is sufficient even if the original collection was never loaded
	/// or a later flush replaces the collection or deletes its owner.
	public void enqueueCollection(
			@Nonnull CollectionPersister persister,
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object collectionKey,
			@Nonnull CollectionAuditWriter writer,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var key = new CollectionKey( persister, collectionKey );
		final var owner = resolveOwnerKey( persister, collectionKey, collection, session );
		changeSet.addCollectionChange( persister, key, owner, writer );
	}

	/// Resolve the owning entity change implied by an audited collection change.
	///
	/// Collection audit rows record the row-level changes, while the
	/// owning entity receives a MOD audit row so revision queries can see that the
	/// association changed. The collection key can refer to a unique property of the owner.
	/// If the owner cannot be resolved, no owner MOD change is produced; the
	/// collection row audit work can still be recorded.
	@Nullable
	private static EntityKey resolveOwnerKey(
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
		if ( ownerPersister.getEntityAuditSupport() == null ) {
			return null;
		}
		return session.generateEntityKey( ownerPersister.getIdentifier( owner, session ), ownerPersister );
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
			if ( !bulkChanges.isEmpty() ) {
				bulkChanges.entrySet().removeIf( entry -> entry.getKey().discardIfEmpty( entry.getValue(), session ) );
			}
			if ( changeSet.isEmpty() && bulkChanges.isEmpty() ) {
				return;
			}
			// Resolve once at execution, independently of which kind of work was enqueued first.
			final var trackingListener = resolveTrackingListener( session );
			final var collectionChanges = changeSet.collectionChanges();
			for ( var change : collectionChanges ) {
				changeSet.resolveOwners( change );
				final var owners = change.collectionAuditHandler().writeCollectionAuditRows(
						change.persister(),
						change.owners(),
						needsChangelogCheck( session ),
						session
				);
				for ( var owner : owners ) {
					changeSet.addEntityChange( owner, ModificationType.MOD, owner.getPersister().getEntityAuditSupport() );
				}
			}
			// The changes to entities of hierarchies which mutation queries modified
			// are written with the entities in their change logs.
			for ( var entry : bulkChanges.entrySet() ) {
				logEntityChanges( entry.getKey(), entry.getValue(), session );
			}
			final var entityChanges = changeSet.entityChanges();
			final Set<EntityPersister> deletions = new HashSet<>();
			for ( var entry : entityChanges ) {
				final var entityKey = entry.entityKey();
				if ( entry.modificationType() == ModificationType.DEL ) {
					deletions.add( entityKey.getPersister() );
				}
				entry.entityAuditHandler().writeModification(
						entityKey.getIdentifier(),
						entry.modificationType(),
						session
				);
			}
			final var bulkEntityChanges = writeBulkAuditRows(
					trackingListener != null,
					!collectionChanges.isEmpty(),
					session
			);
			if ( !deletions.isEmpty() ) {
				session.getJdbcCoordinator().executeBatch();
				for ( var child : deletions ) {
					CollectionAuditRemoval.removeDeletedChildren( child, session );
				}
			}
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

	/// Requesting the first changeset id persists the changelog and invokes its listener.
	/// If only collections are pending, every mutation might have cancelled out.
	private boolean needsChangelogCheck(@Nonnull SharedSessionContractImplementor session) {
		return changelog == null && !changeSet.hasEntityChanges() && bulkChanges.isEmpty()
				&& ChangelogSupplier.resolve( session.getFactory().getServiceRegistry() ) != null;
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
