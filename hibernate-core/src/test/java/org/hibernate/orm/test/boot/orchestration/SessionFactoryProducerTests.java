package org.hibernate.orm.test.boot.orchestration;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Map;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneRepresentation;
import org.hibernate.orm.test.type.serialization.Amount;
import org.hibernate.boot.pipeline.internal.settings.SessionFactorySettingsResolver;
import org.hibernate.boot.pipeline.internal.settings.ResolvedBootstrapSettings;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.engine.jdbc.connections.internal.DriverManagerConnectionProvider;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.internal.SessionFactoryImpl;
import org.hibernate.testing.jdbc.SQLStatementInspector;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.format.FormatMapper;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import java.util.concurrent.atomic.AtomicInteger;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import org.hibernate.SessionFactory;
import org.hibernate.SessionFactoryObserver;
import org.hibernate.StatementObserver;
import org.hibernate.annotations.TenantId;
import org.hibernate.binder.internal.TenantIdBinder;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.query.NamedHqlQueryDefinition;
import org.hibernate.boot.query.NamedNativeQueryDefinition;
import org.hibernate.boot.query.NamedProcedureCallDefinition;
import org.hibernate.boot.pipeline.internal.ResolvedMapping;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.pipeline.internal.SessionFactoryConstructionPlan;
import org.hibernate.boot.pipeline.internal.SessionFactoryConstructionPlanBuilder;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.pipeline.spi.ResolvedSessionFactorySettings;
import org.hibernate.boot.pipeline.spi.SessionFactoryConstructionRequest;
import org.hibernate.boot.pipeline.spi.SessionFactoryProducer;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.boot.spi.SessionFactoryOptions;
import org.hibernate.cfg.JdbcSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.cfg.PersistenceSettings;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.query.named.spi.NamedLoaderQueryResolver;
import org.hibernate.query.named.spi.NamedObjectRepository;
import org.hibernate.query.spi.QueryEngine;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry.JavaService;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/**
 * Tests for the final SessionFactory construction producer seam.
 *
 * @author Steve Ebersole
 */
@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
@ServiceRegistry(settings = {
		@Setting(name = JdbcSettings.URL, value = "jdbc:h2:mem:session-factory-producer;DB_CLOSE_DELAY=-1"),
		@Setting(name = JdbcSettings.DRIVER, value = "org.h2.Driver"),
		@Setting(name = JdbcSettings.DIALECT, value = "org.hibernate.dialect.H2Dialect"),
		@Setting(name = JdbcSettings.USER, value = "sa"),
		@Setting(name = JdbcSettings.PASS, value = ""),
		@Setting(name = DriverManagerConnectionProvider.INIT_SQL, value = "")
})
@SuppressWarnings("JUnitMalformedDeclaration")
class SessionFactoryProducerTests {
	private static final AtomicReference<ResolvedMapping> DELEGATING_MAPPING = new AtomicReference<>();
	private static final AtomicReference<SessionFactoryConstructionRequest> PRODUCER_REQUEST = new AtomicReference<>();
	private static final AtomicReference<String> PRODUCER_NAME = new AtomicReference<>();
	private static final AtomicBoolean RECORDING_INTEGRATED = new AtomicBoolean();
	private static final AtomicBoolean RECORDING_DISINTEGRATED = new AtomicBoolean();
	private static final AtomicBoolean FAILING_INTEGRATED = new AtomicBoolean();
	private static final AtomicBoolean FAILING_DISINTEGRATED = new AtomicBoolean();

	@BeforeEach
	void resetProducerState() {
		DELEGATING_MAPPING.set( null );
		PRODUCER_REQUEST.set( null );
		PRODUCER_NAME.set( null );
		RECORDING_INTEGRATED.set( false );
		RECORDING_DISINTEGRATED.set( false );
		FAILING_INTEGRATED.set( false );
		FAILING_DISINTEGRATED.set( false );
	}

