package org.hibernate.cache.internal;

import jakarta.annotation.Nonnull;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.internal.EntityCollectionPart;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.Type;

import static org.hibernate.binder.internal.TenantIdBinder.FILTER_NAME;

public final class TenantCacheKeys {
	private TenantCacheKeys() {
	}

	public static boolean isShared(@Nonnull EntityPersister persister) {
		return usesOnlyTenantIds( persister.getFactory() )
			&& hasNoTenantId( persister );
	}

	public static boolean isShared(@Nonnull CollectionPersister persister) {
		final var owner = persister.getOwnerEntityPersister();
		return usesOnlyTenantIds( owner.getFactory() )
			&& hasNoTenantId( owner )
			&& isSharedElement( persister )
			&& isSharedIndex( persister.getAttributeMapping() );
	}

	private static boolean isSharedElement(CollectionPersister persister) {
		final Type elementType = persister.getElementType();
		return !elementType.isAnyType()
			&& ( !elementType.isEntityType() || hasNoTenantId( persister.getElementPersister() ) );
	}

	private static boolean isSharedIndex(PluralAttributeMapping attribute) {
		return !( attribute.getIndexDescriptor() instanceof EntityCollectionPart index )
			|| hasNoTenantId( index.getEntityMappingType().getEntityPersister() );
	}

	private static boolean usesOnlyTenantIds(SessionFactoryImplementor factory) {
		final var options = factory.getSessionFactoryOptions();
		return factory.getDefinedFilterNames().contains( FILTER_NAME )
			&& !options.isMultiTenancyEnabled()
			&& options.getTenantSchemaMapper() == null;
	}

	private static boolean hasNoTenantId(EntityPersister persister) {
		final var root = persister.getRootEntityDescriptor();
		if ( root.getTenantIdMapping() != null ) {
			return false;
		}
		for ( var subtype : root.getSubMappingTypes() ) {
			if ( subtype.getTenantIdMapping() != null ) {
				return false;
			}
		}
		return true;
	}
}
