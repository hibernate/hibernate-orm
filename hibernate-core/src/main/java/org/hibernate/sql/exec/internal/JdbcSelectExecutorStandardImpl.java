package org.hibernate.sql.exec.internal;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.Nonnull;

import org.hibernate.CacheMode;
import org.hibernate.cache.spi.QueryKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.query.TupleTransformer;
import org.hibernate.query.spi.Limit;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.sql.exec.internal.lock.LockingHelper;
import org.hibernate.sql.exec.internal.lock.DirectLockingCompletion;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcLockingApplication;
import org.hibernate.sql.exec.spi.JdbcSelectExecutor;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.exec.spi.LoadedValuesCollector;
import org.hibernate.sql.results.internal.ResultsHelper;
import org.hibernate.sql.results.internal.RowProcessingStateStandardImpl;
import org.hibernate.sql.results.internal.RowTransformerStandardImpl;
import org.hibernate.sql.results.internal.RowTransformerTupleTransformerAdapter;
import org.hibernate.sql.results.jdbc.internal.AbstractJdbcValues;
import org.hibernate.sql.results.jdbc.internal.CachedJdbcValuesMetadata;
import org.hibernate.sql.results.jdbc.internal.DeferredResultSetAccess;
import org.hibernate.sql.results.jdbc.internal.JdbcSelectSqlFinalizer;
import org.hibernate.sql.results.jdbc.internal.JdbcValuesCacheHit;
import org.hibernate.sql.results.jdbc.internal.JdbcValuesResultSetImpl;
import org.hibernate.sql.results.jdbc.internal.JdbcValuesSourceProcessingStateStandardImpl;
import org.hibernate.sql.results.jdbc.internal.ResultSetAccess;
import org.hibernate.sql.results.jdbc.spi.JdbcValues;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMapping;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMappingProducer;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMetadata;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesSourceProcessingOptions;
import org.hibernate.sql.results.spi.ResultsConsumer;
import org.hibernate.sql.results.spi.RowTransformer;
import org.hibernate.stat.spi.StatisticsImplementor;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.internal.util.NullnessHelper.coalesceSuppliedValues;
import static org.hibernate.internal.util.collections.ArrayHelper.indexOf;
import static org.hibernate.cache.internal.QueryResultsCacheLogging.QUERY_RESULTS_CACHE_LOGGER;
import static org.hibernate.stat.internal.QueryStatisticsLogging.QUERY_STATISTICS_LOGGER;

/**
 * Standard JdbcSelectExecutor implementation used by Hibernate,
 * through {@link JdbcSelectExecutorStandardImpl#INSTANCE}
 *
 * @author Steve Ebersole
 */
public class JdbcSelectExecutorStandardImpl implements JdbcSelectExecutor {
	/**
	 * Singleton access
	 */
	public static final JdbcSelectExecutorStandardImpl INSTANCE = new JdbcSelectExecutorStandardImpl();

	@Override
	public <T, R> T executeQuery(
			JdbcSelect jdbcSelect,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext,
			RowTransformer<R> rowTransformer,
			Class<R> domainResultType,
			StatementCreator statementCreator,
			ResultsConsumer<T, R> resultsConsumer) {
		return executeQuery(
				jdbcSelect,
				jdbcParameterBindings,
				executionContext,
				rowTransformer,
				domainResultType,
				-1,
				statementCreator,
				resultsConsumer
		);
	}

	@Override
	public <T, R> T executeQuery(
			JdbcSelect jdbcSelect,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext,
			RowTransformer<R> rowTransformer,
			Class<R> domainResultType,
			int resultCountEstimate,
			StatementCreator statementCreator,
			ResultsConsumer<T, R> resultsConsumer) {
		final var persistenceContext = executionContext.getSession().getPersistenceContext();
		final boolean defaultReadOnlyOrig = persistenceContext.isDefaultReadOnly();
		final Boolean readOnly = executionContext.getQueryOptions().isReadOnly();
		if ( readOnly != null ) {
			// The read-only/modifiable mode for the query was explicitly set.
			// Temporarily set the default read-only/modifiable setting to the query's setting.
			persistenceContext.setDefaultReadOnly( readOnly );
		}
		try {
			return doExecuteQuery(
					jdbcSelect,
					jdbcParameterBindings,
					executionContext,
					rowTransformer,
					domainResultType,
					resultCountEstimate,
					statementCreator,
					resultsConsumer
			);
		}
		finally {
			if ( readOnly != null ) {
				persistenceContext.setDefaultReadOnly( defaultReadOnlyOrig );
			}
		}
	}