	@Test
	@ServiceRegistry(settings = @Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow"))
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void restrictiveConsumerRejectsBeforeCallingProducer(ServiceRegistryScope scope) {
		final var metadata = MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), SerializedProducerEntity.class );
		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings( Map.of(), false ), scope.getRegistry()
		);
		assertThatThrownBy( () -> SessionFactoryPipeline.build(
				settings, ((ResolvedMappingImplementor) metadata).getResolvedMapping(), scope.getRegistry()
		) ).isInstanceOf( MappingException.class ).hasMessageContaining( "Java serialization of persistent values is disallowed" );
		assertThat( PRODUCER_REQUEST ).hasNullValue();
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"),
			@Setting(name = "hibernate.hbm2ddl.auto", value = "create-drop")
	})
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void temporalViolationsRejectBothPathsBeforeProducerAndSchema(ServiceRegistryScope scope) {
		final var metadata = buildMetadata( scope, UnqualifiedTemporalProducerEntity.class );
		final var inspector = new SQLStatementInspector();
		final var settings = SessionFactorySettingsResolver.resolve( new ResolvedBootstrapSettings(
				Map.of( "hibernate.session_factory.statement_inspector", inspector, "hibernate.hbm2ddl.auto", "create-drop" ), false
		), scope.getRegistry() );
		assertThatThrownBy( () -> SessionFactoryPipeline.build(
				settings, ((ResolvedMappingImplementor) metadata).getResolvedMapping(), scope.getRegistry()
		) ).isInstanceOf( MappingException.class ).hasMessageContaining( "DateJdbcType" );
		final var collector = new SessionFactoryOptionsCollector();
		collector.applyStatementInspector( inspector );
		assertThatThrownBy( () -> SessionFactoryPipeline.build( metadata, collector ) )
				.isInstanceOf( MappingException.class ).hasMessageContaining( "DateJdbcType" );
		assertThat( PRODUCER_REQUEST ).hasNullValue();
		assertThat( inspector.getSqlQueries() ).isEmpty();
	}

	@Test
	@ServiceRegistry(settings = @Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"))
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void omittedTemporalFlagsReachProducerAsMappingChoices(ServiceRegistryScope scope) {
		final var metadata = buildMetadata( scope );
		final var settings = SessionFactorySettingsResolver.resolve( new ResolvedBootstrapSettings( Map.of(), false ), scope.getRegistry() );
		try ( var factory = SessionFactoryPipeline.build(
				settings, ((ResolvedMappingImplementor) metadata).getResolvedMapping(), scope.getRegistry()
		) ) {
			assertThat( PRODUCER_REQUEST.get().getOptions().isTemporalPreservationEnabled() ).isTrue();
			assertThat( PRODUCER_REQUEST.get().getOptions().isPreferJavaTimeJdbcTypesEnabled() ).isTrue();
		}
	}

	@Test
	@ServiceRegistry(settings = @Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"))
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void explicitTemporalFlagsCannotChangeAnExistingMapping(ServiceRegistryScope scope) {
		final var metadata = buildMetadata( scope );
		final var settings = SessionFactorySettingsResolver.resolve( new ResolvedBootstrapSettings(
				Map.of( MappingSettings.TEMPORAL_PRESERVATION, false ), false
		), scope.getRegistry() );
		assertThatThrownBy( () -> SessionFactoryPipeline.build(
				settings, ((ResolvedMappingImplementor) metadata).getResolvedMapping(), scope.getRegistry()
		) ).isInstanceOf( MappingException.class ).hasMessageContaining( MappingSettings.TEMPORAL_PRESERVATION );
		try ( var factoryRegistry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION, false ).build() ) {
			assertThatThrownBy( () -> SessionFactoryPipeline.build( metadata, factoryRegistry, new SessionFactoryOptionsCollector() ) )
					.isInstanceOf( MappingException.class ).hasMessageContaining( MappingSettings.TEMPORAL_PRESERVATION );
		}
		assertThat( PRODUCER_REQUEST ).hasNullValue();
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"),
			@Setting(name = MappingSettings.TEMPORAL_PRESERVATION_POLICY, value = "normalized")
	})
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void incompatibleTemporalPolicyRejectsBeforeProducer(ServiceRegistryScope scope) {
		final var metadata = buildMetadata( scope, InlineTemporalProducerEntity.class );
		final var settings = SessionFactorySettingsResolver.resolve( new ResolvedBootstrapSettings(
				Map.of( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "value" ), false
		), scope.getRegistry() );
		assertThatThrownBy( () -> SessionFactoryPipeline.build(
				settings, ((ResolvedMappingImplementor) metadata).getResolvedMapping(), scope.getRegistry()
		) ).isInstanceOf( MappingException.class ).hasMessageContaining( "stamp" ).hasMessageContaining( "rebuild" );
		try ( var factoryRegistry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "value" ).build() ) {
			assertThatThrownBy( () -> SessionFactoryPipeline.build( metadata, factoryRegistry, new SessionFactoryOptionsCollector() ) )
					.isInstanceOf( MappingException.class ).hasMessageContaining( "stamp" ).hasMessageContaining( "rebuild" );
		}
		assertThat( PRODUCER_REQUEST ).hasNullValue();
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"),
			@Setting(name = MappingSettings.TEMPORAL_PRESERVATION_POLICY, value = "normalized")
	})
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void effectivelyEquivalentTemporalPoliciesReachBothProducers(ServiceRegistryScope scope) {
		final var metadata = buildMetadata( scope, FixedTemporalProducerEntity.class );
		final var settings = SessionFactorySettingsResolver.resolve( new ResolvedBootstrapSettings(
				Map.of( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "value" ), false
		), scope.getRegistry() );
		try ( var factory = SessionFactoryPipeline.build(
				settings, ((ResolvedMappingImplementor) metadata).getResolvedMapping(), scope.getRegistry()
		) ) {
			assertThat( PRODUCER_REQUEST.get().getOptions().isTemporalPreservationEnabled() ).isTrue();
		}
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.TEMPORAL_PRESERVATION_POLICY, "value" ).build();
				var factory = SessionFactoryPipeline.build( metadata, registry, new SessionFactoryOptionsCollector() ) ) {
			assertThat( PRODUCER_REQUEST.get().getOptions().isTemporalPreservationEnabled() ).isTrue();
		}
	}

	@Entity(name = "FixedTemporalProducerEntity")
	static class FixedTemporalProducerEntity {
		@Id
		Integer id;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		@TemporalPreservationPolicy(TemporalPreservationPolicy.Type.NORMALIZED)
		ZonedDateTime stamp;
	}

	@Entity(name = "InlineTemporalProducerEntity")
	static class InlineTemporalProducerEntity {
		@Id
		Integer id;
		@TimeZoneRepresentation(TimeZoneRepresentation.Type.INLINE)
		ZonedDateTime stamp;
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = MappingSettings.TEMPORAL_PRESERVATION, value = "true"),
			@Setting(name = MappingSettings.TEMPORAL_PRESERVATION_POLICY, value = "invalid")
	})
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void invalidEnabledPolicyRejectsEvenWithoutTemporalAttributes(ServiceRegistryScope scope) {
		final var metadata = buildMetadata( scope );
		assertThatThrownBy( () -> SessionFactoryPipeline.build( metadata, new SessionFactoryOptionsCollector() ) )
				.isInstanceOf( MappingException.class ).hasMessageContaining( "expected 'value' or 'normalized'" );
		assertThat( PRODUCER_REQUEST ).hasNullValue();
	}

	@Entity(name = "UnqualifiedTemporalProducerEntity")
	static class UnqualifiedTemporalProducerEntity {
		@Id
		Integer id;
		@JdbcTypeCode(SqlTypes.DATE)
		LocalDate day;
	}

	@Entity(name = "SerializedProducerEntity")
	static class SerializedProducerEntity {
		@Id
		Integer id;
		Amount amount;
	}

	@Test
	@BootstrapServiceRegistry(
			javaServices = @JavaService(
					role = SessionFactoryProducer.class,
					impl = CustomSessionFactoryProducer.class
			)
	)
	void serviceLoadedProducerCanReturnCustomSessionFactory(ServiceRegistryScope registryScope) {
		try (SessionFactory sessionFactory = org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( buildMetadata( registryScope ) )) {
			assertThat( sessionFactory ).isInstanceOf( MarkerSessionFactory.class );
		}

		final var request = PRODUCER_REQUEST.get();
		assertThat( request ).isNotNull();
		assertThat( request.getMetadata() ).isInstanceOf( MetadataImplementor.class );
		assertThat( request.getOptions() ).isInstanceOf( SessionFactoryOptions.class );
		assertThat( request.getServiceRegistry() ).isSameAs( registryScope.getRegistry() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = CustomSessionFactoryProducer.class))
	void completeReplacementDoesNotPrepareDefaultJsonCapabilities(ServiceRegistryScope scope) {
		final var metadata = MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), ProducerJsonRoot.class, ProducerJsonText.class );
		assertThat( ((ResolvedMappingImplementor) metadata).getResolvedMapping().runtimeMappingHandoff()
				.factoryScopedJsonRequirements() ).isNotEmpty();
		final var mapper = new NoConversionsMapper();
		final var options = new SessionFactoryOptionsCollector();
		options.applyJsonFormatMapper( mapper );
		try ( var factory = SessionFactoryPipeline.build( metadata, options ) ) {
			assertThat( factory ).isInstanceOf( MarkerSessionFactory.class );
		}
		assertThat( mapper.capabilityChecks.get() ).isZero();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@BootstrapServiceRegistry(javaServices = @JavaService(role = SessionFactoryProducer.class, impl = DelegatingSessionFactoryProducer.class))
	void delegatingProducerUsesDefaultJsonPreparation(ServiceRegistryScope scope) {
		final var metadata = MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), ProducerJsonRoot.class, ProducerJsonText.class );
		DELEGATING_MAPPING.set( ((ResolvedMappingImplementor) metadata).getResolvedMapping() );
		final var mapper = new NoConversionsMapper();
		final var options = new SessionFactoryOptionsCollector();
		options.applyJsonFormatMapper( mapper );
		assertThatThrownBy( () -> SessionFactoryPipeline.build( metadata, options ) )
				.isInstanceOf( MappingException.class ).hasMessageContaining( "factory-scoped" );
		assertThat( mapper.capabilityChecks.get() ).isEqualTo( 1 );
	}

	@Test
	@BootstrapServiceRegistry(
			integrators = RecordingIntegrator.class
	)
	void defaultProducerFinalizesMetadataBeforeIntegratorCallbacks(ServiceRegistryScope registryScope) {
		final var resolvedMapping =
				( (ResolvedMappingImplementor) buildMetadata( registryScope ) ).getResolvedMapping();
		final var trackedMetadata = spy( resolvedMapping.metadata() );
		final var trackedResolvedMapping = new ResolvedMapping(
				trackedMetadata,
				resolvedMapping.mappingResolutionDetailsCollector(),
				resolvedMapping.runtimeMappingHandoff()
		);
		doAnswer( invocation -> {
			assertThat( RECORDING_INTEGRATED.get() ).isFalse();
			return invocation.callRealMethod();
		} ).when( trackedMetadata ).validate();

		try (SessionFactory ignored = org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory(
				new ResolvedMappingImplementor( trackedResolvedMapping )
		)) {
			verify( trackedMetadata ).orderColumns( false );
			verify( trackedMetadata ).validate();
			assertThat( RECORDING_INTEGRATED.get() ).isTrue();
		}
	}

	@Test
	@BootstrapServiceRegistry(javaServices = {
			@JavaService(
					role = SessionFactoryProducer.class,
					impl = CustomSessionFactoryProducer.class
			),
			@JavaService(
					role = SessionFactoryProducer.class,
					impl = OtherSessionFactoryProducer.class
			)
	})
	void multipleServiceLoadedProducersFail(ServiceRegistryScope registryScope) {
		assertThatThrownBy( () -> org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( buildMetadata( registryScope ) ) )
				.isInstanceOf( HibernateException.class )
				.hasMessageContaining( "Multiple active SessionFactoryProducer definitions were discovered" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@ServiceRegistry(settings = {
			@Setting(name = JdbcSettings.URL, value = "jdbc:h2:mem:session-factory-producer;DB_CLOSE_DELAY=-1"),
			@Setting(name = JdbcSettings.DRIVER, value = "org.h2.Driver"),
			@Setting(name = JdbcSettings.DIALECT, value = "org.hibernate.dialect.H2Dialect"),
			@Setting(name = JdbcSettings.USER, value = "sa"),
			@Setting(name = JdbcSettings.PASS, value = ""),
			@Setting(name = DriverManagerConnectionProvider.INIT_SQL, value = ""),
			@Setting(name = PersistenceSettings.SESSION_FACTORY_PRODUCER, value = "other")
	})
	@BootstrapServiceRegistry(javaServices = {
			@JavaService(
					role = SessionFactoryProducer.class,
					impl = CustomSessionFactoryProducer.class
			),
			@JavaService(
					role = SessionFactoryProducer.class,
					impl = OtherSessionFactoryProducer.class
			)
	})
	void selectedProducerResolvesMultipleServiceLoadedProducers(ServiceRegistryScope registryScope) {
		try (SessionFactory sessionFactory = org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( buildMetadata( registryScope ) )) {
			assertThat( sessionFactory ).isInstanceOf( MarkerSessionFactory.class );
		}

		assertThat( PRODUCER_NAME.get() ).isEqualTo( "other" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@ServiceRegistry(settings = {
			@Setting(name = JdbcSettings.URL, value = "jdbc:h2:mem:session-factory-producer;DB_CLOSE_DELAY=-1"),
			@Setting(name = JdbcSettings.DRIVER, value = "org.h2.Driver"),
			@Setting(name = JdbcSettings.DIALECT, value = "org.hibernate.dialect.H2Dialect"),
			@Setting(name = JdbcSettings.USER, value = "sa"),
			@Setting(name = JdbcSettings.PASS, value = ""),
			@Setting(name = DriverManagerConnectionProvider.INIT_SQL, value = ""),
			@Setting(name = PersistenceSettings.SESSION_FACTORY_PRODUCER, value = "missing")
	})
	@BootstrapServiceRegistry(
			javaServices = @JavaService(
					role = SessionFactoryProducer.class,
					impl = CustomSessionFactoryProducer.class
			)
	)
	void unknownSelectedProducerFails(ServiceRegistryScope registryScope) {
		assertThatThrownBy( () -> org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( buildMetadata( registryScope ) ) )
				.isInstanceOf( HibernateException.class )
				.hasMessageContaining( "No SessionFactoryProducer named 'missing' was discovered" );
	}

	@Test
	void constructionRequestExposesOnlyCommonConstructionProducts() {
		for ( Method method : SessionFactoryConstructionRequest.class.getMethods() ) {
			assertThat( method.getReturnType() )
					.isNotEqualTo( BootstrapContext.class )
					.isNotEqualTo( MetadataBuildingContext.class )
					.isNotEqualTo( ResolvedSessionFactorySettings.class );
		}
	}

	@Test
	void constructionPlanDoesNotExposeBootstrapContext() {
		for ( Method method : SessionFactoryConstructionPlan.class.getMethods() ) {
			assertThat( method.getReturnType() ).isNotEqualTo( BootstrapContext.class );
		}
	}

	@Test
	void integratorDoesNotExposeBootstrapContext() {
		for ( Method method : Integrator.class.getMethods() ) {
			assertThat( method.getParameterTypes() ).doesNotContain( BootstrapContext.class );
		}
	}

	@Test
	void runtimeModelCreationDoesNotExposeBootstrapContextOrIncompleteFactory() {
		for ( Method method : RuntimeModelCreationContext.class.getMethods() ) {
			assertThat( method.getReturnType() )
					.isNotEqualTo( BootstrapContext.class )
					.isNotEqualTo( SessionFactoryImplementor.class )
					.isNotEqualTo( QueryEngine.class )
					.isNotEqualTo( NamedObjectRepository.class );
		}
	}

	@Test
	void runtimeModelCreationUsesRestrictedNamedLoaderQueryResolver() throws NoSuchMethodException {
		assertThat( NamedLoaderQueryResolver.class ).isAssignableFrom( NamedObjectRepository.class );
		assertThat(
				RuntimeModelCreationContext.class
						.getMethod( "getNamedLoaderQueryResolver" )
						.getReturnType()
		).isEqualTo( NamedLoaderQueryResolver.class );
	}

	@Test
	void onlyStoredProcedureDefinitionsRequireFactoryForResolution() throws NoSuchMethodException {
		assertThat( NamedHqlQueryDefinition.class.getMethod( "resolve" ).getParameterTypes() ).isEmpty();
		assertThat( NamedNativeQueryDefinition.class.getMethod( "resolve" ).getParameterTypes() ).isEmpty();
		assertThat(
				NamedProcedureCallDefinition.class
						.getMethod( "resolve", SessionFactoryImplementor.class )
						.getParameterTypes()
		).containsExactly( SessionFactoryImplementor.class );
	}

	@Test
	void preparedOptionsBridgeObserversAreHonored(ServiceRegistryScope registryScope) {
		final var observer = new RecordingSessionFactoryObserver();
		final StatementObserver statementObserver = (sql, batchPosition) -> {
		};
			final var optionsCollector = new SessionFactoryOptionsCollector();
			optionsCollector.addSessionFactoryObservers( observer );
			optionsCollector.applyStatementObserver( statementObserver );

			try (SessionFactory sessionFactory = SessionFactoryPipeline.build(
					buildMetadata( registryScope ),
					optionsCollector
			)) {
			assertThat( sessionFactory ).isInstanceOf( SessionFactoryImplementor.class );
			assertThat( sessionFactory.unwrap( SessionFactoryImplementor.class ).getStatementObserver() )
					.isSameAs( statementObserver );
			assertThat( observer.created.get() ).isTrue();
			assertThat( observer.closed.get() ).isFalse();
		}

		assertThat( observer.closed.get() ).isTrue();
	}

	@Test
	void preparedFilterAndTenantValuesMatchExistingBehavior(ServiceRegistryScope registryScope) {
		final var metadata = buildMetadata( registryScope, TenantEntity.class );
		metadata.getFilterDefinitions().put(
				"activeFilter",
				new FilterDefinition( "activeFilter", "", true, false, null, null )
		);

		try (SessionFactory sessionFactory = org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( metadata )) {
			final var sessionFactoryImplementor = sessionFactory.unwrap( SessionFactoryImplementor.class );

			assertThat( sessionFactoryImplementor.getAutoEnabledFilters() )
					.extracting( "filterName" )
					.contains( "activeFilter" );
			assertThat( sessionFactoryImplementor.getFilterDefinition( TenantIdBinder.FILTER_NAME ) ).isNotNull();
			assertThat( sessionFactoryImplementor.getTenantIdentifierJavaType().getJavaTypeClass() )
					.isEqualTo( String.class );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@ServiceRegistry(settings = {
			@Setting(name = JdbcSettings.URL, value = "jdbc:h2:mem:prepared-sql-context;DB_CLOSE_DELAY=-1"),
			@Setting(name = JdbcSettings.DRIVER, value = "org.h2.Driver"),
			@Setting(name = JdbcSettings.DIALECT, value = "org.hibernate.dialect.H2Dialect"),
			@Setting(name = JdbcSettings.USER, value = "sa"),
			@Setting(name = JdbcSettings.PASS, value = ""),
			@Setting(name = DriverManagerConnectionProvider.INIT_SQL, value = ""),
			@Setting(name = MappingSettings.DEFAULT_CATALOG, value = "legacy_catalog"),
			@Setting(name = MappingSettings.DEFAULT_SCHEMA, value = "legacy_schema")
	})
	void preparedSqlStringGenerationContextUsesLegacyOptions(ServiceRegistryScope registryScope) {
		try (SessionFactory sessionFactory =
				org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( buildMetadata( registryScope ) )) {
			final var generationContext =
					sessionFactory.unwrap( SessionFactoryImplementor.class ).getSqlStringGenerationContext();

			assertThat( generationContext.getDefaultCatalog().getText() ).isEqualTo( "legacy_catalog" );
			assertThat( generationContext.getDefaultSchema().getText() ).isEqualTo( "legacy_schema" );
		}
	}

	@Test
	@BootstrapServiceRegistry(integrators = RecordingIntegrator.class)
	void integratorDisintegratesOnClose(ServiceRegistryScope registryScope) {
		try (SessionFactory ignored = org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( buildMetadata( registryScope ) )) {
			assertThat( RECORDING_INTEGRATED.get() ).isTrue();
			assertThat( RECORDING_DISINTEGRATED.get() ).isFalse();
		}

		assertThat( RECORDING_DISINTEGRATED.get() ).isTrue();
	}

	@Test
	@BootstrapServiceRegistry(integrators = {
			RecordingIntegrator.class,
			FailingIntegrator.class
	})
	void startupFailureDisintegratesOnlySuccessfullyIntegratedIntegrators(ServiceRegistryScope registryScope) {
		assertThatThrownBy( () -> org.hibernate.testing.orm.junit.SessionFactoryUtil.buildSessionFactory( buildMetadata( registryScope ) ) )
				.isInstanceOf( RuntimeException.class )
				.hasMessageContaining( "failing integrator" );

		assertThat( RECORDING_INTEGRATED.get() ).isTrue();
		assertThat( RECORDING_DISINTEGRATED.get() ).isTrue();
		assertThat( FAILING_INTEGRATED.get() ).isTrue();
		assertThat( FAILING_DISINTEGRATED.get() ).isFalse();
	}

	private static MetadataImplementor buildMetadata(ServiceRegistryScope registryScope) {
		return buildMetadata( registryScope, ProducerEntity.class );
	}

	private static MetadataImplementor buildMetadata(ServiceRegistryScope registryScope, Class<?>... annotatedClasses) {
		final var mappingSources = new MappingSources();
		for ( var annotatedClass : annotatedClasses ) {
			mappingSources.addManagedClass( annotatedClass );
		}
		return (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registryScope.getRegistry(), mappingSources );
	}

	public interface MarkerSessionFactory extends SessionFactoryImplementor {
	}

	public static class CustomSessionFactoryProducer implements SessionFactoryProducer {
		@Override
		public String getProducerName() {
			return "custom";
		}

		@Override
		public SessionFactoryImplementor buildSessionFactory(SessionFactoryConstructionRequest request) {
			PRODUCER_REQUEST.set( request );
			PRODUCER_NAME.set( getProducerName() );
			return customSessionFactory();
		}
	}

	public static class OtherSessionFactoryProducer implements SessionFactoryProducer {
		@Override
		public String getProducerName() {
			return "other";
		}

		@Override
		public SessionFactoryImplementor buildSessionFactory(SessionFactoryConstructionRequest request) {
			PRODUCER_NAME.set( getProducerName() );
			return customSessionFactory();
		}
	}

	private static class RecordingSessionFactoryObserver implements SessionFactoryObserver {
		private final AtomicBoolean created = new AtomicBoolean();
		private final AtomicBoolean closed = new AtomicBoolean();

		@Override
		public void sessionFactoryCreated(SessionFactory factory) {
			created.set( true );
		}

		@Override
		public void sessionFactoryClosed(SessionFactory factory) {
			closed.set( true );
		}
	}

	public static class RecordingIntegrator implements Integrator {
		@Override
		public void integrate(
				Metadata metadata,
				Context context,
				SessionFactoryImplementor sessionFactory) {
			assertThat( metadata ).isNotNull();
			assertThat( context.getManagedBeanRegistry() ).isNotNull();
			assertThat( sessionFactory ).isNotNull();
			RECORDING_INTEGRATED.set( true );
		}

		@Override
		public void disintegrate(
				SessionFactoryImplementor sessionFactory,
				Context context) {
			RECORDING_DISINTEGRATED.set( true );
		}
	}

	public static class FailingIntegrator implements Integrator {
		@Override
		public void integrate(
				Metadata metadata,
				Context context,
				SessionFactoryImplementor sessionFactory) {
			FAILING_INTEGRATED.set( true );
			throw new RuntimeException( "failing integrator" );
		}

		@Override
		public void disintegrate(
				SessionFactoryImplementor sessionFactory,
				Context context) {
			FAILING_DISINTEGRATED.set( true );
		}
	}

	private static SessionFactoryImplementor customSessionFactory() {
		return (SessionFactoryImplementor) Proxy.newProxyInstance(
				SessionFactoryProducerTests.class.getClassLoader(),
				new Class<?>[] { MarkerSessionFactory.class },
				new CustomSessionFactoryInvocationHandler()
		);
	}

	private static class CustomSessionFactoryInvocationHandler implements InvocationHandler {
		private boolean open = true;

		@Override
		public Object invoke(Object proxy, Method method, Object[] args) {
			return switch ( method.getName() ) {
				case "toString" -> "CustomSessionFactory";
				case "hashCode" -> System.identityHashCode( proxy );
				case "equals" -> proxy == args[0];
				case "close" -> {
					open = false;
					yield null;
				}
				case "isOpen" -> open;
				case "unwrap" -> {
					final var type = (Class<?>) args[0];
					yield type.isInstance( proxy ) ? proxy : null;
				}
				default -> defaultValue( method.getReturnType() );
			};
		}

		private static Object defaultValue(Class<?> returnType) {
			if ( !returnType.isPrimitive() || returnType == void.class ) {
				return null;
			}
			if ( returnType == boolean.class ) {
				return false;
			}
			if ( returnType == char.class ) {
				return '\0';
			}
			if ( returnType == byte.class ) {
				return (byte) 0;
			}
			if ( returnType == short.class ) {
				return (short) 0;
			}
			if ( returnType == int.class ) {
				return 0;
			}
			if ( returnType == long.class ) {
				return 0L;
			}
			if ( returnType == float.class ) {
				return 0f;
			}
			if ( returnType == double.class ) {
				return 0d;
			}
			return 0;
		}
	}

	@Entity(name = "ProducerEntity")
	@Table(name = "producer_entity")
	public static class ProducerEntity {
		@Id
		private Integer id;

		@Basic
		private String name;

		protected ProducerEntity() {
		}
	}

	@Entity(name = "TenantEntity")
	@Table(name = "producer_tenant_entity")
	public static class TenantEntity {
		@Id
		private Integer id;

		@TenantId
		private String tenantId;

		protected TenantEntity() {
		}
	}
	public static class DelegatingSessionFactoryProducer implements SessionFactoryProducer {
		@Override
		public String getProducerName() {
			return "delegating";
		}

		@Override
		public SessionFactoryImplementor buildSessionFactory(SessionFactoryConstructionRequest request) {
			final var context = request.getMetadata().getTypeConfiguration().getMetadataBuildingContext().getBootstrapContext();
			final var resolved = DELEGATING_MAPPING.get();
			assertThat( request.getMetadata() ).isSameAs( resolved.metadata() );
			return new SessionFactoryImpl( SessionFactoryConstructionPlanBuilder.build(
					request.getMetadata(),
					request.getOptions(),
					context,
					resolved.runtimeMappingHandoff()
			) );
		}
	}

	private static class NoConversionsMapper implements FormatMapper {
		final AtomicInteger capabilityChecks = new AtomicInteger();

		@Override
		public boolean supportsFactoryScopedConversions() {
			capabilityChecks.incrementAndGet();
			return false;
		}

		@Override
		public <T> T fromString(CharSequence text, JavaType<T> type, WrapperOptions options) {
			throw new AssertionError( "No JSON conversion is allowed during preparation" );
		}

		@Override
		public <T> String toString(T value, JavaType<T> type, WrapperOptions options) {
			throw new AssertionError( "No JSON conversion is allowed during preparation" );
		}
	}

	@Entity(name = "ProducerJsonRoot")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	static class ProducerJsonRoot<T> {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.JSON)
		T payload;
	}

	@Entity(name = "ProducerJsonText")
	static class ProducerJsonText extends ProducerJsonRoot<String> {
	}

}
