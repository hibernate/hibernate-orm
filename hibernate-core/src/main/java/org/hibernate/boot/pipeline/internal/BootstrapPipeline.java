package org.hibernate.boot.pipeline.internal;

import java.util.Collection;
import java.util.LinkedHashMap;
import org.hibernate.boot.registry.BootstrapServiceRegistry;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.hibernate.boot.beanvalidation.BeanValidationIntegrator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.SchemaManagementAction;

import org.hibernate.MappingException;
import org.hibernate.SessionFactory;
import org.hibernate.SessionFactoryObserver;
import org.hibernate.boot.internal.BootstrapContextImpl;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.pipeline.internal.source.ContributionDiscoveryContext;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.boot.pipeline.internal.settings.ResolvedBootstrapSettings;
import org.hibernate.boot.pipeline.internal.settings.ResolvedMappingSettings;
import org.hibernate.boot.pipeline.internal.settings.SettingsResolver;
import org.hibernate.cfg.PersistenceSettings;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.hibernate.jpa.boot.spi.JpaSettings;
import org.hibernate.jpa.boot.spi.PersistenceUnitDescriptor;
import org.hibernate.boot.pipeline.internal.source.PersistenceUnitSources;
import org.hibernate.boot.pipeline.internal.source.ConfigurationMappingProcessor;
import org.hibernate.jpa.boot.spi.TypeContributorList;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.service.spi.ServiceException;
import org.hibernate.service.spi.ServiceRegistryImplementor;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.spi.DelayedDropRegistryNotAvailableImpl;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.cfg.CacheSettings.JAKARTA_SHARED_CACHE_MODE;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_JTA_DATASOURCE;
import static org.hibernate.cfg.JdbcSettings.JAKARTA_NON_JTA_DATASOURCE;
import static org.hibernate.cfg.PersistenceSettings.JAKARTA_TRANSACTION_TYPE;
import static org.hibernate.cfg.SchemaToolingSettings.JAKARTA_HBM2DDL_DATABASE_ACTION;
import static org.hibernate.cfg.SchemaToolingSettings.JAKARTA_HBM2DDL_SCRIPTS_ACTION;
import static org.hibernate.cfg.TransactionSettings.FLUSH_BEFORE_COMPLETION;
import static org.hibernate.cfg.ValidationSettings.JAKARTA_VALIDATION_MODE;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;
import static org.hibernate.jpa.internal.JpaBootLogging.JPA_BOOT_LOGGER;

/// Canonical coordinator for SessionFactory bootstrap.
///
/// This class is the shared bridge between public bootstrap entry points and
/// the lower-level boot orchestration pipeline.  Public entry points should
/// normalize their inputs to one of the accepted source descriptions and
/// delegate here rather than constructing settings, metadata, or runtime
/// factory pieces directly.
///
/// The overloads accepting {@link PersistenceConfiguration} and
/// [PersistenceUnitSources] carry the entry-point discovery contract. They resolve
/// bootstrap settings, create the service registries, collect mapping-source
/// contributions, and then delegate to the resolved-input form,
/// {@link #build(BootstrapPipelineRequest)}.
///
/// The resolved-input overload is the narrow core operation.  Callers that
/// already have resolved settings, mapping sources, and a service registry
/// may use it directly.
///
/// @see MappingResolutionPipeline
/// @see SessionFactoryPipeline
///
/// @since 9.0
/// @author Steve Ebersole
public class BootstrapPipeline {
	/// Build a [SessionFactory] from a Jakarta Persistence [PersistenceConfiguration].
	///
	/// This is the canonical path for programmatic PersistenceConfiguration
	/// bootstrap.  It accepts both plain Jakarta configurations and Hibernate's
	/// [HibernatePersistenceConfiguration] extension.  Hibernate-specific
	/// mapping-mapping sources are used when the supplied configuration is a
	/// Hibernate configuration.
	///
	/// The bootstrap-owned service registries are attached to the returned
	/// SessionFactory and are destroyed when the SessionFactory is closed.
	///
	/// @param persistenceConfiguration the persistence configuration to bootstrap
	///
	/// @return the built SessionFactory
	///
	/// @throws PersistenceException if bootstrap fails
	public static SessionFactory build(PersistenceConfiguration persistenceConfiguration) {
		final var bootstrapServiceRegistry = buildBootstrapServiceRegistry( persistenceConfiguration.properties() );
		try {
			final var bootstrapRequest = createEntryPointBootstrapRequest( persistenceConfiguration, bootstrapServiceRegistry );
			return build( bootstrapRequest );
		}
		catch (Exception e) {
			bootstrapServiceRegistry.close();
			if ( e instanceof ServiceException serviceException ) {
				throw serviceException;
			}
			throw new PersistenceException(
					"Unable to build Hibernate SessionFactory  [persistence unit: "
							+ persistenceConfiguration.name() + "] ",
					e
			);
		}
	}

