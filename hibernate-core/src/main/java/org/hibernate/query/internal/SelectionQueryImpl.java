package org.hibernate.query.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Parameter;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.QueryFlushMode;
import jakarta.persistence.TemporalType;
import jakarta.persistence.Timeout;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.metamodel.Type;
import jakarta.persistence.sql.ResultSetMapping;
import org.hibernate.CacheMode;
import org.hibernate.HibernateException;
import org.hibernate.LockMode;
import org.hibernate.Locking;
import org.hibernate.ScrollMode;
import org.hibernate.ScrollableResults;
import org.hibernate.UnknownProfileException;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.graph.spi.RootGraphImplementor;
import org.hibernate.internal.StatelessLocking;
import org.hibernate.internal.scrollable.EmptyScrollableResults;
import org.hibernate.internal.scrollable.ListScrollableResults;
import org.hibernate.internal.util.OptionsHelper;
import org.hibernate.internal.util.collections.IdentitySet;
import org.hibernate.metamodel.model.domain.PluralPersistentAttribute;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.query.IllegalMutationQueryException;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.KeyedPage;
import org.hibernate.query.KeyedResultList;
import org.hibernate.query.Order;
import org.hibernate.query.Page;
import org.hibernate.query.QueryParameter;
import org.hibernate.query.ResultListTransformer;
import org.hibernate.query.TupleTransformer;
import org.hibernate.query.criteria.JpaExpression;
import org.hibernate.query.hql.internal.QuerySplitter;
import org.hibernate.query.named.spi.NamedSqmQueryMemento;
import org.hibernate.query.named.internal.CriteriaSelectionMementoImpl;
import org.hibernate.query.named.internal.HqlSelectionMementoImpl;
import org.hibernate.query.named.internal.SqmSelectionMemento;
import org.hibernate.query.spi.DelegatingQueryOptions;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.HqlInterpretation;
import org.hibernate.query.spi.Limit;
import org.hibernate.query.spi.MutableQueryOptions;
import org.hibernate.query.spi.MutationQueryImplementor;
import org.hibernate.query.spi.ParameterMetadataImplementor;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.spi.SelectQueryPlan;
import org.hibernate.query.spi.SelectionQueryImplementor;
import org.hibernate.query.sqm.spi.SqmQuerySource;
import org.hibernate.query.sqm.internal.AppliedFetchProfiles;
import org.hibernate.query.sqm.internal.AggregatedSelectQueryPlanImpl;
import org.hibernate.query.sqm.internal.ConcreteSqmSelectQueryPlan;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.spi.InterpretationsKeySource;
import org.hibernate.query.sqm.spi.SqmStatementAccess;
import org.hibernate.query.sqm.tree.spi.AbstractSqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.domain.SqmPolymorphicRootDescriptor;
import org.hibernate.query.sqm.sql.spi.BaseSqmToSqlAstConverter;
import org.hibernate.query.sqm.sql.internal.SybaseCollectionFetchStrategy;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.sql.results.internal.TupleMetadata;
import org.hibernate.sql.results.spi.SingleResultConsumer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static java.lang.Boolean.TRUE;
import static org.hibernate.Timeouts.WAIT_FOREVER_MILLI;
import static org.hibernate.cfg.QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.OFFSET;
import static org.hibernate.query.KeyedPage.KeyInterpretation.KEY_OF_FIRST_ON_NEXT_PAGE;
import static org.hibernate.query.internal.QueryLogging.QUERY_MESSAGE_LOGGER;
import static org.hibernate.query.common.FetchClauseType.PERCENT_ONLY;
import static org.hibernate.query.common.FetchClauseType.PERCENT_WITH_TIES;
import static org.hibernate.query.internal.KeyBasedPagination.paginate;
import static org.hibernate.query.internal.KeyedResult.collectKeys;
import static org.hibernate.query.internal.KeyedResult.collectResults;
import static org.hibernate.query.internal.QueryHelper.buildTupleMetadata;
import static org.hibernate.query.internal.QueryHelper.determineResultType;
import static org.hibernate.query.internal.SqlOmittingQueryOptions.omitSqlQueryOptions;
import static org.hibernate.query.sqm.internal.AppliedGraphs.containsCollectionFetches;
import static org.hibernate.query.sqm.internal.AppliedGraphs.fetchesCollection;
import static org.hibernate.query.sqm.internal.SqmInterpretationsKey.createInterpretationsKey;
import static org.hibernate.query.sqm.internal.SqmUtil.validateCriteriaQuery;
import static org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer.canNumberQueryRows;
import static org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer.isBag;
import static org.hibernate.query.sqm.tree.spi.SqmCopyContext.noParamCopyContext;
import static org.hibernate.query.sqm.tree.spi.SqmCopyContext.simpleContext;

