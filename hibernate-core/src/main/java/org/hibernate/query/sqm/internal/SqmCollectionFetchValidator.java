package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.metamodel.model.domain.EmbeddableDomainType;
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.spi.BaseSemanticQueryWalker;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.domain.SqmCorrelation;
import org.hibernate.query.sqm.tree.spi.domain.SqmElementAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmFkExpression;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexedCollectionAccessPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPathWrapper;
import org.hibernate.query.sqm.tree.spi.domain.SqmTreatedPath;
import org.hibernate.query.sqm.tree.spi.expression.SqmAggregateFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmOver;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmDerivedJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFunctionJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.select.SqmDynamicInstantiation;
import org.hibernate.query.sqm.tree.spi.select.SqmJpaCompoundSelection;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectableNode;
import org.hibernate.query.sqm.tree.spi.select.SqmSubQuery;

/// Rejects uses of a collection fetch which can discard elements of the collection.
public final class SqmCollectionFetchValidator {
	private SqmCollectionFetchValidator() {
	}

	public static void validate(SqmQuerySpec<?> querySpec) {
		boolean containsCollectionFetches = false;
		for ( var root : querySpec.getFromClause().getRoots() ) {
			containsCollectionFetches |= validateJoins( root, querySpec );
		}
		if ( !containsCollectionFetches ) {
			return;
		}
		new RestrictionVisitor( querySpec, "the where clause" )
				.visitWhereClause( querySpec.getWhereClause() );
		new RestrictionVisitor( querySpec, "the group by clause" )
				.visitGroupByClause( querySpec.getGroupByClauseExpressions() );
		new RestrictionVisitor( querySpec, "the having clause" )
				.visitHavingClause( querySpec.getHavingClausePredicate() );
		var aggregates = new BaseSemanticQueryWalker() {
			@Override
			public Object visitFunction(SqmFunction<?> function) {
				if ( function instanceof SqmAggregateFunction<?> ) {
					return function.accept( new RestrictionVisitor( querySpec, "an aggregate function" ) );
				}
				return super.visitFunction( function );
			}

			@Override
			public Object visitOver(SqmOver<?> over) {
				// A window function does not collapse the rows of the collection.
				return over;
			}

			@Override
			public Object visitSubQueryExpression(SqmSubQuery<?> subQuery) {
				// Aggregation in a separate query does not collapse the fetched rows.
				return subQuery;
			}
		};
		aggregates.visitSelectClause( querySpec.getSelectClause() );
		aggregates.visitOrderByClause( querySpec.getOrderByClause() );
	}

	private static boolean validateJoins(SqmFrom<?, ?> from, SqmQuerySpec<?> querySpec) {
		boolean containsCollectionFetches = false;
		if ( from instanceof SqmAttributeJoin<?, ?> attributeJoin
				&& attributeJoin.isFetched() && attributeJoin.getAttribute().isCollection() ) {
			containsCollectionFetches = true;
			if ( attributeJoin.getJoinPredicate() != null ) {
				throw incompleteCollection( attributeJoin, "a join predicate" );
			}
			if ( attributeJoin instanceof SqmTreatedPath<?, ?> ) {
				throw incompleteCollection( attributeJoin, "a treat() restriction" );
			}
		}
		for ( var join : from.getSqmJoins() ) {
			if ( join.getSqmJoinType() == SqmJoinType.INNER
					|| join.getSqmJoinType() == SqmJoinType.RIGHT
					|| join.getSqmJoinType() == SqmJoinType.CROSS ) {
				if ( !( join.getReferencedPathSource().getPathType() instanceof EmbeddableDomainType<?> ) ) {
					validatePath(
							join.getLhs(),
							"a dependent " + join.getSqmJoinType().getText() + " join"
					);
				}
				var restrictions = new RestrictionVisitor( querySpec, "a join predicate" );
				if ( join.getJoinPredicate() != null ) {
					join.getJoinPredicate().accept( restrictions );
				}
				if ( join instanceof SqmDerivedJoin<?> derivedJoin ) {
					derivedJoin.getQueryPart().accept( restrictions );
				}
				else if ( join instanceof SqmFunctionJoin<?> functionJoin ) {
					functionJoin.getFunction().accept( restrictions );
				}
			}
			containsCollectionFetches |= validateJoins( join, querySpec );
		}
		for ( var treat : from.getSqmTreats() ) {
			containsCollectionFetches |= validateJoins( treat, querySpec );
		}
		return containsCollectionFetches;
	}