	/// Perform schema management for a Jakarta Persistence [PersistenceConfiguration].
	///
	/// This follows the same settings and source-contribution resolution as
	/// [#build(PersistenceConfiguration)], but stops after metadata
	/// resolution and invokes Hibernate's schema-management coordinator.  The
	/// service registries created for this operation are always destroyed before
	/// the method returns.
	///
	/// @param persistenceConfiguration the persistence configuration to use for
	/// schema management
	///
	/// @throws PersistenceException if schema management fails
	public static void generateSchema(PersistenceConfiguration persistenceConfiguration) {
		final var bootstrapServiceRegistry = buildBootstrapServiceRegistry( persistenceConfiguration.properties() );
		StandardServiceRegistry standardServiceRegistry = null;
		try {
			final var bootstrapRequest = createEntryPointBootstrapRequest( persistenceConfiguration, bootstrapServiceRegistry );
			standardServiceRegistry = bootstrapRequest.standardServiceRegistry();
			generateSchema( bootstrapRequest );
		}
		catch (Exception e) {
			throw new PersistenceException(
					"Error performing schema management  [persistence unit: "
							+ persistenceConfiguration.name() + "] ",
					e
			);
		}
		finally {
			if ( standardServiceRegistry != null ) {
				StandardServiceRegistryBuilder.destroy( standardServiceRegistry );
			}
			else {
				bootstrapServiceRegistry.close();
			}
		}
	}

	/// Resolve metadata from a Jakarta Persistence [PersistenceConfiguration].
	///
	/// The returned metadata is suitable for metadata-only callers and retains
	/// the resolved mapping product. Closing the result releases the
	/// bootstrap-owned service registries.
	public static MappingResolutionResult resolveMetadata(PersistenceConfiguration persistenceConfiguration) {
		final var bootstrapServiceRegistry = buildBootstrapServiceRegistry( persistenceConfiguration.properties() );
		StandardServiceRegistry standardServiceRegistry = null;
		try {
			final var bootstrapRequest =
					createEntryPointBootstrapRequest( persistenceConfiguration, bootstrapServiceRegistry );
			standardServiceRegistry = bootstrapRequest.standardServiceRegistry();
			return resolveMetadata( bootstrapRequest );
		}
		catch (Exception e) {
			if ( standardServiceRegistry != null ) {
				StandardServiceRegistryBuilder.destroy( standardServiceRegistry );
			}
			else {
				bootstrapServiceRegistry.close();
			}
			throw new PersistenceException(
					"Unable to resolve Hibernate metadata  [persistence unit: "
							+ persistenceConfiguration.name() + "] ",
					e
			);
		}
	}

