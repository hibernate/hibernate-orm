package org.hibernate.query.sqm.internal;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import jakarta.persistence.Tuple;
import org.hibernate.AssertionFailure;
import org.hibernate.HibernateException;
import org.hibernate.InstantiationException;
import org.hibernate.ScrollMode;
import org.hibernate.ScrollableResults;
import org.hibernate.engine.spi.EntityHolder;
import org.hibernate.engine.spi.SubselectFetch;
import org.hibernate.internal.StatelessLocking;
import org.hibernate.internal.scrollable.EmptyScrollableResults;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.query.QueryTypeMismatchException;
import org.hibernate.query.TupleTransformer;
import org.hibernate.query.internal.DelegatingDomainQueryExecutionContext;
import org.hibernate.query.spi.DelegatingQueryOptions;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.Limit;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.SelectQueryPlan;
import org.hibernate.query.sqm.spi.SqmParameterMappingModelResolutionAccess;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.query.sqm.sql.spi.SqmPagination;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.select.SqmJpaCompoundSelection;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelection;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.LimitJdbcParameter;
import org.hibernate.sql.exec.internal.OffsetJdbcParameter;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.RowTransformerArrayImpl;
import org.hibernate.sql.results.internal.RowTransformerCheckingImpl;
import org.hibernate.sql.results.internal.RowTransformerConstructorImpl;
import org.hibernate.sql.results.internal.RowTransformerJpaTupleImpl;
import org.hibernate.sql.results.internal.RowTransformerListImpl;
import org.hibernate.sql.results.internal.RowTransformerMapImpl;
import org.hibernate.sql.results.internal.RowTransformerSingularReturnImpl;
import org.hibernate.sql.results.internal.RowTransformerStandardImpl;
import org.hibernate.sql.results.internal.RowTransformerTupleTransformerAdapter;
import org.hibernate.sql.results.internal.TupleMetadata;
import org.hibernate.sql.results.spi.ListResultsConsumer;
import org.hibernate.sql.results.spi.ResultsConsumer;
import org.hibernate.sql.results.spi.RowTransformer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static java.lang.Boolean.TRUE;
import static java.util.Collections.emptyList;
import static org.hibernate.cfg.QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH;
import static org.hibernate.internal.util.ReflectHelper.isClass;
import static org.hibernate.internal.util.collections.ArrayHelper.toStringArray;
import static org.hibernate.query.internal.AbstractSqmQuery.CRITERIA_HQL_STRING;
import static org.hibernate.query.internal.QueryLogging.QUERY_MESSAGE_LOGGER;
import static org.hibernate.query.internal.SqlOmittingQueryOptions.omitSqlQueryOptions;
import static org.hibernate.query.sqm.internal.SqmUtil.generateJdbcParamsXref;
import static org.hibernate.query.sqm.internal.SqmUtil.isSelectionAssignableToResultType;
import static org.hibernate.query.sqm.sql.spi.BaseSqmToSqlAstConverter.identifiesFetchedRows;

/**
 * Standard implementation of {@link SelectQueryPlan} for SQM-backed
 * implementations of {@link org.hibernate.query.Query}, that is, for
 * HQL/JPQL or for {@link jakarta.persistence.criteria.CriteriaQuery}.
 *
 * @author Steve Ebersole
 */
public class ConcreteSqmSelectQueryPlan<R> implements SelectQueryPlan<R> {
	private final SqmSelectStatement<?> sqm;
	private final DomainParameterXref domainParameterXref;
	private final SqmInterpreter<?, ? extends ResultsConsumer<?, R>> executeQueryInterpreter;
	private final SqmInterpreter<List<R>, Boolean> listInterpreter;
	private final SqmInterpreter<ScrollableResults<R>, ScrollMode> scrollInterpreter;

	private volatile CacheableSqmInterpretation<SelectStatement, JdbcSelect> cacheableSqmInterpretation;
	private volatile CacheableSqmInterpretation<SelectStatement, JdbcSelect> cacheableScrollSqmInterpretation;
	// An aggregated plan may need both to decide whether its child can apply a
	// limit. Keep the unbounded interpretation without evicting the limited one.
	private volatile CacheableSqmInterpretation<SelectStatement, JdbcSelect> cacheableSqmInterpretationWithoutLimit;

