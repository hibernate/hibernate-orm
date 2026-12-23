package org.hibernate.orm.test.boot.settings;

import java.util.LinkedHashMap;

import org.hibernate.Interceptor;
import org.hibernate.HibernateException;
import org.hibernate.boot.internal.MetadataImpl;
import org.hibernate.boot.internal.SessionFactoryOptionsBuilder;
import org.hibernate.boot.pipeline.internal.MappingResolutionOptionsImpl;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.boot.pipeline.internal.SessionFactoryConstructionCoordinator;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.engine.config.internal.ConfigurationServiceImpl;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.SessionFactoryObserver;
import org.hibernate.annotations.CacheLayout;
import org.hibernate.boot.pipeline.internal.SessionFactoryOptionsAdapter;
import org.hibernate.boot.pipeline.internal.settings.ResolvedBootstrapSettings;
import org.hibernate.boot.pipeline.internal.settings.SessionFactorySettingsResolver;
import org.hibernate.cache.internal.StandardTimestampsCacheFactory;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.BatchSettings;
import org.hibernate.cfg.CacheSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.cfg.PersistenceSettings;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.cfg.SessionEventSettings;
import org.hibernate.cfg.TransactionSettings;
import org.hibernate.cfg.ValidationSettings;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.internal.TemporalPreservationSettings;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * @author Steve Ebersole
 */