	/// Build a [SessionFactory] from a persistence-unit descriptor and
	/// integration settings.
	///
	/// This is the canonical path for persistence-unit based bootstrap, including
	/// persistence.xml descriptors and container-provided
	/// `PersistenceUnitInfo` descriptors wrapped as
	/// [PersistenceUnitDescriptor].  The integration settings override or
	/// supplement values supplied by the descriptor according to the caller's
	/// entry-point contract.
	///
	/// The bootstrap-owned service registries are attached to the returned
	/// SessionFactory and are destroyed when the SessionFactory is closed.
	///
	/// @param persistenceUnitSources source adapter for the persistence unit
	/// @param integrationSettings settings supplied by the bootstrap entry point
	///
	/// @return the built SessionFactory
	///
	/// @throws PersistenceException if bootstrap fails
	///
	/// @see org.hibernate.jpa.boot.internal.PersistenceUnitInfoDescriptor
	/// @see org.hibernate.jpa.boot.internal.ParsedPersistenceXmlDescriptor
	public static SessionFactory build(
			PersistenceUnitSources persistenceUnitSources,
			Map<?, ?> integrationSettings) {
		final var persistenceUnitDescriptor = persistenceUnitSources.descriptor();
		final var bootstrapServiceRegistry = buildBootstrapServiceRegistry( persistenceUnitDescriptor, integrationSettings );
		try {
			final var bootstrapRequest = createEntryPointBootstrapRequest(
					persistenceUnitSources,
					integrationSettings,
					bootstrapServiceRegistry
			);
			return build( bootstrapRequest );
		}
		catch (Exception e) {
			bootstrapServiceRegistry.close();
			if ( e instanceof MappingException mappingException ) {
				throw mappingException;
			}
			if ( e instanceof ServiceException serviceException ) {
				throw serviceException;
			}
			throw new PersistenceException(
					"Unable to build Hibernate SessionFactory  [persistence unit: "
							+ persistenceUnitDescriptor.getName() + "] ",
					e
			);
		}
	}

	/// Perform schema management for a persistence-unit descriptor and integration
	/// settings.
	///
	/// This follows the same descriptor and settings resolution as
	/// [#build(PersistenceUnitSources, Map)], but stops after metadata
	/// resolution and invokes Hibernate's schema-management coordinator.  The
	/// service registries created for this operation are always destroyed before
	/// the method returns.
	///
	/// @param persistenceUnitSources source adapter for the persistence unit
	/// @param integrationSettings settings supplied by the bootstrap entry point
	///
	/// @throws PersistenceException if schema management fails
	public static void generateSchema(
			PersistenceUnitSources persistenceUnitSources,
			Map<?, ?> integrationSettings) {
		final var persistenceUnitDescriptor = persistenceUnitSources.descriptor();
		final var bootstrapServiceRegistry = buildBootstrapServiceRegistry( persistenceUnitDescriptor, integrationSettings );
		StandardServiceRegistry standardServiceRegistry = null;
		try {
			final var bootstrapRequest = createEntryPointBootstrapRequest(
					persistenceUnitSources,
					integrationSettings,
					bootstrapServiceRegistry
			);
			standardServiceRegistry = bootstrapRequest.standardServiceRegistry();
			generateSchema( bootstrapRequest );
		}
		catch (Exception e) {
			throw new PersistenceException(
					"Error performing schema management  [persistence unit: "
					+ persistenceUnitDescriptor.getName() + "] ",
					e
			);
		}
		finally {
			if ( standardServiceRegistry != null ) {
				StandardServiceRegistryBuilder.destroy( standardServiceRegistry );
			}
			else {
				bootstrapServiceRegistry.close();
			}
		}
	}