	public ConcreteSqmSelectQueryPlan(
			SqmSelectStatement<?> sqm,
			String hql,
			DomainParameterXref domainParameterXref,
			Class<R> resultType,
			TupleMetadata tupleMetadata,
			QueryOptions queryOptions) {
		this.sqm = sqm;
		this.domainParameterXref = domainParameterXref;

		final boolean producesUniqueResults = sqm.producesUniqueResults();
		// A fetched collection never multiplies the results of such a query
		final boolean mergesRepeatedEntities = sqm.mergesRepeatedEntities();
		// The distinct of an operand of a set operation which retains duplicates
		// does not make the results of the set operation distinct
		final boolean distinct = sqm.usesDistinct()
				&& !( sqm.getQueryPart() instanceof SqmQueryGroup<?> queryGroup && queryGroup.retainsDuplicates() );
		RowTransformer<R> precomputedRowTransformer;
		try {
			precomputedRowTransformer = determineRowTransformer( sqm, resultType, tupleMetadata );
		}
		catch (InstantiationException e) {
			precomputedRowTransformer = null;
		}
		final var rowTransformer = precomputedRowTransformer;
		executeQueryInterpreter =
				(resultsConsumer, executionContext, sqmInterpretation, jdbcParameterBindings, skipPreFlush) -> {
			checkPagination( executionContext, sqmInterpretation );
			executionContext = executionContext( executionContext, sqmInterpretation );
			final var session = executionContext.getSession();
			final var options = executionContext.getQueryOptions();
			final var jdbcSelect = sqmInterpretation.jdbcOperation();
			try {
				final var subSelectFetchKeyHandler = SubselectFetch.createRegistrationHandler(
						session.getPersistenceContext().getBatchFetchQueue(),
						sqmInterpretation.statement(),
						JdbcParametersList.empty(),
						jdbcParameterBindings,
						options.getAppliedGraph()
				);
				session.autoFlushIfRequired( jdbcSelect.getAffectedTableNames(), skipPreFlush );
				return session.getFactory().getJdbcServices().getJdbcSelectExecutor().executeQuery(
						jdbcSelect,
						jdbcParameterBindings,
						listInterpreterExecutionContext( hql, executionContext, jdbcSelect, subSelectFetchKeyHandler ),
						options.getTupleTransformer() != null
								? makeRowTransformerTupleTransformerAdapter( sqm, options )
								: rowTransformer != null
										? rowTransformer
										: determineRowTransformer( sqm, resultType, tupleMetadata, options ),
						null,
						resultCountEstimate( sqmInterpretation, jdbcParameterBindings, executionContext ),
						resultsConsumer
				);
			}
			finally {
				domainParameterXref.clearExpansions();
			}
		};
		listInterpreter = (applyPagination, executionContext, sqmInterpretation, jdbcParameterBindings, skipPreFlush) -> {
			checkPagination( executionContext, sqmInterpretation );
			executionContext = executionContext( executionContext, sqmInterpretation );
			final var session = executionContext.getSession();
			final var options = executionContext.getQueryOptions();
			final var jdbcSelect = sqmInterpretation.jdbcOperation();
			try {
				final var subSelectFetchKeyHandler = SubselectFetch.createRegistrationHandler(
						session.getPersistenceContext().getBatchFetchQueue(),
						sqmInterpretation.statement(),
						JdbcParametersList.empty(),
						jdbcParameterBindings,
						options.getAppliedGraph()
				);
				session.autoFlushIfRequired( jdbcSelect.getAffectedTableNames(), skipPreFlush );
				//noinspection unchecked
				final var results = session.getFactory().getJdbcServices().getJdbcSelectExecutor().list(
						jdbcSelect,
						jdbcParameterBindings,
						listInterpreterExecutionContext( hql, executionContext, jdbcSelect, subSelectFetchKeyHandler ),
						options.getTupleTransformer() != null
								? makeRowTransformerTupleTransformerAdapter( sqm, options )
								: rowTransformer != null
										? rowTransformer
										: determineRowTransformer( sqm, resultType, tupleMetadata, options ),
						(Class<R>) executionContext.getResultType(),
						uniqueSemantic(
								producesUniqueResults,
								mergesRepeatedEntities,
								distinct,
								containsCollectionFetches( sqmInterpretation.statement() )
						),
						resultCountEstimate( sqmInterpretation, jdbcParameterBindings, executionContext )
				);
				return applyPagination && sqmInterpretation.pagination() == SqmPagination.MEMORY
						? SqmResultPage.slice(
								results,
								SqmResultPage.limit( sqm, domainParameterXref, executionContext, results.size() )
						)
						: results;
			}
			finally {
				domainParameterXref.clearExpansions();
			}
		};

		scrollInterpreter =
				(scrollMode, executionContext, sqmInterpretation, jdbcParameterBindings, skipPreFlush) -> {
			if ( sqmInterpretation.requiresListForScroll()
					|| executionContext.getQueryOptions().getResultListTransformer() != null
						&& containsCollectionFetches( sqmInterpretation.statement() ) ) {
				return null;
			}
			checkPagination( executionContext, sqmInterpretation );
			executionContext = executionContext( executionContext, sqmInterpretation );
			final var session = executionContext.getSession();
			final var options = executionContext.getQueryOptions();
			final var jdbcSelect = sqmInterpretation.jdbcOperation();
			try {
				session.autoFlushIfRequired( jdbcSelect.getAffectedTableNames(), skipPreFlush );
				return session.getFactory().getJdbcServices().getJdbcSelectExecutor().scroll(
						jdbcSelect,
						scrollMode,
						jdbcParameterBindings,
						new SqmJdbcExecutionContextAdapter( executionContext, jdbcSelect ),
						options.getTupleTransformer() != null
								? makeRowTransformerTupleTransformerAdapter( sqm, options )
								: rowTransformer != null
										? rowTransformer
										: determineRowTransformer( sqm, resultType, tupleMetadata, options ),
						resultCountEstimate( sqmInterpretation, jdbcParameterBindings, executionContext )
				);
			}
			finally {
				domainParameterXref.clearExpansions();
			}
		};
	}

