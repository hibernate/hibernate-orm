package org.hibernate.integrator.spi;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.boot.Metadata;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.models.spi.ClassDetailsRegistry;
import org.hibernate.models.spi.ModuleDetailsRegistry;
import org.hibernate.resource.beans.spi.ManagedBeanRegistry;
import org.hibernate.service.JavaServiceLoadable;

/**
 * Contract for extensions that integrate with Hibernate.
 * <p>
 * The best way to make an implementation of {@code Integrator} available to Hibernate
 * is by making it discoverable via the standard Java {@link java.util.ServiceLoader}
 * facility.
 *
 * @implNote {@link #integrate(Metadata, Context, SessionFactoryImplementor)}
 *           is called during the process of {@linkplain SessionFactoryImplementor
 *           session factory} initialization. In fact, it's called directly from the
 *           constructor of {@link org.hibernate.internal.SessionFactoryImpl}. So the
 *           passed session factory is not yet fully-initialized and is in a very
 *           fragile state.
 *
 * @author Steve Ebersole
 * @since 4.0
 */
@JavaServiceLoadable
public interface Integrator {

	/**
	 * Perform integration.
	 *
	 * @param metadata The fully initialized boot-time mapping model
	 * @param context The integration-time context
	 * @param sessionFactory The SessionFactory being created
	 */
	default void integrate(
			Metadata metadata,
			Context context,
			SessionFactoryImplementor sessionFactory) {
	}

	/**
	 * Tongue-in-cheek name for a shutdown callback.
	 *
	 * @param sessionFactory The session factory being closed.
	 * @param context The integration context
	 */
	default void disintegrate(SessionFactoryImplementor sessionFactory, Context context) {
		// do nothing by default
	}

	/**
	 * Inputs which are valid during SessionFactory integration but are not
	 * represented by the finalized metadata or the in-flight SessionFactory.
	 */
	@Incubating(since = "8.0")
	interface Context {
		/**
		 * Return the extension of the given type from the bootstrap context,
		 * or {@code null} if none was registered. Only available during integration.
		 *
		 * @since 8.1
		 */
		@Nullable
		default <E extends Extension> E getExtension(Class<E> extension) {
			return getBootstrapContext().getExtension( extension );
		}

		/**
		 * Access to managed beans using the bootstrap-time CDI access policy.
		 */
		ManagedBeanRegistry getManagedBeanRegistry();

		/// Access to class metadata.
		ClassDetailsRegistry getClassDetailsRegistry();

		/// Access to module metadata.
		ModuleDetailsRegistry getModuleDetailsRegistry();
	}
}