	/// Resolve metadata from a persistence-unit descriptor and integration settings.
	///
	/// The returned metadata is suitable for metadata-only callers and retains
	/// the resolved mapping product so later SessionFactory construction can
	/// continue through the pipeline-aware path.
	public static MappingResolutionResult resolveMetadata(
			PersistenceUnitSources persistenceUnitSources,
			Map<?, ?> integrationSettings) {
		final var persistenceUnitDescriptor = persistenceUnitSources.descriptor();
		final var bootstrapServiceRegistry = buildBootstrapServiceRegistry( persistenceUnitDescriptor, integrationSettings );
		StandardServiceRegistry standardServiceRegistry = null;
		try {
			final var bootstrapRequest = createEntryPointBootstrapRequest(
					persistenceUnitSources,
					integrationSettings,
					bootstrapServiceRegistry
			);
			standardServiceRegistry = bootstrapRequest.standardServiceRegistry();
			return resolveMetadata( bootstrapRequest );
		}
		catch (Exception e) {
			if ( standardServiceRegistry != null ) {
				StandardServiceRegistryBuilder.destroy( standardServiceRegistry );
			}
			else {
				bootstrapServiceRegistry.close();
			}
			throw new PersistenceException(
					"Unable to resolve Hibernate metadata  [persistence unit: "
							+ persistenceUnitDescriptor.getName() + "] ",
					e
			);
		}
	}

	private static MappingResolutionResult resolveMetadata(EntryPointBootstrapRequest bootstrapRequest) {
		final var standardServiceRegistry = bootstrapRequest.standardServiceRegistry();
		final var typeConfiguration = MappingResolutionOptionsImpl.createTypeConfiguration( standardServiceRegistry );
		final var mappingResolutionOptions =
				new MappingResolutionOptionsImpl( standardServiceRegistry, typeConfiguration );
		final var bootstrapContext = createBootstrapContext(
				bootstrapRequest.bootstrapSettings(),
				standardServiceRegistry,
				typeConfiguration
		);
		final var resolvedMapping = MappingResolutionPipeline.resolve(
				bootstrapRequest.bootstrapSettings(),
				bootstrapRequest.mappingSettings(),
				bootstrapRequest.mappingSources(),
				bootstrapRequest.mappingCustomizations(),
				bootstrapRequest.functionCustomizations(),
				bootstrapContext,
				mappingResolutionOptions
		);
		populateFunctionRegistry(
				resolvedMapping.metadata().getFunctionRegistry(),
				bootstrapRequest.functionCustomizations(),
				standardServiceRegistry,
				typeConfiguration
		);
		final var serviceRegistryCloser = new OwnedServiceRegistryCloser(
				(ServiceRegistryImplementor) standardServiceRegistry
		);
		return new MappingResolutionResult(
				new ResolvedMappingImplementor( resolvedMapping ),
				bootstrapRequest.bootstrapSettings().configurationValues(),
				serviceRegistryCloser
		);
	}

	/// Build a [SessionFactoryImplementor] from fully resolved bootstrap
	/// inputs.
	///
	/// This is the core orchestration operation used by the entry-point adapter
	/// overloads after they have resolved settings, collected source
	/// contributions, and created the service registry.  It resolves mapping and
	/// then delegates final runtime factory creation to
	/// [SessionFactoryPipeline].
	///
	/// @param request resolved inputs for SessionFactory bootstrap
	///
	/// @return the built SessionFactory
	public static SessionFactoryImplementor build(BootstrapPipelineRequest request) {
		Objects.requireNonNull( request );
		final var typeConfiguration = MappingResolutionOptionsImpl.createTypeConfiguration( request.serviceRegistry() );
		final var standardServiceRegistry = getStandardServiceRegistry( request.serviceRegistry() );
		final var mappingResolutionOptions =
				new MappingResolutionOptionsImpl( standardServiceRegistry, typeConfiguration );
		final var bootstrapContext = createBootstrapContext(
				request.bootstrapSettings(),
				standardServiceRegistry,
				typeConfiguration
		);
		final var resolvedMapping = MappingResolutionPipeline.resolve(
				request.bootstrapSettings(),
				request.mappingSettings(),
				request.mappingSources(),
				request.mappingCustomizations(),
				request.functionCustomizations(),
				bootstrapContext,
				mappingResolutionOptions
		);
		populateFunctionRegistry(
				resolvedMapping.metadata().getFunctionRegistry(),
				request.functionCustomizations(),
				standardServiceRegistry,
				typeConfiguration
		);
		return SessionFactoryPipeline.build(
				request.sessionFactorySettings(),
				resolvedMapping,
				request.serviceRegistry(),
				request.additionalSessionFactoryObservers()
		);
	}

