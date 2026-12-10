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
import org.hibernate.query.sqm.sql.spi.SqmPagination;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPathWrapper;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectableNode;
import org.hibernate.sql.results.spi.ResultsConsumer;
import org.hibernate.sql.results.spi.SingleResultConsumer;

import static java.lang.Boolean.TRUE;
import static java.util.Collections.emptyList;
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
	private final ConcreteSqmSelectQueryPlan<R>[] aggregatedQueryPlans;
	private final SqmSelectStatement<?>[] aggregatedStatements;
	private final SqmSelectStatement<?> statement;
	private final DomainParameterXref domainParameterXref;
	private final SelectQueryPlan<Long>[] countQueryPlans;
	private final boolean producesOneResultPerRoot;
	private final boolean countable;
	@Nullable
	private final Class<?> deduplicatedEntityType;

	@SuppressWarnings("unchecked")
	public AggregatedSelectQueryPlanImpl(
			@Nonnull ConcreteSqmSelectQueryPlan<R>[] aggregatedQueryPlans,
			@Nonnull SqmSelectStatement<?>[] aggregatedStatements,
			@Nonnull SqmSelectStatement<?> statement,
			@Nonnull DomainParameterXref domainParameterXref
	) {
		this.aggregatedQueryPlans = aggregatedQueryPlans;
		this.aggregatedStatements = aggregatedStatements;
		this.statement = statement;
		this.domainParameterXref = domainParameterXref;
		countQueryPlans = new SelectQueryPlan[aggregatedStatements.length];
		producesOneResultPerRoot = statement.producesOneResultPerRoot();
		final boolean explicitCollectionFetches = statement.containsCollectionFetches();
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
	 * derived table over its root entity, after a successful rewrite.
	 * Otherwise, duplicates are only ever removed from a list
	 * of entities, and never when each entity is packaged in an array, tuple, or
	 * other object.
	 */
	private boolean resultsMatchRows(
			@Nonnull DomainQueryExecutionContext executionContext,
			ConcreteSqmSelectQueryPlan.PreparedList<R> prepared
	) {
		if ( prepared.pagination() == SqmPagination.MEMORY ) {
			return false;
		}
		else if ( prepared.pagination() == SqmPagination.DERIVED_TABLE ) {
			return producesOneResultPerRoot;
		}
		else if ( deduplicatedEntityType == null ) {
			return true;
		}
		else {
			final var resultType = executionContext.getResultType();
			return resultType != null && !resultType.isAssignableFrom( deduplicatedEntityType );
		}
	}

	@Override
	public <T> T executeQuery(DomainQueryExecutionContext executionContext, ResultsConsumer<T, R> resultsConsumer) {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<R> performList(DomainQueryExecutionContext executionContext) {
		if ( executionContext.getQueryOptions().getEffectiveLimit().getMaxRowsJpa() == 0 ) {
			return emptyList();
		}
		if ( executionContext.getQueryOptions().isLimitInMemoryEnabled() == TRUE
				|| SqmResultPage.requiresResultCount( statement, executionContext ) ) {
			final var results = performList( executionContext, 0, null );
			return SqmResultPage.slice(
					results,
					SqmResultPage.limit( statement, domainParameterXref, executionContext, results.size() )
			);
		}
		final var limit = SqmResultPage.limit( statement, domainParameterXref, executionContext, 0 );
		return performList( executionContext, limit.getFirstRowJpa(), limit.getMaxRows() );
	}

	private List<R> performList(
			@Nonnull DomainQueryExecutionContext executionContext,
			int firstRow,
			@Nullable Integer maxRows
	) {
		if ( maxRows != null && maxRows == 0 ) {
			return emptyList();
		}
		final List<R> results = new ArrayList<>();
		int rowsToSkip = firstRow;
		for ( int i = 0; i < aggregatedQueryPlans.length; i++ ) {
			// Prepare the requested child page before deciding whether its SQL rows
			// correspond to results. Fetch graphs and profiles are already resolved.
			int sqlOffset = rowsToSkip > 0 && countable
					&& executionContext.getQueryOptions().getResultListTransformer() == null
					&& ( maxRows == null || (long) rowsToSkip + maxRows <= Integer.MAX_VALUE )
							? rowsToSkip : 0;
			long rowsToRead = maxRows == null ? -1 : (long) rowsToSkip - sqlOffset + maxRows - results.size();
			final var childContext = aggregatedExecutionContext( executionContext, sqlOffset, rowsToRead );
			var prepared = aggregatedQueryPlans[i].prepareList( childContext );
			boolean applyChildPagination = true;
			if ( !childContext.getQueryOptions().getLimit().isEmpty()
					&& !resultsMatchRows( executionContext, prepared ) ) {
				sqlOffset = 0;
				rowsToRead = maxRows == null ? -1 : (long) rowsToSkip + maxRows - results.size();
				if ( prepared.pagination() == SqmPagination.MEMORY ) {
					// The SQL already reads the complete results. The aggregate plan
					// applies the page, so the child must not slice them again.
					applyChildPagination = false;
				}
				else {
					prepared = aggregatedQueryPlans[i].prepareList(
							aggregatedExecutionContext( executionContext, 0, -1 )
					);
				}
			}
			final var list = prepared.performList( applyChildPagination );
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
			final var countStatement = aggregatedStatements[index].createCountQuery();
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

	private DomainQueryExecutionContext aggregatedExecutionContext(
			DomainQueryExecutionContext executionContext,
			int firstRow,
			long rowsToRead
	) {
		final var options = executionContext.getQueryOptions();
		final var limit = options.getResultListTransformer() == null
				? new Limit(
						firstRow == 0 ? null : firstRow,
						rowsToRead >= 0 && rowsToRead <= Integer.MAX_VALUE ? (int) rowsToRead : null
				)
				: Limit.NONE;
		final var childOptions = new DelegatingQueryOptions( options ) {
			@Override
			public Limit getLimit() {
				return limit;
			}

			@Override
			public Limit peekOriginalLimit() {
				return limit;
			}

			@Override
			public Limit getEffectiveLimit() {
				return limit;
			}

			@Override
			public Integer getFirstRow() {
				return limit.getFirstRow();
			}

			@Override
			public Integer getMaxRows() {
				return limit.getMaxRows();
			}

			@Override
			public boolean hasLimit() {
				return !limit.isEmpty();
			}
		};
		return new DelegatingDomainQueryExecutionContext( executionContext ) {
			@Override
			public QueryOptions getQueryOptions() {
				return childOptions;
			}
		};
	}

	@Override
	@Nullable
	public ScrollableResults<R> performScroll(ScrollMode scrollMode, DomainQueryExecutionContext executionContext) {
		// The concatenated results cannot be read incrementally,
		// so the caller must fall back to the list of results
		return null;
	}
}
