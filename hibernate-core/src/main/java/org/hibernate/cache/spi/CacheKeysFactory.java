package org.hibernate.cache.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;

/**
 * A factory for keys into the second-level cache.
 *
 * @author Radim Vansa &lt;rvansa@redhat.com&gt;
 */
public interface CacheKeysFactory {
	@Nonnull
	Object createCollectionKey(
			@Nonnull Object id,
			@Nonnull CollectionPersister persister,
			@Nonnull SessionFactoryImplementor factory,
			@Nullable String tenantIdentifier);

	@Nonnull
	Object createEntityKey(
			@Nonnull Object id,
			@Nonnull EntityPersister persister,
			@Nonnull SessionFactoryImplementor factory,
			@Nullable String tenantIdentifier);

	@Nonnull
	Object createNaturalIdKey(
			@Nonnull Object naturalIdValues,
			@Nonnull EntityPersister persister,
			@Nonnull SharedSessionContractImplementor session);

	/**
	 * Create the key of a natural id held by a database snapshot of the entity, as
	 * {@link #createNaturalIdKey} does for the natural id held by the entity. The key
	 * must be equal to the one {@code createNaturalIdKey} creates for the same natural id.
	 * <p>
	 * By default, this delegates to {@code createNaturalIdKey}, which only works for natural
	 * ids whose database snapshot holds their domain value. A factory which creates keys
	 * with {@link org.hibernate.metamodel.mapping.Bindable#addToCacheKey} should override it
	 * and use {@link org.hibernate.metamodel.mapping.Bindable#addSnapshotToCacheKey}.
	 *
	 * @param naturalIdSnapshot the natural id held by a database snapshot
	 * @since 8.1
	 */
	@Nonnull
	default Object createNaturalIdKeyFromSnapshot(
			@Nonnull Object naturalIdSnapshot,
			@Nonnull EntityPersister persister,
			@Nonnull SharedSessionContractImplementor session) {
		return createNaturalIdKey( naturalIdSnapshot, persister, session );
	}

	@Nonnull
	Object getEntityId(@Nonnull Object cacheKey);

	@Nonnull
	Object getCollectionId(@Nonnull Object cacheKey);

	@Nonnull
	Object getNaturalIdValues(@Nonnull Object cacheKey);
}
