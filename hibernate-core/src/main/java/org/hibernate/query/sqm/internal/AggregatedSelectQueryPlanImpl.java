package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.ScrollMode;
import org.hibernate.ScrollableResults;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.internal.DelegatingDomainQueryExecutionContext;
import org.hibernate.query.spi.DelegatingQueryOptions;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.Limit;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.SelectQueryPlan;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPathWrapper;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectableNode;
import org.hibernate.sql.results.spi.ResultsConsumer;
import org.hibernate.sql.results.spi.SingleResultConsumer;

import static java.lang.Boolean.TRUE;
import static java.util.Collections.emptyList;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.OFFSET;
import static org.hibernate.query.sqm.tree.spi.SqmJoinType.FULL;
import static org.hibernate.query.sqm.tree.spi.SqmJoinType.RIGHT;

/**
 * The plan for a query with an unmapped polymorphic reference. The query is
 * split into one query for each mapped implementor of the referenced type,
 * and the results of those queries are concatenated.
 * <p>
 * Pagination applies to the concatenated results, and never to the results
 * of the individual queries. So the given statement is the original query,
 * with its offset and fetch clause, whereas those clauses must already have
 * been removed from the statements of the aggregated plans.
 * <p>
 * When rows correspond to results, the remaining offset and limit apply to the
 * individual plan, in its derived table when it fetches collections. A count is
 * only needed when the offset skips all its results, to locate the page in the
 * following plans without loading the skipped entities. Other query shapes
 * retain pagination over their assembled results.
 *
 * @author Steve Ebersole
 */
public class AggregatedSelectQueryPlanImpl<R> implements SelectQueryPlan<R> {
	private final SelectQueryPlan<R>[] aggregatedQueryPlans;
	private final SqmSelectStatement<?>[] aggregatedStatements;
	private final SqmSelectStatement<?> statement;
	private final DomainParameterXref domainParameterXref;
	private final SelectQueryPlan<Long>[] countQueryPlans;
	private final boolean producesOneResultPerRoot;
	private final boolean explicitCollectionFetches;
	private final boolean countable;
	@Nullable
	private final Class<?> deduplicatedEntityType;

	@SuppressWarnings("unchecked")
	public AggregatedSelectQueryPlanImpl(
			@Nonnull SelectQueryPlan<R>[] aggregatedQueryPlans,
			@Nonnull SqmSelectStatement<?>[] aggregatedStatements,
			@Nonnull SqmSelectStatement<?> statement,
			@Nonnull DomainParameterXref domainParameterXref) {
		this.aggregatedQueryPlans = aggregatedQueryPlans;
		this.aggregatedStatements = aggregatedStatements;
		this.statement = statement;
		this.domainParameterXref = domainParameterXref;
		countQueryPlans = new SelectQueryPlan[aggregatedStatements.length];
		producesOneResultPerRoot = statement.producesOneResultPerRoot();
		explicitCollectionFetches = statement.containsCollectionFetches();
		countable = canCountRows( statement, explicitCollectionFetches );
		deduplicatedEntityType = deduplicatedEntityType( statement );
	}

	private static boolean canCountRows(SqmSelectStatement<?> statement, boolean collectionFetches) {
		final var spec = statement.getQuerySpec();
		if ( !spec.getGroupingExpressions().isEmpty() || spec.getHavingClausePredicate() != null ) {
			return false;
		}
		if ( collectionFetches ) {
			for ( var root : spec.getFromClause().getRoots() ) {
				if ( hasRightOrFullJoin( root ) ) {
					// Such joins may return null roots. The distinct-root count
					// ignores those results, so skip them in the assembled list.
					return false;
				}
			}
		}
		for ( var selection : spec.getSelectClause().getSelections() ) {
			if ( !canRemoveFromCount( selection.getSelectableNode() ) ) {
				return false;
			}
		}
		for ( var order : spec.getSortSpecifications() ) {
			if ( !canRemoveFromCount( order.getSortExpression() ) ) {
				return false;
			}
		}
		return true;
	}