	private <T, R> T doExecuteQuery(
			JdbcSelect jdbcSelect,
			JdbcParameterBindings jdbcParameterBindings,
			ExecutionContext executionContext,
			RowTransformer<R> rowTransformer,
			Class<R> domainResultType,
			int resultCountEstimate,
			StatementCreator statementCreator,
			ResultsConsumer<T, R> resultsConsumer) {

		final var session = executionContext.getSession();
		final var factory = session.getFactory();
		// Only skip-locked requests need a late raw-SQL decision before actions
		// or connection acquisition. Keep all other finalization at its usual point.
		JdbcSelectSqlFinalizer.FinalizedResult finalizedResult = null;
		final var queryOptions = executionContext.getQueryOptions();
		final var lockOptions = queryOptions == null ? null : queryOptions.getLockOptions();
		if ( LockingHelper.isSkipLockedRequest( lockOptions ) ) {
			if ( jdbcSelect.getLockingApplication() == JdbcLockingApplication.FOLLOW_ON ) {
				LockingHelper.validateFollowOnLocking( lockOptions );
			}
			else if ( jdbcSelect.getLockingApplication() == JdbcLockingApplication.RAW_SQL ) {
				finalizedResult = JdbcSelectSqlFinalizer.finalizeSql(
						jdbcSelect, jdbcParameterBindings, executionContext );
			}
		}
		final var logicalConnection = session.getJdbcCoordinator().getLogicalConnection();

		final var connection = logicalConnection.getPhysicalConnection();
		final var statementAccess = new StatementAccessImpl( connection, logicalConnection, factory );
		final var actionExecution = jdbcSelect.createActionExecution();
		LoadedValuesCollector loadedValuesCollector = null;
		DeferredResultSetAccess deferredResultSetAccess = null;
		try {
			actionExecution.performPreActions( statementAccess, connection, executionContext );

			deferredResultSetAccess = finalizedResult == null ? new DeferredResultSetAccess(
					jdbcSelect,
					jdbcParameterBindings,
					executionContext,
					statementCreator,
					resultCountEstimate
			) : new DeferredResultSetAccess(
					jdbcSelect, jdbcParameterBindings, executionContext, statementCreator, resultCountEstimate,
					finalizedResult
			);
			final var jdbcValues = resolveJdbcValuesSource(
					executionContext.getQueryIdentifier( deferredResultSetAccess.getFinalSql() ),
					jdbcSelect,
					resultsConsumer.canResultsBeCached(),
					executionContext,
					deferredResultSetAccess
			);

			if ( rowTransformer == null ) {
				rowTransformer = getRowTransformer( executionContext, jdbcValues );
			}

			final boolean stats;
			long startTime = 0;
			final var statistics = factory.getStatistics();
			if ( executionContext.hasQueryExecutionToBeAddedToStatistics()
					&& jdbcValues instanceof JdbcValuesResultSetImpl ) {
				stats = statistics.isStatisticsEnabled();
				if ( stats ) {
					startTime = System.nanoTime();
				}
			}
			else {
				stats = false;
			}

			/*
			 * Processing options effectively are only used for entity loading.  Here we don't need these values.
			 */
			final JdbcValuesSourceProcessingOptions processingOptions = new JdbcValuesSourceProcessingOptions() {
				@Override
				public Object getEffectiveOptionalObject() {
					return executionContext.getEntityInstance();
				}

				@Override
				public String getEffectiveOptionalEntityName() {
					return null;
				}

				@Override
				public Object getEffectiveOptionalId() {
					return executionContext.getEntityId();
				}

				@Override
				public boolean shouldReturnProxies() {
					return true;
				}
			};

			loadedValuesCollector = jdbcSelect.getLoadedValuesCollectorFactory() == null
					? null
					: jdbcSelect.getLoadedValuesCollectorFactory().build();
			final boolean deferFinalization = DirectLockingCompletion.from( loadedValuesCollector ) != null
					&& resultsConsumer.supportsDeferredResultFinalization();
			final ExecutionContext resultContext = deferFinalization
					? new DeferredResultFinalizationContext( executionContext ) : executionContext;
			final var valuesProcessingState = new JdbcValuesSourceProcessingStateStandardImpl(
					loadedValuesCollector,
					processingOptions,
					resultContext
			);

			final var rowReader = ResultsHelper.createRowReader(
					factory,
					rowTransformer,
					domainResultType,
					jdbcValues
			);

			final var rowProcessingState = new RowProcessingStateStandardImpl( valuesProcessingState, resultContext, rowReader, jdbcValues );

			final T result = resultsConsumer.consume(
					jdbcValues,
					session,
					processingOptions,
					valuesProcessingState,
					rowProcessingState,
					rowReader
			);

			actionExecution.performPostActions( true, statementAccess, connection, executionContext, loadedValuesCollector );
			final T finishedResult = deferFinalization ? resultsConsumer.finishResult( result, executionContext ) : result;

			if ( stats ) {
				logQueryStatistics( jdbcSelect, executionContext, startTime, finishedResult, statistics );
			}

			return finishedResult;
		}
		catch (RuntimeException | Error e) {
			final var completion = DirectLockingCompletion.from( loadedValuesCollector );
			if ( completion != null ) {
				completion.fail();
			}
			try {
				actionExecution.cleanupAfterFailure( e, statementAccess, connection, executionContext, loadedValuesCollector );
			}
			catch (RuntimeException | Error cleanupFailure) {
				if ( cleanupFailure != e ) {
					e.addSuppressed( cleanupFailure );
				}
			}
			// A consumer may have created a cursor that we never handed to the caller.
			// Release only this invocation's JDBC resources, without repeating consumer
			// completion or query-cache finalization. Already released access is a no-op.
			if ( deferredResultSetAccess != null ) {
				try {
					deferredResultSetAccess.release();
				}
				catch (RuntimeException | Error releaseFailure) {
					if ( releaseFailure != e ) {
						e.addSuppressed( releaseFailure );
					}
				}
			}
			throw e;
		}
	}

