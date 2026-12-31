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
import jakarta.persistence.criteria.Nulls;
import jakarta.persistence.metamodel.Type;
import jakarta.persistence.sql.ResultSetMapping;
import org.hibernate.CacheMode;
import org.hibernate.LockMode;
import org.hibernate.Locking;
import org.hibernate.ScrollMode;
import org.hibernate.ScrollableResults;
import org.hibernate.UnknownProfileException;
import org.hibernate.dialect.sql.ast.spi.NullOrdering;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.graph.spi.RootGraphImplementor;
import org.hibernate.internal.StatelessLocking;
import org.hibernate.internal.scrollable.ListScrollableResults;
import org.hibernate.internal.util.OptionsHelper;
import org.hibernate.query.IllegalMutationQueryException;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.KeyedPage;
import org.hibernate.query.KeyedResultList;
import org.hibernate.query.Order;
import org.hibernate.query.Page;
import org.hibernate.query.QueryParameter;
import org.hibernate.query.ResultListTransformer;
import org.hibernate.query.TupleTransformer;
import org.hibernate.query.hql.internal.QuerySplitter;
import org.hibernate.query.named.spi.NamedSqmQueryMemento;
import org.hibernate.query.named.internal.CriteriaSelectionMementoImpl;
import org.hibernate.query.named.internal.HqlSelectionMementoImpl;
import org.hibernate.query.named.internal.SqmSelectionMemento;
import org.hibernate.query.spi.DelegatingQueryOptions;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.HqlInterpretation;
import org.hibernate.query.spi.MutationQueryImplementor;
import org.hibernate.query.spi.ParameterMetadataImplementor;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.spi.SelectQueryPlan;
import org.hibernate.query.spi.SelectionQueryImplementor;
import org.hibernate.query.sqm.spi.SqmQuerySource;
import org.hibernate.query.sqm.internal.AggregatedSelectQueryPlanImpl;
import org.hibernate.query.sqm.internal.ConcreteSqmSelectQueryPlan;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.spi.InterpretationsKeySource;
import org.hibernate.query.sqm.spi.SqmStatementAccess;
import org.hibernate.query.sqm.tree.spi.AbstractSqmDmlStatement;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.sql.results.internal.TupleMetadata;
import org.hibernate.sql.results.spi.SingleResultConsumer;

import java.time.Instant;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static java.lang.Boolean.TRUE;
import static org.hibernate.Timeouts.WAIT_FOREVER_MILLI;
import static org.hibernate.query.KeyedPage.KeyInterpretation.KEY_OF_FIRST_ON_NEXT_PAGE;
import static org.hibernate.query.internal.KeyBasedPagination.paginate;
import static org.hibernate.query.internal.KeyedResult.collectKeys;
import static org.hibernate.query.internal.KeyedResult.collectResults;
import static org.hibernate.query.internal.QueryHelper.buildTupleMetadata;
import static org.hibernate.query.internal.QueryHelper.determineResultType;
import static org.hibernate.query.sqm.internal.SqmInterpretationsKey.createInterpretationsKey;
import static org.hibernate.query.sqm.internal.SqmUtil.validateCriteriaQuery;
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

	private static <T> Order<T> prepareKeyOrder(
			Order<T> order, Nulls defaultNullPrecedence, NullOrdering nullOrdering, boolean backwards) {
		final var nullPrecedence = order.nullPrecedence() == Nulls.NONE
				? defaultNullPrecedence
				: order.nullPrecedence();
		final boolean nullsFirst = nullPrecedence == Nulls.NONE
				? NullsHelper.isDefaultOrdering( Nulls.FIRST, order.direction(), nullOrdering )
				: nullPrecedence == Nulls.FIRST;
		if ( backwards ) {
			final var reversedOrder = order.reverse();
			return nullsFirst ? reversedOrder.withNullsLast() : reversedOrder.withNullsFirst();
		}
		return nullsFirst ? order.withNullsFirst() : order.withNullsLast();
	}



	/// Used for [KeyedResult] handling.
	// Used by Hibernate Reactive
	public <E> SelectionQueryImpl(@SuppressWarnings("rawtypes") SelectionQueryImpl original, KeyedPage<E> keyedPage) {
		super( original );

		final var page = keyedPage.getPage();
		final var key = keyedPage.getKey();
		final var keyDefinition = keyedPage.getKeyDefinition();
		final boolean backwards = keyedPage.getKeyInterpretation() == KEY_OF_FIRST_ON_NEXT_PAGE;
		final var sessionFactory = getSessionFactory();
		final var defaultNullPrecedence = sessionFactory.getSessionFactoryOptions().getDefaultNullPrecedence();
		final var nullOrdering = sessionFactory.getJdbcServices().getDialect()
				.getNullOrderingSupport().getDefaultOrdering();
		final var appliedKeyDefinition = keyDefinition.stream().<Order<? super E>>map(
				order -> prepareKeyOrder( order, defaultNullPrecedence, nullOrdering, backwards )
		).toList();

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
		return resolveQueryPlan().performList( this );
	}

	@Override
	@Nonnull
	public ScrollableResults<R> scroll(@Nonnull ScrollMode scrollMode) {
		return executeQuery( scrollMode, this::doScroll );
	}

	private ScrollableResults<R> doScroll(ScrollMode scrollMode) {
		final var results = resolveQueryPlan().performScroll( scrollMode, scrollExecutionContext() );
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
		final ConcreteSqmSelectQueryPlan<R>[] aggregatedQueryPlans = new ConcreteSqmSelectQueryPlan[ concreteSqmStatements.length ];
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

	protected ConcreteSqmSelectQueryPlan<R> buildConcreteQueryPlan(SqmSelectStatement<R> concreteSqmStatement) {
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

	private DomainQueryExecutionContext scrollExecutionContext() {
		final var options = new DelegatingQueryOptions( getQueryOptions() ) {
			@Override
			public boolean isScrollExecution() {
				return true;
			}
		};
		return new DelegatingDomainQueryExecutionContext( this ) {
			@Override
			public QueryOptions getQueryOptions() {
				return options;
			}
		};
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
