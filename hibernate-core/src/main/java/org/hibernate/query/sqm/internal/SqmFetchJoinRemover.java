package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.domain.SqmTreatedFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSubQuery;
import org.hibernate.spi.NavigablePath;

import static org.hibernate.query.sqm.tree.spi.SqmJoinType.INNER;
import static org.hibernate.query.sqm.tree.spi.SqmJoinType.LEFT;

/// Removes fetch joins from count and existence queries. An inner collection
/// fetch still filters its owner, but must not multiply the owner's results.
public final class SqmFetchJoinRemover {
	private final SqmSelectStatement<?> statement;
	private final SqmQuerySpec<?> querySpec;
	private final Set<NavigablePath> references = new HashSet<>();
	private boolean retainsCollectionFetch;
	private final SqmPathVisitor visitor = new SqmPathVisitor( path -> references.add( path.getNavigablePath() ) );

	private SqmFetchJoinRemover(SqmSelectStatement<?> statement, SqmQuerySpec<?> querySpec) {
		this.statement = statement;
		this.querySpec = querySpec;
	}

	/// Remove the fetch joins of every query of the given statement, wherever
	/// they may be removed, and make every other fetch join an ordinary join.
	///
	/// @return `true` if a fetch join of a collection could not be removed, and
	///         is now an ordinary join, whose rows repeat the owner
	public static boolean removeFetchJoins(SqmSelectStatement<?> statement) {
		return removeFetchJoins( statement, statement.getQueryPart() );
	}

	private static boolean removeFetchJoins(SqmSelectStatement<?> statement, SqmQueryPart<?> queryPart) {
		if ( queryPart instanceof SqmQuerySpec<?> querySpec ) {
			if ( querySpec.getRootList().stream().noneMatch( SqmFetchJoinRemover::hasFetchJoins ) ) {
				return false;
			}
			final var remover = new SqmFetchJoinRemover( statement, querySpec );
			remover.collectReferences();
			for ( var root : querySpec.getRootList() ) {
				remover.removeFetchJoins( root );
			}
			return remover.retainsCollectionFetch;
		}
		else {
			boolean retainsCollectionFetch = false;
			for ( var part : ( (SqmQueryGroup<?>) queryPart ).getQueryParts() ) {
				retainsCollectionFetch = removeFetchJoins( statement, part ) || retainsCollectionFetch;
			}
			return retainsCollectionFetch;
		}
	}