	private static SessionFactory build(EntryPointBootstrapRequest bootstrapRequest) {
		final var sessionFactorySettings = SettingsResolver.resolveSessionFactorySettings(
				bootstrapRequest.bootstrapSettings(),
				bootstrapRequest.standardServiceRegistry()
		);
		return build(
				new BootstrapPipelineRequest(
						bootstrapRequest.bootstrapSettings(),
						bootstrapRequest.mappingSettings(),
						bootstrapRequest.mappingSources(),
						bootstrapRequest.mappingCustomizations(),
						bootstrapRequest.functionCustomizations(),
						sessionFactorySettings,
						bootstrapRequest.standardServiceRegistry(),
						new SessionFactoryObserver[] { ServiceRegistryCloser.INSTANCE }
				)
		);
	}

	private static void generateSchema(EntryPointBootstrapRequest bootstrapRequest) {
		final var typeConfiguration = MappingResolutionOptionsImpl.createTypeConfiguration( bootstrapRequest.standardServiceRegistry() );
		final var mappingResolutionOptions = new MappingResolutionOptionsImpl(
				bootstrapRequest.standardServiceRegistry(),
				typeConfiguration
		);
		final var bootstrapContext = createBootstrapContext(
				bootstrapRequest.bootstrapSettings(),
				bootstrapRequest.standardServiceRegistry(),
				typeConfiguration
		);
		final var resolvedMapping = MappingResolutionPipeline.resolve(
				bootstrapRequest.bootstrapSettings(),
				bootstrapRequest.mappingSettings(),
				bootstrapRequest.mappingSources(),
				bootstrapRequest.mappingCustomizations(),
				bootstrapRequest.functionCustomizations(),
				bootstrapContext,
				mappingResolutionOptions
		);
		populateFunctionRegistry(
				resolvedMapping.metadata().getFunctionRegistry(),
				bootstrapRequest.functionCustomizations(),
				bootstrapRequest.standardServiceRegistry(),
				typeConfiguration
		);
		BeanValidationIntegrator.applyRelationalConstraints( resolvedMapping.metadata(),
				bootstrapRequest.standardServiceRegistry(), null );
		SchemaManagementToolCoordinator.process(
				resolvedMapping.metadata(),
				bootstrapRequest.standardServiceRegistry(),
				bootstrapRequest.bootstrapSettings().configurationValues(),
				DelayedDropRegistryNotAvailableImpl.INSTANCE
		);
	}

	private static EntryPointBootstrapRequest createEntryPointBootstrapRequest(
			PersistenceConfiguration persistenceConfiguration,
			org.hibernate.boot.registry.BootstrapServiceRegistry bootstrapServiceRegistry) {
		final var configurationValues = configurationValues( persistenceConfiguration );
		if ( getBoolean( FLUSH_BEFORE_COMPLETION, configurationValues ) ) {
			JPA_BOOT_LOGGER.flushBeforeCompletionSettingIgnored( FLUSH_BEFORE_COMPLETION );
			configurationValues.put( FLUSH_BEFORE_COMPLETION, String.valueOf( false ) );
		}
		final var bootstrapSettings = SettingsResolver.resolveBootstrapSettings(
				configurationValues,
				true
		);
		final var mappingSettings = SettingsResolver.resolveMappingSettings(
				bootstrapSettings,
				persistenceConfiguration.defaultToOneFetchType()
		);
		final var standardServiceRegistry = StandardServiceRegistryBuilder.forJpa( bootstrapServiceRegistry )
				.applySettings( bootstrapSettings.configurationValues() )
				.build();
		final var contributionDiscoveryContext = contributionDiscoveryContext( standardServiceRegistry );
		final var mappingSources = resolveMappingSources(
				persistenceConfiguration,
				bootstrapSettings,
				mappingSettings,
				contributionDiscoveryContext
		);
		return new EntryPointBootstrapRequest(
				bootstrapSettings,
				mappingSettings,
				standardServiceRegistry,
				mappingSources,
				mappingCustomizations( bootstrapSettings.configurationValues() ),
				FunctionRegistryCustomizations.NONE
		);
	}