	/// How the rows of a query are made into its results. Each row is a result,
	/// except that the rows which a fetched collection adds to a row of the query
	/// are merged into one result. The elements of a fetched collection also make
	/// the rows of a `distinct` query distinct in the database, and so its results
	/// are made distinct in memory.
	private static ListResultsConsumer.UniqueSemantic uniqueSemantic(
			boolean producesUniqueResults,
			boolean mergesRepeatedEntities,
			boolean distinct,
			boolean containsCollectionFetches) {
		if ( producesUniqueResults && !containsCollectionFetches ) {
			return ListResultsConsumer.UniqueSemantic.NONE;
		}
		else if ( mergesRepeatedEntities ) {
			return ListResultsConsumer.UniqueSemantic.MERGE;
		}
		else if ( distinct ) {
			// in memory only when the rows hold the elements of a fetched collection,
			// which might belong to an argument of an instantiation
			return ListResultsConsumer.UniqueSemantic.DISTINCT;
		}
		else {
			return ListResultsConsumer.UniqueSemantic.NONE;
		}
	}

	private static boolean containsCollectionFetches(SelectStatement statement) {
		// The resolved fetch graph also includes collection joins added by fetch profiles.
		for ( var result : statement.getDomainResultDescriptors() ) {
			final var fetchParent = result.asFetchParent();
			if ( fetchParent != null && fetchParent.containsCollectionFetches() ) {
				return true;
			}
		}
		return false;
	}

	private static int resultCountEstimate(
			CacheableSqmInterpretation<SelectStatement, JdbcSelect> sqmInterpretation,
			JdbcParameterBindings jdbcParameterBindings,
			DomainQueryExecutionContext executionContext) {
		return resultCountEstimate(
				jdbcParameterBindings,
				sqmInterpretation.statement().getQueryPart().getFetchClauseExpression(),
				executionContext
		);
	}

	private static int resultCountEstimate(
			JdbcParameterBindings jdbcParameterBindings,
			Expression fetchExpression,
			DomainQueryExecutionContext executionContext) {
		return fetchExpression == null ? -1 : interpretIntExpression( fetchExpression, jdbcParameterBindings, executionContext );
	}

	protected static SqmJdbcExecutionContextAdapter listInterpreterExecutionContext(
			String hql,
			DomainQueryExecutionContext executionContext,
			JdbcSelect jdbcSelect,
			SubselectFetch.RegistrationHandler subSelectFetchKeyHandler) {
		return new MySqmJdbcExecutionContextAdapter( executionContext, jdbcSelect, subSelectFetchKeyHandler, hql );
	}

