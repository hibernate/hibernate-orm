package org.hibernate.boot.spi;

import java.util.Map;
import java.util.TimeZone;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import org.hibernate.CacheMode;
import org.hibernate.CustomEntityDirtinessStrategy;
import org.hibernate.cfg.CheckHandling;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.EntityNameResolver;
import org.hibernate.FlushMode;
import org.hibernate.GraphParserMode;
import org.hibernate.Incubating;
import org.hibernate.callback.spi.ConfiguredInterceptor;
import org.hibernate.Internal;
import org.hibernate.LockOptions;
import org.hibernate.SessionEventListener;
import org.hibernate.SessionFactoryObserver;
import org.hibernate.audit.AuditStrategy;
import org.hibernate.StatementObserver;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.temporal.TemporalTableStrategy;
import org.hibernate.context.spi.TenantCredentialsMapper;
import org.hibernate.context.spi.TenantDataSourceMapper;
import org.hibernate.context.spi.TenantSchemaMapper;
import org.hibernate.type.TimeZoneStorageStrategy;
import org.hibernate.annotations.CacheLayout;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.cache.spi.TimestampsCache;
import org.hibernate.cache.spi.TimestampsCacheFactory;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.jpa.spi.JpaCompliance;
import org.hibernate.proxy.EntityNotFoundDelegate;
import org.hibernate.query.spi.QueryEngineOptions;
import org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ObjectJavaType;
import org.hibernate.type.format.FormatMapper;
import org.hibernate.type.internal.TemporalPreservationSettings;

import jakarta.persistence.criteria.Nulls;

/**
 * Read-only compatibility view of the options used to build, and subsequently
 * used by, a {@link org.hibernate.SessionFactory}.
 *
 * @apiNote This is an SPI contract. Access it by unwrapping a
 * {@link org.hibernate.SessionFactory} to {@link SessionFactoryImplementor} and calling
 * {@link SessionFactoryImplementor#getSessionFactoryOptions()}.
 * The legacy SPI accessor {@link org.hibernate.SessionFactory#getSessionFactoryOptions()}
 * is deprecated and marked for removal; the accessor on {@code SessionFactoryImplementor}
 * remains supported.
 * This interface is not intended for implementation by application code.
 * It is also the common settings view exposed to
 * {@link org.hibernate.boot.pipeline.spi.SessionFactoryProducer}. New bootstrap
 * code should resolve settings into
 * {@link org.hibernate.boot.pipeline.spi.ResolvedSessionFactorySettings}.
 *
 * @since 5.0
 *
 * @see SessionFactoryImplementor#getSessionFactoryOptions
 */
public interface SessionFactoryOptions extends QueryEngineOptions {
	/**
	 * Get the UUID unique to this SessionFactoryOptions.  Will be the
	 * same value available as {@link SessionFactoryImplementor#getUuid()}.
	 *
	 * @apiNote The value is generated as a {@link java.util.UUID}, but kept
	 * as a String.
	 *
	 * @return The UUID for this SessionFactory.
	 *
	 * @see org.hibernate.internal.SessionFactoryRegistry#getSessionFactory
	 * @see SessionFactoryImplementor#getUuid
	 */
	@Override
	@Nonnull
	String getUuid();

	/**
	 * The service registry to use in building the factory.
	 *
	 * @return The service registry to use.
	 */
	@Nonnull
	StandardServiceRegistry getServiceRegistry();

	/**
	 * @see org.hibernate.cfg.ManagedBeanSettings#JAKARTA_CDI_BEAN_MANAGER
	 */
	@Nullable
	Object getBeanManagerReference();

	/**
	 * @see org.hibernate.cfg.ValidationSettings#JAKARTA_VALIDATION_FACTORY
	 */
	@Nullable
	Object getValidatorFactoryReference();

	/**
	 * @see org.hibernate.cfg.JpaComplianceSettings
	 */
	@Override
	@Nonnull
	JpaCompliance getJpaCompliance();

	/**
	 * Was building of the {@link org.hibernate.SessionFactory} initiated through JPA
	 * bootstrapping, or through Hibernate-native bootstrapping?
	 *
	 * @return {@code true} indicates the SessionFactory was built through JPA
	 * bootstrapping; {@code false} indicates it was built through native bootstrapping.
	 */
	boolean isJpaBootstrap();

