package org.hibernate.audit.spi;

import java.util.HashSet;
import java.util.Set;

import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.Session;
import org.hibernate.annotations.Changelog;
import org.hibernate.audit.EntityTrackingChangesetListener;
import org.hibernate.audit.ModificationType;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.collection.mutation.CollectionAuditSupport;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.EntityAuditSupport;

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

	public void indexedElementChanged(EntityEntry entry) {
		changeSet.addIndexedElementChange( entry, EntityPersister::getEntityAuditSupport );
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
			if ( changeSet.isEmpty() ) {
				return;
			}
			// Resolve once at execution, independently of which kind of work was enqueued first.
			final var trackingListener = resolveTrackingListener( session );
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
			for ( var entry : changeSet.collectionChanges() ) {
				entry.collectionAuditHandler().writeCollectionAuditRows(
						entry.collection(),
						entry.ownerId(),
						entry.originalSnapshot(),
						session
				);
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
			}
			// Populate @ModifiedEntities on the changelog entity
			populateModifiedEntityNames( session );
		}
		finally {
			clear();
		}
	}

	/// Discard pending work when writing finishes or the owning transaction completes.
	@Internal
	public void clear() {
		changeSet.clear();
		changelog = null;
		changesetSession = null;
	}

	private void populateModifiedEntityNames(SharedSessionContractImplementor session) {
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
