package org.hibernate.orm.test.metamodel.representation.resolver.custom;

import java.util.function.Supplier;

import org.hibernate.mapping.Component;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.metamodel.internal.ManagedTypeRepresentationResolverStandard;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.spi.EmbeddableRepresentationStrategy;
import org.hibernate.metamodel.spi.EntityRepresentationStrategy;
import org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;

/**
 * Represents class-less entities and embeddables as {@link Document}s, and leaves the others to the
 * standard resolver.
 */
public class DocumentResolver implements ManagedTypeRepresentationResolver {
	@Override
	public EntityRepresentationStrategy resolveStrategy(
			PersistentClass bootDescriptor,
			EntityPersister runtimeDescriptor,
			RuntimeModelCreationContext creationContext) {
		return bootDescriptor.getMappedClass() == null
				? new DocumentEntityStrategy( bootDescriptor, creationContext )
				: ManagedTypeRepresentationResolverStandard.INSTANCE
						.resolveStrategy( bootDescriptor, runtimeDescriptor, creationContext );
	}

	@Override
	public EmbeddableRepresentationStrategy resolveStrategy(
			Component bootDescriptor,
			Supplier<EmbeddableMappingType> runtimeDescriptorAccess,
			RuntimeModelCreationContext creationContext) {
		return bootDescriptor.isDynamic()
				? new DocumentEmbeddableStrategy( bootDescriptor, runtimeDescriptorAccess, creationContext )
				: ManagedTypeRepresentationResolverStandard.INSTANCE
						.resolveStrategy( bootDescriptor, runtimeDescriptorAccess, creationContext );
	}
}