	protected static int interpretIntExpression(
			Expression expression,
			JdbcParameterBindings jdbcParameterBindings,
			DomainQueryExecutionContext executionContext) {
		if ( expression instanceof Literal literal ) {
			return ( (Number) literal.getLiteralValue() ).intValue();
		}
		else if ( expression instanceof JdbcParameter jdbcParameter ) {
			if ( jdbcParameter instanceof LimitJdbcParameter ) {
				return executionContext.getQueryOptions().peekOriginalLimit().getMaxRowsJpa();
			}
			else if ( jdbcParameter instanceof OffsetJdbcParameter ) {
				return executionContext.getQueryOptions().peekOriginalLimit().getFirstRowJpa();
			}
			else {
				return (int) jdbcParameterBindings.getBinding( jdbcParameter ).getBindValue();
			}
		}
		else if ( expression instanceof SqmParameterInterpretation parameterInterpretation ) {
			final JdbcParameter jdbcParameter = (JdbcParameter) parameterInterpretation.getResolvedExpression();
			return (int) jdbcParameterBindings.getBinding( jdbcParameter ).getBindValue();
		}
		else {
			return -1;
		}
	}

	private static List<SqmSelection<?>> selections(SqmSelectStatement<?> sqm) {
		final var querySpec = sqm.getQueryPart().getFirstQuerySpec();
		final var selections = querySpec.getSelectClause().getSelections();
		if ( selections == null || selections.isEmpty() ) {
			return Collections.singletonList( new SqmSelection<>( querySpec.getImplicitSelection(), sqm.nodeBuilder() ) );
		}
		else {
			return selections;
		}
	}

	private static final Map<Class<?>, Class<?>> WRAPPERS
			= Map.of(
					boolean.class, Boolean.class,
					int.class, Integer.class,
					long.class, Long.class,
					short.class, Short.class,
					byte.class, Byte.class,
					float.class, Float.class,
					double.class, Double.class,
					char.class, Character.class
			);

	/**
	 * If the result type of the query is {@link Tuple}, {@link Map}, {@link List},
	 * or any record or class type with an appropriate constructor, then we attempt
	 * to repackage the result tuple as an instance of the result type using an
	 * appropriate {@link RowTransformer}.
	 *
	 * @param resultClass The requested result type of the query
	 * @return A {@link RowTransformer} responsible for repackaging the result type
	 */
	protected static <T> RowTransformer<T> determineRowTransformer(
			SqmSelectStatement<?> sqm,
			Class<T> resultClass,
			TupleMetadata tupleMetadata,
			QueryOptions queryOptions) {
		return queryOptions.getTupleTransformer() != null
				? makeRowTransformerTupleTransformerAdapter( sqm, queryOptions )
				: determineRowTransformer( sqm, resultClass, tupleMetadata );
	}

	/**
	 * If the result type of the query is {@link Tuple}, {@link Map}, {@link List},
	 * or any record or class type with an appropriate constructor, then we attempt
	 * to repackage the result tuple as an instance of the result type using an
	 * appropriate {@link RowTransformer}.
	 *
	 * @param resultClass The requested result type of the query
	 * @return A {@link RowTransformer} responsible for repackaging the result type
	 */
	protected static <T> RowTransformer<T> determineRowTransformer(
			SqmSelectStatement<?> sqm,
			Class<T> resultClass,
			TupleMetadata tupleMetadata) {
		if ( resultClass == null || resultClass == Object.class ) {
			return RowTransformerStandardImpl.instance();
		}
		else {
			final var selections = selections( sqm );
			final var resultType = primitiveToWrapper( resultClass );
			return switch ( selections.size() ) {
				case 0 -> throw new AssertionFailure( "No selections" );
				case 1 -> singleItemRowTransformer( sqm, tupleMetadata, selections.get( 0 ), resultType );
				default -> multipleItemRowTransformer( sqm, tupleMetadata, resultType );
			};
		}
	}

	/**
	 * We tolerate the use of primitive query result types, for example,
	 * {@code long.class} instead of {@code Long.class}. Note that this
	 * has no semantics: we don't attempt to enforce that the query
	 * result is non-null if it is primitive.
	 */
	@SuppressWarnings("unchecked")
	private static <T> Class<T> primitiveToWrapper(Class<T> resultClass) {
		// this cast, which looks like complete nonsense, is perfectly correct,
		// since Java assigns the type Class<Long> to te expression long.class
		// even though the resulting class object is distinct from Long.class
		return (Class<T>) WRAPPERS.getOrDefault( resultClass, resultClass );
	}

