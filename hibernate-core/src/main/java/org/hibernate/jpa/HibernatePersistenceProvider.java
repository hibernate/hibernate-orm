package org.hibernate.jpa;

import static org.hibernate.cfg.BytecodeSettings.ENHANCER_ENABLE_DIRTY_TRACKING;
import static org.hibernate.cfg.BytecodeSettings.ENHANCER_ENABLE_LAZY_INITIALIZATION;
import static org.hibernate.cfg.BytecodeSettings.ENHANCER_ENABLE_ASSOCIATION_MANAGEMENT;
import static org.hibernate.cfg.BytecodeSettings.BYTECODE_PROVIDER_INSTANCE;

import java.util.Locale;

import org.hibernate.boot.pipeline.internal.source.PersistenceUnitSources;
import jakarta.annotation.Nonnull;
import org.hibernate.boot.model.process.internal.EnhancementCandidates;
import org.hibernate.SPI;
import org.hibernate.Incubating;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.spi.ClassTransformer;
import jakarta.persistence.spi.LoadState;
import jakarta.persistence.spi.PersistenceProvider;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.ProviderUtil;
import jakarta.annotation.Nullable;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.bytecode.enhance.spi.EnhancementModel;
import org.hibernate.bytecode.enhance.spi.EnhancementOptions;
import org.hibernate.jpa.internal.enhance.PersistenceUnitEnhancementModel;
import org.hibernate.jpa.internal.enhance.PersistenceUnitEnhancementState;
import org.hibernate.bytecode.spi.BytecodeProvider;
import org.hibernate.jpa.boot.internal.PersistenceUnitInfoDescriptor;
import org.hibernate.jpa.boot.spi.PersistenceUnitDescriptor;
import org.hibernate.jpa.boot.spi.PersistenceXmlParser;
import org.hibernate.jpa.internal.TransformerTracker;
import org.hibernate.jpa.internal.TransformerTracker.TransformerKey;
import org.hibernate.jpa.internal.enhance.EnhancingClassTransformerImpl;
import org.hibernate.jpa.internal.enhance.ClientClassTransformer;
import org.hibernate.jpa.internal.util.PersistenceUtilHelper;
import org.hibernate.jpa.internal.util.PersistenceUtilHelper.MetadataCache;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static java.util.Collections.emptyMap;
import static java.util.Collections.unmodifiableMap;
import static org.hibernate.jpa.boot.spi.ProviderChecker.isProvider;
import static org.hibernate.jpa.internal.ClassTransformerLogging.CLASS_TRANSFORMER_LOGGER;
import static org.hibernate.jpa.internal.JpaBootLogging.JPA_BOOT_LOGGER;
import static org.hibernate.jpa.internal.PersistenceUnitLogging.PERSISTENCE_UNIT_LOGGER;
import static org.hibernate.internal.log.DeprecationLogging.DEPRECATION_LOGGER;

/**
 * The best-ever implementation of a JPA {@link PersistenceProvider}.
 *
 * @author Gavin King
 * @author Steve Ebersole
 * @author Brett Meyer
 */
public class HibernatePersistenceProvider implements PersistenceProvider {
	private final PersistenceUnitEnhancementState.Registry enhancementStates = new PersistenceUnitEnhancementState.Registry();

	/**
	 * {@inheritDoc}
	 *
	 * @implSpec The values passed in the {@code map} override values found
	 *           in {@code persistence.xml} according to the JPA specification.
	 */
	@Override
	public EntityManagerFactory createEntityManagerFactory(String persistenceUnitName, Map<?,?> map) {
		JPA_BOOT_LOGGER.creatingEntityManagerFactory( persistenceUnitName );
		final var persistenceUnitDescriptor = getPersistenceUnitDescriptorOrNull( persistenceUnitName, map );
		if ( persistenceUnitDescriptor == null ) {
			PERSISTENCE_UNIT_LOGGER.unableToObtainPersistenceUnit("null");
			return null;
		}
		else {
			return org.hibernate.boot.pipeline.internal.BootstrapPipeline.build(
					PersistenceUnitSources.standalone( persistenceUnitDescriptor ),
					wrap( map )
			);
		}
	}

	private PersistenceUnitDescriptor getPersistenceUnitDescriptorOrNull(
			String persistenceUnitName,
			Map<?,?> properties) {
		return getPersistenceUnitDescriptorOrNull(
				persistenceUnitName,
				properties,
				null,
				null
		);
	}

