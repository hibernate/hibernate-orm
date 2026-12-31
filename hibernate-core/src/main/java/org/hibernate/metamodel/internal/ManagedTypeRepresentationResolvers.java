package org.hibernate.metamodel.internal;

import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver;
import org.hibernate.resource.beans.spi.ManagedBeanRegistry;

/**
 * Picks the {@link ManagedTypeRepresentationResolver} for a managed type: the one declared for it with
 * {@link org.hibernate.annotations.ManagedTypeRepresentationResolver} (or its XML equivalent), otherwise
 * the bootstrap default.
 *
 * @since 8.1
 */
public final class ManagedTypeRepresentationResolvers {
	private ManagedTypeRepresentationResolvers() {
	}

	public static ManagedTypeRepresentationResolver resolverFor(
			Class<? extends ManagedTypeRepresentationResolver> declared,
			BootstrapContext bootstrapContext) {
		if ( declared == null ) {
			return bootstrapContext.getRepresentationStrategySelector();
		}
		return bootstrapContext.getServiceRegistry()
				.requireService( ManagedBeanRegistry.class )
				.getBean( declared )
				.getBeanInstance();
	}
}
