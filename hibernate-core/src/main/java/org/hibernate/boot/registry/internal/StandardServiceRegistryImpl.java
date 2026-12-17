package org.hibernate.boot.registry.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.encryption.internal.KeySource;
import org.hibernate.service.internal.KeySourceInitiator;
import org.hibernate.cfg.EncryptionSettings;
import org.hibernate.Internal;
import org.hibernate.boot.registry.BootstrapServiceRegistry;
import org.hibernate.boot.registry.StandardServiceInitiator;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.internal.BootstrapSettingsNormalizer;
import org.hibernate.service.Service;
import org.hibernate.service.internal.AbstractServiceRegistryImpl;
import org.hibernate.service.internal.ProvidedService;
import org.hibernate.service.spi.Configurable;
import org.hibernate.service.spi.ServiceBinding;
import org.hibernate.service.spi.ServiceInitiator;

/**
 * Standard Hibernate implementation of the standard service registry.
 *
 * @author Steve Ebersole
 */
public class StandardServiceRegistryImpl extends AbstractServiceRegistryImpl implements StandardServiceRegistry {

	//Access to this field requires synchronization on -this-
	private Map<String,Object> configurationValues;

	protected StandardServiceRegistryImpl(
			boolean autoCloseRegistry,
			BootstrapServiceRegistry bootstrapServiceRegistry,
			Map<String,Object> configurationValues) {
		super( bootstrapServiceRegistry, autoCloseRegistry );
		this.configurationValues = BootstrapSettingsNormalizer.normalize( configurationValues );
	}

	/**
	 * Constructs a StandardServiceRegistryImpl.  Should not be instantiated directly; use
	 * {@link org.hibernate.boot.registry.StandardServiceRegistryBuilder} instead
	 *
	 * @param bootstrapServiceRegistry The bootstrap service registry.
	 * @param serviceInitiators Any StandardServiceInitiators provided by the user to the builder
	 * @param providedServices Any standard services provided directly to the builder
	 * @param configurationValues Configuration values
	 *
	 * @see org.hibernate.boot.registry.StandardServiceRegistryBuilder
	 */
	public static StandardServiceRegistryImpl create(
			BootstrapServiceRegistry bootstrapServiceRegistry,
			List<StandardServiceInitiator<?>> serviceInitiators,
			List<ProvidedService<?>> providedServices,
			Map<String,Object> configurationValues) {

		return create( true, bootstrapServiceRegistry, serviceInitiators, providedServices, configurationValues );
	}

	/**
	 * Constructs a StandardServiceRegistryImpl.  Should not be instantiated directly; use
	 * {@link org.hibernate.boot.registry.StandardServiceRegistryBuilder} instead
	 *
	 * @param autoCloseRegistry See discussion on
	 * {@link org.hibernate.boot.registry.StandardServiceRegistryBuilder#disableAutoClose}
	 * @param bootstrapServiceRegistry The bootstrap service registry.
	 * @param serviceInitiators Any StandardServiceInitiators provided by the user to the builder
	 * @param providedServices Any standard services provided directly to the builder
	 * @param configurationValues Configuration values
	 *
	 * @see org.hibernate.boot.registry.StandardServiceRegistryBuilder
	 */
	public static StandardServiceRegistryImpl create(
			boolean autoCloseRegistry,
			BootstrapServiceRegistry bootstrapServiceRegistry,
			List<StandardServiceInitiator<?>> serviceInitiators,
			List<ProvidedService<?>> providedServices,
			Map<String,Object> configurationValues) {

		final StandardServiceRegistryImpl instance =
				new StandardServiceRegistryImpl( autoCloseRegistry, bootstrapServiceRegistry, configurationValues );
		instance.initialize();
		instance.applyServiceRegistrations( serviceInitiators, providedServices );

		return instance;
	}

	protected void applyServiceRegistrations(
			List<StandardServiceInitiator<?>> serviceInitiators, List<ProvidedService<?>> providedServices) {
		try {
			// process initiators
			for ( ServiceInitiator<?> initiator : serviceInitiators ) {
				createServiceBinding( initiator );
			}

			// then, explicitly provided service instances
			//noinspection rawtypes
			for ( ProvidedService providedService : providedServices ) {
				//noinspection unchecked
				createServiceBinding( providedService );
			}
		}
		catch (RuntimeException e) {
			visitServiceBindings( binding -> binding.getLifecycleOwner().stopService( binding ) );
			throw e;
		}
	}

	/**
	 * Not intended for general use. We need the ability to stop and "reactivate" a registry
	 * to allow experimentation with technologies such as GraalVM, Quarkus and Cri-O.
	 */
	@Internal
	public synchronized void resetAndReactivate(
			BootstrapServiceRegistry bootstrapServiceRegistry,
			List<StandardServiceInitiator<?>> serviceInitiators,
			List<ProvidedService<?>> providedServices,
			Map<?, ?> configurationValues) {
		if ( super.isActive() ) {
			throw new IllegalStateException( "Can't reactivate an active registry" );
		}
		super.resetParent( bootstrapServiceRegistry );
		this.configurationValues = new HashMap( configurationValues );
		super.reactivate();
		applyServiceRegistrations( serviceInitiators, providedServices );
	}


	/**
	 * Protect runtime credentials when a JVM-mode archive supplies the mapping mode.
	 */
	@Internal
	public synchronized void applyArchivedEncryptionExecution(boolean jvm) {
		if ( !jvm || configurationValues.containsKey( EncryptionSettings.ENCRYPTION_EXECUTION ) ) {
			return;
		}
		if ( locateServiceBinding( KeySource.class ).getService() != null ) {
			throw new IllegalStateException( "Restore JVM-encrypted mappings with a fresh key source registry" );
		}
		configurationValues.put( EncryptionSettings.ENCRYPTION_EXECUTION, "jvm" );
		final var initiators = KeySourceInitiator.prepare(
				List.of( KeySourceInitiator.INSTANCE ),
				configurationValues,
				(BootstrapServiceRegistry) getParentServiceRegistry()
		);
		createServiceBinding( initiators.get( 0 ) );
	}

	@Override
	public synchronized <R extends Service> R initiateService(ServiceInitiator<R> serviceInitiator) {
		// todo : add check/error for unexpected initiator types?
		return ( (StandardServiceInitiator<R>) serviceInitiator ).initiateService( configurationValues, this );
	}

	@Override
	public synchronized <R extends Service> void configureService(ServiceBinding<R> serviceBinding) {
		if ( serviceBinding.getService() instanceof Configurable configurable ) {
			configurable.configure( configurationValues );
		}
	}

	@Override
	public synchronized void destroy() {
		super.destroy();
		this.configurationValues = null;
	}

}
