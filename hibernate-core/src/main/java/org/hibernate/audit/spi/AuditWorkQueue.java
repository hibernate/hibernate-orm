package org.hibernate.audit.spi;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.Session;
import org.hibernate.annotations.Changelog;
import org.hibernate.audit.AuditLog;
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
import org.hibernate.persister.entity.mutation.EntityBulkAuditSupport;
import org.hibernate.persister.entity.mutation.EntityBulkChangeSupport;
import org.hibernate.persister.state.spi.MatchingIdTable;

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
	/// The audited hierarchies modified by mutation queries
	private final Set<EntityBulkAuditSupport> bulkChanges = new LinkedHashSet<>();
	/// Identifies the rows of the transaction in the change tables
	private @Nullable UUID bulkChangesUid;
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

	/// Record the audited entities which a mutation query modified, whose
	/// identifiers the query saved in the given id table.
	///
	/// @param support writes the audit rows of the hierarchy
	/// @param change the [change][EntityBulkChangeSupport#UPDATED] the query made to the entities
	public void enqueueBulkChange(
			EntityBulkAuditSupport support,
			int change,
			MatchingIdTable ids,
			SharedSessionContractImplementor session) {
		var uid = bulkChangesUid;
		if ( uid == null ) {
			uid = UUID.randomUUID();
			bulkChangesUid = uid;
		}
		// Earlier changes to entities of the hierarchy must be merged first.
		moveEntityChanges( support, uid, session );
		support.recordStatement( change, ids, uid, session );
		bulkChanges.add( support );
	}

	/// Move the changes to entities of the given hierarchy into its change table.
	private void moveEntityChanges(EntityBulkAuditSupport support, UUID uid, SharedSessionContractImplementor session) {
		final String rootEntityName = support.getRootPersister().getEntityName();
		for ( var change : changeSet.removeEntityChanges(
				key -> key.getPersister().getRootEntityName().equals( rootEntityName ) ) ) {
			support.recordEntityChange( change.entityKey().getIdentifier(), change.modificationType().ordinal(),
					uid, session );
		}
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
			if ( changeSet.isEmpty() && bulkChanges.isEmpty() ) {
				return;
			}
			// Resolve once at execution, independently of which kind of work was enqueued first.
			final var trackingListener = resolveTrackingListener( session );
			final var bulkEntityChanges = writeBulkAuditRows( trackingListener != null, session );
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
				for ( var change : bulkEntityChanges ) {
					trackingListener.entityChanged(
							change.entityClass(),
							change.id(),
							change.modificationType(),
							changelog
					);
				}
			}
			// Populate @ModifiedEntities on the changelog entity
			populateModifiedEntityNames( bulkEntityChanges, session );
		}
		finally {
			clear();
		}
	}

	/// An entity whose audit row was written from the identifiers saved by mutation queries.
	private record BulkEntityChange(
			Class<?> entityClass,
			String entityName,
			Object id,
			ModificationType modificationType) {
	}

	/// Write the audit rows of the hierarchies modified by mutation queries.
	///
	/// @param tracking whether the audited entities must be reported to a tracking listener
	/// @return the audited entities, if they must be tracked by a listener or by the changelog
	private List<BulkEntityChange> writeBulkAuditRows(boolean tracking, SharedSessionContractImplementor session) {
		final var uid = bulkChangesUid;
		if ( uid == null ) {
			return List.of();
		}
		else {
			for ( var support : bulkChanges ) {
				moveEntityChanges( support, uid, session );
				final String rootEntityName = support.getRootPersister().getEntityName();
				// The collections of a removed entity are recorded with the entity.
				changeSet.removeCollectionChanges( change -> {
					final var owner = session.getFactory().getMappingMetamodel()
							.getCollectionDescriptor( castNonNull( change.collection().getRole() ) )
							.getOwnerEntityPersister();
					return owner.getRootEntityName().equals( rootEntityName )
							&& support.isRemoved( change.ownerId(), uid, session );
				} );
				support.writeAuditRows( uid, session );
			}
			return tracking || hasModifiedEntitiesProperty( session )
					? readBulkEntityChanges( session )
					: List.of();
		}
	}

	/// Read back the audited entities of the changeset in the hierarchies modified by
	/// mutation queries, whose changes in the session were all merged into the change
	/// tables, from the audit rows just written.
	private List<BulkEntityChange> readBulkEntityChanges(SharedSessionContractImplementor session) {
		session.getJdbcCoordinator().executeBatch();
		final Object changesetId = session.getCurrentChangesetIdentifier();
		final List<BulkEntityChange> changes = new ArrayList<>();
		try (var auditSession = session.sessionWithOptions()
				.connection()
				.atChangeset( AuditLog.ALL_CHANGESETS )
				.openSession()) {
			for ( var support : bulkChanges ) {
				final String rootEntityName = support.getRootPersister().getEntityName();
				final List<Object[]> rows = auditSession.createSelectionQuery(
						"select type(e), id(e), modificationType(e) from " + rootEntityName + " e"
								+ " where changesetId(e) = :changesetId",
						Object[].class
				).setParameter( "changesetId", changesetId ).getResultList();
				for ( var row : rows ) {
					final var entityClass = (Class<?>) row[0];
					changes.add( new BulkEntityChange(
							entityClass,
							session.getFactory().getMappingMetamodel()
									.getEntityDescriptor( entityClass ).getEntityName(),
							row[1],
							(ModificationType) row[2]
					) );
				}
			}
		}
		return changes;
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
		bulkChangesUid = null;
		changelog = null;
		changesetSession = null;
	}

	private void populateModifiedEntityNames(
			List<BulkEntityChange> bulkEntityChanges,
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
			for ( var change : bulkEntityChanges ) {
				entityNames.add( change.entityName() );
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
