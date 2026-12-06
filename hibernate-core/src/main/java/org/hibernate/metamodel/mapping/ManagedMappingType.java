package org.hibernate.metamodel.mapping;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Set;
import java.util.function.Consumer;

import org.hibernate.engine.FetchStyle;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.spi.IndexedConsumer;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.sql.results.graph.FetchOptions;
import org.hibernate.sql.results.graph.FetchableContainer;
import org.hibernate.sql.results.internal.CollectionSetter;
import org.hibernate.type.descriptor.java.JavaType;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/**
 * Mapping-model corollary to {@link jakarta.persistence.metamodel.ManagedType}
 *
 * @author Steve Ebersole
 */
public interface ManagedMappingType extends MappingType, FetchableContainer {
	@Nonnull
	@Override
	default JavaType<?> getJavaType() {
		return getMappedJavaType();
	}

	@Nonnull
	@Override
	default MappingType getPartMappingType() {
		return this;
	}

	/**
	 * Get the number of attributes defined on this class and any supers
	 */
	int getNumberOfAttributeMappings();

	/**
	 * Retrieve an attribute by its contributor position
	 */
	@Nonnull
	AttributeMapping getAttributeMapping(int position);

	/**
	 * Find an attribute by name.
	 *
	 * @return The named attribute, or {@code null} if no match was found
	 */
	@Nullable
	default AttributeMapping findAttributeMapping(@Nonnull String name) {
		return null;
	}

	/**
	 * Get access to the attributes defined on this class and any supers
	 */
	@Nonnull
	AttributeMappingsList getAttributeMappings();

	/**
	 * Visit attributes defined on this class and any supers
	 */
	void forEachAttributeMapping(@Nonnull Consumer<? super AttributeMapping> action);

	/**
	 * Visit attributes defined on this class and any supers
	 */
	default void forEachAttributeMapping(@Nonnull IndexedConsumer<? super AttributeMapping> consumer) {
		getAttributeMappings().indexedForEach( consumer );
	}

	/**
	 * Extract the individual attribute values from the entity instance
	 */
	@Nonnull
	Object[] getValues(@Nonnull Object instance);

	/**
	 * Extract a specific attribute value from the entity instance, by position
	 */
	@Nullable
	default Object getValue(@Nonnull Object instance, int position) {
		return castNonNull( getAttributeMapping( position ).getPropertyAccess() ).getPropertyValueAccessor().get( instance );
	}

	/**
	 * Inject the attribute values into the entity instance
	 */
	void setValues(@Nonnull Object instance, @Nonnull Object[] resolvedValues);

	/**
	 * Inject a specific attribute value into the entity instance, by position
	 */
	default void setValue(@Nonnull Object instance, int position, @Nullable Object value) {
		castNonNull( getAttributeMapping( position ).getPropertyAccess() ).getPropertyValueAccessor().set( instance, value );
	}

	/**
	 * Access to collection property setters that may need deferred assignment.
	 * Standard mappings precompute this metadata during initialization.
	 */
	@Nullable
	default CollectionSetter getCollectionSetter() {
		return CollectionSetter.create( this );
	}

	default boolean anyRequiresAggregateColumnWriter() {
		final int end = getNumberOfAttributeMappings();
		for ( int i = 0; i < end; i++ ) {
			final MappingType mappedType = getAttributeMapping( i ).getMappedType();
			if ( mappedType instanceof EmbeddableMappingType embeddableMappingType
					&& embeddableMappingType.anyRequiresAggregateColumnWriter() ) {
				return true;
			}
		}
		return false;
	}

	@Override
	default boolean hasPartitionedSelectionMapping() {
		final AttributeMappingsList attributeMappings = getAttributeMappings();
		for ( int i = 0; i < attributeMappings.size(); i++ ) {
			AttributeMapping attributeMapping = attributeMappings.get( i );
			if ( attributeMapping.hasPartitionedSelectionMapping() ) {
				return true;
			}
		}
		return false;
	}

	default boolean isAffectedByEnabledFilters(
			@Nonnull Set<ManagedMappingType> visitedTypes,
			@Nonnull LoadQueryInfluencers influencers,
			boolean onlyApplyForLoadByKey) {
		if ( !visitedTypes.add( this ) ) {
			return false;
		}

		return areAttributesAffectedByEnabledFilters( visitedTypes, influencers, onlyApplyForLoadByKey );
	}

	default boolean areAttributesAffectedByEnabledFilters(
			@Nonnull Set<ManagedMappingType> visitedTypes,
			@Nonnull LoadQueryInfluencers influencers,
			boolean onlyApplyForLoadByKey) {
		// we still need to verify collection fields to be eagerly loaded by join
		final AttributeMappingsList attributeMappings = getAttributeMappings();
		for ( int i = 0; i < attributeMappings.size(); i++ ) {
			final AttributeMapping attributeMapping = attributeMappings.get( i );
			final FetchOptions mappedFetchOptions = attributeMapping.getMappedFetchOptions();
			if ( attributeMapping instanceof EmbeddableValuedModelPart
					|| attributeMapping instanceof ToOneAttributeMapping
					|| mappedFetchOptions.getTiming() == FetchTiming.IMMEDIATE
							&& mappedFetchOptions.getStyle() == FetchStyle.JOIN ) {
				if ( attributeMapping instanceof PluralAttributeMapping pluralAttributeMapping ) {
					final CollectionPersister collectionDescriptor = pluralAttributeMapping.getCollectionDescriptor();
					if ( collectionDescriptor.isAffectedByEnabledFilters( visitedTypes, influencers, onlyApplyForLoadByKey ) ) {
						return true;
					}
				}
				else if ( attributeMapping instanceof EmbeddableValuedModelPart embedded ) {
					if ( embedded.getEmbeddableTypeDescriptor().isAffectedByEnabledFilters( visitedTypes, influencers, onlyApplyForLoadByKey ) ) {
						return true;
					}
				}
				else if ( attributeMapping instanceof ToOneAttributeMapping toOneAttributeMapping ) {
					final EntityMappingType entityMappingType = toOneAttributeMapping.getEntityMappingType();
					if ( toOneAttributeMapping.isAffectedByAssociationFilters( influencers )
							|| entityMappingType.isAffectedByEnabledFilters( visitedTypes, influencers, onlyApplyForLoadByKey ) ) {
						return true;
					}
				}
			}
		}
		return false;
	}
}