	private void logQueryStatistics(
			JdbcSelect jdbcSelect,
			ExecutionContext executionContext,
			long startTime,
			Object result,
			StatisticsImplementor statistics) {
		final String query = executionContext.getQueryIdentifier( jdbcSelect.getSqlString() );
		final long endTime = System.nanoTime();
		final long milliseconds =
				TimeUnit.MILLISECONDS.convert( endTime - startTime, TimeUnit.NANOSECONDS );
		final int rows = getResultSize( result );
		QUERY_STATISTICS_LOGGER.queryExecuted( query, milliseconds, (long) rows );
		statistics.queryExecuted( query, rows, milliseconds );
	}

	protected static <R> RowTransformer<R> getRowTransformer(ExecutionContext executionContext, JdbcValues jdbcValues) {
		@SuppressWarnings("unchecked")
		final var tupleTransformer = (TupleTransformer<R>) executionContext.getQueryOptions().getTupleTransformer();
		if ( tupleTransformer == null ) {
			return RowTransformerStandardImpl.instance();
		}
		else {
			final var domainResults = jdbcValues.getValuesMapping().getDomainResults();
			final String[] aliases = new String[domainResults.size()];
			for ( int i = 0; i < domainResults.size(); i++ ) {
				aliases[i] = domainResults.get( i ).getResultVariable();
			}
			return new RowTransformerTupleTransformerAdapter<>( aliases, tupleTransformer );
		}
	}

	protected  <T> int getResultSize(T result) {
		return result instanceof List<?> list ? list.size() : -1;
	}

