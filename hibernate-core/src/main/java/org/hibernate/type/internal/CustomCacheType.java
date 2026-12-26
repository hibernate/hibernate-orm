package org.hibernate.type.internal;

import java.io.Serializable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.Metadata;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.BasicType;
import org.hibernate.type.ComponentType;
import org.hibernate.type.Type;

/// A basic mapping whose extracted JDBC values must also be disassembled
/// and assembled when cached. Ordinary JDBC values only need a deep copy.
public interface CustomCacheType<T> extends BasicType<T> {
	/// The representation used for equality may differ from the cached value.
	@Override
	void addToCacheKey(
			@Nonnull MutableCacheKeyBuilder cacheKey,
			@Nullable Object value,
			@Nullable SharedSessionContractImplementor session
	);

	/// Can this factory assemble the disassembled value?
	boolean canAssemble(@Nonnull Object cached, @Nonnull SessionFactoryImplementor factory);

	/// Describe the representation once for all rows of a cached query result.
	@Nonnull Serializable getCacheMetadata(@Nonnull SessionFactoryImplementor factory);

	boolean isCacheCompatible(@Nonnull Serializable metadata, @Nonnull SessionFactoryImplementor factory);

	/// Only entity hierarchies and map keys using these types need cache validation.
	final class Registry implements Extension {
		private final Set<String> roots = new HashSet<>();
		private final Map<String, Type> mapKeyTypes = new HashMap<>();

		public Registry(@Nonnull Metadata metadata) {
			for ( var collection : metadata.getCollectionBindings() ) {
				if ( collection instanceof org.hibernate.mapping.Map map ) {
					final var type = map.getIndex().getType();
					if ( hasCustomCacheType( type ) ) {
						mapKeyTypes.put( map.getRole(), type );
					}
				}
			}
		}

		private static boolean hasCustomCacheType(@Nonnull Type type) {
			if ( type instanceof ComponentType component ) {
				for ( var subtype : component.getSubtypes() ) {
					if ( hasCustomCacheType( subtype ) ) {
						return true;
					}
				}
			}
			return type instanceof CustomCacheType<?>;
		}

		public void register(@Nonnull String rootEntityName) {
			roots.add( rootEntityName );
		}

		public boolean contains(@Nonnull String rootEntityName) {
			return roots.contains( rootEntityName );
		}

		public @Nullable Type getMapKeyType(@Nonnull String role) {
			return mapKeyTypes.get( role );
		}
	}
}
