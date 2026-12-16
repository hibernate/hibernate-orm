package org.hibernate.boot.pipeline.internal;

import java.util.ArrayList;
import java.util.Map;

import org.hibernate.SessionFactory;
import org.hibernate.SessionFactoryObserver;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.integrator.spi.IntegratorService;
import org.hibernate.metamodel.spi.SessionFactoryAccess;
import org.hibernate.models.spi.ClassDetailsRegistry;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.models.spi.ModuleDetailsRegistry;
import org.hibernate.resource.beans.spi.ManagedBeanRegistry;
import org.hibernate.service.ServiceRegistry;

/// Internal lifecycle adapter for legacy Integrator callbacks.
///
/// This keeps Integrator discovery and successful-integration bookkeeping out of
/// `SessionFactoryImpl` while preserving the existing legacy callback contract.
/// It is not a replacement integration SPI.
///
/// @since 9.0
/// @author Steve Ebersole
public class SessionFactoryIntegratorLifecycle implements SessionFactoryObserver {
	private final MetadataImplementor metadata;
	private final Integrator.Context integratorContext;
	private final SessionFactoryAccess sessionFactoryAccess;
	private final ServiceRegistry serviceRegistry;
	private final ArrayList<Integrator> integrated = new ArrayList<>();
	private Map<Class<? extends Extension>, Extension> integrationExtensions;
	private boolean integrationComplete;

	public SessionFactoryIntegratorLifecycle(
			MetadataImplementor metadata,
			ManagedBeanRegistry managedBeanRegistry,
			ModelsContext modelsContext,
			SessionFactoryAccess sessionFactoryAccess,
			ServiceRegistry serviceRegistry,
			Map<Class<? extends Extension>, Extension> extensions) {
		this.metadata = metadata;
		integrationExtensions = Map.copyOf( extensions );
		this.integratorContext = new Integrator.Context() {
			@Override
			public <E extends Extension> E getExtension(Class<E> type) {
				if ( integrationComplete ) {
					throw new IllegalStateException( "Bootstrap extensions are only available during integration" );
				}
				return type.cast( integrationExtensions.get( type ) );
			}

			@Override
			public ManagedBeanRegistry getManagedBeanRegistry() {
				return managedBeanRegistry;
			}

			@Override
			public ClassDetailsRegistry getClassDetailsRegistry() {
				return modelsContext.getClassDetailsRegistry();
			}

			@Override
			public ModuleDetailsRegistry getModuleDetailsRegistry() {
				return modelsContext.getModuleDetailsRegistry();
			}
		};
		this.sessionFactoryAccess = sessionFactoryAccess;
		this.serviceRegistry = serviceRegistry;
	}

	public void integrate() {
		final var sessionFactory = sessionFactoryAccess.getSessionFactory();
		try {
			for ( var integrator : serviceRegistry.requireService( IntegratorService.class ).getIntegrators() ) {
				integrator.integrate( metadata, integratorContext, sessionFactory );
				integrated.add( integrator );
			}
		}
		finally {
			integrationExtensions = Map.of();
			integrationComplete = true;
		}
	}

	public void disintegrate(Exception startupException) {
		final var sessionFactory = sessionFactoryAccess.getSessionFactory();
		for ( var integrator : integrated ) {
			try {
				integrator.disintegrate( sessionFactory, integratorContext );
			}
			catch (Throwable ex) {
				startupException.addSuppressed( ex );
			}
		}
		integrated.clear();
	}

	@Override
	public void sessionFactoryClosed(SessionFactory factory) {
		final var sessionFactory = sessionFactoryAccess.getSessionFactory();
		for ( var integrator : integrated ) {
			integrator.disintegrate( sessionFactory, integratorContext );
		}
		integrated.clear();
	}
}
