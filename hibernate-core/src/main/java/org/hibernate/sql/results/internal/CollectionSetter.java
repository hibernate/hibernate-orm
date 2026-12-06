package org.hibernate.sql.results.internal;

import java.util.ArrayList;

import jakarta.annotation.Nullable;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.ManagedMappingType;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.property.access.spi.SetterFieldImpl;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.collection.CollectionInitializer;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;

/// Precomputed access to collection properties whose setters may need to wait for loading.
public final class CollectionSetter {
	private final ManagedMappingType mappingType;
	private final CollectionProperty[] properties;

	private CollectionSetter(ManagedMappingType mappingType, CollectionProperty[] properties) {
		this.mappingType = mappingType;
		this.properties = properties;
	}

	private record CollectionProperty(int position, PropertyValueAccessor accessor) {
	}

	/// Builds immutable metadata from finalized attribute mappings.
	public static @Nullable CollectionSetter create(ManagedMappingType mappingType) {
		ArrayList<CollectionProperty> properties = null;
		for ( int i = 0; i < mappingType.getNumberOfAttributeMappings(); i++ ) {
			final var attribute = mappingType.getAttributeMapping( i );
			if ( attribute instanceof PluralAttributeMapping pluralAttribute
					&& !pluralAttribute.getCollectionDescriptor().isArray() ) {
				final var access = attribute.getPropertyAccess();
				if ( access != null && !(access.getSetter() instanceof SetterFieldImpl) ) {
					if ( properties == null ) {
						properties = new ArrayList<>();
					}
					properties.add( new CollectionProperty( i, access.getPropertyValueAccessor() ) );
				}
			}
		}
		return properties == null ? null : new CollectionSetter(
				mappingType,
				properties.toArray( CollectionProperty[]::new )
		);
	}

	/// Binds the mapping's collection setters to the initializers of a particular fetch plan.
	public static @Nullable RowSetter forAssemblers(
			ManagedMappingType mappingType,
			DomainResultAssembler<?>[] assemblers
	) {
		final var setter = mappingType.getCollectionSetter();
		if ( setter == null ) {
			return null;
		}
		final var properties = new ArrayList<CollectionProperty>();
		final var initializers = new ArrayList<CollectionInitializer<?>>();
		for ( var property : setter.properties ) {
			final var assembler = assemblers[property.position];
			final var initializer = assembler == null ? null : assembler.getInitializer();
			final var collectionInitializer = initializer == null ? null : initializer.asCollectionInitializer();
			if ( collectionInitializer != null ) {
				properties.add( property );
				initializers.add( collectionInitializer );
			}
		}
		return properties.isEmpty() ? null : new RowSetter(
				mappingType,
				properties.toArray( CollectionProperty[]::new ),
				initializers.toArray( CollectionInitializer<?>[]::new )
		);
	}

	public boolean needsDeferredAssignment(Object[] values, SharedSessionContractImplementor session) {
		for ( var property : properties ) {
			if ( values[property.position] instanceof PersistentCollection<?> collection && !collection.wasInitialized() ) {
				final var persistenceContext = session.getPersistenceContextInternal();
				final var entry = persistenceContext.getCollectionEntry( collection );
				final var persister = entry == null ? null : entry.getLoadedPersister();
				if ( persister != null ) {
					if ( collection.isInitializing() ) {
						if ( persistenceContext.getLoadContexts().findLoadingCollectionEntry(
								session.generateCollectionKey( persister, entry.getLoadedKey() )
						) != null ) {
							return true;
						}
					}
					else if ( !persister.isLazy() ) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/// Called only when cache assembly actually needs to defer a collection setter.
	public void setCachedValues(Object instance, Object[] values, SharedSessionContractImplementor session) {
		Runnable[] assignments = null;
		int propertyIndex = 0;
		for ( int i = 0; i < values.length; i++ ) {
			final var value = values[i];
			if ( propertyIndex < properties.length && properties[propertyIndex].position == i ) {
				final int assignmentIndex = propertyIndex;
				final var accessor = properties[propertyIndex++].accessor;
				if ( value instanceof PersistentCollection<?> collection && !collection.wasInitialized() ) {
					final var persistenceContext = session.getPersistenceContextInternal();
					final var entry = persistenceContext.getCollectionEntry( collection );
					final var persister = entry == null ? null : entry.getLoadedPersister();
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
							assignments = new Runnable[properties.length];
						}
						assignments[assignmentIndex] = () -> {
							collection.forceInitialization();
							accessor.set( instance, collection.getValue() );
						};
						continue;
					}
				}
			}
			if ( value != UNFETCHED_PROPERTY ) {
				mappingType.setValue( instance, i, value );
			}
		}
		if ( assignments != null ) {
			for ( int i = assignments.length - 1; i >= 0; i-- ) {
				if ( assignments[i] != null ) {
					assignments[i].run();
				}
			}
		}
	}

	/// A reusable fetch plan; all state for a particular load remains in the row processing state.
	public static final class RowSetter {
		private final ManagedMappingType mappingType;
		private final CollectionProperty[] properties;
		private final CollectionInitializer<?>[] initializers;

		private RowSetter(
				ManagedMappingType mappingType,
				CollectionProperty[] properties,
				CollectionInitializer<?>[] initializers
		) {
			this.mappingType = mappingType;
			this.properties = properties;
			this.initializers = initializers;
		}

		public void setValues(Object instance, Object[] values, RowProcessingState rowProcessingState) {
			for ( int i = 0; i < properties.length; i++ ) {
				if ( defer( instance, i, values[properties[i].position], rowProcessingState ) ) {
					setRemainingValues( instance, values, rowProcessingState, i );
					return;
				}
			}
			mappingType.setValues( instance, values );
		}

		private void setRemainingValues(
				Object instance,
				Object[] values,
				RowProcessingState rowProcessingState,
				int firstDeferred
		) {
			int next = firstDeferred + 1;
			for ( int i = 0; i < values.length; i++ ) {
				if ( i == properties[firstDeferred].position ) {
					continue;
				}
				if ( next < properties.length && i == properties[next].position
						&& defer( instance, next++, values[i], rowProcessingState ) ) {
					continue;
				}
				if ( values[i] != UNFETCHED_PROPERTY ) {
					mappingType.setValue( instance, i, values[i] );
				}
			}
		}

		public boolean deferAssignment(
				Object instance,
				int position,
				Object value,
				RowProcessingState rowProcessingState
		) {
			for ( int i = 0; i < properties.length; i++ ) {
				if ( properties[i].position == position ) {
					return defer( instance, i, value, rowProcessingState );
				}
			}
			return false;
		}

		private boolean defer(Object instance, int index, Object value, RowProcessingState rowProcessingState) {
			final var initializer = initializers[index];
			final var collection = initializer.getCollectionInstance( rowProcessingState );
			if ( collection == null || value != collection.getValue() || collection.wasInitialized()
					|| !collection.isInitializing() && !initializer.isEager() ) {
				return false;
			}
			final var accessor = properties[index].accessor;
			return initializer.deferAssignment(
					rowProcessingState,
					collectionValue -> accessor.set( instance, collectionValue )
			);
		}
	}
}