	private PersistenceUnitDescriptor getPersistenceUnitDescriptorOrNull(
			String persistenceUnitName,
			Map<?,?> properties,
			@Nullable ClassLoader providedClassLoader,
			@Nullable ClassLoaderService providedClassLoaderService) {
		PERSISTENCE_UNIT_LOGGER.locatingPersistenceUnit( persistenceUnitName );
		final var integration = wrap( properties );
		final var units = locatePersistenceUnits( integration, providedClassLoader, providedClassLoaderService );
		PERSISTENCE_UNIT_LOGGER.persistenceUnitsLocatedAndParsed( units.size() );
		if ( persistenceUnitName == null && units.size() > 1 ) {
			// no persistence-unit name was specified, and we found multiple persistence-units
			throw new PersistenceException( "No name provided and multiple persistence units found" );
		}

		for ( var persistenceUnit : units ) {
			if ( PERSISTENCE_UNIT_LOGGER.isTraceEnabled() ) {
				PERSISTENCE_UNIT_LOGGER.checkingPersistenceUnitName(
						persistenceUnit.getName(),
						persistenceUnit.getProviderClassName(),
						persistenceUnitName
				);
			}

			final boolean matches =
					persistenceUnitName == null
					|| persistenceUnit.getName().equals( persistenceUnitName );
			if ( matches ) {
				// See if we (Hibernate) are the persistence provider
				if ( isProvider( persistenceUnit, properties ) ) {
					return persistenceUnit;
				}
				else {
					PERSISTENCE_UNIT_LOGGER.excludingPersistenceUnitOnProviderMismatch();
				}

			}
			else {
				PERSISTENCE_UNIT_LOGGER.excludingPersistenceUnitOnNameMismatch();
			}
		}

		PERSISTENCE_UNIT_LOGGER.noMatchingPersistenceUnits();
		return null;
	}

	protected static Map<?,?> wrap(Map<?,?> properties) {
		return properties == null ? emptyMap() : unmodifiableMap( properties );
	}

	// Check before changing: may be overridden in Quarkus
	protected Collection<PersistenceUnitDescriptor> locatePersistenceUnits(
			Map<?, ?> integration,
			ClassLoader providedClassLoader,
			ClassLoaderService providedClassLoaderService) {
		try {
			final var parser =
					PersistenceXmlParser.create( integration, providedClassLoader, providedClassLoaderService );
			final var xmlUrls =
					parser.getClassLoaderService()
							.locateResources( "META-INF/persistence.xml" );
			if ( xmlUrls.isEmpty() ) {
				PERSISTENCE_UNIT_LOGGER.unableToFindPersistenceXmlOnClasspath();
				return List.of();
			}
			else {
				return parser.parse( xmlUrls ).values();
			}
		}
		catch (Exception e) {
			PERSISTENCE_UNIT_LOGGER.unableToLocatePersistenceUnits( e );
			throw new PersistenceException( "Unable to locate persistence units", e );
		}
	}

	/**
	 * {@inheritDoc}
	 *
	 * @implSpec The values passed in the {@code map} override values found
	 *           in {@link PersistenceUnitInfo#getProperties()} according to
	 *           the JPA specification.
	 */
	@Override
	public EntityManagerFactory createContainerEntityManagerFactory(PersistenceUnitInfo info, Map<?,?> map) {
		JPA_BOOT_LOGGER.creatingContainerEntityManagerFactory( info.getPersistenceUnitName() );
		return org.hibernate.boot.pipeline.internal.BootstrapPipeline.build(
				PersistenceUnitSources.container( new PersistenceUnitInfoDescriptor( info ) ),
				wrap( map )
		);
	}

	/**
	 * {@inheritDoc}
	 *
	 * @implSpec The values passed in the {@code map} override values found
	 *           in {@link PersistenceUnitInfo#getProperties()} according to
	 *           the JPA specification.
	 */
	@Override
	public void generateSchema(PersistenceUnitInfo info, Map<?,?> map) {
		JPA_BOOT_LOGGER.generatingSchemaForPersistenceUnitInfo( info.getPersistenceUnitName() );
		org.hibernate.boot.pipeline.internal.BootstrapPipeline.generateSchema(
				PersistenceUnitSources.container( new PersistenceUnitInfoDescriptor( info ) ),
				wrap( map )
		);
	}

