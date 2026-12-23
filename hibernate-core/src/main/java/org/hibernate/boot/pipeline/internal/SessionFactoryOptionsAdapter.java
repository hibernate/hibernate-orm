package org.hibernate.boot.pipeline.internal;

import org.hibernate.boot.internal.SessionFactoryOptionsBuilder;
import org.hibernate.boot.mapping.internal.TemporalMappingSettings;
import org.hibernate.boot.registry.selector.spi.StrategySelector;
import org.hibernate.context.spi.MultiTenancy;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.cfg.TransactionSettings;
import org.hibernate.cfg.CheckHandling;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.internal.util.config.ConfigurationHelper;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Objects;

import org.hibernate.SessionFactoryObserver;
import org.hibernate.boot.pipeline.spi.ResolvedSessionFactorySettings;
import org.hibernate.boot.pipeline.spi.SessionFactoryConstructionIdentity;
import org.hibernate.boot.spi.SessionFactoryOptions;
import org.hibernate.cfg.StatisticsSettings;
import org.hibernate.stat.Statistics;

import static org.hibernate.internal.util.config.ConfigurationHelper.getInt;

/// Adapter from resolved factory settings to ORM's retained
/// [SessionFactoryOptions] compatibility SPI.
/// This adapter deliberately supports only the subset audited for the immediate
/// `SessionFactoryImpl` constructor path.  Unsupported method calls fail
/// loudly so each new runtime dependency can be audited before it becomes part of
/// [ResolvedSessionFactorySettings].
///
/// @author Steve Ebersole
///
/// @deprecated This is a temporary adapter which is useful during migration to new SF bootstrap design.
@Deprecated(forRemoval = true)
public final class SessionFactoryOptionsAdapter {
	private SessionFactoryOptionsAdapter() {
	}

	public static SessionFactoryOptions create(ResolvedSessionFactorySettings settings) {
		return create( settings, SessionFactoryConstructionIdentity.resolve( settings ) );
	}

	public static SessionFactoryOptions create(
			ResolvedSessionFactorySettings settings,
			SessionFactoryConstructionIdentity identity) {
		return create( settings, identity, new SessionFactoryObserver[0] );
	}

	public static SessionFactoryOptions create(
			ResolvedSessionFactorySettings settings,
			SessionFactoryConstructionIdentity identity,
			SessionFactoryObserver[] builtInObservers) {
		return create( settings, identity, builtInObservers, new SessionFactoryObserver[0] );
	}

	public static SessionFactoryOptions create(
			ResolvedSessionFactorySettings settings,
			SessionFactoryConstructionIdentity identity,
			SessionFactoryObserver[] builtInObservers,
			SessionFactoryObserver[] additionalObservers) {
		Objects.requireNonNull( settings );
		Objects.requireNonNull( identity );
		Objects.requireNonNull( builtInObservers );
		Objects.requireNonNull( additionalObservers );
		return (SessionFactoryOptions) Proxy.newProxyInstance(
				SessionFactoryOptions.class.getClassLoader(),
				new Class<?>[] { SessionFactoryOptions.class },
				new Handler( settings, identity, builtInObservers.clone(), additionalObservers.clone() )
		);
	}

