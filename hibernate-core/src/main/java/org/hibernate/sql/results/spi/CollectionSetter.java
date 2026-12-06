package org.hibernate.sql.results.spi;

import java.util.ArrayList;

import jakarta.annotation.Nullable;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ManagedMappingType;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.spi.ManagedTypeRepresentationStrategy;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.collection.CollectionInitializer;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import static org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer.UNFETCHED_PROPERTY;

/// Precomputed access to collection properties whose setters may need to wait for loading.
public final class CollectionSetter {
	private final ManagedMappingType mappingType;
	private final CollectionProperty[] properties;
	private final @Nullable ManagedTypeRepresentationStrategy representation;

	private CollectionSetter(ManagedMappingType mappingType, CollectionProperty[] properties) {
		this.mappingType = mappingType;
		this.properties = properties;
		representation = mappingType instanceof EntityMappingType entityMappingType
				? entityMappingType.getRepresentationStrategy()
				: mappingType instanceof EmbeddableMappingType embeddableMappingType
						? embeddableMappingType.getRepresentationStrategy()
						: null;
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
				if ( access != null && !access.canSetUninitializedCollection() ) {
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
		final var properties = setter.properties;
		final var initializers = new CollectionInitializer<?>[properties.length];
		boolean hasInitializer = false;
		for ( int i = 0; i < properties.length; i++ ) {
			final var property = properties[i];
			final var assembler = assemblers[property.position];
			final var initializer = assembler == null ? null : assembler.getInitializer();
			final var collectionInitializer = initializer == null ? null : initializer.asCollectionInitializer();
			if ( collectionInitializer != null ) {
				initializers[i] = collectionInitializer;
				hasInitializer = true;
			}
		}
		return hasInitializer ? new RowSetter(
				mappingType,
				properties,
				initializers,
				setter.representation
		) : null;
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
		final var collectionSkippingWriter = representation == null ? null : representation.getCollectionSkippingWriter();
		final boolean bulk = collectionSkippingWriter != null;
		if ( collectionSkippingWriter != null ) {
			collectionSkippingWriter.set( instance, values );
		}
		Runnable[] assignments = null;
		int propertyIndex = 0;
		final var subtype = concreteType( mappingType, instance );
		final int size = bulk ? properties.length : mappingType.getNumberOfAttributeMappings();
		for ( int i = 0; i < size; i++ ) {
			final int position = bulk ? properties[i].position : i;
			final var value = values[position];
			if ( propertyIndex < properties.length && properties[propertyIndex].position == position ) {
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
							persistenceContext.getLoadContexts().collectionAssignmentRegistered();
							if ( mappingType instanceof EmbeddableMappingType ) {
								persistenceContext.getLoadContexts().registerLoadingEmbeddable( instance, values );
							}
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
			if ( value != UNFETCHED_PROPERTY && (subtype == null || subtype.declaresAttribute( position )) ) {
				mappingType.setValue( instance, position, value );
			}
		}
		if ( assignments != null ) {
			final var persistenceContext = session.getPersistenceContextInternal();
			final var loadContexts = persistenceContext.hasLoadContext() ? persistenceContext.getLoadContexts() : null;
			final var root = loadContexts == null ? null : loadContexts.getRootProcessingState();
			if ( root != null ) {
				if ( mappingType instanceof EmbeddableMappingType ) {
					loadContexts.registerLoadingEmbeddable( instance, values );
				}
				for ( var assignment : assignments ) {
					if ( assignment != null ) {
						root.registerCollectionAssignment( assignment );
					}
				}
			}
			else {
				for ( int i = assignments.length - 1; i >= 0; i-- ) {
					if ( assignments[i] != null ) {
						assignments[i].run();
					}
				}
			}
		}
	}

	private static @Nullable EmbeddableMappingType.ConcreteEmbeddableType concreteType(
			ManagedMappingType mappingType,
			Object instance
	) {
		return mappingType instanceof EmbeddableMappingType embeddable && embeddable.isPolymorphic()
				? embeddable.findSubtypeBySubclass( instance.getClass().getName() )
				: null;
	}

	/// A reusable fetch plan; all state for a particular load remains in the row processing state.
	public static final class RowSetter {
		private final ManagedMappingType mappingType;
		private final CollectionProperty[] properties;
		private final CollectionInitializer<?>[] initializers;
		private final @Nullable ManagedTypeRepresentationStrategy representation;

		private RowSetter(
				ManagedMappingType mappingType,
				CollectionProperty[] properties,
				CollectionInitializer<?>[] initializers,
				@Nullable ManagedTypeRepresentationStrategy representation
		) {
			this.mappingType = mappingType;
			this.properties = properties;
			this.initializers = initializers;
			this.representation = representation;
		}

		public void setValues(Object instance, Object[] values, RowProcessingState rowProcessingState) {
			for ( int i = 0; i < properties.length; i++ ) {
				if ( defer( instance, i, values[properties[i].position], rowProcessingState ) ) {
					if ( mappingType instanceof EmbeddableMappingType ) {
						rowProcessingState.getSession().getPersistenceContextInternal().getLoadContexts()
								.registerLoadingEmbeddable( instance, values );
					}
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
			final var collectionSkippingWriter = representation == null ? null : representation.getCollectionSkippingWriter();
			if ( collectionSkippingWriter != null ) {
				collectionSkippingWriter.set( instance, values );
				for ( int i = 0; i < properties.length; i++ ) {
					final var property = properties[i];
					final var value = values[property.position];
					if ( i != firstDeferred && value != UNFETCHED_PROPERTY
							&& (i < firstDeferred || !defer( instance, i, value, rowProcessingState )) ) {
						property.accessor.set( instance, value );
					}
				}
				return;
			}
			final var subtype = concreteType( mappingType, instance );
			int next = firstDeferred + 1;
			for ( int i = 0; i < mappingType.getNumberOfAttributeMappings(); i++ ) {
				if ( i == properties[firstDeferred].position ) {
					continue;
				}
				if ( next < properties.length && i == properties[next].position
						&& defer( instance, next++, values[i], rowProcessingState ) ) {
					continue;
				}
				if ( values[i] != UNFETCHED_PROPERTY && (subtype == null || subtype.declaresAttribute( i )) ) {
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
			if ( initializer == null ) {
				return false;
			}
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
