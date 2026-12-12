package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.dialect.sql.ast.spi.SetOperationSupport;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.tree.spi.domain.AbstractSqmPluralJoin;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;

import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.OFFSET;

/// The SQM and dialect conditions for paginating collection fetches in a derived
/// table. SQL conversion checks these conditions against the resolved fetches
/// before preparing the rewrite.
public final class CollectionFetchPaginationHelper {
	private CollectionFetchPaginationHelper() {
	}

	/// When two successive pairs of literal pagination clauses apply to the
	/// same ordered results, both may be applied in memory. Keep them separate
	/// until execution, since query options replace only the outer pair.
	public static @Nullable SqmQueryGroup<?> nestedPage(SqmQueryPart<?> queryPart) {
		return queryPart instanceof SqmQueryGroup<?> outer
				&& outer.getQueryParts().size() == 1
				&& ( outer.isOrderByInherited() || outer.getSortSpecifications().isEmpty() )
				&& outer.getQueryParts().get( 0 ) instanceof SqmQueryGroup<?> inner
				&& inner.getQueryParts().size() == 1
				&& hasLiteralPagination( outer ) && hasLiteralPagination( inner )
						? inner : null;
	}

	private static boolean hasLiteralPagination(SqmQueryPart<?> part) {
		return part.getFetchClauseType() == FetchClauseType.ROWS_ONLY
			&& ( part.getOffsetExpression() != null || part.getFetchExpression() != null )
			&& ( part.getOffsetExpression() == null || part.getOffsetExpression() instanceof SqmLiteral<?> )
			&& ( part.getFetchExpression() == null || part.getFetchExpression() instanceof SqmLiteral<?> );
	}

	public static boolean isEligibleForDerivedTable(SqmQueryPart<?> queryPart, Dialect dialect) {
		return dialect.getSubquerySupport().supports( OFFSET )
			&& ( !isPercentFetch( queryPart ) || canRenderPercentFetchInSubquery( dialect ) )
			&& ( queryPart instanceof SqmQueryGroup<?> group
					? canPaginateQueryGroup( group, dialect )
					: canPaginateInDerivedTable( queryPart.getFirstQuerySpec() ) );
	}

	/// Whether the pagination of a query which fetches collections can be pushed
	/// into a derived table which holds the query without its fetched collections.
	private static boolean canPaginateInDerivedTable(@Nonnull SqmQuerySpec<?> querySpec) {
		return !ordersByPluralFetchBeforeOwner( querySpec );
	}

	/// Whether the pagination of a set operation whose operands fetch collections
	/// can be pushed into a derived table over the set operation of the rows of the
	/// root entity. That requires that every operand is a query without ordering or
	/// pagination of its own, which selects just its root, the same entity in every
	/// operand, and that the dialect allows a set operation in a subquery. The join
	/// fetches of the operands always agree, but for the types of the joins, which
	/// may only differ for a join which itself fetches a collection.
	private static boolean canPaginateQueryGroup(@Nonnull SqmQueryGroup<?> queryGroup, @Nonnull Dialect dialect) {
		return dialect.getSetOperationSupport().supports( SetOperationSupport.Capability.UNION_IN_SUBQUERY )
			&& getUnsupportedOperandsReason( queryGroup ) == null;
	}

	/// Why the operands of the given set operation, which fetch collections,
	/// can't be gathered in a derived table over the rows of the root entity,
	/// with the fetched collections joined outside it, or `null` if they can.
	///
	/// @see #canPaginateQueryGroup
	public static @Nullable String getUnsupportedOperandsReason(@Nonnull SqmQueryGroup<?> queryGroup) {
		return getUnsupportedOperandsReason( queryGroup, queryGroup.getFirstQuerySpec() );
	}

	private static @Nullable String getUnsupportedOperandsReason(
			@Nonnull SqmQueryGroup<?> queryGroup,
			@Nonnull SqmQuerySpec<?> firstQuerySpec
	) {
		final var firstRoot = firstQuerySpec.getSelectedRoot();
		if ( firstRoot == null ) {
			return "an operand does not select just a root entity";
		}
		for ( var queryPart : queryGroup.getQueryParts() ) {
			if ( queryPart.getOffsetExpression() != null
					|| queryPart.getFetchExpression() != null
					|| !queryPart.getSortSpecifications().isEmpty() ) {
				return "an operand is ordered or limited";
			}
			else if ( queryPart instanceof SqmQueryGroup<?> nestedQueryGroup ) {
				final String reason = getUnsupportedOperandsReason( nestedQueryGroup, firstQuerySpec );
				if ( reason != null ) {
					return reason;
				}
			}
			else {
				final var querySpec = queryPart.getFirstQuerySpec();
				final var root = querySpec.getSelectedRoot();
				if ( root == null ) {
					return "an operand does not select just a root entity";
				}
				else if ( !root.getEntityName().equals( firstRoot.getEntityName() ) ) {
					return "the operands select different entities";
				}
				else if ( !hasSameJoinTypesBelowCollectionFetches( firstRoot, root, false ) ) {
					return "the operands use different types of join to fetch an association"
							+ " of an element of a fetched collection";
				}
			}
		}
		return null;
	}