	@SuppressWarnings("unchecked")
	private static <T> RowTransformer<T> multipleItemRowTransformer
			(SqmSelectStatement<?> sqm, TupleMetadata tupleMetadata, Class<T> resultType) {
		if ( resultType.isArray() ) {
			return (RowTransformer<T>) RowTransformerArrayImpl.instance();
		}
		else if ( List.class.equals( resultType ) ) {
			return (RowTransformer<T>) RowTransformerListImpl.instance();
		}
		else if ( Tuple.class.equals( resultType ) ) {
			return (RowTransformer<T>) new RowTransformerJpaTupleImpl( tupleMetadata );
		}
		else if ( Map.class.equals( resultType ) ) {
			return (RowTransformer<T>) new RowTransformerMapImpl( tupleMetadata );
		}
		else if ( isClass( resultType ) ) {
			return new RowTransformerConstructorImpl<>( resultType, tupleMetadata,
					sqm.nodeBuilder().getTypeConfiguration() );
		}
		else {
			throw new QueryTypeMismatchException( "Result type '" + resultType.getSimpleName()
												+ "' cannot be used to package the selected expressions" );
		}
	}

	@SuppressWarnings("unchecked")
	private static <T> RowTransformer<T> singleItemRowTransformer
			(SqmSelectStatement<?> sqm, TupleMetadata tupleMetadata, SqmSelection<?> selection, Class<T> resultType) {
		if ( isSelectionAssignableToResultType( selection, resultType ) ) {
			return RowTransformerSingularReturnImpl.instance();
		}
		else if ( resultType.isArray() ) {
			return (RowTransformer<T>) RowTransformerArrayImpl.instance();
		}
		else if ( List.class.equals( resultType ) ) {
			return (RowTransformer<T>) RowTransformerListImpl.instance();
		}
		else if ( Tuple.class.equals( resultType ) ) {
			return (RowTransformer<T>) new RowTransformerJpaTupleImpl( tupleMetadata );
		}
		else if ( Map.class.equals( resultType ) ) {
			return (RowTransformer<T>) new RowTransformerMapImpl( tupleMetadata );
		}
		else if ( isClass( resultType ) ) {
			try {
				return new RowTransformerConstructorImpl<>( resultType, tupleMetadata,
						sqm.nodeBuilder().getTypeConfiguration() );
			}
			catch (InstantiationException ie) {
				return new RowTransformerCheckingImpl<>( resultType );
			}
		}
		else {
			return new RowTransformerCheckingImpl<>( resultType );
		}
	}

	private static <T> RowTransformer<T> makeRowTransformerTupleTransformerAdapter(
			SqmSelectStatement<?> sqm,
			QueryOptions queryOptions) {
		@SuppressWarnings("unchecked")
		final var tupleTransformer = (TupleTransformer<T>) queryOptions.getTupleTransformer();
		return new RowTransformerTupleTransformerAdapter<>( adapterAliases( sqm ), tupleTransformer );
	}

	private static String[] adapterAliases(SqmSelectStatement<?> sqm) {
		final List<String> aliases = new ArrayList<>();
		for ( var sqmSelection : sqm.getQuerySpec().getSelectClause().getSelections() ) {
			final var selectableNode = sqmSelection.getSelectableNode();
			if ( selectableNode instanceof SqmJpaCompoundSelection<?> ) {
				selectableNode.visitSubSelectableNodes( subSelection -> aliases.add( subSelection.getAlias() ) );
			}
			else {
				aliases.add( sqmSelection.getAlias() );
			}
		}
		return toStringArray( aliases );
	}

	@Override
	public <T> T executeQuery(DomainQueryExecutionContext executionContext, ResultsConsumer<T, R> resultsConsumer) {
		@SuppressWarnings("unchecked") //TODO: check the return type
		var interpreter = (SqmInterpreter<T, ResultsConsumer<T, R>>) executeQueryInterpreter;
		return withCacheableSqmInterpretation( executionContext, resultsConsumer, interpreter );
	}

	@Override
	public List<R> performList(DomainQueryExecutionContext executionContext) {
		return executionContext.getQueryOptions().getEffectiveLimit().getMaxRowsJpa() == 0
				? emptyList()
				: withCacheableSqmInterpretation( executionContext, true, listInterpreter );
	}