	/**
	 * The name to be used for the {@code SessionFactory}. This is used during in-VM serialization;
	 * see {@link org.hibernate.internal.SessionFactoryRegistry}. May also be used as a JNDI name,
	 * depending on {@value org.hibernate.cfg.PersistenceSettings#SESSION_FACTORY_JNDI_NAME} and
	 * {@value org.hibernate.cfg.PersistenceSettings#SESSION_FACTORY_NAME_IS_JNDI}.
	 *
	 * @return The session factory name, or {@code null} if none was specified
	 *
	 * @see org.hibernate.cfg.PersistenceSettings#SESSION_FACTORY_NAME
	 */
	@Override
	@Nullable
	String getSessionFactoryName();

	/**
	 * Is the {@linkplain #getSessionFactoryName session factory name} also a JNDI name, indicating
	 * we should bind it into JNDI?
	 *
	 * @return {@code true} if the SessionFactory name is also a JNDI name; {@code false} otherwise.
	 *
	 * @see org.hibernate.cfg.PersistenceSettings#SESSION_FACTORY_NAME_IS_JNDI
	 */
	@Nullable
	Boolean isSessionFactoryNameAlsoJndiName();

	/**
	 * Is collection of {@linkplain org.hibernate.stat.Statistics statistics}
	 * enabled by default for this factory?
	 *
	 * @see org.hibernate.cfg.StatisticsSettings#GENERATE_STATISTICS
	 *
	 * @see org.hibernate.stat.Statistics#setStatisticsEnabled(boolean)
	 */
	boolean isStatisticsEnabled();

	/**
	 * Describes how an interceptor was configured, without resolving
	 * any CDI or managed beans.
	 *
	 * @since 8.0
	 */
	@Incubating(since = "8.0")
	@Nonnull
	ConfiguredInterceptor getConfiguredInterceptor();

	/**
	 * The StatementObserver, if one, applied to this SessionFactory.
	 *
	 * @see org.hibernate.cfg.JdbcSettings#STATEMENT_OBSERVER
	 */
	@Nullable
	StatementObserver getStatementObserver();

	/**
	 * The default {@link StatementInspector} for this factory.
	 *
	 * @see org.hibernate.cfg.JdbcSettings#STATEMENT_INSPECTOR
	 *
	 * @see org.hibernate.SessionBuilder#statementInspector(StatementInspector)
	 */
	@Nullable
	StatementInspector getStatementInspector();

	/**
	 * {@linkplain SessionFactoryObserver Observers} for events raised by the factory.
	 *
	 * @see org.hibernate.cfg.AvailableSettings#SESSION_FACTORY_OBSERVER
	 */
	@Nonnull
	SessionFactoryObserver[] getSessionFactoryObservers();

	/**
	 * Build an array of baseline {@link SessionEventListener}s.
	 *
	 * @since 7.0
	 *
	 * @see org.hibernate.SessionBuilder#eventListeners(SessionEventListener...)
	 */
	@Nonnull
	SessionEventListener[] buildSessionEventListeners();

	/**
	 * Should generated identifiers be reset after entity removal?
	 *
	 * @see org.hibernate.cfg.AvailableSettings#USE_IDENTIFIER_ROLLBACK
	 *
	 * @see org.hibernate.SessionBuilder#identifierRollback(boolean)
	 */
	boolean isIdentifierRollbackEnabled();

	/**
	 * Should Hibernate validate that non-optional attributes have non-null values?
	 *
	 * @see org.hibernate.cfg.ValidationSettings#CHECK_NULLABILITY
	 */
	boolean isCheckNullability();

	/**
	 * Allows Bean Validation to disable null checking.
	 *
	 * @apiNote It's quite ugly to have a setter method on this SPI.
	 *          This operation is for internal use by Bean Validation
	 *          integration logic.
	 */
	@Internal
	void setCheckNullability(boolean enabled);

