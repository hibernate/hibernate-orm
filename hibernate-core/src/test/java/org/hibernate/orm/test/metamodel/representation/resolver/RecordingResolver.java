package org.hibernate.orm.test.metamodel.representation.resolver;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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
 * Records the entities it is asked about and delegates to the standard resolver.
 */
public class RecordingResolver implements ManagedTypeRepresentationResolver {
	public static final List<String> ENTITIES = new CopyOnWriteArrayList<>();

	@Override
	public EntityRepresentationStrategy resolveStrategy(
			PersistentClass bootDescriptor,
			EntityPersister runtimeDescriptor,
			RuntimeModelCreationContext creationContext) {
		ENTITIES.add( getClass().getSimpleName() + ":" + bootDescriptor.getJpaEntityName() );
		return ManagedTypeRepresentationResolverStandard.INSTANCE
				.resolveStrategy( bootDescriptor, runtimeDescriptor, creationContext );
	}

	@Override
	public EmbeddableRepresentationStrategy resolveStrategy(
			Component bootDescriptor,
			Supplier<EmbeddableMappingType> runtimeDescriptorAccess,
			RuntimeModelCreationContext creationContext) {
		return ManagedTypeRepresentationResolverStandard.INSTANCE
				.resolveStrategy( bootDescriptor, runtimeDescriptorAccess, creationContext );
	}

	/** A second resolver, to tell which declaration won. */
	public static class Closer extends RecordingResolver {
	}

	/** A third resolver, declared at the root of a mapping document. */
	public static class Root extends RecordingResolver {
	}
}
