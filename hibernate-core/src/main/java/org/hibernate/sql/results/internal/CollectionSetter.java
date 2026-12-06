package org.hibernate.sql.results.internal;

import java.util.ArrayList;

import org.hibernate.collection.spi.PersistentArrayHolder;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.ManagedMappingType;
import org.hibernate.property.access.spi.SetterFieldImpl;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;

/// Assigns fetched collections to property setters only after loading their contents.
public final class CollectionSetter {
	private CollectionSetter() {
	}

	public static void setValues(
			Object instance,
			ManagedMappingType mappingType,
			Object[] values,
			DomainResultAssembler<?>[] assemblers,
			RowProcessingState rowProcessingState
	) {
		boolean[] deferred = null;
		for ( int i = 0; i < values.length; i++ ) {
			if ( deferAssignment( instance, mappingType, i, values[i], assemblers[i], rowProcessingState ) ) {
				if ( deferred == null ) {
					deferred = new boolean[values.length];
				}
				deferred[i] = true;
			}
		}
		if ( deferred == null ) {
			mappingType.setValues( instance, values );
		}
		else {
			for ( int i = 0; i < values.length; i++ ) {
				if ( !deferred[i] && values[i] != UNFETCHED_PROPERTY ) {
					mappingType.setValue( instance, i, values[i] );
				}
			}
		}
	}

	public static boolean hasCollectionSetter(
			ManagedMappingType mappingType,
			DomainResultAssembler<?>[] assemblers
	) {
		for ( int i = 0; i < assemblers.length; i++ ) {
			final var assembler = assemblers[i];
			final var initializer = assembler == null ? null : assembler.getInitializer();
			if ( initializer != null && initializer.isCollectionInitializer() ) {
				final var access = mappingType.getAttributeMapping( i ).getPropertyAccess();
				if ( access != null && !(access.getSetter() instanceof SetterFieldImpl) ) {
					return true;
				}
			}
		}
		return false;
	}

	public static boolean deferAssignment(
			Object instance,
			ManagedMappingType mappingType,
			int position,
			Object value,
			DomainResultAssembler<?> assembler,
			RowProcessingState rowProcessingState
	) {
		final var initializer = assembler == null ? null : assembler.getInitializer();
		final var collectionInitializer = initializer == null ? null : initializer.asCollectionInitializer();
		if ( collectionInitializer != null ) {
			final var collection = collectionInitializer.getCollectionInstance( rowProcessingState );
			final var access = mappingType.getAttributeMapping( position ).getPropertyAccess();
			if ( collection != null && value == collection.getValue()
					&& access != null && !(access.getSetter() instanceof SetterFieldImpl)
					&& !(collection instanceof PersistentArrayHolder) ) {
				final var accessor = access.getPropertyValueAccessor();
				return collectionInitializer.deferAssignment(
						rowProcessingState,
						collectionValue -> accessor.set( instance, collectionValue )
				);
			}
		}
		return false;
	}

	public static boolean hasUninitializedCollectionSetter(ManagedMappingType mappingType, Object[] values) {
		for ( int i = 0; i < values.length; i++ ) {
			if ( values[i] instanceof PersistentCollection<?> collection && !collection.wasInitialized() ) {
				final var access = mappingType.getAttributeMapping( i ).getPropertyAccess();
				if ( access != null && !(access.getSetter() instanceof SetterFieldImpl) ) {
					return true;
				}
			}
		}
		return false;
	}

	/// Applies the same ordering when an entity is assembled from the second-level cache.
	public static void setCachedValues(
			Object instance,
			ManagedMappingType mappingType,
			Object[] values,
			SharedSessionContractImplementor session
	) {
		ArrayList<Runnable> assignments = null;
		for ( int i = 0; i < values.length; i++ ) {
			final var value = values[i];
			final var access = mappingType.getAttributeMapping( i ).getPropertyAccess();
			if ( value instanceof PersistentCollection<?> collection && !collection.wasInitialized()
					&& access != null && !(access.getSetter() instanceof SetterFieldImpl) ) {
				final var persistenceContext = session.getPersistenceContextInternal();
				final var entry = persistenceContext.getCollectionEntry( collection );
				final var persister = entry == null ? null : entry.getLoadedPersister();
				final var accessor = access.getPropertyValueAccessor();
				if ( collection.isInitializing() && persister != null ) {
					final var loadingEntry = persistenceContext.getLoadContexts().findLoadingCollectionEntry(
							session.generateCollectionKey( persister, entry.getLoadedKey() )
					);
					if ( loadingEntry != null ) {
						loadingEntry.registerCompletionAction( () -> accessor.set( instance, collection.getValue() ) );
						continue;
					}
				}
				else if ( persister != null && !persister.isLazy() ) {
					if ( assignments == null ) {
						assignments = new ArrayList<>();
					}
					assignments.add( () -> {
						collection.forceInitialization();
						accessor.set( instance, collection.getValue() );
					} );
					continue;
				}
			}
			if ( value != UNFETCHED_PROPERTY ) {
				mappingType.setValue( instance, i, value );
			}
		}
		if ( assignments != null ) {
			for ( int i = assignments.size() - 1; i >= 0; i-- ) {
				assignments.get( i ).run();
			}
		}
	}
}