	PreparedList<R> prepareList(DomainQueryExecutionContext executionContext) {
		return withCacheableSqmInterpretation(
				executionContext,
				null,
				(unused, context, interpretation, bindings, preFlushed) -> new PreparedList<>(
						interpretation.pagination(),
						applyPagination -> listInterpreter.interpret(
								applyPagination,
								context,
								interpretation,
								bindings,
								preFlushed
						)
				)
		);
	}

	record PreparedList<R>(
			SqmPagination pagination,
			Function<Boolean, List<R>> execution
	) {
		List<R> performList(boolean applyPagination) {
			return execution.apply( applyPagination );
		}
	}

	@Override
	public ScrollableResults<R> performScroll(ScrollMode scrollMode, DomainQueryExecutionContext executionContext) {
		return executionContext.getQueryOptions().getEffectiveLimit().getMaxRowsJpa() == 0
				? EmptyScrollableResults.instance()
				: withCacheableSqmInterpretation( executionContext, scrollMode, scrollInterpreter );
	}

	private <T, X> T withCacheableSqmInterpretation(DomainQueryExecutionContext executionContext, X context, SqmInterpreter<T, X> interpreter) {
		executionContext = StatelessLocking.getExecutionContext( executionContext );
		final var session = executionContext.getSession();
		final var queryOptions = executionContext.getQueryOptions();

		final boolean preFlushed = session.autoPreFlushIfRequired( executionContext.getQueryParameterBindings() );

		// IMPORTANT NOTE: Intentional double-lock checking
		// Another solution would be to use ReadWriteLock
		// to protect access. But synchronized is simpler here.
		// We will verify during throughput testing whether
		// this is an issue and consider changes then.

		var localCopy = getCacheableInterpretation( queryOptions );
		JdbcParameterBindings jdbcParameterBindings = null;

		if ( localCopy == null || !localCopy.matches( executionContext.getQueryParameterBindings() )
				|| !localCopy.matchesLimit( queryOptions ) ) {
			synchronized ( this ) {
				localCopy = getCacheableInterpretation( queryOptions );
				if ( localCopy == null || !localCopy.matches( executionContext.getQueryParameterBindings() )
						|| !localCopy.matchesLimit( queryOptions ) ) {
					final MutableObject<JdbcParameterBindings> mutableValue = new MutableObject<>();
					localCopy = buildInterpretation( sqm, domainParameterXref, executionContext, mutableValue );
					jdbcParameterBindings = mutableValue.get();
					setCacheableInterpretation( queryOptions, localCopy );
				}
				else {
					// If the translation depends on parameter bindings or it isn't compatible with the current query options,
					// we have to rebuild the JdbcSelect, which is still better than having to translate from SQM to SQL AST again
					final var jdbcSelect = localCopy.jdbcOperation();
					if ( jdbcSelect.dependsOnParameterBindings() ) {
						jdbcParameterBindings = createJdbcParameterBindings( localCopy, executionContext );
					}
					// If the translation depends on the limit or lock options, we have to rebuild the JdbcSelect
					// We could avoid this by putting the lock options into the cache key
					if ( !jdbcSelect.isCompatibleWith( jdbcParameterBindings, sqlOptions( queryOptions, localCopy.pagination() ) ) ) {
						final MutableObject<JdbcParameterBindings> mutableValue = new MutableObject<>();
						localCopy = buildInterpretation( sqm, domainParameterXref, executionContext, mutableValue );
						jdbcParameterBindings = mutableValue.get();
						setCacheableInterpretation( queryOptions, localCopy );
					}
				}
			}
		}
		else {
			// If the translation depends on parameter bindings or it isn't compatible with the current query options,
			// we have to rebuild the JdbcSelect, which is still better than having to translate from SQM to SQL AST again
			final var jdbcSelect = localCopy.jdbcOperation();
			if ( jdbcSelect.dependsOnParameterBindings() ) {
				jdbcParameterBindings = createJdbcParameterBindings( localCopy, executionContext );
			}
			// If the translation depends on the limit or lock options, we have to rebuild the JdbcSelect
			// We could avoid this by putting the lock options into the cache key
			if ( !jdbcSelect.isCompatibleWith( jdbcParameterBindings, sqlOptions( queryOptions, localCopy.pagination() ) ) ) {
				final MutableObject<JdbcParameterBindings> mutableValue = new MutableObject<>();
				localCopy = buildInterpretation( sqm, domainParameterXref, executionContext, mutableValue );
				jdbcParameterBindings = mutableValue.get();
				setCacheableInterpretation( queryOptions, localCopy );
			}
		}

		if ( jdbcParameterBindings == null ) {
			jdbcParameterBindings = createJdbcParameterBindings( localCopy, executionContext );
		}

		return interpreter.interpret(
				context,
				executionContext,
				localCopy,
				jdbcParameterBindings,
				preFlushed
		);
	}