	/**
	 * {@inheritDoc}
	 *
	 * @implSpec The values passed in the {@code map} override values found
	 *           in {@code persistence.xml} according to the JPA specification.
	 */
	@Override
	public boolean generateSchema(String persistenceUnitName, Map<?,?> map) {
		JPA_BOOT_LOGGER.generatingSchemaForPersistenceUnitName( persistenceUnitName );
		final var persistenceUnitDescriptor = getPersistenceUnitDescriptorOrNull( persistenceUnitName, map );
		if ( persistenceUnitDescriptor == null ) {
			PERSISTENCE_UNIT_LOGGER.unableToObtainPersistenceUnit("false");
			return false;
		}
		else {
			org.hibernate.boot.pipeline.internal.BootstrapPipeline.generateSchema(
					PersistenceUnitSources.standalone( persistenceUnitDescriptor ),
					wrap( map )
			);
			return true;
		}
	}

	@Override
	public boolean generateSchema(@Nonnull PersistenceConfiguration persistenceConfiguration) {
		JPA_BOOT_LOGGER.generatingSchemaForPersistenceUnitName( persistenceConfiguration.name() );
		if ( !isRequestedProvider( persistenceConfiguration ) ) {
			PERSISTENCE_UNIT_LOGGER.excludingPersistenceUnitOnProviderMismatch();
			return false;
		}
		org.hibernate.boot.pipeline.internal.BootstrapPipeline.generateSchema( persistenceConfiguration );
		return true;
	}

	@Override
	public EntityManagerFactory createEntityManagerFactory(@Nonnull PersistenceConfiguration configuration) {
		if ( !isRequestedProvider( configuration ) ) {
			PERSISTENCE_UNIT_LOGGER.excludingPersistenceUnitOnProviderMismatch();
			return null;
		}
		return org.hibernate.boot.pipeline.internal.BootstrapPipeline.build( configuration );
	}

	private static boolean isRequestedProvider(PersistenceConfiguration configuration) {
		return isProvider( configuration );
	}

	@Override
	public ProviderUtil getProviderUtil() {
		return ProviderUtilImpl.INSTANCE;
	}

	@Override
	@Nonnull
	public ClassTransformer getClassTransformer(
			@Nonnull PersistenceUnitInfo persistenceUnit,
			@Nullable Map<?, ?> integrationSettings) {
		EnhancementCandidates.forContainer( persistenceUnit );
		integrationSettings = integrationSettings == null ? Map.of() : integrationSettings;
		var transformerKey = TransformerKey.from( persistenceUnit );
		if ( !TransformerTracker.canSupplyTransformer( transformerKey ) ) {
			if ( CLASS_TRANSFORMER_LOGGER.isTraceEnabled() ) {
				CLASS_TRANSFORMER_LOGGER.duplicateClassTransformerRequest( transformerKey.puName(), transformerKey.loaderName() );
			}
			return null;
		}

		if ( CLASS_TRANSFORMER_LOGGER.isTraceEnabled() ) {
			CLASS_TRANSFORMER_LOGGER.classTransformerRequested( transformerKey.puName(), transformerKey.loaderName() );
		}

		//noinspection removal
		final boolean dirtyTrackingEnabled = resolveEnhancementProperty(
				ENHANCER_ENABLE_DIRTY_TRACKING,
				integrationSettings,
				persistenceUnit,
				true
		);
		//noinspection removal
		final boolean lazyInitializationEnabled = resolveEnhancementProperty(
				ENHANCER_ENABLE_LAZY_INITIALIZATION,
				integrationSettings,
				persistenceUnit,
				true
		);
		final boolean associationManagementEnabled = resolveEnhancementProperty(
				ENHANCER_ENABLE_ASSOCIATION_MANAGEMENT,
				integrationSettings,
				persistenceUnit,
				false
		);

		if ( !lazyInitializationEnabled ) {
			//noinspection removal
			DEPRECATION_LOGGER.deprecatedSettingForRemoval( ENHANCER_ENABLE_LAZY_INITIALIZATION, "true" );
		}
		if ( !dirtyTrackingEnabled ) {
			//noinspection removal
			DEPRECATION_LOGGER.deprecatedSettingForRemoval( ENHANCER_ENABLE_DIRTY_TRACKING, "true" );
		}

		if ( dirtyTrackingEnabled || lazyInitializationEnabled || associationManagementEnabled ) {
			final var classLoader = persistenceUnit.getNewTempClassLoader();
			//noinspection ConstantValue
			if ( classLoader == null ) {
				throw new PersistenceException( String.format( Locale.ROOT,
						"[persistence unit: %s] Enhancement requires a temp class loader, but none was given",
						persistenceUnit.getPersistenceUnitName()
				) );
			}

			final var state = enhancementStates.get(persistenceUnit, () -> createEnhancementModel(persistenceUnit));
			final var provider = state.resolveProvider(getExplicitBytecodeProvider(integrationSettings, persistenceUnit));
			state.discoverTemporaryTypes(classLoader, provider);
			final var classTransformer = new EnhancingClassTransformerImpl(state,
					EnhancementOptions.of(dirtyTrackingEnabled, lazyInitializationEnabled, associationManagementEnabled),
					provider);

			return classTransformer;
		}

		return null;
	}

