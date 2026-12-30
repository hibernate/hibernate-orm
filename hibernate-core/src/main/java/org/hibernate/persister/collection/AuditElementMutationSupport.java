package org.hibernate.persister.collection;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Hibernate;
import org.hibernate.Internal;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.CollectionIndexSnapshotLoader;
import org.hibernate.persister.state.spi.ElementMutationSupport;

/// An inverse list or map writes its index to the child row. Only elements
/// whose index changed need a new audit row.
@Internal
public final class AuditElementMutationSupport implements ElementMutationSupport {
	private final OneToManyPersister persister;
	private final CollectionIndexSnapshotLoader indexSnapshotLoader;

	public AuditElementMutationSupport(@Nonnull OneToManyPersister persister) {
		this.persister = persister;
		indexSnapshotLoader = new CollectionIndexSnapshotLoader(
				persister.getAttributeMapping(),
				new LoadQueryInfluencers( persister.getFactory() )
		);
	}

	@Nonnull
	@Override
	public Consumer<SharedSessionContractImplementor> prepareDeferredWrite(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var snapshot = getReplacementIndexSnapshot( collection, key, session );
		return executionSession -> recordIndexChanges( collection, key, snapshot, executionSession );
	}

	/// Capture the destination's indexes before a replacement writes them.
	private @Nullable Object getReplacementIndexSnapshot(
			PersistentCollection<?> collection,
			Object key,
			SharedSessionContractImplementor session
	) {
		final var previous = session.getPersistenceContextInternal()
				.getCollection( session.generateCollectionKey( persister, key ) );
		if ( previous == null || previous == collection || !collection.wasInitialized() || collection.empty() ) {
			return null;
		}
		if ( previous.wasInitialized() ) {
			return previous.getStoredSnapshot();
		}
		// A child inserted by an earlier flush may still have a null order column.
		// Read index/element pairs without trying to assemble the old list.
		final var influencers = session.getLoadQueryInfluencers();
		final var loader = persister.getAttributeMapping().isAffectedByInfluencers( influencers, true )
				? new CollectionIndexSnapshotLoader( persister.getAttributeMapping(), influencers )
				: indexSnapshotLoader;
		return loader.load( key, session );
	}

	private void recordIndexChanges(
			PersistentCollection<?> collection,
			Object key,
			@Nullable Object previousSnapshot,
			SharedSessionContractImplementor session
	) {
		final var persistenceContext = session.getPersistenceContextInternal();
		final boolean compareOwnSnapshot = persister.hasOwnSnapshot( collection, key, session );
		final var entries = collection.wasInitialized()
				? collection.entries( persister )
				: collection.queuedAdditionIterator();
		for ( int i = 0; entries.hasNext(); i++ ) {
			final var entry = entries.next();
			if ( !collection.entryExists( entry, i ) ) {
				continue;
			}
			final Object element = collection.getElement( entry );
			if ( previousSnapshot != null && persister.getElementType().isEqual(
					snapshotElement( previousSnapshot, collection, entry, i ),
					element,
					persister.getFactory()
			) ) {
				continue;
			}
			if ( compareOwnSnapshot && persister.isUnchanged( collection, entry, i ) ) {
				continue;
			}
			final var entity = Hibernate.unproxy( element );
			final var entityEntry = persistenceContext.getEntry( entity );
			if ( entityEntry != null && !entityEntry.getStatus().isDeletedOrGone() ) {
				session.getAuditWorkQueue().indexedElementChanged( entityEntry );
			}
		}
	}

	private Object snapshotElement(Object snapshot, PersistentCollection<?> collection, Object entry, int position) {
		if ( snapshot instanceof List<?> list ) {
			return position < list.size() ? list.get( position ) : null;
		}
		if ( snapshot instanceof Map<?, ?> map ) {
			return map.get( collection.getIndex( entry, position, persister ) );
		}
		if ( snapshot instanceof Object[] array && position < array.length ) {
			return array[position];
		}
		return null;
	}
}