	private record Handler(
			ResolvedSessionFactorySettings settings,
			SessionFactoryConstructionIdentity identity,
			SessionFactoryObserver[] builtInObservers,
			SessionFactoryObserver[] additionalObservers) implements InvocationHandler {
		@Override
		public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
				switch ( method.getName() ) {
					case "toString" -> {
						return toString();
					}
					case "hashCode" -> {
						return System.identityHashCode( proxy );
					}
					case "equals" -> {
						return proxy == args[0];
					}
			}
			return switch ( method.getName() ) {
				case "getUuid" -> identity.uuid();
				case "getServiceRegistry" -> settings.serviceRegistry();
				case "isJpaBootstrap" -> settings.jpaBootstrap();
				case "getSessionFactoryName" -> settings.sessionFactoryName();
				case "isSessionFactoryNameAlsoJndiName" -> settings.sessionFactoryNameAlsoJndiName();
				case "isStatisticsEnabled" -> settings.statisticsEnabled();
				case "getStatementObserver" -> settings.statementObserver();
				case "getStatementInspector" -> settings.statementInspector();
				case "getInitialSessionCacheMode" -> settings.initialSessionCacheMode();
				case "getCacheRetrieveMode" -> settings.defaultCacheRetrieveMode();
				case "getCacheStoreMode" -> settings.defaultCacheStoreMode();
				case "getInitialSessionFlushMode" -> settings.initialSessionFlushMode();
				case "getDefaultLockOptions" -> settings.defaultLockOptions().makeCopy();
				case "getDefaultNullPrecedence" -> jakarta.persistence.criteria.Nulls.NONE;
				case "getDefaultSessionProperties" -> settings.defaultSessionProperties();
				case "getPhysicalConnectionHandlingMode" -> settings.physicalConnectionHandlingMode();
				case "getJdbcTimeZone" -> settings.jdbcTimeZone();
				case "isFlushBeforeCompletionEnabled" -> settings.flushBeforeCompletionEnabled();
				case "isAutoCloseSessionEnabled" -> settings.autoCloseSessionEnabled();
				case "isJtaTransactionAccessEnabled" -> settings.jtaTransactionAccessEnabled();
				case "isPreferUserTransaction" -> false;
				case "isAllowOutOfTransactionUpdateOperations" -> false;
				case "isJtaTrackByThread" -> ConfigurationHelper.getBoolean(
						TransactionSettings.JTA_TRACK_BY_THREAD, settings.configurationValues(), true );
				case "isIdentifierRollbackEnabled" -> settings.identifierRollbackEnabled();
				case "isInitializeLazyStateOutsideTransactionsEnabled" ->
						settings.initializeLazyStateOutsideTransactionsEnabled();
				case "isUnownedAssociationTransientCheck" -> settings.unownedAssociationTransientCheck();
				case "isBidirectionalAssociationManagementEnabled" -> settings.bidirectionalAssociationManagementEnabled();
				case "getConfiguredInterceptor" -> SessionFactoryOptionsBuilder.determineConfiguredInterceptor(
						settings.configurationValues(), settings.serviceRegistry().requireService( StrategySelector.class ) );
				case "getFinalPersistentFieldsHandling" -> CheckHandling.interpret(
						settings.configurationValues().get( MappingSettings.FINAL_PERSISTENT_FIELDS ), CheckHandling.WARN );
				case "getJavaSerializationHandling" -> settings.javaSerializationHandling();
				case "getTenantDataSourceMapper" -> settings.serviceRegistry().requireService( MultiTenancy.class ).getTenantDataSourceMapper();
				case "getInterceptor" -> settings.interceptor();
				case "getStatelessInterceptorImplementorSupplier" -> settings.statelessInterceptorSupplier();
				case "buildSessionEventListeners" -> new org.hibernate.SessionEventListener[0];
				case "getSessionFactoryObservers" -> sessionFactoryObservers();
				case "getValidatorFactoryReference" -> settings.validatorFactoryReference();
				case "getCustomEntityDirtinessStrategy" -> org.hibernate.boot.internal.DefaultCustomEntityDirtinessStrategy.INSTANCE;
				case "getEntityNameResolvers" -> new org.hibernate.EntityNameResolver[0];
				case "getEntityNotFoundDelegate" -> settings.entityNotFoundDelegate();
				case "isCheckNullability" -> true;
				case "setCheckNullability" -> null;
				case "isSecondLevelCacheEnabled" -> settings.secondLevelCacheEnabled();
				case "isQueryCacheEnabled" -> settings.queryCacheEnabled();
				case "getQueryCacheLayout" -> settings.queryCacheLayout();
				case "getTimestampsCacheFactory" -> settings.timestampsCacheFactory();
				case "getCacheRegionPrefix" -> settings.cacheRegionPrefix();
				case "isMinimalPutsEnabled" -> settings.minimalPutsEnabled();
				case "isStructuredCacheEntriesEnabled" -> settings.structuredCacheEntriesEnabled();
				case "isDirectReferenceCacheEntriesEnabled" -> settings.directReferenceCacheEntriesEnabled();
				case "isAutoEvictCollectionCache" -> settings.autoEvictCollectionCache();
				case "getCustomSqlFunctionMap" -> settings.customSqlFunctionMap();
				case "getCustomSqmFunctionRegistry" -> settings.customSqmFunctionRegistry();
				case "getCustomHqlTranslator" -> settings.customHqlTranslator();
				case "getCustomSqmTranslatorFactory" -> settings.customSqmTranslatorFactory();
				case "getCustomSqmMultiTableMutationStrategy" -> settings.customSqmMultiTableMutationStrategy();
				case "getCustomSqmMultiTableInsertStrategy" -> settings.customSqmMultiTableInsertStrategy();
				case "resolveCustomSqmMultiTableMutationStrategy" -> null;
				case "resolveCustomSqmMultiTableInsertStrategy" -> null;
				case "getJpaCompliance" -> settings.jpaCompliance();
				case "getGraphParserMode" -> settings.graphParserMode();
				case "getCriteriaValueHandlingMode" -> settings.criteriaValueHandlingMode();
				case "isCriteriaCopyTreeEnabled" -> settings.criteriaCopyTreeEnabled();
				case "getImmutableEntityUpdateQueryHandlingMode" -> settings.immutableEntityUpdateQueryHandlingMode();
				case "getPreferredSqlTypeCodeForBoolean" -> settings.preferredSqlTypeCodeForBoolean();
				case "getPreferredSqlTypeCodeForDuration" -> settings.preferredSqlTypeCodeForDuration();
				case "getPreferredSqlTypeCodeForArray" -> settings.preferredSqlTypeCodeForArray();
				case "getDefaultTimeZoneStorageStrategy" -> settings.defaultTimeZoneStorageStrategy();
				case "isPassProcedureParameterNames" -> settings.passProcedureParameterNames();
				case "isPreferNativeEnumTypesEnabled" -> ConfigurationHelper.getBoolean(
						MappingSettings.PREFER_NATIVE_ENUM_TYPES, settings.configurationValues(), false );
				case "isPreferJavaTimeJdbcTypesEnabled" -> settings.preferJavaTimeJdbcTypesEnabled();
				case "isTemporalPreservationEnabled" -> settings.temporalPreservationSettings().preservationEnabled();
				case "getPreferredSqlTypeCodeForInstant" -> TemporalMappingSettings.preferredInstantJdbcType(
						settings.configurationValues(), settings.temporalPreservationSettings(),
						settings.serviceRegistry().requireService( JdbcServices.class ).getDialect()
				);
				case "isPreferLocaleLanguageTagEnabled" -> settings.preferLocaleLanguageTagEnabled();
				case "isPreferJdbcDatetimeTypesInNativeQueriesEnabled" ->
						settings.preferJdbcDatetimeTypesInNativeQueriesEnabled();
				case "inClauseParameterPaddingEnabled" -> settings.inClauseParameterPaddingEnabled();
				case "allowImmutableEntityUpdate" -> settings.immutableEntityUpdateQueryHandlingMode()
						!= org.hibernate.query.spi.ImmutableEntityUpdateQueryHandlingMode.EXCEPTION;
				case "isJsonFunctionsEnabled" -> settings.jsonFunctionsEnabled();
				case "isXmlFunctionsEnabled" -> settings.xmlFunctionsEnabled();
				case "isPortableIntegerDivisionEnabled" -> settings.portableIntegerDivisionEnabled();
				case "getNativeJdbcParametersIgnored" -> settings.nativeJdbcParametersIgnored();
				case "isSafeModeEnabled" -> settings.safeModeEnabled();
				case "isNamedQueryStartupCheckingEnabled" -> settings.namedQueryStartupCheckingEnabled();
				case "getQueryStatisticsMaxSize" -> getInt(
						StatisticsSettings.QUERY_STATISTICS_MAX_SIZE,
						settings.configurationValues(),
						Statistics.DEFAULT_QUERY_STATISTICS_MAX_SIZE
				);
				case "isCollectionsInDefaultFetchGroupEnabled" -> settings.collectionsInDefaultFetchGroupEnabled();
				case "areJPACallbacksEnabled" -> settings.jpaCallbacksEnabled();
				case "getDefaultBatchFetchSize" -> settings.defaultBatchFetchSize();
				case "getMaximumFetchDepth" -> settings.maximumFetchDepth();
				case "isSubselectFetchEnabled" -> settings.subselectFetchEnabled();
				case "getJdbcBatchSize" -> settings.jdbcBatchSize();
				case "getJdbcFetchSize" -> null;
				case "isScrollableResultSetsEnabled" -> true;
				case "isGetGeneratedKeysEnabled" -> true;
				case "isOrderUpdatesEnabled" -> false;
				case "isOrderInsertsEnabled" -> false;
				case "isCommentsEnabled" -> settings.commentsEnabled();
				case "doesConnectionProviderDisableAutoCommit" -> settings.connectionProviderDisablesAutoCommit();
				case "getTemporalTableStrategy" -> settings.temporalTableStrategy();
				case "getAuditStrategy" -> settings.auditStrategy();
					case "isMultiTenancyEnabled" -> settings.multiTenancyEnabled();
					case "getCurrentTenantIdentifierResolver" -> settings.currentTenantIdentifierResolver();
					case "getTenantSchemaMapper" -> settings.tenantSchemaMapper();
					case "getTenantCredentialsMapper" -> settings.tenantCredentialsMapper();
					case "getDefaultTenantIdentifierJavaType" -> settings.defaultTenantIdentifierJavaType();
					case "getDefaultCatalog" -> settings.defaultCatalog();
				case "getDefaultSchema" -> settings.defaultSchema();
					default -> {
						if ( method.isDefault() ) {
							yield InvocationHandler.invokeDefault( proxy, method, args );
						}
						throw new UnsupportedOperationException(
								"SessionFactoryOptions method not resolved by the minimal adapter: "
										+ method.getName()
						);
					}
				};
		}

		@Override
		public String toString() {
			return "SessionFactoryOptionsAdapter[" + identity.uuid() + "]";
		}

		private SessionFactoryObserver[] sessionFactoryObservers() {
			final var configuredObservers = settings.sessionFactoryObservers();
			if ( configuredObservers.length == 0 && additionalObservers.length == 0 ) {
				return builtInObservers.clone();
			}
			if ( builtInObservers.length == 0 ) {
				return concat( configuredObservers, additionalObservers );
			}
			return concat( concat( builtInObservers, configuredObservers ), additionalObservers );
		}

		private static SessionFactoryObserver[] concat(
				SessionFactoryObserver[] first,
				SessionFactoryObserver[] second) {
			if ( first.length == 0 ) {
				return second.clone();
			}
			if ( second.length == 0 ) {
				return first.clone();
			}
			final var observers = Arrays.copyOf(
					first,
					first.length + second.length
			);
			System.arraycopy(
					second,
					0,
					observers,
					first.length,
					second.length
			);
			return observers;
		}
	}
}