	/**
	 * Are detached proxies and collections fetched in a temporary
	 * persistence context?
	 *
	 * @apiNote The naming here is very misleading. This behavior has
	 *          little to do with transactions.
	 *
	 * @see org.hibernate.cfg.AvailableSettings#ENABLE_LAZY_LOAD_NO_TRANS
	 */
	boolean isInitializeLazyStateOutsideTransactionsEnabled();

	/**
	 * Is flush-time bidirectional association management enabled?
	 *
	 * @see org.hibernate.cfg.PersistenceSettings#BIDIRECTIONALITY_MANAGEMENT
	 */
	boolean isBidirectionalAssociationManagementEnabled();

	/**
	 * The default batch size for batch fetching in new sessions.
	 *
	 * @see org.hibernate.cfg.FetchSettings#DEFAULT_BATCH_FETCH_SIZE
	 *
	 * @see org.hibernate.Session#setFetchBatchSize(int)
	 */
	int getDefaultBatchFetchSize();

	/**
	 * @see org.hibernate.cfg.FetchSettings#MAX_FETCH_DEPTH
	 */
	@Nullable
	Integer getMaximumFetchDepth();

	/**
	 * Is subselect fetching enabled by default in new sessions?
	 *
	 * @see org.hibernate.cfg.FetchSettings#USE_SUBSELECT_FETCH
	 *
	 * @see org.hibernate.Session#setSubselectFetchingEnabled(boolean)
	 */
	boolean isSubselectFetchEnabled();

	/**
	 * The default {@linkplain Nulls precedence of null values} in sorted query results.
	 *
	 * @see org.hibernate.cfg.QuerySettings#DEFAULT_NULL_ORDERING
	 */
	@Nonnull
	Nulls getDefaultNullPrecedence();

	/**
	 * @see org.hibernate.cfg.BatchSettings#ORDER_UPDATES
	 */
	boolean isOrderUpdatesEnabled();

	/**
	 * @see org.hibernate.cfg.BatchSettings#ORDER_INSERTS
	 */
	boolean isOrderInsertsEnabled();

	/**
	 * Is there a {@linkplain TenantDataSourceMapper tenant data source mapper} or
	 * {@linkplain org.hibernate.engine.jdbc.connections.spi.MultiTenantConnectionProvider
	 * multi-tenant connection provider} configured?
	 *
	 * @see org.hibernate.cfg.MultiTenancySettings#MULTI_TENANT_CONNECTION_PROVIDER
	 */
	boolean isMultiTenancyEnabled();

	/**
	 * Obtain a reference to the
	 * {@linkplain CurrentTenantIdentifierResolver current tenant identifier resolver},
	 * if any, or return {@code null} is there is no resolver configured.
	 *
	 * @see org.hibernate.cfg.MultiTenancySettings#MULTI_TENANT_IDENTIFIER_RESOLVER
	 */
	@Nullable
	CurrentTenantIdentifierResolver<Object> getCurrentTenantIdentifierResolver();

	/**
	 * Obtain a reference to the current {@linkplain TenantSchemaMapper tenant schema mapper},
	 * which is used to {@linkplain java.sql.Connection#setSchema set the schema} to the
	 * {@linkplain TenantSchemaMapper#schemaName schema belonging to the current tenant}
	 * each time a connection is obtained.
	 *
	 * @see org.hibernate.cfg.MultiTenancySettings#MULTI_TENANT_SCHEMA_MAPPER
	 *
	 * @since 7.1
	 */
	@Nullable
	TenantSchemaMapper<Object> getTenantSchemaMapper();

	/**
	 * Obtain the {@link TenantDataSourceMapper} used to select the data source
	 * belonging to the current tenant.
	 *
	 * @see org.hibernate.cfg.MultiTenancySettings#MULTI_TENANT_DATASOURCE_MAPPER
	 * @since 8.0
	 */
	@Nullable
	TenantDataSourceMapper<Object> getTenantDataSourceMapper();

	/**
	 * Obtain a reference to the current {@linkplain TenantCredentialsMapper tenant credentials mapper},
	 * which is used to obtain the database user and password for the current tenant
	 * each time a connection is obtained.
	 *
	 * @see org.hibernate.cfg.MultiTenancySettings#MULTI_TENANT_CREDENTIALS_MAPPER
	 *
	 * @since 7.3
	 */
	@Nullable
	TenantCredentialsMapper<Object> getTenantCredentialsMapper();