/// Implementation of `SelectionQuery` based on a [SqmSelectStatement] SQM AST.
///
/// @author Steve Ebersole
public class SelectionQueryImpl<R>
		extends AbstractSqmQuery<R>
		implements SelectionQueryImplementor<R>, SqmStatementAccess<R>, InterpretationsKeySource {
	private final String hql;
	private final Object queryStringCacheKey;
	private final SqmSelectStatement<R> sqm;
	private final Class<R> providedResultType;
	private final Class<R> actualResultType;
	private final TupleMetadata tupleMetadata;

	private final ParameterMetadataImplementor parameterMetadata;
	private final DomainParameterXref domainParameterXref;
	private final QueryParameterBindings parameterBindings;


	/// Constructor used for HQL queries.
	///
	/// @param hql The query string.
	/// @param hqlInterpretation The interpretation of the query string.
	/// @param providedResultType Explicitly specified result type.
	/// @param providedResultGraph Explicitly specified result graph.
	/// @param session The session from which this query originates.
	///
	/// @see jakarta.persistence.EntityHandler#createQuery(String)
	/// @see jakarta.persistence.EntityHandler#createQuery(String,Class)
	/// @see jakarta.persistence.EntityHandler#createQuery(String,EntityGraph)
	public SelectionQueryImpl(
			String hql,
			HqlInterpretation<R> hqlInterpretation,
			Class<R> providedResultType,
			RootGraphImplementor<R> providedResultGraph,
			SharedSessionContractImplementor session) {
		super( session );

		this.hql = hql;
		this.queryStringCacheKey = hql;

		this.parameterMetadata = hqlInterpretation.getParameterMetadata();
		this.domainParameterXref = hqlInterpretation.getDomainParameterXref();
		this.parameterBindings = parameterMetadata.createBindings( session.getFactory() );

		this.sqm = SqmUtil.asSelectStatement( hqlInterpretation.getSqmStatement(), hql );

		// todo (jpa4) : unless this is a dynamic model...
		//  	in which case these type checks will be fubar
		if ( providedResultType == null ) {
			if ( providedResultGraph != null ) {
				providedResultType = providedResultGraph.getGraphedType().getJavaType();
			}
		}
		this.providedResultType = providedResultType;
		this.actualResultType = determineResultType( sqm, providedResultType );
		this.tupleMetadata = buildTupleMetadata( sqm, providedResultType, getQueryOptions().getTupleTransformer() );
		if ( providedResultGraph != null ) {
			setEntityGraph( providedResultGraph, GraphSemantic.LOAD );
		}
		hqlInterpretation.validateResultType( actualResultType );

		setComment( hql );
	}


	/// Creates a [org.hibernate.query.SelectionQuery] from a named HQL memento.
	/// @see HqlSelectionMementoImpl#toSelectionQuery
	public SelectionQueryImpl(
			HqlSelectionMementoImpl<?> memento,
			HqlInterpretation<R> interpretation,
			Class<R> expectedResultType,
			SharedSessionContractImplementor session) {
		this( memento.getHqlString(),
				interpretation,
				expectedResultType,
				null,
				session );
		applyMementoOptions( memento );
	}

	/// Creates a [org.hibernate.query.SelectionQuery] from a named criteria query memento.
	/// @see CriteriaSelectionMementoImpl#toSelectionQuery
	public SelectionQueryImpl(
			NamedSqmQueryMemento<?> memento,
			SqmSelectStatement<R> statement,
			Class<R> resultType,
			SharedSessionContractImplementor session) {
		this( statement, resultType, session );
		applyMementoOptions( memento );
	}

	/// Form used for criteria queries
	public SelectionQueryImpl(
			SqmSelectStatement<R> criteria,
			Class<R> expectedResultType,
			SharedSessionContractImplementor producer) {
		this( criteria, producer.isCriteriaCopyTreeEnabled(), expectedResultType, producer );
	}

	/**
	 * Used for specifications.
	 */
	public SelectionQueryImpl(
			SqmSelectStatement<R> incomingSqm,
			boolean copyAst,
			Class<R> providedResultType,
			SharedSessionContractImplementor session) {
		super( session );

		hql = CRITERIA_HQL_STRING;
		sqm = copyAst ? incomingSqm.copy( simpleContext() ) : incomingSqm;
		queryStringCacheKey = sqm;
		// Cache immutable query plans by default
		setQueryPlanCacheable( !copyAst || session.isCriteriaPlanCacheEnabled() );

		domainParameterXref = DomainParameterXref.from( sqm );
		parameterMetadata = domainParameterXref.hasParameters()
				? new ParameterMetadataImpl( domainParameterXref.getQueryParameters() )
				: ParameterMetadataImpl.EMPTY;
		parameterBindings = parameterMetadata.createBindings( session.getFactory() );

		// Parameters might be created through HibernateCriteriaBuilder.value, which we need to bind here
		bindValueBindCriteriaParameters( domainParameterXref, parameterBindings );

		validateQuery( providedResultType, sqm, hql );

		this.providedResultType = providedResultType;
		actualResultType = providedResultType;
		tupleMetadata = buildTupleMetadata( incomingSqm, providedResultType, getQueryOptions().getTupleTransformer() );
	}

	/// Used for [KeyedResult] handling.
	// Used by Hibernate Reactive
	public <E> SelectionQueryImpl(@SuppressWarnings("rawtypes") SelectionQueryImpl original, KeyedPage<E> keyedPage) {
		super( original );

		final var page = keyedPage.getPage();
		final var key = keyedPage.getKey();
		final var keyDefinition = keyedPage.getKeyDefinition();
		final var appliedKeyDefinition =
				keyedPage.getKeyInterpretation() == KEY_OF_FIRST_ON_NEXT_PAGE
						? Order.reverse( keyDefinition )
						: keyDefinition;

		//noinspection unchecked
		sqm = (SqmSelectStatement<R>) paginate(
				appliedKeyDefinition,
				key,
				// Change the query source to CRITERIA, because we will change the query and introduce parameters
				(SqmSelectStatement<KeyedResult<E>>)
						original.getSqmStatement()
								.copy( noParamCopyContext( SqmQuerySource.CRITERIA ) ),
				original.getSqmStatement().nodeBuilder()
		);
		queryStringCacheKey = sqm;
		if ( getSession().isCriteriaPlanCacheEnabled() ) {
			setQueryPlanCacheable( true );
		}
		hql = CRITERIA_HQL_STRING;

		domainParameterXref = DomainParameterXref.from( sqm );
		parameterMetadata =
				domainParameterXref.hasParameters()
						? new ParameterMetadataImpl( domainParameterXref.getQueryParameters() )
						: ParameterMetadataImpl.EMPTY;

		// Just use the original parameter bindings since this object is never going to be mutated
		parameterBindings = parameterMetadata.createBindings( original.getSession().getSessionFactory() );
		original.getQueryParameterBindings().visitBindings( this::setBindValues );

		// Parameters might be created through HibernateCriteriaBuilder.value, which we need to bind here
		bindValueBindCriteriaParameters( domainParameterXref, parameterBindings );

		//noinspection unchecked
		providedResultType = (Class<R>) KeyedResult.class;
		actualResultType = QueryHelper.determineResultType( sqm, providedResultType );
		tupleMetadata = null;

		setMaxResults( page.getMaxResults() + 1 );
		if ( key == null ) {
			setFirstResult( page.getFirstResult() );
		}
	}

	/// Used by JPA 4 fluent narrowing operations.
	@SuppressWarnings("unchecked")
	private <X> SelectionQueryImpl(
			SelectionQueryImpl<?> original,
			Class<X> providedResultType,
			RootGraphImplementor<?> providedResultGraph,
			GraphSemantic graphSemantic) {
		super( original );

		hql = original.hql;
		queryStringCacheKey = original.queryStringCacheKey;
		sqm = (SqmSelectStatement<R>) original.sqm;
		parameterMetadata = original.parameterMetadata;
		domainParameterXref = original.domainParameterXref.copy();
		parameterBindings = parameterMetadata.createBindings( session.getFactory() );
		original.getQueryParameterBindings().visitBindings( this::setBindValues );

		validateQuery( (Class<R>) providedResultType, sqm, hql );

		this.providedResultType = (Class<R>) providedResultType;
		actualResultType = determineResultType( sqm, providedResultType );
		tupleMetadata = buildTupleMetadata( sqm, providedResultType, getQueryOptions().getTupleTransformer() );
		if ( providedResultGraph != null ) {
			queryOptions.applyGraph( providedResultGraph, graphSemantic );
		}
	}

	@Override
	@Nullable
	public String getQueryString() {
		return hql;
	}

	@Override
	public SqmSelectStatement<R> getSqmStatement() {
		return sqm;
	}

	@Override
	public DomainParameterXref getDomainParameterXref() {
		return domainParameterXref;
	}

	@Override
	@Nullable
	public Class<R> getResultType() {
		return actualResultType;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Casts

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> asSelectionQuery() {
		return this;
	}

	@Override
	@Nonnull
	public <X> SelectionQueryImplementor<X> asSelectionQuery(@Nonnull Class<X> type) {
		return new SelectionQueryImpl<>( this, type, null, null );
	}

	@Override
	@Nonnull
	public <X> SelectionQueryImplementor<X> asSelectionQuery(@Nonnull EntityGraph<X> entityGraph) {
		return asSelectionQuery( entityGraph, GraphSemantic.LOAD );
	}

	@Override
	@Nonnull
	public <X> SelectionQueryImplementor<X> asSelectionQuery(@Nonnull EntityGraph<X> entityGraph, @Nonnull GraphSemantic graphSemantic) {
		return new SelectionQueryImpl<>(
				this,
				entityGraph.getGraphedType().getJavaType(),
				(RootGraphImplementor<X>) entityGraph,
				graphSemantic
		);
	}

	@Override
	@Nonnull
	public <S> SelectionQueryImplementor<S> withResultSetMapping(@Nonnull ResultSetMapping<S> mapping) {
		throw new IllegalStateException( "Result set mappings can only be used with native SQL queries" );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Options

	@Override
	public boolean isReadOnly() {
		return queryOptions.isReadOnly() == null
				? session.isDefaultReadOnly()
				: queryOptions.isReadOnly();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setReadOnly(boolean readOnly) {
		queryOptions.setReadOnly( readOnly );
		return this;
	}

	@Override
	@Nullable
	public Integer getFetchSize() {
		return getQueryOptions().getFetchSize();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setFetchSize(int fetchSize) {
		queryOptions.setFetchSize( fetchSize );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setFirstResult(int startPosition) {
		session.checkOpen();
		if ( startPosition < 0 ) {
			throw new IllegalArgumentException( "First result cannot be negative" );
		}
		queryOptions.getLimit().setFirstRow( startPosition );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setMaxResults(int maxResults) {
		if ( maxResults < 0 ) {
			throw new IllegalArgumentException( "Max results cannot be negative" );
		}
		session.checkOpen();
		queryOptions.getLimit().setMaxRows( maxResults );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setPage(@Nonnull Page page) {
		setMaxResults( page.getMaxResults() );
		setFirstResult( page.getFirstResult() );
		return this;
	}

	@Override
	@Nullable
	public LockModeType getLockMode() {
		session.checkOpen( false );
		//noinspection removal
		return queryOptions.getLockOptions().getLockMode().toJpaLockMode();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setLockMode(@Nonnull LockModeType lockMode) {
		session.checkOpen( false );
		//noinspection removal
		queryOptions.getLockOptions().setLockMode( LockMode.fromJpaLockMode( lockMode ) );
		return this;
	}

	@Override
	@Nonnull
	public LockMode getHibernateLockMode() {
		//noinspection removal
		return queryOptions.getLockOptions().getLockMode();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setHibernateLockMode(@Nonnull LockMode lockMode) {
		//noinspection removal
		queryOptions.getLockOptions().setLockMode( lockMode );
		return this;
	}

	@Override
	@Nullable
	public Timeout getLockTimeout() {
		//noinspection removal
		return queryOptions.getLockOptions().getTimeout();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setLockTimeout(@Nullable Timeout lockTimeout) {
		//noinspection removal
		queryOptions.getLockOptions().setTimeOut( lockTimeout == null ? WAIT_FOREVER_MILLI : lockTimeout.milliseconds() );
		return this;
	}

	@Override
	@Nullable
	public PessimisticLockScope getLockScope() {
		//noinspection removal
		return queryOptions.getLockOptions().getLockScope();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setLockScope(@Nonnull PessimisticLockScope lockScope) {
		//noinspection removal
		queryOptions.getLockOptions().setLockScope( lockScope );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setFollowOnStrategy(@Nonnull Locking.FollowOn followOnStrategy) {
		//noinspection removal
		queryOptions.getLockOptions().setFollowOnStrategy( followOnStrategy );
		return this;
	}

	@Override
	public boolean isCacheable() {
		return queryOptions.isResultCachingEnabled() == TRUE;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setCacheable(boolean cacheable) {
		queryOptions.setResultCachingEnabled( cacheable );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setCacheMode(@Nullable CacheMode cacheMode) {
		queryOptions.setCacheMode( cacheMode );
		return this;
	}

	@Override
	@Nonnull
	public CacheRetrieveMode getCacheRetrieveMode() {
		final var mode = queryOptions.getCacheRetrieveMode();
		return mode != null ? mode : getCacheMode().getJpaRetrieveMode();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setCacheRetrieveMode(@Nonnull CacheRetrieveMode cacheRetrieveMode) {
		super.setCacheRetrieveMode( cacheRetrieveMode );
		return this;
	}

	@Override
	@Nonnull
	public CacheStoreMode getCacheStoreMode() {
		final var mode = queryOptions.getCacheStoreMode();
		return mode != null ? mode : getCacheMode().getJpaStoreMode();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setCacheStoreMode(@Nonnull CacheStoreMode cacheStoreMode) {
		super.setCacheStoreMode( cacheStoreMode );
		return this;
	}

	@Override
	@Nullable
	public String getCacheRegion() {
		return queryOptions.getResultCacheRegionName();
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setCacheRegion(@Nullable String cacheRegion) {
		queryOptions.setResultCacheRegionName( cacheRegion );
		return this;
	}

	@Override
	public boolean isQueryPlanCacheable() {
		return CRITERIA_HQL_STRING.equals( hql )
				// For criteria queries, query plan caching requires an explicit opt-in
				? getQueryOptions().getQueryPlanCachingEnabled() == Boolean.TRUE
				: getQueryOptions().getQueryPlanCachingEnabled() != Boolean.FALSE;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setQueryPlanCacheable(boolean queryPlanCacheable) {
		queryOptions.setQueryPlanCachingEnabled( queryPlanCacheable );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setHint(@Nonnull String hintName, @Nullable Object value) {
		super.setHint( hintName, value );
		return this;
	}

	@Override @Deprecated
	@Nonnull
	public SelectionQueryImplementor<R> setEntityGraph(@Nonnull EntityGraph<? super R> entityGraph) {
		setEntityGraph( entityGraph, GraphSemantic.LOAD );
		return this;
	}

	@Override @Deprecated
	@SuppressWarnings("removal")
	@Nonnull
	public SelectionQueryImplementor<R> setEntityGraph(@Nonnull EntityGraph<? super R> graph, @Nonnull GraphSemantic semantic) {
		queryOptions.applyGraph( (RootGraphImplementor<?>) graph, semantic );
		return this;
	}

	@Override
	@Nonnull
	public <T> SelectionQueryImplementor<T> setTupleTransformer(@Nonnull TupleTransformer<T> transformer) {
		// todo (jpa4) : not the best option.
		queryOptions.setTupleTransformer( transformer );
		//noinspection unchecked
		return (SelectionQueryImplementor<T>) this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setResultListTransformer(@Nonnull ResultListTransformer<R> transformer) {
		queryOptions.setResultListTransformer( transformer );
		return this;
	}

	@Override
	@SuppressWarnings("removal")
	@Nonnull
	public SelectionQueryImplementor<R> enableFetchProfile(@Nonnull String profileName) {
		if ( getSessionFactory().containsFetchProfileDefinition( profileName ) ) {
			getQueryOptions().enableFetchProfile( profileName );
			return this;
		}
		else {
			throw new UnknownProfileException( profileName );
		}
	}

	@Override
	@SuppressWarnings("removal")
	@Nonnull
	public SelectionQueryImplementor<R> disableFetchProfile(@Nonnull String profileName) {
		getQueryOptions().disableFetchProfile( profileName );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setComment(@Nullable String comment) {
		super.setComment( comment );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> addOption(@Nonnull TypedQuery.Option option) {
		OptionsHelper.applyOption( this, option );
		return this;
	}

	@Override
	@Nonnull
	public Set<TypedQuery.Option> getOptions() {
		return OptionsHelper.getTypedQueryOptions( getQueryOptions() );
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setQueryFlushMode(@Nonnull QueryFlushMode queryFlushMode) {
		super.setQueryFlushMode( queryFlushMode );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setTimeout(int timeout) {
		super.setTimeout( timeout );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setTimeout(@Nullable Integer timeout) {
		super.setTimeout( timeout );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setTimeout(@Nullable Timeout timeout) {
		super.setTimeout( timeout );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setFlushMode(@Nullable FlushModeType flushMode) {
		super.setFlushMode( flushMode );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> addQueryHint(@Nonnull String hint) {
		super.addQueryHint( hint );
		return this;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Parameter handling
	@Override
	@Nonnull
	public ParameterMetadataImplementor getParameterMetadata() {
		return parameterMetadata;
	}

	@Override
	@Nonnull
	public QueryParameterBindings getQueryParameterBindings() {
		return parameterBindings;
	}

	@Override
	@Nonnull
	public QueryParameterBindings getParameterBindings() {
		return parameterBindings;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Object value) {
		super.setParameter( name, value );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(@Nonnull String name, @Nullable P value, @Nonnull Class<P> javaType) {
		super.setParameter( name, value, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(@Nonnull String name, @Nullable P value, @Nonnull Type<P> type) {
		super.setParameter( name, value, type );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(int position, @Nullable Object value) {
		super.setParameter( position, value );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setParameters(@Nonnull Object... arguments) {
		super.setParameters( arguments );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(int position, @Nullable P value, @Nonnull Class<P> javaType) {
		super.setParameter( position, value, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(int position, @Nullable P value, @Nonnull Type<P> type) {
		super.setParameter( position, value, type );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(@Nonnull QueryParameter<P> parameter, @Nullable P value) {
		super.setParameter( parameter, value );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(@Nonnull QueryParameter<P> parameter, @Nullable P value, @Nonnull Class<P> javaType) {
		super.setParameter( parameter, value, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(@Nonnull QueryParameter<P> parameter, @Nullable P value, @Nonnull Type<P> type) {
		super.setParameter( parameter, value, type );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameter(@Nonnull Parameter<P> parameter, @Nullable P value) {
		super.setParameter( parameter, value );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setProperties(@Nonnull @SuppressWarnings("rawtypes") Map map) {
		super.setProperties( map );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setProperties(@Nonnull Object bean) {
		super.setProperties( bean );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setConvertedParameter(
			@Nonnull String name, @Nullable P value,
			@Nonnull Class<? extends AttributeConverter<P, ?>> converterClass) {
		super.setConvertedParameter( name, value, converterClass );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setConvertedParameter(
			int position, @Nullable P value,
			@Nonnull Class<? extends AttributeConverter<P, ?>> converterClass) {
		super.setConvertedParameter( position, value, converterClass );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull @SuppressWarnings("rawtypes") Collection values) {
		super.setParameterList( name, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull Collection<? extends P> values, @Nonnull Class<P> javaType) {
		super.setParameterList( name, values, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull Collection<? extends P> values, @Nonnull Type<P> type) {
		super.setParameterList( name, values, type );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull Object[] values) {
		super.setParameterList( name, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull P[] values, @Nonnull Class<P> javaType) {
		super.setParameterList( name, values, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull String name, @Nonnull P[] values, @Nonnull Type<P> type) {
		super.setParameterList( name, values, type );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setParameterList(int position, @Nonnull @SuppressWarnings("rawtypes") Collection values) {
		super.setParameterList( position, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(int position, @Nonnull Collection<? extends P> values, @Nonnull Class<P> javaType) {
		super.setParameterList( position, values, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(int position, @Nonnull Collection<? extends P> values, @Nonnull Type<P> type) {
		super.setParameterList( position, values, type );
		return this;
	}

	@Override
	@Nonnull
	public SelectionQueryImplementor<R> setParameterList(int position, @Nonnull Object[] values) {
		super.setParameterList( position, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(int position, @Nonnull P[] values, @Nonnull Class<P> javaType) {
		super.setParameterList( position, values, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(int position, @Nonnull P[] values, @Nonnull Type<P> type) {
		super.setParameterList( position, values, type );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull Collection<? extends P> values) {
		super.setParameterList( parameter, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull Collection<? extends P> values, @Nonnull Class<P> javaType) {
		super.setParameterList( parameter, values, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull Collection<? extends P> values, @Nonnull Type<P> type) {
		super.setParameterList( parameter, values, type );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull P[] values) {
		super.setParameterList( parameter, values );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull P[] values, @Nonnull Class<P> javaType) {
		super.setParameterList( parameter, values, javaType );
		return this;
	}

	@Override
	@Nonnull
	public <P> SelectionQueryImplementor<R> setParameterList(@Nonnull QueryParameter<P> parameter, @Nonnull P[] values, @Nonnull Type<P> type) {
		super.setParameterList( parameter, values, type );
		return this;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Execution
	@Override
	@Nonnull
	public List<R> getResultList() {
		return executeQuery( this::doList );
	}

	private List<R> doList() {
		final var statement = getSqmStatement();
		final var queryOptions = getQueryOptions();
		if ( queryOptions.getEffectiveLimit().getMaxRowsJpa() == 0 ) {
			return List.of();
		}
		final boolean hasLimit = hasLimit( statement, queryOptions );
		final boolean containsCollectionFetches =
				statement.containsCollectionFetches()
						|| containsCollectionFetches( queryOptions )
						|| hasLimit && hasCollectionFetchesViaFetchProfiles();
		final boolean limitInMemory = shouldApplyLimitInMemory( statement, queryOptions );
		final boolean needsDistinct = needsDistinct( containsCollectionFetches, hasLimit, statement );
		final boolean paginationInSql =
				hasLimit && containsCollectionFetches && !limitInMemory && isCollectionFetchPaginationInSql();
		final boolean applyLimitInMemory =
				limitInMemory
					|| hasLimit && containsCollectionFetches && !paginationInSql;
		final var list =
				resolveQueryPlan()
						.performList( listExecutionContext(
								hasLimit,
								containsCollectionFetches,
								limitInMemory,
								paginationInSql
						) );
		return needsDistinct
				? handleDistinct( applyLimitInMemory, statement, list )
				: applyLimitInMemory ? this.handleDistinct( true, statement, list ) : list;
	}

	@Override
	@Nonnull
	public ScrollableResults<R> scroll(@Nonnull ScrollMode scrollMode) {
		return executeQuery( scrollMode, this::doScroll );
	}

	private ScrollableResults<R> doScroll(ScrollMode scrollMode) {
		final var statement = getSqmStatement();
		final var queryOptions = getQueryOptions();
		if ( queryOptions.getEffectiveLimit().getMaxRowsJpa() == 0 ) {
			// The limit is hidden from the query plan when the query fetches
			// collections, so a limit of zero results must be recognized here
			return EmptyScrollableResults.instance();
		}
		final boolean hasLimit = hasLimit( statement, queryOptions );
		final boolean containsCollectionFetches =
				statement.containsCollectionFetches()
						|| containsCollectionFetches( queryOptions )
						|| hasLimit && hasCollectionFetchesViaFetchProfiles();
		final var results = resolveQueryPlan().performScroll(
				scrollMode,
				scrollExecutionContext( statement, hasLimit, containsCollectionFetches )
		);
		// Use list execution so pagination, transformations, and duplicate handling
		// are identical to getResultList(), including for tuple and set queries.
		if ( results != null ) {
			return results;
		}
		boolean success = false;
		try {
			final var list = doList();
			success = true;
			return new ListScrollableResults<>( list );
		}
		finally {
			getSession().afterOperation( success );
		}
	}

	@Override
	public long getResultCount() {
		final var context = new DelegatingDomainQueryExecutionContext(this) {
			@Override
			public QueryOptions getQueryOptions() {
				return QueryOptions.NONE;
			}

			@Override
			@Nullable
			public Class<?> getResultType() {
				// The result type of this query is not that of its count query
				return null;
			}
		};
		final var queryPlan = buildConcreteQueryPlan(
				getSqmStatement().createCountQuery(),
				Long.class,
				null,
				queryOptions
		);
		return queryPlan.executeQuery( context, SingleResultConsumer.instance() );
	}

	@Override
	@Nonnull
	public KeyedResultList<R> getKeyedResultList(@Nonnull KeyedPage<R> keyedPage) {
		if ( keyedPage == null ) {
			throw new IllegalArgumentException( "KeyedPage was null" );
		}
		final var results =
				new SelectionQueryImpl<KeyedResult<R>>( this, keyedPage )
						.getResultList();
		final int pageSize = keyedPage.getPage().getSize();
		return new KeyedResultList<>(
				collectResults( results, pageSize, keyedPage.getKeyInterpretation() ),
				collectKeys( results, pageSize ),
				keyedPage,
				nextPage( keyedPage, results ),
				previousPage( keyedPage, results )
		);
	}

	// Used by Hibernate Reactive
	public static <R> KeyedPage<R> nextPage(KeyedPage<R> keyedPage, List<KeyedResult<R>> results) {
		if ( keyedPage.getKeyInterpretation() == KEY_OF_FIRST_ON_NEXT_PAGE ) {
			// the results come in reverse order
			return !results.isEmpty()
					? keyedPage.nextPage( results.get(0).getKey() )
					: null;
		}
		else {
			final int pageSize = keyedPage.getPage().getSize();
			return results.size() == pageSize + 1
					? keyedPage.nextPage( results.get(pageSize - 1).getKey() )
					: null;
		}
	}

	// Used by Hibernate Reactive
	public static <R> KeyedPage<R> previousPage(KeyedPage<R> keyedPage, List<KeyedResult<R>> results) {
		if ( keyedPage.getKeyInterpretation() == KEY_OF_FIRST_ON_NEXT_PAGE ) {
			// the results come in reverse order
			final int pageSize = keyedPage.getPage().getSize();
			return results.size() == pageSize + 1
					? keyedPage.previousPage( results.get(pageSize - 1).getKey() )
					: null;
		}
		else {
			return !results.isEmpty()
					? keyedPage.previousPage( results.get(0).getKey() )
					: null;
		}
	}

	@Override @Deprecated
	@SuppressWarnings({"deprecation", "removal"})
	public int executeUpdate() {
		final var message = "Attempting to get a execute-update a selection query";
		throw new IllegalStateException( message, new IllegalMutationQueryException( message, hql ) );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// CacheabilityInfluencers

	@Override
	public Object getQueryStringCacheKey() {
		return queryStringCacheKey;
	}

	@Override
	public @Nullable int[] unnamedParameterIndices() {
		return QueryHelper.unnamedParameterIndices( domainParameterXref );
	}

	@Override
	@Nonnull
	public LoadQueryInfluencers getLoadQueryInfluencers() {
		return session.getLoadQueryInfluencers();
	}

	@Override
	public BooleanSupplier hasMultiValuedParameterBindingsChecker() {
		return this::hasMultiValuedParameterBindings;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// TypedQueryReferenceProducer

	@SuppressWarnings("unchecked")
	public EntityGraph<? super R> getEntityGraph() {
		return (EntityGraph<? super R>) getQueryOptions().getAppliedGraph().getGraph();
	}

	@SuppressWarnings("removal")
	public SqmSelectionMemento<R> toSelectionMemento(String name) {
		// todo (jpa4) : simply pass QueryOptions to the memento constructors?
		final var lockOptions = queryOptions.getLockOptions();
		if ( CRITERIA_HQL_STRING.equals( hql ) ) {
			return new CriteriaSelectionMementoImpl<>(
					name,
					actualResultType,
					getEntityGraph() == null ? null : getEntityGraph().getName(),
					sqm,
					queryOptions.getFirstRow(),
					queryOptions.getMaxRows(),
					queryOptions.isResultCachingEnabled(),
					queryOptions.getResultCacheRegionName(),
					queryOptions.getCacheMode(),
					queryOptions.getQueryFlushMode(),
					queryOptions.isReadOnly(),
					lockOptions.getLockMode(),
					lockOptions.getScope(),
					lockOptions.getTimeout(),
					lockOptions.getFollowOnStrategy(),
					queryOptions.getTimeout(),
					queryOptions.getFetchSize(),
					queryOptions.getComment(),
					Map.of(),
					Map.of()
			);
		}
		else {
			return new HqlSelectionMementoImpl<>(
					name,
					hql,
					actualResultType,
					getEntityGraph() == null ? null : getEntityGraph().getName(),
					queryOptions.getQueryFlushMode(),
					queryOptions.getTimeout(),
					queryOptions.getComment(),
					queryOptions.isReadOnly(),
					queryOptions.getFetchSize(),
					queryOptions.getFirstRow(),
					queryOptions.getMaxRows(),
					queryOptions.isResultCachingEnabled(),
					queryOptions.getCacheMode(),
					queryOptions.getResultCacheRegionName(),
					lockOptions.getLockMode(),
					lockOptions.getScope(),
					lockOptions.getTimeout(),
					lockOptions.getFollowOnStrategy(),
					Map.of(),
					Map.of()

			);
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Utilities

	private static <R> void validateQuery(Class<R> expectedResultType, SqmStatement<R> sqm, String hql) {
		if ( sqm instanceof SqmSelectStatement<R> selectStatement ) {
			final var queryPart = selectStatement.getQueryPart();
			// For criteria queries, we have to validate the fetch structure here
			queryPart.validateQueryStructureAndFetchOwners();
			validateCriteriaQuery( queryPart );
			selectStatement.validateResultType( expectedResultType );
		}
		else if ( sqm instanceof AbstractSqmDmlStatement<R> update ) {
			if ( expectedResultType != null ) {
				throw new IllegalQueryOperationException( "Result type given for a non-SELECT Query", hql, null );
			}
			update.validate( hql );
		}
	}

	private SelectQueryPlan<R> resolveQueryPlan() {
		final var queryCache = getInterpretationCache();
		if ( queryCache.isEnabled() ) {
			final var cacheKey = createInterpretationsKey( this,
					StatelessLocking.getEffectiveLockOptions( queryOptions.getLockOptions(), session ) );
			return cacheKey == null
					? buildSelectQueryPlan()
					: queryCache.resolveSelectQueryPlan( cacheKey, this::buildSelectQueryPlan );
		}
		else {
			return buildSelectQueryPlan();
		}

	}

	protected SelectQueryPlan<R> buildSelectQueryPlan() {
		final var statement = getSqmStatement();
		final var concreteSqmStatements = QuerySplitter.split( statement );
		return concreteSqmStatements.length > 1
				? buildAggregatedQueryPlan( concreteSqmStatements )
				: buildConcreteQueryPlan( concreteSqmStatements[0] );
	}

	private SelectQueryPlan<R> buildAggregatedQueryPlan(SqmSelectStatement<R>[] concreteSqmStatements) {
		@SuppressWarnings("unchecked")
		final SelectQueryPlan<R>[] aggregatedQueryPlans = new SelectQueryPlan[ concreteSqmStatements.length ];
		// todo (6.0) : we want to make sure that certain thing (ResultListTransformer, etc) only get applied at the aggregator-level
		for ( int i = 0, length = concreteSqmStatements.length; i < length; i++ ) {
			// The offset and fetch clause apply to the concatenated results, and
			// are interpreted by the aggregated plan. These statements are copies.
			final var queryPart = concreteSqmStatements[i].getQueryPart();
			queryPart.setOffsetExpression( null );
			queryPart.setFetchExpression( null );
			aggregatedQueryPlans[i] = buildConcreteQueryPlan( concreteSqmStatements[i] );
		}
		return new AggregatedSelectQueryPlanImpl<>(
				aggregatedQueryPlans,
				concreteSqmStatements,
				getSqmStatement(),
				domainParameterXref
		);
	}

	protected SelectQueryPlan<R> buildConcreteQueryPlan(SqmSelectStatement<R> concreteSqmStatement) {
		return buildConcreteQueryPlan(
				concreteSqmStatement,
				providedResultType,
				tupleMetadata,
				queryOptions
		);
	}

	protected <T> ConcreteSqmSelectQueryPlan<T> buildConcreteQueryPlan(
			SqmSelectStatement<T> concreteSqmStatement,
			Class<T> expectedResultType,
			TupleMetadata tupleMetadata,
			QueryOptions queryOptions) {
		return new ConcreteSqmSelectQueryPlan<>(
				concreteSqmStatement,
				getQueryString(),
				domainParameterXref,
				expectedResultType,
				tupleMetadata,
				queryOptions
		);
	}

	protected static boolean shouldApplyLimitInMemory(SqmSelectStatement<?> sqm, QueryOptions queryOptions) {
		return queryOptions.isLimitInMemoryEnabled() == TRUE
			&& hasLimit( sqm, queryOptions );
	}

	protected static boolean hasLimit(SqmSelectStatement<?> sqm, QueryOptions queryOptions) {
		return queryOptions.hasLimit() || sqm.getFetch() != null || sqm.getOffset() != null;
	}

	// Pagination applied in memory follows the rule of the SQL translator:
	// a limit set via the query options replaces both the offset and the
	// fetch clause of the query itself.

	protected int first(boolean hasLimit, SqmSelectStatement<?> sqmStatement) {
		final var limit = getQueryOptions().getLimit();
		return hasLimit && !limit.isEmpty()
				? limit.getFirstRowJpa()
				: getIntegerLiteral( sqmStatement.getOffset() );
	}

	protected int max(boolean hasLimit, SqmSelectStatement<?> sqmStatement, List<R> list) {
		final var limit = getQueryOptions().getLimit();
		if ( hasLimit && !limit.isEmpty() ) {
			final var maxRows = limit.getMaxRows();
			return maxRows == null ? -1 : maxRows;
		}
		else {
			return getMaxRows( sqmStatement, list.size() );
		}
	}

	/**
	 * The offset and limit which a scrollable result applies in memory. A
	 * percentage of the results cannot be resolved without reading them all.
	 */
	@Nonnull
	private Limit scrollLimit(@Nonnull SqmSelectStatement<?> statement) {
		final var limit = getQueryOptions().getLimit();
		if ( limit.isEmpty() ) {
			final var fetchClauseType = statement.getFetchClauseType();
			final int max =
					fetchClauseType == PERCENT_ONLY || fetchClauseType == PERCENT_WITH_TIES
							? -1
							: getMaxRows( statement, 0 );
			return new Limit( getIntegerLiteral( statement.getOffset() ), max < 0 ? null : max );
		}
		else {
			return limit;
		}
	}

	protected boolean needsDistinct(boolean containsCollectionFetches, boolean hasLimit, SqmSelectStatement<?> sqmStatement) {
		return containsCollectionFetches
			&& ( hasLimit || sqmStatement.usesDistinct() || hasAppliedGraph( getQueryOptions() ) );
	}

	protected static boolean hasAppliedGraph(MutableQueryOptions queryOptions) {
		final var appliedGraph = queryOptions.getAppliedGraph();
		return appliedGraph != null && appliedGraph.getSemantic() != null;
	}

	private DomainQueryExecutionContext listExecutionContext(
			boolean hasLimit,
			boolean containsCollectionFetches,
			boolean limitInMemory,
			boolean paginationInSql) {
		if ( limitInMemory ) {
			return limitOmittingExecutionContext( true );
		}
		else if ( paginationInSql && SybaseCollectionFetchStrategy.appliesTo(
				getSessionFactory().getJdbcServices().getDialect(),
				getSqmStatement()
		) ) {
			// Collection rows are fetched after this ordinary paginated query.
			return this;
		}
		else if ( hasLimit && containsCollectionFetches ) {
			if ( !paginationInSql ) {
				errorOrLogForPaginationWithCollectionFetch();
			}
			return limitOmittingExecutionContext( !paginationInSql );
		}
		else {
			return this;
		}
	}

	/**
	 * An execution context which hides the limit of the query options from the
	 * SQL translator, and which lets the query plan know when the pagination is
	 * applied in memory to the list it returns.
	 */
	private DomainQueryExecutionContext limitOmittingExecutionContext(boolean limitInMemory) {
		final var originalQueryOptions = getQueryOptions();
		final var limitOmittingQueryOptions =
				omitSqlQueryOptions( originalQueryOptions, true, false );
		final var normalizedQueryOptions =
				limitInMemory && originalQueryOptions.isLimitInMemoryEnabled() != TRUE
						? new DelegatingQueryOptions( limitOmittingQueryOptions ) {
							@Override
							@Nonnull
							public Boolean isLimitInMemoryEnabled() {
								return TRUE;
							}
						}
						: limitOmittingQueryOptions;
		if ( originalQueryOptions == normalizedQueryOptions ) {
			return this;
		}
		else {
			return new DelegatingDomainQueryExecutionContext( this ) {
				@Override
				public QueryOptions getQueryOptions() {
					return normalizedQueryOptions;
				}
			};
		}
	}

	private DomainQueryExecutionContext scrollExecutionContext(
			SqmSelectStatement<?> statement,
			boolean hasLimit,
			boolean containsCollectionFetches) {
		final var queryOptions = getQueryOptions();
		final boolean pushedDown =
				hasLimit && containsCollectionFetches && isCollectionFetchPaginationInSql();
		final boolean applyLimitInScrollableResults =
				shouldApplyLimitInMemory( statement, queryOptions )
						|| hasLimit && containsCollectionFetches && !pushedDown;
		final var normalizedQueryOptions =
				applyLimitInScrollableResults || pushedDown && !SybaseCollectionFetchStrategy.appliesTo(
						getSessionFactory().getJdbcServices().getDialect(),
						statement
				)
						? omitSqlQueryOptions( queryOptions, true, false )
						: queryOptions;
		// The scrollable result reads the window it applies from the original
		// limit, which must therefore also reflect pagination written in the query.
		final var scrollLimit = applyLimitInScrollableResults ? scrollLimit( statement ) : null;
		final var scrollQueryOptions = new DelegatingQueryOptions( normalizedQueryOptions ) {
			@Override
	public boolean isScrollExecution() {
				return true;
			}

			@Override
			@Nonnull
			public Limit peekOriginalLimit() {
				return scrollLimit == null ? super.peekOriginalLimit() : scrollLimit;
			}

			@Override
	public Boolean isLimitInMemoryEnabled() {
				return applyLimitInScrollableResults
						? TRUE
						: super.isLimitInMemoryEnabled();
			}
		};
		return new DelegatingDomainQueryExecutionContext( this ) {
			@Override
	public QueryOptions getQueryOptions() {
				return scrollQueryOptions;
			}
		};
	}

	private boolean isCollectionFetchPaginationInSql() {
		return getQueryOptions().isLimitInMemoryEnabled() != TRUE
				&& ( SybaseCollectionFetchStrategy.appliesTo(
						getSessionFactory().getJdbcServices().getDialect(),
						getSqmStatement()
				) || isPaginationPushedToDerivedTable() );
	}

	/**
	 * The pagination is pushed down into a derived table over the root entity by
	 * {@code BaseSqmToSqlAstConverter}'s
	 * {@code CollectionFetchPaginationQueryTransformer}, so the in-memory slice
	 * after execution is unnecessary and no warning needs to be logged. These
	 * conditions must stay in sync with the transformer's preconditions.
	 */
	protected boolean isPaginationPushedToDerivedTable() {
		if ( getQueryOptions().isLimitInMemoryEnabled() == TRUE ) {
			return false;
		}
		final var sessionFactory = getSessionFactory();
		if ( !sessionFactory.getJdbcServices().getDialect().getSubquerySupport().supports( OFFSET ) ) {
			return false;
		}
		final var queryPart = getSqmStatement().getQueryPart();
		final boolean setOperation = !( queryPart instanceof SqmQuerySpec<?> );
		if ( setOperation
				&& !( queryPart instanceof SqmQueryGroup<?> queryGroup
						&& BaseSqmToSqlAstConverter.canPaginateInDerivedTable(
								queryGroup,
								sessionFactory.getJdbcServices().getDialect()
						) ) ) {
			// The derived table is then over the set operation itself, which
			// requires that every operand selects just the same root entity
			return false;
		}
		final var spec = queryPart.getFirstQuerySpec();
		final var roots = spec.getFromClause().getRoots();
		if ( roots.isEmpty() ) {
			return false;
		}
		// "fetch first N percent rows" pushed into the inner derived table needs
		// either native PERCENT support in a subquery or window-function-based
		// emulation; HSQLDB has neither. Mirror the converter's bail.
		final var fetchClauseType = queryPart.getFetchClauseType();
		if ( fetchClauseType == PERCENT_ONLY || fetchClauseType == PERCENT_WITH_TIES ) {
			final var dialect = sessionFactory.getJdbcServices().getDialect();
			if ( !dialect.getFetchClauseSupport().supports( PERCENT_ONLY )
					&& !dialect.getWindowFunctionSupport()
							.supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS ) ) {
				return false;
			}
		}
		if ( BaseSqmToSqlAstConverter.ordersByPluralFetchBeforeOwner( spec ) ) {
			return false;
		}
		// The transformer only rewrites when at least one root contributes a
		// fetched plural join (directly, or through any chain of joins, as
		// when the query selects a joined entity). Without that, the converter
		// leaves the limit on the original query spec; if the runtime suppresses
		// the in-memory fallback here too, the query silently returns unpaginated
		// results. Match the converter's preconditions.
		final boolean fetchedByGraphOrProfile =
				!setOperation && hasCollectionFetchesViaGraphOrProfile( roots, sessionFactory.getMappingMetamodel() );
		if ( fetchedByGraphOrProfile && !canNumberQueryRows( sessionFactory )
				&& joinsFetchedBag( roots, sessionFactory.getMappingMetamodel() ) ) {
			// A collection which the query joins is fetched through a join of its
			// own, outside the derived table, whose rows are then numbered so that
			// just one row of the query contributes the elements of the collection.
			// Without any way to number the rows, a bag would hold each element once
			// for each row, and so the join of the query is the join which fetches
			// the bag, and the query is paginated in memory.
			return false;
		}
		return hasAnyReachableFetchedPlural( roots, sessionFactory.getMappingMetamodel() )
			|| fetchedByGraphOrProfile;
	}

	private boolean hasCollectionFetchesViaGraphOrProfile(
			List<SqmRoot<?>> roots, MappingMetamodelImplementor metamodel) {
		return ( containsCollectionFetches( getQueryOptions() ) || hasCollectionFetchesViaFetchProfiles() )
			&& allRootsAreEntities( roots, metamodel );
	}

	private boolean hasCollectionFetchesViaFetchProfiles() {
		// An applied entity graph takes precedence over fetch profiles.
		return !hasAppliedGraph( getQueryOptions() )
			&& AppliedFetchProfiles.containsCollectionFetches(
					getSqmStatement(), getSession().getLoadQueryInfluencers() );
	}

	private static boolean hasAnyReachableFetchedPlural(
			List<SqmRoot<?>> roots, MappingMetamodelImplementor metamodel) {
		boolean anyReachable = false;
		for ( var root : roots ) {
			if ( !isEntityRoot( root, metamodel ) ) {
				return false;
			}
			if ( !anyReachable && hasReachableFetchedPluralJoin( root ) ) {
				anyReachable = true;
			}
		}
		return anyReachable;
	}

	private static boolean allRootsAreEntities(List<SqmRoot<?>> roots, MappingMetamodelImplementor metamodel) {
		for ( var root : roots ) {
			if ( !isEntityRoot( root, metamodel ) ) {
				return false;
			}
		}
		return true;
	}

	private static boolean isEntityRoot(SqmRoot<?> root, MappingMetamodelImplementor metamodel) {
		if ( root.getReferencedPathSource() instanceof SqmPolymorphicRootDescriptor<?> ) {
			// The query is split into one query for each entity which extends or
			// implements the type, and each of those paginates in its own derived table
			return true;
		}
		final var javaType = root.getJavaType();
		return javaType != null && metamodel.findEntityDescriptor( javaType ) != null;
	}

	private boolean joinsFetchedBag(@Nonnull List<SqmRoot<?>> roots, @Nonnull MappingMetamodelImplementor metamodel) {
		for ( var root : roots ) {
			if ( joinsFetchedBag( root, metamodel ) ) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the query joins a bag which the entity graph also fetches. A fetch
	 * profile is not examined so closely, and is taken to fetch any bag at all.
	 */
	private boolean joinsFetchedBag(@Nonnull SqmFrom<?, ?> from, @Nonnull MappingMetamodelImplementor metamodel) {
		for ( var join : from.getSqmJoins() ) {
			if ( join instanceof SqmAttributeJoin<?, ?> attributeJoin
					&& !attributeJoin.isFetched()
					&& attributeJoin.getAttribute() instanceof PluralPersistentAttribute<?, ?, ?> attribute
					&& isMappedAsBag( from, attribute, metamodel )
					&& ( fetchesCollection( getQueryOptions(), attribute ) || hasCollectionFetchesViaFetchProfiles() )
					|| joinsFetchedBag( join, metamodel ) ) {
				return true;
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			if ( joinsFetchedBag( treat, metamodel ) ) {
				return true;
			}
		}
		return false;
	}

	/**
	 * A list with no order column is a bag, which only its mapping reveals. The
	 * collection of an owner which is not an entity is taken to be a bag.
	 */
	private static boolean isMappedAsBag(
			@Nonnull SqmFrom<?, ?> owner,
			@Nonnull PluralPersistentAttribute<?, ?, ?> attribute,
			@Nonnull MappingMetamodelImplementor metamodel) {
		final var javaType = owner.getJavaType();
		final var entity = javaType == null ? null : metamodel.findEntityDescriptor( javaType );
		final var attributeMapping = entity == null ? null : entity.findAttributeMapping( attribute.getName() );
		final var collection = attributeMapping == null ? null : attributeMapping.asPluralAttributeMapping();
		return collection == null
			|| isBag( collection.getMappedType().getCollectionSemantics().getCollectionClassification() );
	}

	private static boolean isFetchedPluralJoin(@Nonnull SqmFrom<?, ?> join) {
		return join instanceof SqmAttributeJoin<?, ?> attributeJoin
			&& attributeJoin.isFetched()
			&& attributeJoin.getAttribute() instanceof PluralPersistentAttribute<?, ?, ?>;
	}

	private static boolean hasReachableFetchedPluralJoin(@Nonnull SqmFrom<?, ?> from) {
		for ( var join : from.getSqmJoins() ) {
			// A collection fetched on a joined entity, or on an embeddable, is moved
			// out of the derived table just like one fetched on the root entity
			if ( isFetchedPluralJoin( join ) || hasReachableFetchedPluralJoin( join ) ) {
				return true;
			}
		}
		// Joins created on a treat() are registered on the treated path, not on the original one.
		for ( var treat : from.getSqmTreats() ) {
			if ( hasReachableFetchedPluralJoin( treat ) ) {
				return true;
			}
		}
		return false;
	}

	private List<R> handleDistinct(boolean applyLimit, SqmSelectStatement<?> statement, List<R> list) {
		// NOTE: 'firstRow' is zero-based
		final int first = applyLimit ? first( true, statement ) : 0;
		final int max = applyLimit ? max( true, statement, list ) : -1;
		final List<R> distinctList = new ArrayList<>( list.size() );
		final IdentitySet<Object> distinction = new IdentitySet<>( list.size() );
		int distinctCount = 0;
		for ( final R result : list ) {
			if ( max >= 0 && distinctList.size() >= max ) {
				break;
			}
			if ( distinction.add( result ) && distinctCount++ >= first ) {
				distinctList.add( result );
			}
		}
		return distinctList;
	}

	private <T> void setBindValues(QueryParameter<?> parameter, QueryParameterBinding<T> binding) {
		final var parameterBinding = parameterBindings.getBinding( binding.getQueryParameter() );
		parameterBinding.setType( binding.getType() );
		if ( !binding.isBound() ) {
			return;
		}
		final var explicitTemporalPrecision = binding.getExplicitTemporalPrecision();
		if ( explicitTemporalPrecision != null ) {
			if ( binding.isMultiValued() ) {
				parameterBinding.setBindValues( binding.getBindValues(), explicitTemporalPrecision );
			}
			else {
				parameterBinding.setBindValue( binding.getBindValue(), explicitTemporalPrecision );
			}
		}
		else {
			final var bindType = binding.getBindType();
			if ( binding.isMultiValued() ) {
				parameterBinding.setBindValues( binding.getBindValues(), bindType );
			}
			else {
				parameterBinding.setBindValue( binding.getBindValue(), bindType );
			}
		}
		parameterBinding.setType( binding.getType() );
	}

	protected void errorOrLogForPaginationWithCollectionFetch() {
		if ( getSessionFactory().getSessionFactoryOptions()
				.isFailOnPaginationOverCollectionFetchEnabled() ) {
			throw new HibernateException(
					"setFirstResult() or setMaxResults() specified with collection fetch join "
					+ "(in-memory pagination was about to be applied, but '"
					+ FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH
					+ "' is enabled)"
			);
		}
		else {
			QUERY_MESSAGE_LOGGER.firstOrMaxResultsSpecifiedWithCollectionFetch();
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Utilities

	protected int getIntegerLiteral(JpaExpression<Number> expression) {
		if ( expression == null ) {
			return 0;
		}
		else if ( expression instanceof SqmLiteral<Number> numericLiteral ) {
			return numericLiteral.getLiteralValue().intValue();
		}
		else if ( expression instanceof SqmParameter<Number> parameterExpression ) {
			final Number number = parameterValue( parameterExpression );
			return number == null ? 0 : number.intValue();
		}
		else {
			throw new IllegalArgumentException( "Not an integer literal: " + expression );
		}
	}

	protected int getMaxRows(SqmSelectStatement<?> selectStatement, int size) {
		final var fetchExpression = selectStatement.getFetch();
		if ( fetchExpression != null ) {
			final var fetchValue = fetchValue( fetchExpression );
			if ( fetchValue != null ) {
				// Note that we can never have ties because this is only used when we deduplicate results
				return switch ( selectStatement.getFetchClauseType() ) {
					case ROWS_ONLY, ROWS_WITH_TIES -> fetchValue.intValue();
					case PERCENT_ONLY, PERCENT_WITH_TIES ->
							(int) Math.ceil( (((double) size) * fetchValue.doubleValue()) / 100d );
				};
			}
		}
		return -1;
	}

	private Number fetchValue(JpaExpression<Number> expression) {
		if ( expression instanceof SqmLiteral<Number> numericLiteral ) {
			return numericLiteral.getLiteralValue();
		}
		else if ( expression instanceof SqmParameter<Number> numericParameter ) {
			return parameterValue( numericParameter );
		}
		else {
			throw new IllegalArgumentException( "Can't get max rows value from: " + expression );
		}
	}

	@Nullable
	private Number parameterValue(@Nonnull SqmParameter<Number> parameter) {
		// the parameter of the query to which the given node of the SQM tree belongs
		return (Number) getParameterValue( domainParameterXref.getQueryParameter( parameter ) );
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Deprecations

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Instant value, @Nonnull TemporalType temporalType) {
		super.setParameter( name, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(int position, @Nullable Instant value, @Nonnull TemporalType temporalType) {
		super.setParameter( position, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(@Nonnull Parameter<Calendar> param, @Nullable Calendar value, @Nonnull TemporalType temporalType) {
		super.setParameter( param, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(@Nonnull Parameter<Date> param, @Nullable Date value, @Nonnull TemporalType temporalType) {
		super.setParameter( param, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Calendar value, @Nonnull TemporalType temporalType) {
		super.setParameter( name, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(@Nonnull String name, @Nullable Date value, @Nonnull TemporalType temporalType) {
		super.setParameter( name, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(int position, @Nullable Calendar value, @Nonnull TemporalType temporalType) {
		super.setParameter( position, value, temporalType );
		return this;
	}

	@Override @Deprecated @SuppressWarnings("deprecation")
	@Nonnull
	public SelectionQueryImplementor<R> setParameter(int position, @Nullable Date value, @Nonnull TemporalType temporalType) {
		super.setParameter( position, value, temporalType );
		return this;
	}

	@Override
	@Nonnull
	public MutationQueryImplementor<R> asMutationQuery() {
		throw new IllegalMutationQueryException( "Not a mutation query", getQueryString() );
	}
}