	protected JdbcValues resolveJdbcValuesSource(
			String queryIdentifier,
			JdbcSelect jdbcSelect,
			boolean canBeCached,
			ExecutionContext executionContext,
			ResultSetAccess resultSetAccess) {
		final var session = executionContext.getSession();
		final var factory = session.getFactory();
		final boolean queryCacheEnabled = factory.getSessionFactoryOptions().isQueryCacheEnabled();

		final CacheMode cacheMode = resolveCacheMode( executionContext );
		final var mappingProducer = jdbcSelect.getJdbcValuesMappingProducer();
		final var queryOptions = executionContext.getQueryOptions();
		final boolean cacheable =
				queryCacheEnabled
					&& canBeCached
					&& queryOptions.isResultCachingEnabled() == Boolean.TRUE;

		final QueryKey queryResultsCacheKey;
		final List<?> cachedResults;
		final String queryCacheRegionName;
		if ( cacheable && cacheMode.isGetEnabled() ) {
			QUERY_RESULTS_CACHE_LOGGER.readingQueryResultsCache( cacheMode.name() );
			final Set<String> querySpaces = jdbcSelect.getAffectedTableNames();
			if ( querySpaces == null || querySpaces.isEmpty() ) {
				QUERY_RESULTS_CACHE_LOGGER.affectedQuerySpacesUnexpectedlyEmpty();
			}
			else {
				QUERY_RESULTS_CACHE_LOGGER.affectedQuerySpaces( querySpaces );
			}

			final var queryCache = factory.getCache()
					.getQueryResultsCache( queryOptions.getResultCacheRegionName() );
			queryCacheRegionName = queryCache.getRegion().getName();

			queryResultsCacheKey = QueryKey.from(
					jdbcSelect,
					resultCacheLimit( queryOptions ),
					executionContext.getQueryParameterBindings(),
					session
			);

			cachedResults = queryCache.get(
					// todo (6.0) : QueryCache#get takes the `queryResultsCacheKey` see tat discussion above
					queryResultsCacheKey,
					// todo (6.0) : `querySpaces` and `session` make perfect sense as args, but its odd passing those into this method just to pass along
					//		atm we do not even collect querySpaces, but we need to
					querySpaces,
					session
			);

			// todo (6.0) : `querySpaces` and `session` are used in QueryCache#get to verify "up-to-dateness" via UpdateTimestampsCache
			//		better imo to move UpdateTimestampsCache handling here and have QueryCache be a simple access to
			//		the underlying query result cache region.
			//
			// todo (6.0) : if we go this route (^^), still beneficial to have an abstraction over different UpdateTimestampsCache-based
			//		invalidation strategies - QueryCacheInvalidationStrategy
		}
		else {
			if ( QUERY_RESULTS_CACHE_LOGGER.isTraceEnabled() ) {
				final String reason;
				if ( !queryCacheEnabled ) {
					reason = "query cache disabled";
				}
				else if ( !canBeCached ) {
					reason = "result consumer does not support caching";
				}
				else if ( !cacheable ) {
					reason = "result caching not enabled for this query";
				}
				else {
					reason = "cache mode disallows reads";
				}
				QUERY_RESULTS_CACHE_LOGGER.skippingQueryResultsCacheRead( reason, cacheMode.name() );
			}
			cachedResults = null;
			queryCacheRegionName = null;
			if ( cacheable && cacheMode.isPutEnabled() ) {
				queryResultsCacheKey = QueryKey.from(
						jdbcSelect,
						resultCacheLimit( queryOptions ),
						executionContext.getQueryParameterBindings(),
						session
				);
			}
			else {
				queryResultsCacheKey = null;
			}
		}

		final var result = resolveJdbcValues(
				queryIdentifier,
				executionContext,
				resultSetAccess,
				resultSetAccess instanceof DeferredResultSetAccess deferredResultSetAccess
						&& deferredResultSetAccess.getLockingApplication() == JdbcLockingApplication.FOLLOW_ON
						&& jdbcSelect.getLoadedValuesCollectorFactory() != null,
				cachedResults,
				queryResultsCacheKey,
				mappingProducer,
				session,
				factory
		);

		if ( queryCacheRegionName != null ) {
			final var statistics = factory.getStatistics();
			if ( statistics.isStatisticsEnabled() ) {
				if ( result instanceof JdbcValuesCacheHit ) {
					statistics.queryCacheHit( queryIdentifier, queryCacheRegionName );
				}
				else {
					statistics.queryCacheMiss( queryIdentifier, queryCacheRegionName );
				}
			}
		}

		return result;
	}

	/**
	 * The limit which belongs to the key of a cached query result. A limit which
	 * is hidden from the SQL translator is still applied by the statement, to the
	 * derived table of a query which fetches collections, and so each page has a
	 * result of its own. A limit which is applied in memory is applied to the
	 * complete list of results, which is cached just once.
	 */
	@Nonnull
	private static Limit resultCacheLimit(@Nonnull QueryOptions queryOptions) {
		final var limit = queryOptions.getLimit();
		return limit.isEmpty() && queryOptions.isLimitInMemoryEnabled() != Boolean.TRUE
				? queryOptions.peekOriginalLimit()
				: limit;
	}