	private static boolean hasRightOrFullJoin(SqmFrom<?, ?> from) {
		for ( var join : from.getSqmJoins() ) {
			if ( join.getSqmJoinType() == RIGHT || join.getSqmJoinType() == FULL || hasRightOrFullJoin( join ) ) {
				return true;
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			if ( hasRightOrFullJoin( treat ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean canRemoveFromCount(SqmSelectableNode<?> node) {
		if ( node instanceof SqmPath<?> path ) {
			for ( var current = path; current != null; current = current.getLhs() ) {
				if ( current instanceof SqmPathWrapper<?, ?> ) {
					return false;
				}
				if ( current instanceof SqmFrom<?, ?> ) {
					return true;
				}
				if ( current.getNodeType() instanceof EntityDomainType<?>
						|| current instanceof SqmPluralValuedSimplePath<?> ) {
					// Removing a selection or ordering must not remove an implicit join
					// which qualifies or multiplies the rows of the original query.
					return false;
				}
			}
			return true;
		}
		else if ( node instanceof SqmLiteral<?> || node instanceof SqmParameter<?>
				|| node instanceof SqmAliasedNodeRef ref && ref.getNavigablePath() == null ) {
			return true;
		}
		else {
			// Unwrap compound selections, but retain the fallback for other
			// expressions, including aggregates which form an implicit group.
			final boolean[] removable = { true };
			node.visitSubSelectableNodes( subnode -> {
				if ( subnode == node || !canRemoveFromCount( subnode ) ) {
					removable[0] = false;
				}
			} );
			return removable[0];
		}
	}

	/**
	 * The entity type selected by the given query, if duplicate results might be
	 * removed from its list of results, which then has fewer elements than the
	 * query returns rows.
	 */
	@Nullable
	private static Class<?> deduplicatedEntityType(@Nonnull SqmSelectStatement<?> statement) {
		if ( !statement.producesUniqueResults() ) {
			final var selections = statement.getQuerySpec().getSelectClause().getSelections();
			if ( selections.size() == 1
					&& selections.get( 0 ).getSelectableNode().getNodeType()
							instanceof EntityDomainType<?> entityType ) {
				return entityType.getJavaType();
			}
		}
		return null;
	}

	/**
	 * Whether a limit on the rows read by an aggregated plan is a limit on its
	 * results. For a query which fetches collections, those are the rows of the
	 * derived table over its root entity, on a dialect which is able to paginate
	 * in a derived table. Otherwise, duplicates are only ever removed from a list
	 * of entities, and never when each entity is packaged in an array, tuple, or
	 * other object.
	 */
	private boolean resultsMatchRows(
			@Nonnull DomainQueryExecutionContext executionContext,
			boolean collectionFetches) {
		if ( collectionFetches ) {
			// The collections of an aggregated statement might be fetched by a fetch
			// profile which the caller knows nothing of, and so the caller does not
			// ask for pagination in memory when there is no such derived table
			return producesOneResultPerRoot
				&& executionContext.getSession().getFactory().getJdbcServices().getDialect()
						.getSubquerySupport().supports( OFFSET );
		}
		else if ( deduplicatedEntityType == null ) {
			return true;
		}
		else {
			final var resultType = executionContext.getResultType();
			return resultType != null && !resultType.isAssignableFrom( deduplicatedEntityType );
		}
	}

	/**
	 * Whether the given aggregated statement fetches a collection, by way of
	 * a join fetch, an entity graph, or a fetch profile of one of its entities.
	 */
	private boolean containsCollectionFetches(
			@Nonnull SqmSelectStatement<?> aggregatedStatement,
			@Nonnull DomainQueryExecutionContext executionContext) {
		return explicitCollectionFetches
			|| AppliedGraphs.containsCollectionFetches( executionContext.getQueryOptions() )
			|| AppliedFetchProfiles.containsCollectionFetches(
					aggregatedStatement,
					executionContext.getSession().getLoadQueryInfluencers()
			);
	}

	@Override
	public <T> T executeQuery(DomainQueryExecutionContext executionContext, ResultsConsumer<T, R> resultsConsumer) {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<R> performList(DomainQueryExecutionContext executionContext) {
		final var queryOptions = executionContext.getQueryOptions();
		if ( queryOptions.isLimitInMemoryEnabled() == TRUE ) {
			// The caller applies the pagination to the complete results
			return performList( executionContext, false, 0, null );
		}
		// The caller hides the limit of the query options from the SQL translator
		// when the query fetches collections and paginates in a derived table
		final var limit = queryOptions.peekOriginalLimit();
		if ( !limit.isEmpty() ) {
			// As in the SQL translator, a limit set via the query options
			// replaces both the offset and the fetch clause of the query
			return performList( executionContext, true, limit.getFirstRowJpa(), limit.getMaxRows() );
		}
		final var queryPart = statement.getQueryPart();
		final var offset = value( queryPart.getOffsetExpression(), executionContext );
		final var fetch = value( queryPart.getFetchExpression(), executionContext );
		final int firstRow = offset == null ? 0 : offset.intValue();
		if ( fetch == null ) {
			return performList( executionContext, offset != null, firstRow, null );
		}
		// There is no ordering of the concatenated results, and so no ties
		return switch ( queryPart.getFetchClauseType() ) {
			case ROWS_ONLY, ROWS_WITH_TIES -> performList( executionContext, true, firstRow, fetch.intValue() );
			case PERCENT_ONLY, PERCENT_WITH_TIES -> {
				// A percentage of the results cannot be resolved without reading them all
				final var results = performList( executionContext, false, 0, null );
				final int maxRows = (int) Math.ceil( results.size() * fetch.doubleValue() / 100d );
				final int first = Math.min( firstRow, results.size() );
				final int last = (int) Math.min( (long) first + maxRows, results.size() );
				yield new ArrayList<>( results.subList( first, last ) );
			}
		};
	}

	/**
	 * @param paginated whether the query is paginated at all, whatever the values
	 *                  of its offset and limit happen to be, since the SQL of an
	 *                  aggregated plan is cached, and must not depend on them
	 */
	private List<R> performList(
			@Nonnull DomainQueryExecutionContext executionContext,
			boolean paginated,
			int firstRow,
			@Nullable Integer maxRows) {
		if ( maxRows != null && maxRows == 0 ) {
			return emptyList();
		}
		final List<R> results = new ArrayList<>();
		int rowsToSkip = firstRow;
		for ( int i = 0; i < aggregatedQueryPlans.length; i++ ) {
			final boolean collectionFetches = containsCollectionFetches( aggregatedStatements[i], executionContext );
			// Some dialects render the sum of the offset and the limit, which must
			// not overflow, so then the offset is skipped in the list of results
			final int sqlOffset = rowsToSkip > 0 && countable
					&& resultsMatchRows( executionContext, collectionFetches )
					&& executionContext.getQueryOptions().getResultListTransformer() == null
					&& ( maxRows == null || (long) rowsToSkip + maxRows <= Integer.MAX_VALUE )
							? rowsToSkip : 0;
			final long rowsToRead = maxRows == null ? -1 : (long) rowsToSkip - sqlOffset + maxRows - results.size();
			final var list = aggregatedQueryPlans[i].performList(
					aggregatedExecutionContext( executionContext, collectionFetches, paginated, sqlOffset, rowsToRead )
			);
			if ( sqlOffset > 0 ) {
				if ( list.isEmpty() ) {
					rowsToSkip -= (int) Math.min( rowsToSkip, countRows( i, executionContext ) );
					continue;
				}
				rowsToSkip = 0;
			}
			final int size = list.size();
			if ( size <= rowsToSkip ) {
				rowsToSkip -= size;
			}
			else {
				final int last = rowsToRead < 0 ? size : (int) Math.min( rowsToRead, size );
				results.addAll( list.subList( rowsToSkip, last ) );
				rowsToSkip = 0;
				if ( maxRows != null && results.size() >= maxRows ) {
					break;
				}
			}
		}
		return results;
	}

	private long countRows(int index, DomainQueryExecutionContext executionContext) {
		final var countContext = new DelegatingDomainQueryExecutionContext( executionContext ) {
			@Override
			public QueryOptions getQueryOptions() {
				return QueryOptions.NONE;
			}

			@Override
			public Class<?> getResultType() {
				return Long.class;
			}
		};
		return countQueryPlan( index ).executeQuery( countContext, SingleResultConsumer.instance() );
	}

	private synchronized SelectQueryPlan<Long> countQueryPlan(int index) {
		var plan = countQueryPlans[index];
		if ( plan == null ) {
			final SqmSelectStatement<Long> countStatement;
			if ( explicitCollectionFetches ) {
				// Keep the qualification of inner fetch joins, but count each root
				// once regardless of how many collection rows those joins produce.
				final var copy = aggregatedStatements[index].copy( SqmCopyContext.noParamCopyContext() );
				copy.getQuerySpec().setDistinct( false );
				for ( var root : copy.getQuerySpec().getFromClause().getRoots() ) {
					clearFetches( root );
				}
				countStatement = copy.createCountQuery();
				final var spec = countStatement.getQuerySpec();
				spec.getSelectClause().setSelection( countStatement.nodeBuilder().countDistinct(
						spec.getFromClause().getRoots().get( 0 )
				) );
			}
			else {
				countStatement = aggregatedStatements[index].createCountQuery();
			}
			plan = new ConcreteSqmSelectQueryPlan<>(
					countStatement,
					countStatement.toHqlString(),
					domainParameterXref,
					Long.class,
					null,
					QueryOptions.NONE
			);
			countQueryPlans[index] = plan;
		}
		return plan;
	}

	private static void clearFetches(SqmFrom<?, ?> from) {
		for ( var join : from.getSqmJoins() ) {
			if ( join instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
				attributeJoin.clearFetched();
			}
			clearFetches( join );
		}
		for ( var treat : from.getSqmTreats() ) {
			clearFetches( treat );
		}
	}

	/**
	 * An execution context for an aggregated plan which reads the remaining page, as
	 * long as each of its results corresponds to exactly one of the limited rows.
	 */
	private DomainQueryExecutionContext aggregatedExecutionContext(
			@Nonnull DomainQueryExecutionContext executionContext,
			boolean collectionFetches,
			boolean paginated,
			int firstRow,
			long rowsToRead) {
		final var queryOptions = executionContext.getQueryOptions();
		final Limit limit;
		if ( rowsToRead >= 0 && rowsToRead <= Integer.MAX_VALUE
				&& resultsMatchRows( executionContext, collectionFetches )
				&& queryOptions.getResultListTransformer() == null ) {
			limit = new Limit( firstRow, (int) rowsToRead );
		}
		else if ( firstRow > 0 ) {
			limit = new Limit( firstRow, null );
		}
		else if ( paginated && collectionFetches ) {
			// The derived table is not limited, but the SQL of the aggregated
			// plan is cached, and must not depend on which page is requested
			limit = new Limit( 0, null );
		}
		else {
			limit = Limit.NONE;
		}
		if ( limit.isEmpty() && queryOptions.getLimit().isEmpty() && queryOptions.peekOriginalLimit().isEmpty() ) {
			return executionContext;
		}
		// A query which fetches collections reads the limit of its derived table
		// from the original limit, and the SQL translator must not see a limit,
		// since it would apply it to the joined rows
		final var translatedLimit = collectionFetches ? Limit.NONE : limit;
		final var aggregatedQueryOptions = new DelegatingQueryOptions( queryOptions ) {
			@Override
			@Nonnull
			public Limit getLimit() {
				return translatedLimit;
			}

			@Override
			@Nonnull
			public Limit peekOriginalLimit() {
				return limit;
			}

			@Override
			@Nonnull
			public Limit getEffectiveLimit() {
				return limit;
			}

			@Override
			@Nullable
			public Integer getFirstRow() {
				return translatedLimit.getFirstRow();
			}

			@Override
			@Nullable
			public Integer getMaxRows() {
				return translatedLimit.getMaxRows();
			}

			@Override
			public boolean hasLimit() {
				return !translatedLimit.isEmpty();
			}
		};
		return new DelegatingDomainQueryExecutionContext( executionContext ) {
			@Override
			@Nonnull
			public QueryOptions getQueryOptions() {
				return aggregatedQueryOptions;
			}
		};
	}

	@Nullable
	private Number value(
			@Nullable SqmExpression<? extends Number> expression,
			@Nonnull DomainQueryExecutionContext executionContext) {
		if ( expression == null ) {
			return null;
		}
		else if ( expression instanceof SqmLiteral<? extends Number> literal ) {
			return literal.getLiteralValue();
		}
		else if ( expression instanceof SqmParameter<? extends Number> parameter ) {
			return (Number) executionContext.getQueryParameterBindings()
					.getBinding( domainParameterXref.getQueryParameter( parameter ) )
					.getBindValue();
		}
		else {
			throw new IllegalArgumentException( "Not a literal or parameter: " + expression );
		}
	}

	@Override
	@Nullable
	public ScrollableResults<R> performScroll(ScrollMode scrollMode, DomainQueryExecutionContext executionContext) {
		// The concatenated results cannot be read incrementally,
		// so the caller must fall back to the list of results
		return null;
	}
}