	private CacheableSqmInterpretation<SelectStatement, JdbcSelect> getCacheableInterpretation(QueryOptions options) {
		if ( options.isScrollExecution() ) {
			return cacheableScrollSqmInterpretation;
		}
		else {
			return options.peekOriginalLimit().isEmpty()
					? cacheableSqmInterpretationWithoutLimit
					: cacheableSqmInterpretation;
		}
	}

	private void setCacheableInterpretation(
			QueryOptions options,
			CacheableSqmInterpretation<SelectStatement, JdbcSelect> interpretation
	) {
		if ( options.isScrollExecution() ) {
			cacheableScrollSqmInterpretation = interpretation;
		}
		else if ( options.peekOriginalLimit().isEmpty() ) {
			cacheableSqmInterpretationWithoutLimit = interpretation;
		}
		else {
			cacheableSqmInterpretation = interpretation;
		}
	}

	// For Hibernate Reactive
	protected JdbcParameterBindings createJdbcParameterBindings(
			CacheableSqmInterpretation<SelectStatement, JdbcSelect> sqmInterpretation,
			DomainQueryExecutionContext executionContext) {
		return SqmUtil.createJdbcParameterBindings(
				executionContext.getQueryParameterBindings(),
				sqmInterpretation.parameterXrefOr( domainParameterXref ),
				sqmInterpretation.jdbcParamsXref(),
				new SqmParameterMappingModelResolutionAccess() {
					//this is pretty ugly!
					@Override @SuppressWarnings("unchecked")
					public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
						return (MappingModelExpressible<T>)
								sqmInterpretation.sqmParameterMappingModelTypes()
										.get(parameter);
					}
				},
				executionContext.getSession()
		);
	}

	// For Hibernate Reactive
	protected static CacheableSqmInterpretation<SelectStatement, JdbcSelect> buildInterpretation(
			SqmSelectStatement<?> sqm,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext executionContext,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer) {
		final var session = executionContext.getSession();
		final var sessionFactory = session.getFactory();
		final var queryOptions = executionContext.getQueryOptions();

		domainParameterXref = domainParameterXref.forTranslation();
		final var sqmTranslator =
				sessionFactory.getQueryEngine().getSqmTranslatorFactory()
						.createSelectTranslator(
								new SqmTranslationRequest.Select(
										sqm,
										queryOptions,
										domainParameterXref,
										executionContext.getQueryParameterBindings(),
										executionContext.getSession().getLoadQueryInfluencers(),
										sessionFactory.getSqlTranslationEngine(),
										true,
										executionContext.getResultType()
								)
						);
		final var sqmInterpretation = sqmTranslator.translate();
		final boolean requiresListForScroll = queryOptions.isScrollExecution()
				&& ( sqm.usesDistinct() && identifiesFetchedRows( sqm )
						&& containsCollectionFetches( sqmInterpretation.getSqlAst() )
						|| sqmInterpretation.getPagination() == SqmPagination.MEMORY
								&& SqmResultPage.requiresResultCount( sqm, executionContext )
						|| !CollectionFetchScrollValidator.prepare( sqmInterpretation, sqm, executionContext ) );

		final var selectTranslator =
				sessionFactory.getJdbcServices().getJdbcEnvironment()
						.getSqlAstTranslatorFactory()
						.buildTranslator( new SqlAstTranslationRequest.Select( sessionFactory, sqmInterpretation.getSqlAst() ) );

		final var jdbcParamsXref =
				generateJdbcParamsXref( domainParameterXref, sqmInterpretation::getJdbcParamsBySqmParam );

		final var jdbcParameterBindings = SqmUtil.createJdbcParameterBindings(
				executionContext.getQueryParameterBindings(),
				domainParameterXref,
				jdbcParamsXref,
				new SqmParameterMappingModelResolutionAccess() {
					@Override @SuppressWarnings("unchecked")
					public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
						return (MappingModelExpressible<T>)
								sqmInterpretation.getSqmParameterMappingModelTypeResolutions().get( parameter );
					}
				},
				session
		);
		firstJdbcParameterBindingsConsumer.set( jdbcParameterBindings );
		return new CacheableSqmInterpretation<>(
				sqmInterpretation.getSqlAst(),
				selectTranslator.translate(
						jdbcParameterBindings,
						sqlOptions( queryOptions, sqmInterpretation.getPagination() )
				),
				jdbcParamsXref,
				sqmInterpretation.getSqmParameterMappingModelTypeResolutions(),
				domainParameterXref,
				requiresListForScroll,
				sqmInterpretation.getPagination(),
				!queryOptions.peekOriginalLimit().isEmpty()
		);
	}

	private static QueryOptions sqlOptions(QueryOptions options, SqmPagination pagination) {
		return pagination == SqmPagination.MEMORY || pagination == SqmPagination.DERIVED_TABLE
				? omitSqlQueryOptions( options, true, false )
				: options;
	}

	private DomainQueryExecutionContext executionContext(
			DomainQueryExecutionContext context,
			CacheableSqmInterpretation<SelectStatement, JdbcSelect> interpretation
	) {
		final var original = context.getQueryOptions();
		final var pagination = interpretation.pagination();
		final var sqlOptions = sqlOptions( original, pagination );
		final var options = pagination == SqmPagination.MEMORY
				? new DelegatingQueryOptions( sqlOptions ) {
					@Override
					public Boolean isLimitInMemoryEnabled() {
						return TRUE;
					}

					@Override
					public Limit peekOriginalLimit() {
						return original.isScrollExecution()
								? SqmResultPage.limit( sqm, domainParameterXref, context, 0 )
								: original.peekOriginalLimit();
					}
				}
				: sqlOptions;
		return options == original ? context : new DelegatingDomainQueryExecutionContext( context ) {
			@Override
			public QueryOptions getQueryOptions() {
				return options;
			}
		};
	}

	private static void checkPagination(
			DomainQueryExecutionContext context,
			CacheableSqmInterpretation<SelectStatement, JdbcSelect> interpretation
	) {
		// Without an explicit request, MEMORY denotes the fallback for collection fetches.
		if ( interpretation.pagination() == SqmPagination.MEMORY
				&& context.getQueryOptions().isLimitInMemoryEnabled() != TRUE ) {
			if ( context.getSession().getFactory().getSessionFactoryOptions()
					.isFailOnPaginationOverCollectionFetchEnabled() ) {
				throw new HibernateException(
						"setFirstResult() or setMaxResults() specified with collection fetch join "
								+ "(in-memory pagination was about to be applied, but '"
								+ FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH + "' is enabled)"
				);
			}
			QUERY_MESSAGE_LOGGER.firstOrMaxResultsSpecifiedWithCollectionFetch();
		}
	}

	private interface SqmInterpreter<T, X> {
		T interpret(
				X context,
				DomainQueryExecutionContext executionContext,
				CacheableSqmInterpretation<SelectStatement, JdbcSelect> sqmInterpretation,
				JdbcParameterBindings jdbcParameterBindings,
				boolean skipPreFlush);
	}

	private static class MySqmJdbcExecutionContextAdapter extends SqmJdbcExecutionContextAdapter {
		private final SubselectFetch.RegistrationHandler subSelectFetchKeyHandler;
		private final String hql;

		public MySqmJdbcExecutionContextAdapter(
				DomainQueryExecutionContext executionContext,
				JdbcSelect jdbcSelect,
				SubselectFetch.RegistrationHandler subSelectFetchKeyHandler,
				String hql) {
			super( executionContext, jdbcSelect );
			this.subSelectFetchKeyHandler = subSelectFetchKeyHandler;
			this.hql = hql;
		}

		@Override
		public void registerLoadingEntityHolder(EntityHolder holder) {
			subSelectFetchKeyHandler.addKey( holder );
		}

		@Override
		public String getQueryIdentifier(String sql) {
			return CRITERIA_HQL_STRING.equals( hql ) ? "[CRITERIA] " + sql : hql;
		}
	}
}
