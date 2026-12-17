package org.hibernate.boot.internal;

import java.util.LinkedHashSet;
import java.util.Set;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys;
import org.hibernate.sql.ast.internal.encryption.EncryptionPlan;
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;

/// Collect encrypted attributes during binding. Plan their indexes and derive
/// shared keys when building a session factory, before creating the runtime model.
public final class EncryptionIntegrator implements Integrator {
	private static final class EncryptionMetadata implements Extension {
		private final Set<EncryptionTransformer> transformers = new LinkedHashSet<>();
	}

	public static void registerTransformer(BootstrapContext context, EncryptionTransformer transformer) {
		context.getOrCreateExtension( EncryptionMetadata.class, EncryptionMetadata::new )
				.transformers.add( transformer );
	}

	@Override
	public void integrate(Metadata metadata, Context context, SessionFactoryImplementor factory) {
		final var encryption = context.getExtension( EncryptionMetadata.class );
		if ( encryption != null ) {
			final var plan = factory.getOrCreateExtension(
					EncryptionPlan.class,
					() -> new EncryptionPlan( metadata, factory, encryption.transformers )
			);
			factory.getOrCreateExtension( EncryptionKeys.class, () -> new EncryptionKeys( factory, plan ) );
		}
	}
}
