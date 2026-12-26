package org.hibernate.cache.spi.entry;

import java.io.Serializable;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.Hibernate;
import org.hibernate.Internal;
import org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.type.ComponentType;
import org.hibernate.type.Type;
import org.hibernate.type.internal.CustomCacheType;

/**
 * Operations for assembly and disassembly of an array of property values.
 */
@Internal
public class CacheEntryHelper {

	/**
	 * Apply the {@link Type#disassemble} operation across a series of values,
	 * optionally resolving {@link LazyPropertyInitializer#UNFETCHED_PROPERTY}
	 * placeholders from the entity when the persister indicates that lazy
	 * properties should be cached.
	 *
	 * @param row The values (may contain UNFETCHED_PROPERTY for lazy fields)
	 * @param types The value types
	 * @param nonCacheable An array indicating which values to exclude from caching
	 * @param session The originating session
	 * @param owner The entity "owning" the values
	 * @param persister The entity persister, used to resolve lazy values from the entity;
	 *                  if null, UNFETCHED_PROPERTY placeholders are preserved as-is
	 *
	 * @return The disassembled state
	 */
	@Nonnull
	static Serializable[] disassemble(
			@Nonnull final Object[] row,
			@Nonnull final Type[] types,
			@Nullable final boolean[] nonCacheable,
			@Nonnull final SharedSessionContractImplementor session,
			@Nonnull final Object owner,
			@Nullable final EntityPersister persister) {
		final Serializable[] disassembled = new Serializable[types.length];
		for ( int i = 0; i < row.length; i++ ) {
			if ( nonCacheable!=null && nonCacheable[i] ) {
				disassembled[i] = LazyPropertyInitializer.UNFETCHED_PROPERTY;
			}
			else if ( isPlaceholder( row[i] ) ) {
				if ( persister != null
						&& persister.isLazyPropertiesCacheable()
						&& row[i] == LazyPropertyInitializer.UNFETCHED_PROPERTY ) {
					// The state array contains UNFETCHED_PROPERTY for a lazy field,
					// but lazy properties should be cached. Check if the field is
					// actually initialized on the entity (e.g., the application set
					// the value via constructor or setter during em.merge/persist)
					// and if so, read the actual value for caching. Only do this
					// when the interceptor reports the attribute as loaded — do NOT
					// trigger lazy loading here. (HHH-20773)
					final String propertyName = persister.getAttributeMapping( i ).getAttributeName();
					if ( Hibernate.isPropertyInitialized( owner, propertyName ) ) {
						final Object resolved = persister.getValue( owner, i );
						if ( !isPlaceholder( resolved ) ) {
							// The field is confirmed loaded by the interceptor.
							// Cache the actual value — including null, which is
							// a legitimate column value (HHH-20773).
							disassembled[i] = types[i].disassemble( resolved, session, owner );
						}
						else {
							disassembled[i] = (Serializable) row[i];
						}
					}
					else {
						disassembled[i] = (Serializable) row[i];
					}
				}
				else {
					disassembled[i] = (Serializable) row[i];
				}
			}
			else {
				disassembled[i] = types[i].disassemble( row[i], session, owner );
			}
		}
		return disassembled;
	}

	/**
	 * Apply the {@link Type#assemble} operation across a series of values.
	 *
	 * @param row The values
	 * @param types The value types
	 * @param session The originating session
	 * @param owner The entity "owning" the values
	 * @return The assembled state
	 */
	static Object[] assemble(
			final Serializable[] row,
			final Type[] types,
			final SharedSessionContractImplementor session,
			final Object owner) {
		final Object[] assembled = new Object[row.length];
		for ( int i = 0; i < types.length; i++ ) {
			if ( isPlaceholder( row[i] ) ) {
				assembled[i] = row[i];
			}
			else {
				assembled[i] = types[i].assemble( row[i], session, owner );
			}
		}
		return assembled;
	}

	private static boolean isPlaceholder(Object value) {
		return value == LazyPropertyInitializer.UNFETCHED_PROPERTY
			|| value == PropertyValueAccessor.UNKNOWN;
	}

	/**
	 * Check compatibility before assembly registers a partially loaded entity in the session.
	 */
	public static boolean canAssemble(@Nonnull EntityPersister persister, @Nonnull Object cached) {
		final var factory = persister.getFactory();
		final var registry = factory.getExtension( CustomCacheType.Registry.class );
		if ( registry == null || !registry.contains( persister.getRootEntityName() ) ) {
			return true;
		}
		final var entry = (CacheEntry) persister.getCacheEntryStructure().destructure( cached, factory );
		if ( entry.isReferenceEntry() ) {
			return false;
		}
		final var state = entry.getDisassembledState();
		final var concrete = factory.getMappingMetamodel().getEntityDescriptor( entry.getSubclass() );
		return state != null && canAssemble( concrete.getPropertyTypes(), state, factory );
	}

	public static boolean canAssemble(@Nonnull CollectionPersister persister, @Nonnull Object cached) {
		final var factory = persister.getFactory();
		final var registry = factory.getExtension( CustomCacheType.Registry.class );
		final var indexType = registry == null ? null : registry.getMapKeyType( persister.getRole() );
		if ( indexType == null ) {
			return true;
		}
		final var entry = (CollectionCacheEntry) persister.getCacheEntryStructure().destructure( cached, factory );
		final var state = entry.getState();
		// PersistentMap stores alternating keys and values.
		for ( int i = 0; i < state.length; i += 2 ) {
			if ( !canAssemble( indexType, state[i], factory ) ) {
				return false;
			}
		}
		return true;
	}

	private static boolean canAssemble(
			@Nonnull Type[] types,
			@Nonnull Object[] state,
			@Nonnull SessionFactoryImplementor factory
	) {
		for ( int i = 0; i < types.length; i++ ) {
			if ( !canAssemble( types[i], state[i], factory ) ) {
				return false;
			}
		}
		return true;
	}

	private static boolean canAssemble(
			@Nonnull Type type,
			@Nullable Object value,
			@Nonnull SessionFactoryImplementor factory
	) {
		if ( value == null || isPlaceholder( value ) ) {
			return true;
		}
		if ( type instanceof CustomCacheType<?> custom ) {
			return custom.canAssemble( value, factory );
		}
		if ( type instanceof ComponentType component && value instanceof Object[] values ) {
			return canAssemble( component.getSubtypes(), values, factory );
		}
		return true;
	}

	@Nonnull
	public static Object buildStructuredCacheEntry(
			@Nonnull Object entity,
			@Nullable Object version,
			@Nonnull Object[] state,
			@Nonnull EntityPersister persister,
			@Nonnull SharedSessionContractImplementor session) {
		return persister.getCacheEntryStructure()
				.structure( persister.buildCacheEntry( entity, state, version, session ) );
	}
}