	/**
	 * @see org.hibernate.cfg.TransactionSettings#JTA_TRACK_BY_THREAD
	 */
	boolean isJtaTrackByThread();

	/**
	 * Are named queries validated when the factory is created?
	 *
	 * @see org.hibernate.cfg.QuerySettings#QUERY_STARTUP_CHECKING
	 */
	boolean isNamedQueryStartupCheckingEnabled();

	/**
	 * Is the {@linkplain org.hibernate.Cache second-level cache} enabled?
	 *
	 * @see org.hibernate.cfg.CacheSettings#USE_SECOND_LEVEL_CACHE
	 */
	boolean isSecondLevelCacheEnabled();

	/**
	 * Is the {@linkplain org.hibernate.cache.spi.QueryResultsCache query cache} enabled?
	 *
	 * @see org.hibernate.cfg.CacheSettings#USE_QUERY_CACHE
	 */
	boolean isQueryCacheEnabled();

	/**
	 * The {@linkplain CacheLayout layout} of entries in the query cache.
	 *
	 * @see org.hibernate.cfg.CacheSettings#QUERY_CACHE_LAYOUT
	 */
	@Incubating(since = "6.5")
	@Nonnull
	CacheLayout getQueryCacheLayout();

	/**
	 * A factory for the {@link TimestampsCache} used to track invalidation
	 * of cached query result sets. May be {@code null} when caching is disabled.
	 *
	 * @see org.hibernate.cfg.CacheSettings#QUERY_CACHE_FACTORY
	 */
	@Nullable
	TimestampsCacheFactory getTimestampsCacheFactory();

	/**
	 * A factory-specific prefix to be applied to all cache region names.
	 *
	 * @see org.hibernate.cfg.CacheSettings#CACHE_REGION_PREFIX
	 */
	@Nullable
	String getCacheRegionPrefix();

	/**
	 * Should we avoid overwriting cache entries with identical entries?
	 * <p>
	 * This is useful if cache writes are much more expensive than cache
	 * reads.
	 *
	 * @apiNote This is currently unused.
	 *
	 * @see org.hibernate.cfg.CacheSettings#USE_MINIMAL_PUTS
	 */
	boolean isMinimalPutsEnabled();

	/**
	 * Are second-level cache entries stored in a human-readable format.
	 *
	 * @see org.hibernate.cfg.CacheSettings#USE_STRUCTURED_CACHE
	 */
	boolean isStructuredCacheEntriesEnabled();

	/**
	 * @see org.hibernate.cfg.CacheSettings#USE_DIRECT_REFERENCE_CACHE_ENTRIES
	 */
	boolean isDirectReferenceCacheEntriesEnabled();

	/**
	 * @see org.hibernate.cfg.CacheSettings#AUTO_EVICT_COLLECTION_CACHE
	 */
	boolean isAutoEvictCollectionCache();

	/**
	 * The default JDBC statement batch size for new sessions.
	 *
	 * @see org.hibernate.cfg.BatchSettings#STATEMENT_BATCH_SIZE
	 *
	 * @see org.hibernate.Session#setJdbcBatchSize(Integer)
	 */
	int getJdbcBatchSize();

	/**
	 * @see org.hibernate.cfg.JdbcSettings#USE_SCROLLABLE_RESULTSET
	 */
	boolean isScrollableResultSetsEnabled();

	/**
	 * @see org.hibernate.cfg.JdbcSettings#USE_GET_GENERATED_KEYS
	 */
	boolean isGetGeneratedKeysEnabled();

	/**
	 * @see org.hibernate.cfg.JdbcSettings#STATEMENT_FETCH_SIZE
	 */
	@Nullable
	Integer getJdbcFetchSize();

	/**
	 * @see org.hibernate.cfg.JdbcSettings#CONNECTION_HANDLING
	 *
	 * @see org.hibernate.SessionBuilder#connectionHandlingMode(PhysicalConnectionHandlingMode)
	 */
	@Nonnull
	PhysicalConnectionHandlingMode getPhysicalConnectionHandlingMode();

