package org.hibernate.orm.test.boot.models.bind;

import java.util.List;
import java.util.Set;

import org.hibernate.boot.model.TypeContributions;
import org.hibernate.boot.internal.BootstrapContextImpl;
import org.hibernate.boot.internal.InFlightMetadataCollectorImpl;
import org.hibernate.boot.mapping.internal.context.MetadataBuildingContextRootImpl;
import org.hibernate.boot.mapping.internal.context.MetadataBuildingContextRootInput;
import org.hibernate.boot.mapping.internal.context.RootMappingDefaults;
import org.hibernate.boot.mapping.internal.context.BindingContextImpl;
import org.hibernate.boot.mapping.internal.context.BindingOptionsImpl;
import org.hibernate.boot.mapping.internal.context.BindingStateImpl;
import org.hibernate.boot.mapping.internal.context.InFlightMetadataCollectorAdapter;
import org.hibernate.boot.mapping.internal.binders.BindingCoordinator;
import org.hibernate.boot.mapping.internal.categorize.CategorizedDomainModelImpl;
import org.hibernate.boot.mapping.internal.categorize.DomainModelCategorizer;
import org.hibernate.boot.mapping.internal.categorize.EntityHierarchyImpl;
import org.hibernate.boot.pipeline.internal.FunctionRegistryCoordinator;
import org.hibernate.boot.pipeline.internal.FunctionRegistryCustomizations;
import org.hibernate.boot.pipeline.internal.ResolvedMapping;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.pipeline.internal.TypeContributionCoordinator;
import org.hibernate.boot.pipeline.internal.source.PreparedMappingSources;
import org.hibernate.boot.pipeline.internal.source.MappingSourcePreparationContext;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.spi.BasicTypeRegistration;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.hibernate.testing.boot.MetadataBuildingContextTestingImpl;
import org.hibernate.usertype.CompositeUserType;

import jakarta.persistence.AttributeConverter;

/**
 * @author Steve Ebersole
 */
public class BindingTestingHelper {
	public static void checkDomainModel(
			DomainModelCheck check,
			StandardServiceRegistry serviceRegistry,
			Class<?>... domainClasses) {
		checkDomainModel( check, serviceRegistry, List.of(), domainClasses );
	}

	public static void checkDomainModel(
			DomainModelCheck check,
			StandardServiceRegistry serviceRegistry,
			List<String> mappingFiles,
			Class<?>... domainClasses) {
		final var typeConfiguration = new org.hibernate.type.spi.TypeConfiguration();
		final var mappingResolutionOptions =
				new org.hibernate.boot.pipeline.internal.MappingResolutionOptionsImpl(
						serviceRegistry,
						typeConfiguration
				);
		final BootstrapContextImpl bootstrapContext =
				new BootstrapContextImpl( serviceRegistry, typeConfiguration );

		final InFlightMetadataCollectorImpl metadataCollector = new InFlightMetadataCollectorImpl(
				bootstrapContext,
				mappingResolutionOptions
		);

		final MetadataBuildingContextRootImpl metadataBuildingContext = new MetadataBuildingContextRootImpl(
				MetadataBuildingContextRootInput.create(
				"models",
				bootstrapContext,
				mappingResolutionOptions,
				metadataCollector,
				new RootMappingDefaults(
						mappingResolutionOptions.getMappingDefaults(),
						metadataCollector.getPersistenceUnitMetadata()
				)
		) );
		bootstrapContext.getTypeConfiguration().scope( metadataBuildingContext );
		applyTypeContributions( metadataBuildingContext );
		final PreparedMappingSources resolvedMappingSources = buildPreparedMappingSources(
				metadataBuildingContext,
				mappingFiles,
				domainClasses
		);
		final CategorizedDomainModelImpl categorizedDomainModel = DomainModelCategorizer.categorize(
				resolvedMappingSources,
				metadataBuildingContext
		);
		final var database = metadataCollector.getDatabase();
		final var defaults = mappingResolutionOptions.getMappingDefaults();
		database.initializeImplicitNamespace(
				database.toLogicalName( defaults.getImplicitCatalogName(), false ),
				database.toLogicalName( defaults.getImplicitSchemaName(), false )
		);

		final BindingStateImpl bindingState = new BindingStateImpl(
				metadataBuildingContext,
				new InFlightMetadataCollectorAdapter( metadataCollector ),
				categorizedDomainModel.getGlobalRegistrations()
		);
		final BindingOptionsImpl bindingOptions = new BindingOptionsImpl( metadataBuildingContext );
		final BindingContextImpl bindingContext = new BindingContextImpl(
				categorizedDomainModel,
				metadataBuildingContext
		);

		BindingCoordinator.coordinateBinding(
				categorizedDomainModel,
				bindingState,
				bindingOptions,
				bindingContext
		);
		final MetadataImplementor bootMetadata = metadataCollector.buildMetadataInstance( metadataBuildingContext );
		FunctionRegistryCoordinator.populate(
				bootMetadata.getFunctionRegistry(),
				FunctionRegistryCustomizations.NONE,
				serviceRegistry,
				bootstrapContext.getTypeConfiguration()
		);
		final MetadataImplementor metadata = new ResolvedMappingImplementor(
				new ResolvedMapping(
						bootMetadata,
						bindingState.getMappingResolutionState().resolutionDetailsCollector(),
						org.hibernate.boot.serial.internal.RuntimeMappingHandoffSnapshot.from(
								bindingState.getBootBindingModel(),
								bootMetadata
						)
				)
		);
		metadata.orderColumns( false );
		metadata.validate();

		check.checkDomainModel( new DomainModelCheckContext() {
			@Override
			public InFlightMetadataCollectorImpl getMetadataCollector() {
				return metadataCollector;
			}

			@Override
			public MetadataImplementor getMetadata() {
				return metadata;
			}

			@Override
			public BindingStateImpl getBindingState() {
				return bindingState;
			}

			@Override
			public CategorizedDomainModelImpl getCategorizedDomainModel() {
				return categorizedDomainModel;
			}
		} );
	}

