package org.hibernate.audit.spi;

import java.util.List;
import java.util.Map;

import jakarta.annotation.Nonnull;

import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;

/**
 * Writes changes to collections of one role at transaction completion.
 *
 * @see AuditWorkQueue
 * @since 7.4
 */
@FunctionalInterface
public interface CollectionAuditWriter {
	/**
	 * Copy changed collection rows to the audit table.
	 *
	 * @param persister the collection role
	 * @param owners the collection keys and any owners awaiting a revision
	 * @param checkForChanges whether generating the changeset would create an otherwise empty changelog entry
	 * @param session the current session
	 * @return the owners for which a change was confirmed
	 */
	@Nonnull
	List<EntityKey> writeCollectionAuditRows(
			@Nonnull CollectionPersister persister,
			@Nonnull Map<CollectionKey, EntityKey> owners,
			boolean checkForChanges,
			@Nonnull SharedSessionContractImplementor session
	);
}
