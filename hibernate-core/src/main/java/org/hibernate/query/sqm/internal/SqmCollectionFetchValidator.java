package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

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

/// Validates collection fetch references and rejects ordinary joins which depend on fetch joins.
public final class SqmCollectionFetchValidator {
	private SqmCollectionFetchValidator() {
	}

	public static void validate(SqmQuerySpec<?> querySpec) {
		boolean containsFetches = false;
		for ( var root : querySpec.getFromClause().getRoots() ) {
			containsFetches |= validateJoins( root, querySpec );
		}
		if ( !containsFetches ) {
			return;
		}
		if ( querySpec.containsCollectionFetches() ) {
			validateCollectionReferences( querySpec );
		}
		new BaseSemanticQueryWalker() {
			@Override
			public Object visitQuerySpec(SqmQuerySpec<?> nestedQuerySpec) {
				if ( nestedQuerySpec == querySpec ) {
					return super.visitQuerySpec( nestedQuerySpec );
				}
				validate( nestedQuerySpec );
				return nestedQuerySpec;
			}
		}.visitQuerySpec( querySpec );
	}

	private static void validateCollectionReferences(SqmQuerySpec<?> querySpec) {
		new RestrictionVisitor( querySpec, "the where clause" )
				.visitWhereClause( querySpec.getWhereClause() );
		new RestrictionVisitor( querySpec, "the group by clause" )
				.visitGroupByClause( querySpec.getGroupByClauseExpressions() );
		new RestrictionVisitor( querySpec, "the having clause" )
				.visitHavingClause( querySpec.getHavingClausePredicate() );
		new RestrictionVisitor( querySpec, SqmCollectionFetchValidator::validateSelection )
				.visitSelectClause( querySpec.getSelectClause() );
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
		aggregates.visitOrderByClause( querySpec.getOrderByClause() );
	}

	private static boolean validateJoins(SqmFrom<?, ?> from, SqmQuerySpec<?> querySpec) {
		boolean containsFetches = false;
		if ( from instanceof SqmAttributeJoin<?, ?> attributeJoin
				&& attributeJoin.isFetched() ) {
			containsFetches = true;
			if ( attributeJoin.getAttribute().isCollection() ) {
				if ( attributeJoin.getJoinPredicate() != null ) {
					throw incompleteCollection( attributeJoin, "a join predicate" );
				}
				if ( attributeJoin instanceof SqmTreatedPath<?, ?> ) {
					throw incompleteCollection( attributeJoin, "a treat() restriction" );
				}
			}
		}
		for ( var join : from.getSqmJoins() ) {
			if ( !( join instanceof SqmAttributeJoin<?, ?> attributeJoin && attributeJoin.isFetched() ) ) {
				// An intermediate embeddable path, such as b.id in a fetch of b.id.entity,
				// is represented by an implicit SQM join, but is not an ordinary association join.
				if ( !( join instanceof SqmAttributeJoin<?, ?> implicitJoin
						&& implicitJoin.isImplicitJoin()
						&& join.getReferencedPathSource().getPathType() instanceof EmbeddableDomainType<?> ) ) {
					validateJoinDependency( join.getLhs() );
				}
				var dependencies = new RestrictionVisitor( querySpec, SqmCollectionFetchValidator::validateJoinDependency );
				if ( join.getJoinPredicate() != null ) {
					join.getJoinPredicate().accept( dependencies );
				}
				if ( join instanceof SqmDerivedJoin<?> derivedJoin ) {
					derivedJoin.getQueryPart().accept( dependencies );
				}
				else if ( join instanceof SqmFunctionJoin<?> functionJoin ) {
					functionJoin.getFunction().accept( dependencies );
				}
			}
			else if ( join.getSqmJoinType() == SqmJoinType.INNER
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
			}
			containsFetches |= validateJoins( join, querySpec );
		}
		for ( var treat : from.getSqmTreats() ) {
			containsFetches |= validateJoins( treat, querySpec );
		}
		return containsFetches;
	}

	public static void validatePath(@Nullable SqmPath<?> path, String usage) {
		var fetch = findCollectionFetch( path );
		if ( fetch != null ) {
			throw incompleteCollection( fetch, usage );
		}
	}

	public static @Nullable SqmAttributeJoin<?, ?> findCollectionFetch(@Nullable SqmPath<?> path) {
		return findFetch( path, true );
	}

	private static void validateSelection(SqmPath<?> path) {
		var fetch = findCollectionFetch( path );
		if ( fetch != null ) {
			throw new SemanticException(
					"The select clause must not reference fetched collection '" + fetch.asLoggableText()
							+ "'. Use a separate ordinary join to select collection elements",
					(String) null
			);
		}
	}

	private static void validateJoinDependency(@Nullable SqmPath<?> path) {
		var fetch = findFetch( path, false );
		if ( fetch != null ) {
			throw new SemanticException(
					"An ordinary join must not depend on fetch join '" + fetch.asLoggableText()
							+ "' through its join path or join predicate. Use a separate ordinary join",
					(String) null
			);
		}
	}

	private static @Nullable SqmAttributeJoin<?, ?> findFetch(
			@Nullable SqmPath<?> path,
			boolean collectionOnly
	) {
		var current = path;
		while ( current != null ) {
			if ( current instanceof SqmAttributeJoin<?, ?> join
					&& join.isFetched() && ( !collectionOnly || join.getAttribute().isCollection() ) ) {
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
		private final Consumer<SqmPath<?>> pathValidator;

		RestrictionVisitor(SqmQuerySpec<?> querySpec, String usage) {
			this( querySpec, path -> validatePath( path, usage ) );
		}

		RestrictionVisitor(SqmQuerySpec<?> querySpec, Consumer<SqmPath<?>> pathValidator) {
			super( pathValidator );
			this.querySpec = querySpec;
			this.pathValidator = pathValidator;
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
			pathValidator.accept( root );
			super.consumeFromClauseRoot( root );
		}

		@Override
		protected void consumeExplicitJoin(SqmJoin<?, ?> join, boolean transitive) {
			pathValidator.accept( join );
			super.consumeExplicitJoin( join, transitive );
		}

		@Override
		public Object visitCorrelation(SqmCorrelation<?, ?> correlation) {
			pathValidator.accept( correlation );
			return correlation;
		}

		@Override
		public Object visitFkExpression(SqmFkExpression<?> expression) {
			pathValidator.accept( expression );
			return expression;
		}

		@Override
		public Object visitIndexedPluralAccessPath(SqmIndexedCollectionAccessPath<?> path) {
			pathValidator.accept( path );
			return path;
		}

		@Override
		public Object visitElementAggregateFunction(SqmElementAggregateFunction<?> path) {
			pathValidator.accept( path );
			return path;
		}

		@Override
		public Object visitIndexAggregateFunction(SqmIndexAggregateFunction<?> path) {
			pathValidator.accept( path );
			return path;
		}
	}
}