	private static EntryPointBootstrapRequest createEntryPointBootstrapRequest(
			PersistenceUnitSources persistenceUnitSources,
			Map<?, ?> integrationSettings,
			org.hibernate.boot.registry.BootstrapServiceRegistry bootstrapServiceRegistry) {
		final var persistenceUnitDescriptor = persistenceUnitSources.descriptor();
		persistenceUnitSources.registerClassTransformer( integrationSettings );

		final var bootstrapSettings = ignoreFlushBeforeCompletion( SettingsResolver.resolveBootstrapSettings(
				persistenceUnitDescriptor,
				integrationSettings
		) );
		final var mappingSettings = SettingsResolver.resolveMappingSettings(
				bootstrapSettings,
				persistenceUnitDescriptor.getDefaultToOneFetchType()
		);
		final var standardServiceRegistry = StandardServiceRegistryBuilder.forJpa( bootstrapServiceRegistry )
				.applySettings( bootstrapSettings.configurationValues() )
				.build();
		final var contributionDiscoveryContext = contributionDiscoveryContext( standardServiceRegistry );
		return new EntryPointBootstrapRequest(
				bootstrapSettings,
				mappingSettings,
				standardServiceRegistry,
				persistenceUnitSources.collect(
						bootstrapSettings, mappingSettings,
						contributionDiscoveryContext
				),
				mappingCustomizations( bootstrapSettings.configurationValues() ),
				FunctionRegistryCustomizations.NONE
		);
	}

	/// Jakarta Persistence bootstrap ignores an enabled flush-before-completion setting.
	/// Resolved settings are immutable, so the override produces a new snapshot.
	private static ResolvedBootstrapSettings ignoreFlushBeforeCompletion(ResolvedBootstrapSettings bootstrapSettings) {
		if ( !getBoolean( FLUSH_BEFORE_COMPLETION, bootstrapSettings.configurationValues() ) ) {
			return bootstrapSettings;
		}
		JPA_BOOT_LOGGER.flushBeforeCompletionSettingIgnored( FLUSH_BEFORE_COMPLETION );
		final var configurationValues = new LinkedHashMap<>( bootstrapSettings.configurationValues() );
		configurationValues.put( FLUSH_BEFORE_COMPLETION, String.valueOf( false ) );
		return new ResolvedBootstrapSettings( configurationValues, bootstrapSettings.jpaBootstrap() );
	}

	@SuppressWarnings("removal")
	private static MappingCustomizations mappingCustomizations(Map<String, Object> configurationValues) {
		final var setting = configurationValues.get( JpaSettings.TYPE_CONTRIBUTORS );
		if ( setting == null ) {
			return MappingCustomizations.NONE;
		}
		if ( setting instanceof TypeContributorList contributorList ) {
			return new MappingCustomizations(
					Map.of(),
					contributorList.getTypeContributors(),
					List.of()
			);
		}
		throw new PersistenceException(
				"Setting '" + JpaSettings.TYPE_CONTRIBUTORS
						+ "' must implement " + TypeContributorList.class.getName()
		);
	}

	private static MappingSources resolveMappingSources(
			PersistenceConfiguration persistenceConfiguration,
			ResolvedBootstrapSettings bootstrapSettings,
			ResolvedMappingSettings mappingSettings,
			ContributionDiscoveryContext contributionDiscoveryContext) {
		if ( persistenceConfiguration instanceof HibernatePersistenceConfiguration hibernatePersistenceConfiguration ) {
			return ConfigurationMappingProcessor.discover(
					hibernatePersistenceConfiguration,
					bootstrapSettings,
					mappingSettings,
					contributionDiscoveryContext
			);
		}
		else {
			return ConfigurationMappingProcessor.declared( persistenceConfiguration );
		}
	}

