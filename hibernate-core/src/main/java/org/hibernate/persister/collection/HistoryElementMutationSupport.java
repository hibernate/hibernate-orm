package org.hibernate.persister.collection;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.CollectionElementLoader;
import org.hibernate.mapping.Collection;
import org.hibernate.metamodel.UnsupportedMappingException;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.HistoryRevisionWriter;
import org.hibernate.persister.state.spi.ElementMutationSupport;

import static org.hibernate.proxy.HibernateProxy.extractLazyInitializer;

/// Maintains the history of an element when its foreign key or index is
/// written by a one-to-many collection.
@Internal
public final class HistoryElementMutationSupport implements ElementMutationSupport {
	private final OneToManyPersister persister;
	private final boolean temporalExcluded;
	private final List<String> writtenElementColumns;
	private final List<SelectableMapping> writtenElementSelectables;
	private final @Nullable CollectionElementLoader elementLoader;

	@Nonnull
	public static ElementMutationSupport create(
			@Nonnull OneToManyPersister persister,
			@Nonnull Collection bootDescriptor
	) {
		final var columns = persister.writtenElementColumns();
		final boolean excluded = isTemporalExcluded( bootDescriptor );
		final var element = persister.getElementPersister();
		boolean required = checkElementRevisions( persister, element, columns, excluded );
		for ( var subtype : element.getSubMappingTypes() ) {
			required |= checkElementRevisions( persister, subtype.getEntityPersister(), columns, excluded );
		}
		return required ? new HistoryElementMutationSupport( persister, columns, excluded ) : ElementMutationSupport.NONE;
	}

	private HistoryElementMutationSupport(
			OneToManyPersister persister,
			List<String> columns,
			boolean excluded
	) {
		this.persister = persister;
		temporalExcluded = excluded;
		writtenElementColumns = columns;
		writtenElementSelectables = persister.writtenElementSelectables( columns );
		elementLoader = persister.needsRemove()
				? new CollectionElementLoader(
						persister.getAttributeMapping(),
						new LoadQueryInfluencers( persister.getFactory() )
				)
				: null;
	}

	private static boolean isTemporalExcluded(Collection collectionBinding) {
		final String propertyPath =
				collectionBinding.getRole().substring( collectionBinding.getOwnerEntityName().length() + 1 );
		try {
			return collectionBinding.getOwner().getRecursiveProperty( propertyPath ).isTemporalExcluded();
		}
		catch (MappingException e) {
			// the collection is not held by a property which can be annotated
			return false;
		}
	}

	/// A collection write does not increment an element's version, so for a
	/// versioned element it can only update the open revision.
	private static boolean checkElementRevisions(
			OneToManyPersister persister,
			EntityPersister elementPersister,
			List<String> columns,
			boolean excluded
	) {
		final var writer = elementPersister.getHistoryRevisionWriter();
		if ( writer == null || !writer.copiesAny( columns ) ) {
			return false;
		}
		if ( elementPersister.isVersioned() && !excluded ) {
			throw new UnsupportedMappingException( "Collection '" + persister.getRole()
					+ "' is a one-to-many association which writes the row of versioned entity '"
					+ elementPersister.getEntityName()
					+ "' and must be annotated '@Temporal.Excluded' for HISTORY_TABLE"
					+ " (the association writes its join column or order column without incrementing"
					+ " the version of the entity, which has one revision for each version)" );
		}
		return true;
	}

	@Override
	public @Nullable Consumer<SharedSessionContractImplementor> prepareDeferredWrite(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull SharedSessionContractImplementor session
	) {
		// The graph queue replaces the snapshot when the operations complete.
		final var elements = getWrittenElements( collection, key, session );
		return elements.isEmpty() ? null : executionSession -> recordElementRevisions( elements, executionSession );
	}

	@Override
	public @Nullable Consumer<SharedSessionContractImplementor> prepareDeferredRemoval(@Nonnull Object key) {
		// The removal affects even elements hidden by a collection filter.
		return elementLoader == null ? null
				: session -> recordElementRevisions( elementLoader.load( key, session ), session );
	}

	@Nonnull
	@Override
	public Consumer<SharedSessionContractImplementor> prepareImmediateWrite(
			@Nonnull PersistentCollection<?> collection,
			@Nonnull Object key,
			@Nonnull SharedSessionContractImplementor session
	) {
		return executionSession ->
				elementRowsWritten( getWrittenElements( collection, key, executionSession ), executionSession );
	}