	/// The join which fetches a collection is moved to the outer query as it is in
	/// the first operand, along with every join below it. Its own type may differ
	/// between operands, since it always becomes a left join, each operand with an
	/// inner join keeping the effect of the join in a predicate of its own. But a
	/// join below it decides which elements belong to the fetched collection, and
	/// so the operands must agree on its type.
	private static boolean hasSameJoinTypesBelowCollectionFetches(
			@Nonnull SqmFrom<?, ?> firstFrom,
			@Nonnull SqmFrom<?, ?> from,
			boolean belowCollectionFetch
	) {
		// The operands have the same join fetches in the same order
		final var joins = from.getSqmJoins().iterator();
		for ( var firstJoin : firstFrom.getSqmJoins() ) {
			if ( firstJoin instanceof SqmAttributeJoin<?, ?> firstFetch && firstFetch.isFetched() ) {
				final var fetch = nextFetchJoin( joins );
				if ( fetch == null
						|| belowCollectionFetch && firstFetch.getSqmJoinType() != fetch.getSqmJoinType()
						|| !hasSameJoinTypesBelowCollectionFetches(
								firstFetch,
								fetch,
								belowCollectionFetch || firstFetch instanceof AbstractSqmPluralJoin<?, ?, ?>
						) ) {
					return false;
				}
			}
		}
		// Joins created on a treat() are registered on the treated path
		for ( var firstTreat : firstFrom.getSqmTreats() ) {
			for ( var treat : from.getSqmTreats() ) {
				if ( treat.getTreatTarget() == firstTreat.getTreatTarget()
						&& !hasSameJoinTypesBelowCollectionFetches( firstTreat, treat, belowCollectionFetch ) ) {
					return false;
				}
			}
		}
		return true;
	}

	private static @Nullable SqmAttributeJoin<?, ?> nextFetchJoin(@Nonnull Iterator<? extends SqmJoin<?, ?>> joins) {
		while ( joins.hasNext() ) {
			if ( joins.next() instanceof SqmAttributeJoin<?, ?> attributeJoin && attributeJoin.isFetched() ) {
				return attributeJoin;
			}
		}
		return null;
	}

	private static boolean isPercentFetch(SqmQueryPart<?> sqmQueryPart) {
		final var fetchClauseType = sqmQueryPart.getFetchClauseType();
		return fetchClauseType == FetchClauseType.PERCENT_ONLY
			|| fetchClauseType == FetchClauseType.PERCENT_WITH_TIES;
	}

	// Percent pagination needs native support or window function emulation.
	private static boolean canRenderPercentFetchInSubquery(Dialect dialect) {
		return dialect.getFetchClauseSupport().supports( FetchClauseType.PERCENT_ONLY )
			|| dialect.getWindowFunctionSupport().supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS );
	}

	private static Set<SqmPath<?>> collectNonPluralPaths(SqmFromClause fromClause) {
		final var nonPluralPaths = new HashSet<SqmPath<?>>();
		for ( var root : fromClause.getRoots() ) {
			collectPaths( root, nonPluralPaths );
		}
		return nonPluralPaths;
	}

	private static void collectPaths(@Nonnull SqmFrom<?, ?> from, @Nonnull HashSet<SqmPath<?>> paths) {
		paths.add( from );
		for ( var sqmJoin : from.getSqmJoins() ) {
			// A fetched plural join is moved out of the derived table, along
			// with every join below it, wherever it occurs in the from clause
			if ( !( sqmJoin instanceof AbstractSqmPluralJoin<?, ?, ?> pluralJoin && pluralJoin.isFetched() ) ) {
				collectPaths( sqmJoin, paths );
			}
		}
		for ( var sqmTreat : from.getSqmTreats() ) {
			collectPaths( sqmTreat, paths );
		}
	}

	// Ordering by an element of a fetched collection cannot be moved inside the derived table.
	private static boolean ordersByPluralFetchBeforeOwner(SqmQuerySpec<?> sqmQuerySpec) {
		final var allowedPaths = collectNonPluralPaths( sqmQuerySpec.getFromClause() );
		final var referencedPaths = new ArrayList<SqmPath<?>>();
		final var pathVisitor = new SqmPathVisitor( referencedPaths::add );
		boolean referencesPluralFetch = false;
		for ( var sortSpecification : sqmQuerySpec.getSortSpecifications() ) {
			referencedPaths.clear();
			final SqmExpression<?> sortExpression = sortSpecification.getSortExpression();
			if ( sortExpression instanceof SqmAliasedNodeRef aliasedNodeRef ) {
				final var sqmSelection =
						sqmQuerySpec.getSelectClause().getSelections().get( aliasedNodeRef.getPosition() - 1 );
				sqmSelection.accept( pathVisitor );
			}
			else {
				sortExpression.accept( pathVisitor );
			}
			for ( SqmPath<?> referencedPath : referencedPaths ) {
				if ( isPluralFetchPath( referencedPath, allowedPaths ) ) {
					referencesPluralFetch = true;
					break;
				}
				else {
					if ( referencesPluralFetch ) {
						return true;
					}
				}
			}
		}
		return referencesPluralFetch;
	}

	private static boolean isPluralFetchPath(SqmPath<?> referencedPath, Set<SqmPath<?>> allowedPaths) {
		if ( referencedPath instanceof SqmFrom<?,?> ) {
			return !allowedPaths.contains( referencedPath );
		}
		else {
			assert referencedPath.getLhs() != null;
			return !allowedPaths.contains( referencedPath.getLhs() );
		}
	}
}