	private static ContributionDiscoveryContext contributionDiscoveryContext(StandardServiceRegistry serviceRegistry) {
		return new ContributionDiscoveryContext( serviceRegistry.requireService( ClassLoaderService.class ) );
	}

	private static BootstrapContextImpl createBootstrapContext(
			ResolvedBootstrapSettings bootstrapSettings,
			StandardServiceRegistry serviceRegistry,
			TypeConfiguration typeConfiguration) {
		final var bootstrapContext = new BootstrapContextImpl( serviceRegistry, typeConfiguration );
		if ( bootstrapSettings.jpaBootstrap() ) {
			bootstrapContext.markAsJpaBootstrap();
		}
		return bootstrapContext;
	}

	private static StandardServiceRegistry getStandardServiceRegistry(org.hibernate.service.ServiceRegistry serviceRegistry) {
		if ( serviceRegistry instanceof StandardServiceRegistry standardServiceRegistry ) {
			return standardServiceRegistry;
		}
		throw new PersistenceException(
				"BootstrapPipeline requires a StandardServiceRegistry, but received "
						+ serviceRegistry.getClass().getName()
		);
	}

	private static void populateFunctionRegistry(
			SqmFunctionRegistry functionRegistry,
			FunctionRegistryCustomizations functionCustomizations,
			org.hibernate.service.ServiceRegistry serviceRegistry,
			TypeConfiguration typeConfiguration) {
		FunctionRegistryCoordinator.populate( functionRegistry, functionCustomizations, serviceRegistry, typeConfiguration );
	}

