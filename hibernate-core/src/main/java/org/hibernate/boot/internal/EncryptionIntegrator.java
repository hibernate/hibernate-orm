package org.hibernate.boot.internal;

import java.util.LinkedHashSet;
import java.util.Set;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.encryption.internal.EncryptionKeys;
import org.hibernate.encryption.internal.EncryptionMapping;
import org.hibernate.encryption.internal.EncryptionPlan;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.type.internal.CustomCacheType;

/// Collect encrypted attributes during binding. Plan their indexes and derive
/// shared keys when building a session factory, before creating the runtime model.
public final class EncryptionIntegrator implements Integrator {
	private static final class EncryptionMetadata implements Extension {
		private final Set<EncryptionMapping> mappings = new LinkedHashSet<>();
	}

	public static void registerMapping(BootstrapContext context, EncryptionMapping mapping) {
		context.getOrCreateExtension( EncryptionMetadata.class, EncryptionMetadata::new )
				.mappings.add( mapping );
	}

	@Override
	public void integrate(Metadata metadata, Context context, SessionFactoryImplementor factory) {
		final var encryption = context.getExtension( EncryptionMetadata.class );
		if ( encryption != null ) {
			final var registry = factory.getOrCreateExtension(
					CustomCacheType.Registry.class,
					() -> new CustomCacheType.Registry( metadata )
			);
			for ( var mapping : encryption.mappings ) {
				registry.register( metadata.getEntityBinding( mapping.entityName() ).getRootClass().getEntityName() );
			}
			final var plan = factory.getOrCreateExtension(
					EncryptionPlan.class,
					() -> new EncryptionPlan( metadata, factory, encryption.mappings )
			);
			factory.getOrCreateExtension( EncryptionKeys.class, () -> new EncryptionKeys( factory, plan ) );
		}
	}
}