	private static AbstractJdbcValues resolveJdbcValues(
			String queryIdentifier,
			ExecutionContext executionContext,
			ResultSetAccess resultSetAccess,
			boolean usesFollowOnLocking,
			List<?> cachedResults,
			QueryKey queryResultsCacheKey,
			JdbcValuesMappingProducer mappingProducer,
			SharedSessionContractImplementor session,
			SessionFactoryImplementor factory) {
		final var loadQueryInfluencers = session.getLoadQueryInfluencers();
		// Try to use cached results if available
		if ( cachedResults != null ) {
			try {
				final var valuesMetadata =
						!cachedResults.isEmpty()
							&& cachedResults.get( 0 ) instanceof JdbcValuesMetadata jdbcValuesMetadata
								? jdbcValuesMetadata
								: resultSetAccess;
				final var resolvedMapping =
						mappingProducer.resolve( valuesMetadata, loadQueryInfluencers, factory );
				final var cacheHit = new JdbcValuesCacheHit( cachedResults, resolvedMapping );
				if ( cacheHit.isCacheCompatible() ) {
					return cacheHit;
				}
				// Cached data incompatible with the resolved mapping, fall through to re-execute
			}
			catch (CachedJdbcValuesMetadata.CacheMetadataIncompleteException e) {
				// Cached metadata doesn't cover all required columns, fall through to re-execute
			}
		}
		// Execute query (cache miss or insufficient cached data)
		final CachedJdbcValuesMetadata metadataForCache;
		final JdbcValuesMapping jdbcValuesMapping;
		if ( queryResultsCacheKey == null ) {
			jdbcValuesMapping = mappingProducer.resolve( resultSetAccess, loadQueryInfluencers, factory );
			metadataForCache = null;
		}
		else {
			// If we need to put the values into the cache, we need to be able to capture the JdbcValuesMetadata
			final var capturingMetadata = new CapturingJdbcValuesMetadata( resultSetAccess );
			jdbcValuesMapping = mappingProducer.resolve( capturingMetadata, loadQueryInfluencers, factory );
			metadataForCache = capturingMetadata.resolveMetadataForCache( jdbcValuesMapping );
		}
		return new JdbcValuesResultSetImpl(
				resultSetAccess,
				queryResultsCacheKey,
				queryIdentifier,
				executionContext.getQueryOptions(),
				usesFollowOnLocking,
				jdbcValuesMapping,
				metadataForCache,
				executionContext
		);
	}

	private static CacheMode resolveCacheMode(ExecutionContext executionContext) {
		if ( executionContext.getSession().isRootTenant() ) {
			return CacheMode.IGNORE;
		}
		final var queryOptions = executionContext.getQueryOptions();
		return coalesceSuppliedValues(
				() -> queryOptions == null ? null : queryOptions.getCacheMode(),
				executionContext.getSession()::getCacheMode,
				() -> CacheMode.NORMAL
		);
	}

	static class CapturingJdbcValuesMetadata implements JdbcValuesMetadata {
		private final ResultSetAccess resultSetAccess;
		private String[] columnNames;
		private BasicType<?>[] types;

		public CapturingJdbcValuesMetadata(ResultSetAccess resultSetAccess) {
			this.resultSetAccess = resultSetAccess;
		}

		private void initializeArrays() {
			final int columnCount = resultSetAccess.getColumnCount();
			columnNames = new String[columnCount];
			types = new BasicType[columnCount];
		}

		@Override
		public int getColumnCount() {
			if ( columnNames == null ) {
				initializeArrays();
			}
			return columnNames.length;
		}

		@Override
		public int resolveColumnPosition(String columnName) {
			if ( columnNames == null ) {
				initializeArrays();
			}
			int position;
			if ( columnNames == null ) {
				position = resultSetAccess.resolveColumnPosition( columnName );
				columnNames[position - 1] = columnName;
			}
			else if ( ( position = indexOf( columnNames, columnName ) + 1 ) == 0 ) {
				position = resultSetAccess.resolveColumnPosition( columnName );
				columnNames[position - 1] = columnName;
			}
			return position;
		}

		@Override
		public String resolveColumnName(int position) {
			if ( columnNames == null ) {
				initializeArrays();
			}
			String name;
			if ( columnNames == null ) {
				name = resultSetAccess.resolveColumnName( position );
				columnNames[position - 1] = name;
			}
			else if ( ( name = columnNames[position - 1] ) == null ) {
				name = resultSetAccess.resolveColumnName( position );
				columnNames[position - 1] = name;
			}
			return name;
		}

		@Override
		public <J> BasicType<J> resolveType(
				int position,
				JavaType<J> explicitJavaType,
				TypeConfiguration typeConfiguration) {
			if ( columnNames == null ) {
				initializeArrays();
			}
			final var basicType =
					resultSetAccess.resolveType( position, explicitJavaType, typeConfiguration );
			types[position - 1] = basicType;
			return basicType;
		}

		public CachedJdbcValuesMetadata resolveMetadataForCache(JdbcValuesMapping jdbcValuesMapping) {
			if ( columnNames == null ) {
				return null;
			}
			// Fill in types from the mapping's SqlSelections for positions that
			// were not captured during mapping resolution (e.g. entity results)
			for ( var selection : jdbcValuesMapping.getSqlSelections() ) {
				final int pos = selection.getValuesArrayPosition();
				if ( types[pos] == null && selection.getExpressionType() != null ) {
					types[pos] = (BasicType<?>) selection.getExpressionType().getSingleJdbcMapping();
				}
			}
			return new CachedJdbcValuesMetadata(
					columnNames,
					types,
					jdbcValuesMapping.getValueIndexesToCacheIndexes()
			);
		}
	}

}