	private static Map<String, Object> configurationValues(PersistenceConfiguration persistenceConfiguration) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		persistenceConfiguration.properties().forEach( (key, value) -> {
			if ( key != null ) {
				configurationValues.put( key.toString(), value );
			}
		} );
		collectSchemaManagementActions( persistenceConfiguration, configurationValues::putIfAbsent );
		configurationValues.put( PersistenceSettings.PERSISTENCE_UNIT_NAME, persistenceConfiguration.name() );
		putIfNonNull( configurationValues, JAKARTA_TRANSACTION_TYPE, persistenceConfiguration.transactionType() );
		putIfNonNull( configurationValues, JAKARTA_JTA_DATASOURCE, persistenceConfiguration.jtaDataSource() );
		putIfNonNull( configurationValues, JAKARTA_NON_JTA_DATASOURCE, persistenceConfiguration.nonJtaDataSource() );
		putIfNonNull( configurationValues, JAKARTA_VALIDATION_MODE, persistenceConfiguration.validationMode() );
		putIfNonNull( configurationValues, JAKARTA_SHARED_CACHE_MODE, persistenceConfiguration.sharedCacheMode() );
		return configurationValues;
	}

	private static void collectSchemaManagementActions(
			PersistenceConfiguration persistenceConfiguration,
			java.util.function.BiConsumer<String, Object> collector) {
		collectSchemaManagementAction(
				persistenceConfiguration.schemaManagementDatabaseAction(),
				JAKARTA_HBM2DDL_DATABASE_ACTION,
				collector
		);
		collectSchemaManagementAction(
				persistenceConfiguration.schemaManagementScriptsAction(),
				JAKARTA_HBM2DDL_SCRIPTS_ACTION,
				collector
		);
	}

	private static void collectSchemaManagementAction(
			SchemaManagementAction action,
			String settingName,
			java.util.function.BiConsumer<String, Object> collector) {
		if ( action != null && action != SchemaManagementAction.NONE ) {
			collector.accept( settingName, Action.interpretJpaSetting( action ) );
		}
	}

	private static void putIfNonNull(Map<String, Object> configurationValues, String name, Object value) {
		if ( value != null ) {
			configurationValues.putIfAbsent( name, value );
		}
	}

	private static BootstrapServiceRegistry buildBootstrapServiceRegistry(Map<?, ?> settings) {
		final var builder = new BootstrapServiceRegistryBuilder();
		if ( settings.get( AvailableSettings.CLASSLOADERS ) instanceof Collection<?> loaders ) {
			loaders.forEach( loader -> builder.applyClassLoader( (ClassLoader) loader ) );
		}
		applyIntegrators( builder, settings );
		return builder.build();
	}

	private static BootstrapServiceRegistry buildBootstrapServiceRegistry(
			PersistenceUnitDescriptor persistenceUnitDescriptor, Map<?, ?> integrationSettings) {
		final var builder = new BootstrapServiceRegistryBuilder();
		final var persistenceUnitClassLoader = persistenceUnitDescriptor.getClassLoader();
		if ( persistenceUnitClassLoader != null ) {
			builder.applyClassLoader( persistenceUnitClassLoader );
		}
		if ( integrationSettings != null
				&& integrationSettings.get( AvailableSettings.CLASSLOADERS ) instanceof Collection<?> loaders ) {
			loaders.forEach( loader -> builder.applyClassLoader( (ClassLoader) loader ) );
		}
		applyIntegrators( builder, integrationSettings != null && integrationSettings.get( JpaSettings.INTEGRATOR_PROVIDER ) != null
				? integrationSettings : persistenceUnitDescriptor.getProperties() );
		return builder.build();
	}

	private static void applyIntegrators(BootstrapServiceRegistryBuilder builder, Map<?, ?> settings) {
		if ( settings != null && settings.get( JpaSettings.INTEGRATOR_PROVIDER ) instanceof IntegratorProvider provider ) {
			provider.getIntegrators().forEach( builder::applyIntegrator );
		}
	}

	/// Intermediate request produced by adapting raw entry-point inputs.
	///
	/// Unlike [BootstrapPipelineRequest], this request does not include
	/// SessionFactory-level settings.  It represents the common resolved inputs
	/// needed by both one-shot SessionFactory construction and schema generation.
	private record EntryPointBootstrapRequest(
			ResolvedBootstrapSettings bootstrapSettings,
			ResolvedMappingSettings mappingSettings,
			StandardServiceRegistry standardServiceRegistry,
			MappingSources mappingSources,
			MappingCustomizations mappingCustomizations,
			FunctionRegistryCustomizations functionCustomizations) {
	}

	private static class ServiceRegistryCloser implements SessionFactoryObserver {
		private static final ServiceRegistryCloser INSTANCE = new ServiceRegistryCloser();

		@Override
		public void sessionFactoryClosed(SessionFactory sessionFactory) {
			final var factoryImplementor = (SessionFactoryImplementor) sessionFactory;
			close( factoryImplementor.getServiceRegistry() );
		}

		private void close(ServiceRegistryImplementor serviceRegistry) {
			serviceRegistry.destroy();
			final var basicRegistry =
					(ServiceRegistryImplementor)
							serviceRegistry.getParentServiceRegistry();
			if ( basicRegistry != null ) {
				basicRegistry.destroy();
			}
		}
	}

	private static class OwnedServiceRegistryCloser implements SessionFactoryObserver, Runnable {
		private final ServiceRegistryImplementor serviceRegistry;
		private final AtomicBoolean closed = new AtomicBoolean();

		private OwnedServiceRegistryCloser(ServiceRegistryImplementor serviceRegistry) {
			this.serviceRegistry = serviceRegistry;
		}

		@Override
		public void sessionFactoryClosed(SessionFactory sessionFactory) {
			run();
		}

		@Override
		public void run() {
			if ( closed.compareAndSet( false, true ) ) {
				ServiceRegistryCloser.INSTANCE.close( serviceRegistry );
			}
		}
	}
}