	/**
	 * Do newly-obtained JDBC connections come with
	 * {@linkplain java.sql.Connection#getAutoCommit autocommit} already disabled?
	 *
	 * @see org.hibernate.cfg.JdbcSettings#CONNECTION_PROVIDER_DISABLES_AUTOCOMMIT
	 */
	boolean doesConnectionProviderDisableAutoCommit();

	/**
	 * Should explanatory comment text be added to the generated SQL?
	 *
	 * @see org.hibernate.cfg.JdbcSettings#USE_SQL_COMMENTS
	 */
	boolean isCommentsEnabled();

	/**
	 * A {@linkplain CustomEntityDirtinessStrategy custom strategy} for determining
	 * if an entity instance is dirty.
	 *
	 * @see org.hibernate.cfg.AvailableSettings#CUSTOM_ENTITY_DIRTINESS_STRATEGY
	 */
	@Nonnull
	CustomEntityDirtinessStrategy getCustomEntityDirtinessStrategy();

	/**
	 * An array of custom {@linkplain EntityNameResolver entity name resolvers}.
	 *
	 * @see org.hibernate.cfg.Configuration#addEntityNameResolver(EntityNameResolver)
	 */
	@Nonnull
	EntityNameResolver[] getEntityNameResolvers();

	/**
	 * Get the delegate for handling entity-not-found exception conditions.
	 * <p>
	 * Returns {@link org.hibernate.boot.internal.StandardEntityNotFoundDelegate}
	 * by default.
	 *
	 * @return The specific {@link EntityNotFoundDelegate} to use
	 *
	 * @see org.hibernate.cfg.Configuration#setEntityNotFoundDelegate
	 */
	@Nonnull
	EntityNotFoundDelegate getEntityNotFoundDelegate();

	/**
	 * @see org.hibernate.cfg.TransactionSettings#FLUSH_BEFORE_COMPLETION
	 */
	boolean isFlushBeforeCompletionEnabled();

	/**
	 * @see org.hibernate.cfg.TransactionSettings#AUTO_CLOSE_SESSION
	 */
	boolean isAutoCloseSessionEnabled();

	/**
	 * @see org.hibernate.cfg.TransactionSettings#ALLOW_JTA_TRANSACTION_ACCESS
	 */
	boolean isJtaTransactionAccessEnabled();

	/**
	 * @see org.hibernate.cfg.TransactionSettings#PREFER_USER_TRANSACTION
	 */
	boolean isPreferUserTransaction();

	/**
	 * @see org.hibernate.cfg.TransactionSettings#ALLOW_UPDATE_OUTSIDE_TRANSACTION
	 */
	boolean isAllowOutOfTransactionUpdateOperations();

	/**
	 * The timezone to use when interacting with JDBC.
	 *
	 * @see org.hibernate.cfg.JdbcSettings#JDBC_TIME_ZONE
	 *
	 * @see org.hibernate.SessionBuilder#jdbcTimeZone(TimeZone)
	 */
	@Nullable
	TimeZone getJdbcTimeZone();

	/**
	 * @see StateManagementSettings#TEMPORAL_TABLE_STRATEGY
	 */
	@Nonnull
	TemporalTableStrategy getTemporalTableStrategy();

	/**
	 * @see StateManagementSettings#AUDIT_STRATEGY
	 */
	@Nonnull
	AuditStrategy getAuditStrategy();

	/**
	 * @see org.hibernate.cfg.AvailableSettings#CRITERIA_COPY_TREE
	 */
	default boolean isCriteriaCopyTreeEnabled() {
		return false;
	}
	/**
	 * @see org.hibernate.cfg.AvailableSettings#CRITERIA_PLAN_CACHE_ENABLED
	 */
	default boolean isCriteriaPlanCacheEnabled() {
		return false;
	}

	/**
	 * @see org.hibernate.cfg.AvailableSettings#NATIVE_IGNORE_JDBC_PARAMETERS
	 */
	default boolean getNativeJdbcParametersIgnored() {
		return false;
	}

	/**
	 * @see org.hibernate.cfg.MappingSettings#FINAL_PERSISTENT_FIELDS
	 *
	 * @since 8.0
	 */
	@Incubating(since = "8.0")
	default CheckHandling getFinalPersistentFieldsHandling() {
		return CheckHandling.WARN;
	}