	@Override
	public @Nullable Consumer<SharedSessionContractImplementor> prepareImmediateRemoval(
			@Nonnull Object key,
			@Nonnull SharedSessionContractImplementor session
	) {
		if ( elementLoader == null ) {
			return null;
		}
		final var elements = elementLoader.load( key, session );
		return executionSession -> elementRowsWritten( elements, executionSession );
	}

	private void elementRowsWritten(List<Object> elements, SharedSessionContractImplementor session) {
		recordElementRevisions( elements, session );
		session.getHistoryWorkQueue().currentRowsWritten( session );
	}

	/// The elements whose rows are written when the given collection is created
	/// or updated: every element of a collection which is new to its role and key,
	/// or else each element which was added, moved, or removed since the collection
	/// was last written.
	private List<Object> getWrittenElements(
			PersistentCollection<?> collection,
			Object key,
			SharedSessionContractImplementor session
	) {
		final boolean hasOwnSnapshot = persister.hasOwnSnapshot( collection, key, session );
		final List<Object> elements = new ArrayList<>();
		final var entries = collection.wasInitialized()
				? collection.entries( persister )
				: collection.queuedAdditionIterator();
		for ( int i = 0; entries.hasNext(); i++ ) {
			final var entry = entries.next();
			if ( entry != null && collection.entryExists( entry, i )
					&& !( hasOwnSnapshot && persister.isUnchanged( collection, entry, i ) ) ) {
				elements.add( collection.getElement( entry ) );
			}
		}
		if ( hasOwnSnapshot && persister.needsRemove() ) {
			addDisplacedElements( collection, elements );
		}
		return elements;
	}

	/// Adds the elements of the snapshot of the given collection which were
	/// removed from the collection, or replaced by another element.
	private void addDisplacedElements(PersistentCollection<?> collection, List<Object> elements) {
		collection.getDeletes( persister, true ).forEachRemaining( elements::add );
		final var entries = collection.entries( persister );
		for ( int i = 0; entries.hasNext(); i++ ) {
			final var entry = entries.next();
			if ( entry != null && collection.entryExists( entry, i )
					&& collection.needsUpdating( entry, i, persister.getAttributeMapping() ) ) {
				elements.add( collection.getSnapshotElement( entry, i ) );
			}
		}
	}

	/// Record that the rows of the given elements are written by this collection,
	/// so that the history of each of them holds what was written.
	private void recordElementRevisions(List<Object> elements, SharedSessionContractImplementor session) {
		for ( Object element : elements ) {
			if ( element != null ) {
				recordElementRevision( element, session );
			}
		}
	}

	private void recordElementRevision(Object element, SharedSessionContractImplementor session) {
		final var lazyInitializer = extractLazyInitializer( element );
		final boolean uninitialized = lazyInitializer != null && lazyInitializer.isUninitialized();
		// only a class with a table of its own has a history table of its own
		final var concretePersister = uninitialized && !persister.isElementTablePerSubclass()
				? persister.getFactory().getMappingMetamodel().getEntityDescriptor( lazyInitializer.getEntityName() )
				: persister.getConcreteElementPersister( element, session );
		final var writer = concretePersister.getHistoryRevisionWriter();
		if ( writer == null || !writer.copiesAny( writtenElementColumns ) ) {
			return;
		}
		if ( uninitialized ) {
			recordElementRevision( lazyInitializer.getInternalIdentifier(), null, writer, session );
		}
		else {
			final Object entity = lazyInitializer == null ? element : lazyInitializer.getImplementation();
			final var entityEntry = session.getPersistenceContextInternal().getEntry( entity );
			if ( entityEntry == null ) {
				recordElementRevision( concretePersister.getIdentifier( entity, session ), null, writer, session );
			}
			else if ( !entityEntry.getStatus().isDeletedOrGone() ) {
				recordElementRevision( entityEntry.getId(), entityEntry.getLoadedState(), writer, session );
			}
		}
	}

	/// @param state the state of the row before the changeset, if it is known
	private void recordElementRevision(
			@Nullable Object id,
			@Nullable Object[] state,
			HistoryRevisionWriter writer,
			SharedSessionContractImplementor session
	) {
		if ( id != null ) {
			session.getHistoryWorkQueue().entityRowWritten(
					id,
					!temporalExcluded,
					writtenElementSelectables,
					writer.getEntityPersister().getRowLocator().locate( state, session ),
					writer,
					session
			);
		}
	}
}