	private static void applyTypeContributions(MetadataBuildingContext metadataBuildingContext) {
		final var bootstrapContext = metadataBuildingContext.getBootstrapContext();
		final var typeConfiguration = bootstrapContext.getTypeConfiguration();
		final var typeContributions = new TypeContributions() {
			@Override
			public org.hibernate.type.spi.TypeConfiguration getTypeConfiguration() {
				return typeConfiguration;
			}

			@Override
			public void contributeType(org.hibernate.type.BasicType<?> type) {
				metadataBuildingContext.getBuildingPlan().getBasicTypeRegistrations()
						.add( new BasicTypeRegistration( type ) );
			}

			@Override
			public void contributeType(org.hibernate.type.BasicType<?> type, String... keys) {
				metadataBuildingContext.getBuildingPlan().getBasicTypeRegistrations()
						.add( new BasicTypeRegistration( type, keys ) );
			}

			@Override
			public void contributeType(org.hibernate.usertype.UserType<?> type, String... keys) {
				metadataBuildingContext.getBuildingPlan().getBasicTypeRegistrations()
						.add( new BasicTypeRegistration( type, keys, typeConfiguration ) );
			}

			@Override
			public void contributeAttributeConverter(Class<? extends AttributeConverter<?, ?>> converterClass) {
				metadataBuildingContext.getMetadataCollector().getConverterRegistry().addAttributeConverter(
						converterClass
				);
			}

			@Override
			public void contributeType(CompositeUserType<?> type) {
				metadataBuildingContext.getBuildingPlan().getCompositeUserTypes().add( type );
			}
		};

		TypeContributionCoordinator.contribute(
				typeContributions,
				List.of(),
				bootstrapContext.getServiceRegistry()
		);
	}

	public static Set<EntityHierarchyImpl> buildHierarchyMetadata(Class<?>... classes) {
		try (StandardServiceRegistry serviceRegistry = new StandardServiceRegistryBuilder().build()) {
			final MetadataBuildingContext metadataBuildingContext = new MetadataBuildingContextTestingImpl( serviceRegistry );
			final PreparedMappingSources resolvedMappingSources = buildPreparedMappingSources( metadataBuildingContext, classes );

			final CategorizedDomainModelImpl categorizedDomainModel = DomainModelCategorizer.categorize(
					resolvedMappingSources,
					metadataBuildingContext
			);

			return categorizedDomainModel.getEntityHierarchies();
		}
	}

	public static CategorizedDomainModelImpl buildCategorizedDomainModel(Class<?>... classes) {
		try (StandardServiceRegistry serviceRegistry = new StandardServiceRegistryBuilder().build()) {
			final MetadataBuildingContext metadataBuildingContext = new MetadataBuildingContextTestingImpl( serviceRegistry );
			final PreparedMappingSources resolvedMappingSources = buildPreparedMappingSources( metadataBuildingContext, classes );

			return DomainModelCategorizer.categorize( resolvedMappingSources, metadataBuildingContext );
		}
	}

	private static PreparedMappingSources buildPreparedMappingSources(MetadataBuildingContext metadataBuildingContext, Class<?>... classes) {
		return buildPreparedMappingSources( metadataBuildingContext, List.of(), classes );
	}

	private static PreparedMappingSources buildPreparedMappingSources(
			MetadataBuildingContext metadataBuildingContext,
			List<String> mappingFiles,
			Class<?>... classes) {
		final HibernatePersistenceConfiguration persistenceConfiguration = new HibernatePersistenceConfiguration( "test" );
		for ( Class<?> clazz : classes ) {
			persistenceConfiguration.managedClass( clazz );
		}
		for ( String mappingFile : mappingFiles ) {
			persistenceConfiguration.mappingFile( mappingFile );
		}
		return PreparedMappingSources.from(
				persistenceConfiguration,
				new MappingSourcePreparationContext(
						metadataBuildingContext.getModelsContext(),
						metadataBuildingContext.getServiceRegistry()
				)
		);
	}

	public interface DomainModelCheckContext {
		InFlightMetadataCollectorImpl getMetadataCollector();

		MetadataImplementor getMetadata();

		BindingStateImpl getBindingState();

		CategorizedDomainModelImpl getCategorizedDomainModel();
	}

	@FunctionalInterface
	public interface DomainModelCheck {
		void checkDomainModel(DomainModelCheckContext context);
	}
}