	/**
	 * @see org.hibernate.cfg.MappingSettings#JAVA_SERIALIZATION
	 *
	 * @since 8.0
	 */
	@Incubating(since = "8.0")
	default JavaSerializationHandling getJavaSerializationHandling() {
		return JavaSerializationHandling.DISALLOW;
	}

	/**
	 * @see org.hibernate.cfg.QuerySettings#FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH
	 */
	boolean isFailOnPaginationOverCollectionFetchEnabled();

	/**
	 * The default catalog to use in generated SQL when a catalog wasn't specified in the mapping,
	 * neither explicitly nor implicitly (see the concept of implicit catalog in XML mapping).
	 *
	 * @return The default catalog to use.
	 *
	 * @see org.hibernate.cfg.MappingSettings#DEFAULT_CATALOG
	 */
	@Nullable
	default String getDefaultCatalog() {
		return null;
	}

	/**
	 * The default schema to use in generated SQL when a catalog wasn't specified in the mapping,
	 * neither explicitly nor implicitly (see the concept of implicit schema in XML mapping).
	 *
	 * @return The default schema to use.
	 *
	 * @see org.hibernate.cfg.MappingSettings#DEFAULT_SCHEMA
	 */
	@Nullable
	default String getDefaultSchema() {
		return null;
	}

	/**
	 * @see org.hibernate.cfg.AvailableSettings#IN_CLAUSE_PARAMETER_PADDING
	 */
	default boolean inClauseParameterPaddingEnabled() {
		return false;
	}

	/**
	 * The number of {@link org.hibernate.stat.QueryStatistics} entries
	 * that should be stored by {@link org.hibernate.stat.Statistics}.
	 *
	 * @see org.hibernate.cfg.StatisticsSettings#QUERY_STATISTICS_MAX_SIZE
	 */
	int getQueryStatisticsMaxSize();

	/**
	 * Whether to process Jakarta Persistence entity lifecycle callbacks.
	 *
	 * @see org.hibernate.cfg.PersistenceSettings#JPA_CALLBACKS_ENABLED
	 * @see org.hibernate.event.jpa.spi.EntityCallbacks
	 * @see org.hibernate.metamodel.mapping.EntityMappingType#getEntityCallbacks
	 */
	boolean areJPACallbacksEnabled();

	/**
	 * Controls whether Hibernate should try to map named parameter names
	 * specified in a {@link org.hibernate.procedure.ProcedureCall} or
	 * {@link jakarta.persistence.StoredProcedureQuery} to named parameters in
	 * the JDBC {@link java.sql.CallableStatement}.
	 * <p>
	 * As JPA is defined, the use of named parameters is essentially of dubious
	 * value since by spec the parameters have to be defined in the order they are
	 * defined in the procedure/function declaration - we can always bind them
	 * positionally.  The whole idea of named parameters for CallableStatement
	 * is the ability to bind these in any order, but since we unequivocally
	 * know the order anyway binding them via name really gains nothing.
	 * <p>
	 * If this is {@code true}, we still need to make sure the Dialect supports
	 * named binding.  Setting this to {@code false} simply circumvents that
	 * check and always performs positional binding.
	 *
	 * @return {@code true} indicates we should try to use {@link java.sql.CallableStatement}
	 * named parameters, if the Dialect says it is supported; {@code false}
	 * indicates that we should never try to use {@link java.sql.CallableStatement}
	 * named parameters, regardless of what the Dialect says.
	 *
	 * @see org.hibernate.cfg.AvailableSettings#CALLABLE_NAMED_PARAMS_ENABLED
	 */
	boolean isUseOfJdbcNamedParametersEnabled();

	default boolean isCollectionsInDefaultFetchGroupEnabled() {
		return false;
	}

	/**
	 * @see org.hibernate.cfg.PersistenceSettings#UNOWNED_ASSOCIATION_TRANSIENT_CHECK
	 */
	boolean isUnownedAssociationTransientCheck();

	/**
	 * @see org.hibernate.cfg.MappingSettings#PREFERRED_BOOLEAN_JDBC_TYPE
	 */
	@Incubating(since = "6.0")
	int getPreferredSqlTypeCodeForBoolean();