@ServiceRegistry
public class SessionFactorySettingsResolverTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void serializationPolicyReachesRuntimeAdapter(ServiceRegistryScope registryScope) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		final var defaults = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings( configurationValues, true ),
				registryScope.getRegistry()
		);
		assertThat( SessionFactoryOptionsAdapter.create( defaults ).getJavaSerializationHandling() )
				.isEqualTo( JavaSerializationHandling.DISALLOW );
		for ( var handling : JavaSerializationHandling.values() ) {
			configurationValues.put( MappingSettings.JAVA_SERIALIZATION, handling.name() );
			final var settings = SessionFactorySettingsResolver.resolve(
					new ResolvedBootstrapSettings( configurationValues, true ),
					registryScope.getRegistry()
			);
			assertThat( SessionFactoryOptionsAdapter.create( settings ).getJavaSerializationHandling() )
					.isEqualTo( handling );
		}
	}

	@Test
	void serializationPolicyIsResolvedOnceAndPreservedByCopies() {
		for ( var handling : JavaSerializationHandling.values() ) {
			final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
			final var values = new LinkedHashMap<String, Object>( builder.getSettings() );
			values.put( MappingSettings.JAVA_SERIALIZATION, handling );
			final var configuration = new ConfigurationServiceImpl( values );
			try ( var registry = builder.addService( ConfigurationService.class, configuration ).build() ) {
				final var mappingOptions = new MappingResolutionOptionsImpl( registry );
				final var settings = SessionFactorySettingsResolver.resolve(
						new ResolvedBootstrapSettings( values, false ),
						registry
				);
				values.put( MappingSettings.JAVA_SERIALIZATION, "invalid" );
				assertThat( mappingOptions.getJavaSerializationHandling() ).isEqualTo( handling );
				assertThat( mappingOptions.getMappingSettings() )
						.containsEntry( MappingSettings.JAVA_SERIALIZATION, handling );
				assertThat( settings.javaSerializationHandling() ).isEqualTo( handling );
				assertThat( settings.withSessionFactoryObservers( new SessionFactoryObserver[0] ).javaSerializationHandling() )
						.isEqualTo( handling );
				final var copy = new SessionFactoryOptionsCollector().applyTo( settings );
				assertThat( copy.javaSerializationHandling() ).isEqualTo( handling );
				assertThat( SessionFactoryOptionsAdapter.create( copy ).getJavaSerializationHandling() )
						.isEqualTo( handling );
				assertThatThrownBy( () -> SessionFactorySettingsResolver.resolve(
						new ResolvedBootstrapSettings( values, false ),
						registry
				) ).isInstanceOf( HibernateException.class ).hasMessageContaining( "invalid" );
			}
		}
	}

	@Test
	void temporalSnapshotsSurviveRegistryMutationInBothFactoryPaths() {
		for ( var temporal : new TemporalPreservationSettings[] {
				new TemporalPreservationSettings( false, false ),
				new TemporalPreservationSettings( false, true ),
				new TemporalPreservationSettings( true, true )
		} ) {
			final var builder = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose();
			final var values = new LinkedHashMap<String, Object>( builder.getSettings() );
			values.put( MappingSettings.TEMPORAL_PRESERVATION, temporal.preservationEnabled() );
			values.put( MappingSettings.JAVA_TIME_USE_DIRECT_JDBC, temporal.directJdbcPreferred() );
			try ( var registry = builder.addService( ConfigurationService.class, new ConfigurationServiceImpl( values ) ).build() ) {
				final var mapping = ((ResolvedMappingImplementor) MetadataBuildingHelper.buildMetadata( registry, new MappingSources() ))
						.getResolvedMapping();
				final var legacyMapping = ((ResolvedMappingImplementor) MetadataBuildingHelper.buildMetadata( registry, new MappingSources() ))
						.getResolvedMapping();
				final var legacyMetadata = (MetadataImpl) legacyMapping.metadata();
				final var legacyOptions = new SessionFactoryOptionsBuilder(
						registry, legacyMetadata.getBootstrapContext(), legacyMetadata.getMappingResolutionOptions()
				);
				final var settings = SessionFactorySettingsResolver.resolve( new ResolvedBootstrapSettings( values, false ), registry );
				final var observed = settings.withSessionFactoryObservers( new SessionFactoryObserver[0] );
				final var copy = new SessionFactoryOptionsCollector().applyTo( observed );
				final var adapter = SessionFactoryOptionsAdapter.create( copy );
				values.put( MappingSettings.TEMPORAL_PRESERVATION, !temporal.preservationEnabled() );
				values.put( MappingSettings.JAVA_TIME_USE_DIRECT_JDBC, !temporal.directJdbcPreferred() );
				assertThat( mapping.metadata().getMappingResolutionOptions().getTemporalPreservationSettings() ).isEqualTo( temporal );
				assertThat( copy.temporalPreservationSettings() ).isEqualTo( temporal );
				assertThat( copy.configurationValues() ).containsEntry( MappingSettings.TEMPORAL_PRESERVATION, temporal.preservationEnabled() );
				assertThat( adapter.isTemporalPreservationEnabled() ).isEqualTo( temporal.preservationEnabled() );
				assertThat( adapter.isPreferJavaTimeJdbcTypesEnabled() ).isEqualTo( temporal.directJdbcPreferred() );
				assertThat( adapter.getPreferredSqlTypeCodeForInstant() ).isEqualTo( legacyOptions.getPreferredSqlTypeCodeForInstant() );
				assertThat( legacyOptions.getTemporalSettingsRequest() )
						.containsEntry( MappingSettings.TEMPORAL_PRESERVATION, temporal.preservationEnabled() );
				try ( var factory = SessionFactoryPipeline.build( copy, mapping, registry );
						var legacy = SessionFactoryConstructionCoordinator.buildSessionFactory(
								legacyMetadata, legacyOptions, legacyMetadata.getBootstrapContext(), legacyMapping.runtimeMappingHandoff()
						);
						var session = factory.openSession();
						var legacySession = legacy.openSession() ) {
					assertThat( factory.getWrapperOptions().isTemporalPreservationEnabled() ).isEqualTo( temporal.preservationEnabled() );
					assertThat( session.isTemporalPreservationEnabled() ).isEqualTo( temporal.preservationEnabled() );
					assertThat( legacySession.isTemporalPreservationEnabled() ).isEqualTo( temporal.preservationEnabled() );
					assertThat( legacy.getWrapperOptions().isTemporalPreservationEnabled() ).isEqualTo( temporal.preservationEnabled() );
					assertThat( factory.getSessionFactoryOptions().isPreferJavaTimeJdbcTypesEnabled() ).isEqualTo( temporal.directJdbcPreferred() );
				}
				assertThatThrownBy( () -> copy.withTemporalPreservationSettings( new TemporalPreservationSettings( true, false ) ) )
						.isInstanceOf( IllegalArgumentException.class );
			}
		}
	}

	@Test
	void projectsFromBootstrapSettings(ServiceRegistryScope registryScope) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		configurationValues.put( "hibernate.example", "original" );
		configurationValues.put( PersistenceSettings.SESSION_FACTORY_NAME, "example-factory" );
		configurationValues.put( PersistenceSettings.SESSION_FACTORY_JNDI_NAME, "java:hibernate/example-factory" );
		configurationValues.put( PersistenceSettings.SESSION_FACTORY_NAME_IS_JNDI, false );
		configurationValues.put( MappingSettings.DEFAULT_CATALOG, "test_catalog" );
		configurationValues.put( MappingSettings.DEFAULT_SCHEMA, "test_schema" );
		configurationValues.put( CacheSettings.USE_SECOND_LEVEL_CACHE, true );
		configurationValues.put( CacheSettings.USE_QUERY_CACHE, true );
		configurationValues.put( CacheSettings.QUERY_CACHE_LAYOUT, "shallow" );
		configurationValues.put( CacheSettings.CACHE_REGION_PREFIX, "prefix" );
		configurationValues.put( CacheSettings.USE_MINIMAL_PUTS, true );
		configurationValues.put( CacheSettings.USE_STRUCTURED_CACHE, true );
		configurationValues.put( CacheSettings.USE_DIRECT_REFERENCE_CACHE_ENTRIES, true );
		configurationValues.put( CacheSettings.AUTO_EVICT_COLLECTION_CACHE, true );
		configurationValues.put( QuerySettings.SAFE_MODE_ENABLED, true );
		final var interceptor = new TestInterceptor();
		configurationValues.put( SessionEventSettings.INTERCEPTOR, interceptor );
		final var validatorFactory = new Object();
		configurationValues.put( ValidationSettings.JAKARTA_VALIDATION_FACTORY, validatorFactory );
		final var observer = new TestSessionFactoryObserver();
		configurationValues.put( PersistenceSettings.SESSION_FACTORY_OBSERVER, observer );

		final var bootstrapSettings = new ResolvedBootstrapSettings(
				configurationValues,
				true
		);

		final var sessionFactorySettings = SessionFactorySettingsResolver.resolve(
				bootstrapSettings,
				registryScope.getRegistry()
		);

		configurationValues.put( "hibernate.example", "changed" );

		assertThat( sessionFactorySettings.jpaBootstrap() ).isTrue();
		assertThat( sessionFactorySettings.configurationValues() )
				.containsEntry( "hibernate.example", "original" );
		assertThat( sessionFactorySettings.serviceRegistry() ).isSameAs( registryScope.getRegistry() );
		assertThat( sessionFactorySettings.sessionFactoryName() ).isEqualTo( "example-factory" );
		assertThat( sessionFactorySettings.sessionFactoryJndiName() ).isEqualTo( "java:hibernate/example-factory" );
		assertThat( sessionFactorySettings.sessionFactoryNameAlsoJndiName() ).isFalse();
		assertThat( sessionFactorySettings.interceptor() ).isSameAs( interceptor );
		assertThat( sessionFactorySettings.sessionFactoryObservers() ).containsExactly( observer );
		assertThat( sessionFactorySettings.validatorFactoryReference() ).isSameAs( validatorFactory );
		assertThat( sessionFactorySettings.secondLevelCacheEnabled() ).isTrue();
		assertThat( sessionFactorySettings.queryCacheEnabled() ).isTrue();
		assertThat( sessionFactorySettings.queryCacheLayout() ).isEqualTo( CacheLayout.SHALLOW );
		assertThat( sessionFactorySettings.timestampsCacheFactory() )
				.isSameAs( StandardTimestampsCacheFactory.INSTANCE );
		assertThat( sessionFactorySettings.cacheRegionPrefix() ).isEqualTo( "prefix" );
		assertThat( sessionFactorySettings.minimalPutsEnabled() ).isTrue();
		assertThat( sessionFactorySettings.structuredCacheEntriesEnabled() ).isTrue();
		assertThat( sessionFactorySettings.directReferenceCacheEntriesEnabled() ).isTrue();
		assertThat( sessionFactorySettings.autoEvictCollectionCache() ).isTrue();
		assertThat( sessionFactorySettings.safeModeEnabled() ).isTrue();
		assertThat( sessionFactorySettings.multiTenancyEnabled() ).isFalse();
		assertThat( sessionFactorySettings.currentTenantIdentifierResolver() ).isNull();
		assertThat( sessionFactorySettings.defaultTenantIdentifierJavaType() ).isNotNull();
		assertThat( sessionFactorySettings.defaultCatalog() ).isEqualTo( "test_catalog" );
		assertThat( sessionFactorySettings.defaultSchema() ).isEqualTo( "test_schema" );
		assertThatThrownBy( () -> sessionFactorySettings.configurationValues().put( "another", "value" ) )
				.isInstanceOf( UnsupportedOperationException.class );
	}

	@Test
	void rejectsNullBootstrapSettings() {
		assertThatThrownBy( () -> SessionFactorySettingsResolver.resolve( null, null ) )
				.isInstanceOf( NullPointerException.class );
	}

	@Test
	void aggregateJpaComplianceSettingOverridesJpaBootstrapDefault(ServiceRegistryScope registryScope) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		configurationValues.put( AvailableSettings.JPA_COMPLIANCE, "false" );

		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						configurationValues,
						true
				),
				registryScope.getRegistry()
		);

		assertThat( settings.jpaCompliance().isJpaQueryComplianceEnabled() ).isFalse();
		assertThat( settings.jpaCompliance().isJpaTransactionComplianceEnabled() ).isFalse();
	}

	@Test
	void jpaBootstrapKeepsNativeJpaComplianceDefaultWhenAggregateIsUnset(ServiceRegistryScope registryScope) {
		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						new LinkedHashMap<>(),
						true
				),
				registryScope.getRegistry()
		);

		assertThat( settings.jpaCompliance().isJpaQueryComplianceEnabled() ).isFalse();
		assertThat( settings.jpaCompliance().isJpaTransactionComplianceEnabled() ).isFalse();
	}

	@Test
	void nativeBootstrapSuppliesNativeComplianceDefaultWhenAggregateIsUnset(ServiceRegistryScope registryScope) {
		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						new LinkedHashMap<>(),
						false
				),
				registryScope.getRegistry()
		);

		assertThat( settings.jpaCompliance().isJpaQueryComplianceEnabled() ).isFalse();
		assertThat( settings.jpaCompliance().isJpaTransactionComplianceEnabled() ).isFalse();
	}

	@Test
	void specificJpaQueryComplianceOverridesAggregateCompliance(ServiceRegistryScope registryScope) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		configurationValues.put( AvailableSettings.JPA_COMPLIANCE, "false" );
		configurationValues.put( AvailableSettings.JPA_QUERY_COMPLIANCE, "true" );

		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						configurationValues,
						true
				),
				registryScope.getRegistry()
		);

		assertThat( settings.jpaCompliance().isJpaQueryComplianceEnabled() ).isTrue();
		assertThat( settings.jpaCompliance().isJpaTransactionComplianceEnabled() ).isFalse();
	}

	@Test
	void legacyJpaqlStrictComplianceContributesQueryComplianceDefault(ServiceRegistryScope registryScope) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		configurationValues.put( AvailableSettings.JPA_COMPLIANCE, "false" );
		configurationValues.put( AvailableSettings.JPAQL_STRICT_COMPLIANCE, "true" );

		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						configurationValues,
						true
				),
				registryScope.getRegistry()
		);

		assertThat( settings.jpaCompliance().isJpaQueryComplianceEnabled() ).isTrue();
		assertThat( settings.jpaCompliance().isJpaTransactionComplianceEnabled() ).isFalse();
	}

	@Test
	void projectsHighImpactRuntimeSettings(ServiceRegistryScope registryScope) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		configurationValues.put( TransactionSettings.FLUSH_BEFORE_COMPLETION, "false" );
		configurationValues.put( TransactionSettings.AUTO_CLOSE_SESSION, "true" );
		configurationValues.put( TransactionSettings.ALLOW_JTA_TRANSACTION_ACCESS, "true" );
		configurationValues.put( BatchSettings.STATEMENT_BATCH_SIZE, "37" );
		configurationValues.put( PersistenceSettings.JPA_CALLBACKS_ENABLED, "false" );
		configurationValues.put( QuerySettings.QUERY_STARTUP_CHECKING, "false" );
		configurationValues.put( QuerySettings.SAFE_MODE_ENABLED, "true" );

		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						configurationValues,
						true
				),
				registryScope.getRegistry()
		);

		assertThat( settings.flushBeforeCompletionEnabled() ).isFalse();
		assertThat( settings.autoCloseSessionEnabled() ).isTrue();
		assertThat( settings.jtaTransactionAccessEnabled() ).isTrue();
		assertThat( settings.jdbcBatchSize() ).isEqualTo( 37 );
		assertThat( settings.jpaCallbacksEnabled() ).isFalse();
		assertThat( settings.namedQueryStartupCheckingEnabled() ).isFalse();
		assertThat( settings.safeModeEnabled() ).isTrue();
	}

	@Test
	void jpaBootstrapDisablesJtaTransactionAccessByDefault(ServiceRegistryScope registryScope) {
		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						new LinkedHashMap<>(),
						true
				),
				registryScope.getRegistry()
		);

		assertThat( settings.jtaTransactionAccessEnabled() ).isFalse();
		assertThat( SessionFactoryOptionsAdapter.create( settings ).isJtaTransactionAccessEnabled() ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void minimalOptionsAdapterExposesAuditedConstructorValues(ServiceRegistryScope registryScope) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		configurationValues.put( PersistenceSettings.SESSION_FACTORY_NAME, "adapter-test" );
		configurationValues.put( MappingSettings.DEFAULT_SCHEMA, "adapter_schema" );

		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						configurationValues,
						true
				),
				registryScope.getRegistry()
		);

		final var options = SessionFactoryOptionsAdapter.create( settings );

		assertThat( options.getUuid() ).isNotBlank();
		assertThat( options.getServiceRegistry() ).isSameAs( registryScope.getRegistry() );
		assertThat( options.isJpaBootstrap() ).isTrue();
		assertThat( options.getSessionFactoryName() ).isEqualTo( "adapter-test" );
		assertThat( options.getConfiguredInterceptor().getReference() ).isNull();
		assertThat( options.getDefaultSchema() ).isEqualTo( "adapter_schema" );
		assertThat( options.getValidatorFactoryReference() ).isNull();
		assertThat( options.isSecondLevelCacheEnabled() ).isTrue();
		assertThat( options.isQueryCacheEnabled() ).isFalse();
		assertThat( options.getQueryCacheLayout() ).isEqualTo( CacheLayout.FULL );
		assertThat( options.getTimestampsCacheFactory() ).isSameAs( StandardTimestampsCacheFactory.INSTANCE );
		assertThat( options.getCacheRegionPrefix() ).isNull();
		assertThat( options.getJdbcBatchSize() ).isEqualTo( settings.jdbcBatchSize() );
		assertThat( options.getPreferredSqlTypeCodeForArray() ).isEqualTo(
				registryScope.getRegistry().requireService( JdbcServices.class ).getDialect().getPreferredSqlTypeCodeForArray()
		);
		assertThat( options.isSafeModeEnabled() ).isFalse();
		assertThat( options.isMultiTenancyEnabled() ).isFalse();
		assertThat( options.getDefaultTenantIdentifierJavaType() )
				.isSameAs( settings.defaultTenantIdentifierJavaType() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@ServiceRegistry(settings = @Setting(name = MappingSettings.PREFERRED_ARRAY_JDBC_TYPE, value = "JSON"))
	void minimalOptionsAdapterHonorsArrayJdbcTypePreference(ServiceRegistryScope registryScope) {
		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings( new LinkedHashMap<>(), false ),
				registryScope.getRegistry()
		);
		assertThat( SessionFactoryOptionsAdapter.create( settings ).getPreferredSqlTypeCodeForArray() )
				.isEqualTo( SqlTypes.JSON );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21451")
	void localePreferenceIsIndependentAndPreservedByCopies() {
		for ( var languageTags : new boolean[] { false, true } ) {
			for ( var nativeEnums : new boolean[] { false, true } ) {
				final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
				final var values = new LinkedHashMap<String, Object>( builder.getSettings() );
				values.put( MappingSettings.PREFER_LOCALE_LANGUAGE_TAG, languageTags );
				values.put( MappingSettings.PREFER_NATIVE_ENUM_TYPES, nativeEnums );
				final var configuration = new ConfigurationServiceImpl( values );
				try ( var registry = builder.addService( ConfigurationService.class, configuration ).build() ) {
					final var settings = SessionFactorySettingsResolver.resolve(
							new ResolvedBootstrapSettings( values, false ), registry
					);
					values.put( MappingSettings.PREFER_LOCALE_LANGUAGE_TAG, !languageTags );
					assertThat( SessionFactoryOptionsAdapter.create( settings ).isPreferLocaleLanguageTagEnabled() )
							.isEqualTo( languageTags );
					assertThat( settings.withSessionFactoryObservers( new SessionFactoryObserver[0] ).preferLocaleLanguageTagEnabled() )
							.isEqualTo( languageTags );
					final var copy = new SessionFactoryOptionsCollector().applyTo( settings );
					assertThat( SessionFactoryOptionsAdapter.create( copy ).isPreferLocaleLanguageTagEnabled() )
							.isEqualTo( languageTags );
				}
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void arrayPreferenceIsResolvedOnceAndPreservedByCopies() {
		final var builder = ServiceRegistryUtil.serviceRegistryBuilder();
		final var values = new LinkedHashMap<String, Object>( builder.getSettings() );
		values.put( MappingSettings.PREFERRED_ARRAY_JDBC_TYPE, "JSON" );
		final var configuration = new ConfigurationServiceImpl( values );
		try ( var registry = builder.addService( ConfigurationService.class, configuration ).build() ) {
			final var settings = SessionFactorySettingsResolver.resolve(
					new ResolvedBootstrapSettings( values, false ), registry
			);
			final var options = SessionFactoryOptionsAdapter.create( settings );
			values.put( MappingSettings.PREFERRED_ARRAY_JDBC_TYPE, "NOT_A_JDBC_TYPE" );
			assertThat( settings.preferredSqlTypeCodeForArray() ).isEqualTo( SqlTypes.JSON );
			assertThat( options.getPreferredSqlTypeCodeForArray() ).isEqualTo( SqlTypes.JSON );
			assertThat( options.getPreferredSqlTypeCodeForArray() ).isEqualTo( SqlTypes.JSON );
			final var observed = settings.withSessionFactoryObservers( new SessionFactoryObserver[] { new TestSessionFactoryObserver() } );
			assertThat( observed.preferredSqlTypeCodeForArray() ).isEqualTo( SqlTypes.JSON );
			final var customized = new SessionFactoryOptionsCollector().applyTo( settings );
			assertThat( customized.preferredSqlTypeCodeForArray() ).isEqualTo( SqlTypes.JSON );
			assertThat( SessionFactoryOptionsAdapter.create( customized ).getPreferredSqlTypeCodeForArray() ).isEqualTo( SqlTypes.JSON );
			assertThatThrownBy( () -> SessionFactorySettingsResolver.resolve(
					new ResolvedBootstrapSettings( values, false ), registry
			) ).isInstanceOf( IllegalArgumentException.class ).hasMessageContaining( "NOT_A_JDBC_TYPE" );
		}
	}

	@Test
	void unownedAssociationTransientCheckHonorsExplicitSettingAndJpaBootstrapDefault(ServiceRegistryScope registryScope) {
		assertUnownedAssociationTransientCheck( registryScope, true, null, true );
		assertUnownedAssociationTransientCheck( registryScope, false, null, false );
		assertUnownedAssociationTransientCheck( registryScope, true, "false", false );
		assertUnownedAssociationTransientCheck( registryScope, false, "true", true );
	}

	private static void assertUnownedAssociationTransientCheck(
			ServiceRegistryScope registryScope,
			boolean jpaBootstrap,
			String settingValue,
			boolean expected) {
		final var configurationValues = new LinkedHashMap<String, Object>();
		if ( settingValue != null ) {
			configurationValues.put( PersistenceSettings.UNOWNED_ASSOCIATION_TRANSIENT_CHECK, settingValue );
		}

		final var settings = SessionFactorySettingsResolver.resolve(
				new ResolvedBootstrapSettings(
						configurationValues,
						jpaBootstrap
				),
				registryScope.getRegistry()
		);

		assertThat( settings.unownedAssociationTransientCheck() ).isEqualTo( expected );
		assertThat( SessionFactoryOptionsAdapter.create( settings ).isUnownedAssociationTransientCheck() )
				.isEqualTo( expected );
	}

	private static class TestSessionFactoryObserver implements SessionFactoryObserver {
	}

	private static class TestInterceptor implements Interceptor {
	}
}