	/// Returns an optional client-code transformer for a container to install.
	/// Targets must already have compatible managed enhancement from tooling, or
	/// the container must arrange it before defining them. When both transformations
	/// apply to a class, managed enhancement precedes client enhancement; a client
	/// may still be transformed before another class scheduled as its target.
	/// Runtime managed-feature settings do not disable this transformer, since
	/// tooling may already have enhanced its targets. Requesting this transformer
	/// does not register or consume the managed-class transformer.
	///
	/// @since 8.1
	@SPI
	@Incubating(since = "8.1")
	@Nonnull
	public ClassTransformer getClientClassTransformer(
			@Nonnull PersistenceUnitInfo info,
			@Nullable Map<?, ?> properties) {
		final var settings = properties == null ? Map.of() : properties;
		final var temporaryLoader = info.getNewTempClassLoader();
		//noinspection ConstantValue
		if ( temporaryLoader == null ) {
			throw new PersistenceException( "[persistence unit: " + info.getPersistenceUnitName()
					+ "] Client enhancement requires a temp class loader, but none was given" );
		}
		final var state = enhancementStates.get(info, () -> createEnhancementModel(info));
		final var provider = state.resolveProvider(getExplicitBytecodeProvider(settings, info));
		state.discoverTemporaryTypes(temporaryLoader, provider);
		return new ClientClassTransformer(state, provider);
	}

	private boolean resolveEnhancementProperty(
			String propertyName,
			Map<?, ?> integrationSettings,
			PersistenceUnitInfo persistenceUnitInfo,
			boolean defaultValue) {
		// prefer integration settings
		var integrationSetting = integrationSettings.get( propertyName );
		if ( integrationSetting != null ) {
			return Boolean.parseBoolean( integrationSetting.toString() );
		}

		// check the persistence unit config
		var unitSetting = persistenceUnitInfo.getProperties().get( propertyName );
		if ( unitSetting != null ) {
			return Boolean.parseBoolean( unitSetting.toString() );
		}

		return defaultValue;
	}

	@SPI
	protected EnhancementModel createEnhancementModel(PersistenceUnitInfo unit) {
		return new PersistenceUnitEnhancementModel(EnhancementCandidates.forContainer(unit));
	}

	private BytecodeProvider getExplicitBytecodeProvider(
			Map<?, ?> integrationSettings,
			PersistenceUnitInfo persistenceUnit) {
		// again, prefer integration settings
		var setting = integrationSettings.get( BYTECODE_PROVIDER_INSTANCE );
		if ( setting == null ) {
			setting = persistenceUnit.getProperties().get( BYTECODE_PROVIDER_INSTANCE );
		}

		if ( setting != null && ! (setting instanceof BytecodeProvider) ) {
			throw new PersistenceException( String.format( Locale.ROOT,
					"Property %s was set to `%s`, which is not compatible with the expected type %s",
					BYTECODE_PROVIDER_INSTANCE,
					setting,
					BytecodeProvider.class.getName()
			) );
		}

		return (BytecodeProvider) setting;
	}


	private static class ProviderUtilImpl implements ProviderUtil {
		public static final ProviderUtilImpl INSTANCE = new ProviderUtilImpl();

		private final MetadataCache cache = new MetadataCache();

		@Override
		public LoadState isLoadedWithoutReference(Object proxy, String property) {
			return PersistenceUtilHelper.isLoadedWithoutReference( proxy, property, cache );
		}
		@Override
		public LoadState isLoadedWithReference(Object proxy, String property) {
			return PersistenceUtilHelper.isLoadedWithReference( proxy, property, cache );
		}
		@Override
		public LoadState isLoaded(Object object) {
			return PersistenceUtilHelper.getLoadState( object );
		}
	}
}