	public static void validatePath(@Nullable SqmPath<?> path, String usage) {
		var fetch = findCollectionFetch( path );
		if ( fetch != null ) {
			throw incompleteCollection( fetch, usage );
		}
	}

	public static @Nullable SqmAttributeJoin<?, ?> findCollectionFetch(@Nullable SqmPath<?> path) {
		var current = path;
		while ( current != null ) {
			if ( current instanceof SqmAttributeJoin<?, ?> join
					&& join.isFetched() && join.getAttribute().isCollection() ) {
				return join;
			}
			var parent = current instanceof SqmPathWrapper<?, ?> wrapper
					? wrapper.getWrappedPath()
					: current.getLhs();
			if ( parent == current ) {
				return null;
			}
			current = parent;
		}
		return null;
	}

	private static SemanticException incompleteCollection(SqmAttributeJoin<?, ?> join, String usage) {
		return new SemanticException(
				"Query uses fetched collection '" + join.asLoggableText() + "' in " + usage
						+ ", which could result in an incomplete collection"
						+ "; use a separate join for restrictions or a left join for nested fetching",
				(String) null
		);
	}

	/// Also follows correlations inside subqueries, without confusing a separate
	/// join of the same association with the join which fetches the collection.
	private static class RestrictionVisitor extends SqmPathVisitor {
		private SqmQuerySpec<?> querySpec;
		private final String usage;

		RestrictionVisitor(SqmQuerySpec<?> querySpec, String usage) {
			super( path -> validatePath( path, usage ) );
			this.querySpec = querySpec;
			this.usage = usage;
		}

		@Override
		public Object visitQuerySpec(SqmQuerySpec<?> querySpec) {
			var previous = this.querySpec;
			this.querySpec = querySpec;
			try {
				return super.visitQuerySpec( querySpec );
			}
			finally {
				this.querySpec = previous;
			}
		}

		@Override
		public Object visitGroupByClause(List<SqmExpression<?>> expressions) {
			for ( var expression : expressions ) {
				if ( expression instanceof SqmAliasedNodeRef reference ) {
					var selections = new ArrayList<SqmSelectableNode<?>>();
					for ( var selection : querySpec.getSelectClause().getSelections() ) {
						collectSelectionItems( selection.getSelectableNode(), selections );
					}
					selections.get( reference.getPosition() - 1 ).accept( this );
				}
				else {
					expression.accept( this );
				}
			}
			return expressions;
		}

		private static void collectSelectionItems(
				SqmSelectableNode<?> node,
				List<SqmSelectableNode<?>> selections
		) {
			if ( node instanceof SqmDynamicInstantiation<?> || node instanceof SqmJpaCompoundSelection<?> ) {
				node.visitSubSelectableNodes( child -> collectSelectionItems( child, selections ) );
			}
			else {
				selections.add( node );
			}
		}

		@Override
		protected void consumeFromClauseRoot(SqmRoot<?> root) {
			validatePath( root, usage );
			super.consumeFromClauseRoot( root );
		}

		@Override
		protected void consumeExplicitJoin(SqmJoin<?, ?> join, boolean transitive) {
			validatePath( join, usage );
			super.consumeExplicitJoin( join, transitive );
		}

		@Override
		public Object visitCorrelation(SqmCorrelation<?, ?> correlation) {
			validatePath( correlation, usage );
			return correlation;
		}

		@Override
		public Object visitFkExpression(SqmFkExpression<?> expression) {
			validatePath( expression, usage );
			return expression;
		}

		@Override
		public Object visitIndexedPluralAccessPath(SqmIndexedCollectionAccessPath<?> path) {
			validatePath( path, usage );
			return path;
		}

		@Override
		public Object visitElementAggregateFunction(SqmElementAggregateFunction<?> path) {
			validatePath( path, usage );
			return path;
		}

		@Override
		public Object visitIndexAggregateFunction(SqmIndexAggregateFunction<?> path) {
			validatePath( path, usage );
			return path;
		}
	}
}