	private static boolean hasFetchJoins(SqmFrom<?, ?> from) {
		for ( var join : from.getSqmJoins() ) {
			if ( isFetched( join ) || hasFetchJoins( join ) ) {
				return true;
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			if ( hasFetchJoins( treat ) ) {
				return true;
			}
		}
		return false;
	}

	private void collectReferences() {
		visitor.visitSelectClause( querySpec.getSelectClause() );
		visitor.visitWhereClause( querySpec.getWhereClause() );
		visitor.visitHavingClause( querySpec.getHavingClausePredicate() );
		visitor.visitGroupByClause( querySpec.getGroupingExpressions() );
		visitor.visitOrderByClause( querySpec.getOrderByClause() );
		for ( var root : querySpec.getRootList() ) {
			collectJoinReferences( root );
		}
	}

	private void collectJoinReferences(SqmFrom<?, ?> from) {
		for ( var join : from.getSqmJoins() ) {
			if ( !isFetched( join ) ) {
				// An ordinary join makes its source collection part of the logical query.
				references.add( join.getNavigablePath() );
			}
			final var predicate = join.getJoinPredicate();
			if ( predicate != null ) {
				predicate.accept( visitor );
			}
			collectJoinReferences( join );
		}
		for ( var treat : from.getSqmTreats() ) {
			collectJoinReferences( treat );
		}
	}

	private <L, T> void removeFetchJoins(SqmFrom<L, T> from) {
		for ( var join : new ArrayList<>( from.getSqmJoins() ) ) {
			if ( isFetched( join ) ) {
				final var type = join.getSqmJoinType();
				final boolean required = type == INNER || hasInnerJoin( join );
				if ( ( type == INNER || type == LEFT ) && !isReferenced( join )
						&& ( isCollection( join ) || !required ) ) {
					if ( required ) {
						preserveExistence( from, join );
					}
					from.removeSqmJoin( join );
					continue;
				}
				clearFetched( join );
				retainsCollectionFetch = retainsCollectionFetch || isCollection( join );
			}
			removeFetchJoins( join );
		}
		for ( var treat : new ArrayList<>( from.getSqmTreats() ) ) {
			final boolean hadJoins = treat.getNumberOfJoins() > 0;
			removeFetchJoins( treat );
			if ( from instanceof SqmRoot<?> && hadJoins && treat.getNumberOfJoins() == 0 && !isReferenced( treat ) ) {
				// A treat which nothing uses any longer would restrict the root to the subtype.
				from.removeSqmTreat( treat );
			}
		}
	}

	/// A treated fetch join carries a fetch flag of its own.
	private static boolean isFetched(SqmFrom<?, ?> from) {
		if ( from instanceof SqmAttributeJoin<?, ?> attributeJoin && attributeJoin.isFetched() ) {
			return true;
		}
		for ( var treat : from.getSqmTreats() ) {
			if ( isFetched( treat ) ) {
				return true;
			}
		}
		return false;
	}

	private static void clearFetched(SqmFrom<?, ?> from) {
		if ( from instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
			attributeJoin.clearFetched();
		}
		for ( var treat : from.getSqmTreats() ) {
			clearFetched( treat );
		}
	}

	private static boolean isCollection(SqmJoin<?, ?> join) {
		return join instanceof SqmAttributeJoin<?, ?> attributeJoin
			&& attributeJoin.getAttribute().isCollection();
	}

	private boolean isReferenced(SqmFrom<?, ?> from) {
		for ( var path : references ) {
			if ( from.getNavigablePath().isParentOrEqual( path ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasInnerJoin(SqmFrom<?, ?> from) {
		for ( var join : from.getSqmJoins() ) {
			if ( join.getSqmJoinType() == INNER || hasInnerJoin( join ) ) {
				return true;
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			if ( hasInnerJoin( treat ) ) {
				return true;
			}
		}
		return false;
	}

	private <T> void preserveExistence(SqmFrom<?, T> owner, SqmJoin<T, ?> join) {
		final var subquery = statement.subquery( Integer.class );
		final var context = new NoParamSqmCopyContext() {
			@Override
			public boolean copyFetchedFlag() {
				return false;
			}
		};
		final var correlated = correlate( subquery, owner, context );
		correlated.addSqmJoin( join.copy( context ) );
		subquery.select( statement.nodeBuilder().literal( 1 ) );
		querySpec.applyPredicate( statement.nodeBuilder().exists( subquery ) );
	}

	private static <T> SqmFrom<?, T> correlate(SqmSubQuery<?> subquery, SqmFrom<?, T> owner, SqmCopyContext context) {
		final SqmFrom<?, T> correlated;
		if ( owner instanceof SqmTreatedFrom<?, ?, ?> ) {
			// A treat belongs to the path which it narrows, and so it is that path
			// which is correlated, and the correlation is then narrowed in turn.
			@SuppressWarnings("unchecked")
			final var treated = (SqmTreatedFrom<?, ? super T, T>) owner;
			correlated = correlateTreated( subquery, treated, context );
		}
		else {
			correlated = subquery.correlate( owner );
		}
		return context.registerCopy( owner, correlated );
	}

	@SuppressWarnings("unchecked")
	private static <R, T extends R> SqmFrom<?, T> correlateTreated(
			SqmSubQuery<?> subquery,
			SqmTreatedFrom<?, R, T> treated,
			SqmCopyContext context) {
		final var wrapped = (SqmFrom<?, R>) treated.getWrappedPath();
		final var correlated = context.registerCopy( wrapped, subquery.correlate( wrapped ) );
		return treated.getTreatTarget() instanceof EntityDomainType<T> entityType
				? correlated.treatAs( entityType, treated.getExplicitAlias() )
				: correlated.treatAs( treated.getTreatTarget().getJavaType(), treated.getExplicitAlias() );
	}
}