	/**
	 * @see org.hibernate.cfg.MappingSettings#PREFERRED_DURATION_JDBC_TYPE
	 */
	@Incubating(since = "6.0")
	int getPreferredSqlTypeCodeForDuration();

	/**
	 * @see org.hibernate.cfg.MappingSettings#PREFERRED_UUID_JDBC_TYPE
	 */
	@Incubating(since = "6.0")
	int getPreferredSqlTypeCodeForUuid();

	/**
	 * @see org.hibernate.cfg.MappingSettings#PREFERRED_INSTANT_JDBC_TYPE
	 */
	@Incubating(since = "6.0")
	int getPreferredSqlTypeCodeForInstant();

	/**
	 * @see org.hibernate.cfg.MappingSettings#PREFERRED_ARRAY_JDBC_TYPE
	 */
	@Incubating(since = "6.1")
	int getPreferredSqlTypeCodeForArray();

	/**
	 * @see org.hibernate.cfg.MappingSettings#TIMEZONE_DEFAULT_STORAGE
	 */
	@Incubating(since = "6.2")
	@Nonnull
	TimeZoneStorageStrategy getDefaultTimeZoneStorageStrategy();

	/**
	 * Determines whether direct JDBC access using the exact Java Time class is
	 * enabled by configuration and supported by the Dialect and JDBC driver.
	 *
	 * @param javaTimeType the exact Java class to be used at the JDBC boundary
	 *
	 * @since 8.0
	 * @see org.hibernate.cfg.MappingSettings#JAVA_TIME_USE_DIRECT_JDBC
	 */
	default boolean isDirectJavaTimeJdbcAccessEnabled(@Nonnull Class<?> javaTimeType) {
		return isPreferJavaTimeJdbcTypesEnabled()
				&& TemporalPreservationSettings.javaTimeJdbcTypeSupport(
						getServiceRegistry().requireService( JdbcServices.class ).getDialect(),
						isTemporalPreservationEnabled()
				).supports( javaTimeType );
	}

	/**
	 * Returns the resolved value of
	 * {@value org.hibernate.cfg.MappingSettings#JAVA_TIME_USE_DIRECT_JDBC}, after
	 * configuration conversion and defaulting, but before accounting for Dialect
	 * or JDBC-driver capabilities.
	 * <p>
	 * Code selecting a JDBC mapping should instead use
	 * {@link #isDirectJavaTimeJdbcAccessEnabled(Class)}.
	 *
	 * @deprecated Use {@link #isDirectJavaTimeJdbcAccessEnabled(Class)} when
	 * determining whether direct JDBC access should be used for a Java Time type.
	 */
	@Deprecated(since = "8.0")
	boolean isPreferJavaTimeJdbcTypesEnabled();

	/**
	 * Whether temporal preservation is enabled.
	 *
	 * @since 8.1
	 * @see org.hibernate.cfg.MappingSettings#TEMPORAL_PRESERVATION
	 */
	default boolean isTemporalPreservationEnabled() {
		return MetadataBuildingContext.isTemporalPreservationEnabled( getServiceRegistry() );
	}

	/**
	 * @see org.hibernate.cfg.MappingSettings#PREFER_NATIVE_ENUM_TYPES
	 */
	boolean isPreferNativeEnumTypesEnabled();

	/**
	 * @see org.hibernate.cfg.MappingSettings#PREFER_LOCALE_LANGUAGE_TAG
	 */
	boolean isPreferLocaleLanguageTagEnabled();

	/**
	 * The format mapper to use for serializing/deserializing JSON data.
	 *
	 * @see org.hibernate.cfg.MappingSettings#JSON_FORMAT_MAPPER
	 *
	 * @since 6.0
	 */
	@Incubating(since = "6.2")
	@Nonnull
	FormatMapper getJsonFormatMapper();

	/**
	 * The format mapper to use for serializing/deserializing XML data.
	 *
	 * @see org.hibernate.cfg.MappingSettings#XML_FORMAT_MAPPER
	 *
	 * @since 6.0.1
	 */
	@Incubating(since = "6.2")
	@Nonnull
	FormatMapper getXmlFormatMapper();

	/**
	 * Whether to use the legacy format for serializing/deserializing XML data.
	 *
	 * @since 7.0
	 * @see org.hibernate.cfg.MappingSettings#XML_FORMAT_MAPPER_LEGACY_FORMAT
	 */
	@Incubating(since = "7.0")
	boolean isXmlFormatMapperLegacyFormatEnabled();

	/**
	 * The default tenant identifier java type to use, in case no explicit tenant identifier property is defined.
	 *
	 * @since 6.4
	 */
	@Incubating(since = "6.4")
	@Nonnull
	default JavaType<Object> getDefaultTenantIdentifierJavaType() {
		return ObjectJavaType.INSTANCE;
	}

	/**
	 * @see org.hibernate.cfg.QuerySettings#QUERY_PASS_PROCEDURE_PARAMETER_NAMES
	 */
	boolean isPassProcedureParameterNames();

	/**
	 * Should native queries return JDBC datetime types
	 * instead of using {@code java.time} types.
	 *
	 * @since 7.0
	 *
	 * @see org.hibernate.cfg.QuerySettings#NATIVE_PREFER_JDBC_DATETIME_TYPES
	 */
	boolean isPreferJdbcDatetimeTypesInNativeQueriesEnabled();

	/**
	 * Determine the default {@link CacheStoreMode}, given the current
	 * {@linkplain org.hibernate.Session#getProperties session properties}.
	 *
	 * @param properties the Session properties, or {@code null} to use the factory defaults
	 * @return either the {@link CacheStoreMode} as defined in the session-specific properties,
	 *         or the factory default when {@code properties} is {@code null}.
	 *         Returns {@code null} if neither the Jakarta nor legacy property is set.
	 */
	@Nullable
	CacheStoreMode getCacheStoreMode(@Nullable Map<String, Object> properties);

	/**
	 * Determine the default {@link CacheRetrieveMode}, given the current
	 * {@linkplain org.hibernate.Session#getProperties session properties}.
	 *
	 * @param properties the Session properties, or {@code null} to use the factory defaults
	 * @return either the {@link CacheRetrieveMode} as defined in the session-specific properties,
	 *         or the factory default when {@code properties} is {@code null}.
	 *         Returns {@code null} if neither the Jakarta nor legacy property is set.
	 */
	@Nullable
	CacheRetrieveMode getCacheRetrieveMode(@Nullable Map<String, Object> properties);

	/**
	 * The default initial {@link CacheMode} for new sessions.
	 *
	 * @see org.hibernate.cfg.CacheSettings#JAKARTA_SHARED_CACHE_RETRIEVE_MODE
	 * @see org.hibernate.cfg.CacheSettings#JAKARTA_SHARED_CACHE_STORE_MODE
	 *
	 * @see org.hibernate.Session#setCacheMode(CacheMode)
	 */
	@Nonnull
	CacheMode getInitialSessionCacheMode();

	/**
	 * The default initial {@link FlushMode} for new sessions.
	 *
	 * @see org.hibernate.jpa.HibernateHints#HINT_FLUSH_MODE
	 *
	 * @see org.hibernate.SessionBuilder#flushMode(FlushMode)
	 * @see org.hibernate.Session#setHibernateFlushMode(FlushMode)
	 */
	@Nonnull
	FlushMode getInitialSessionFlushMode();

	/**
	 * The default lock scope and lock timeout.
	 *
	 * @see org.hibernate.cfg.AvailableSettings#JAKARTA_LOCK_TIMEOUT
	 * @see org.hibernate.cfg.AvailableSettings#JAKARTA_LOCK_SCOPE
	 */
	@Nonnull
	LockOptions getDefaultLockOptions();

	/**
	 * Default properties for brand-new sessions.
	 *
	 * @see org.hibernate.Session#setProperty(String, Object)
	 */
	@Nonnull
	Map<String, Object> getDefaultSessionProperties();

	/**
	 * The graph parser mode to use for parsing entity graph strings.
	 *
	 * @see org.hibernate.cfg.GraphParserSettings#GRAPH_PARSER_MODE
	 *
	 * @since 7.0
	 */
	@Nonnull
	GraphParserMode getGraphParserMode();
}
