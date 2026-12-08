package org.hibernate.query.sqm.tree.spi.select;

import jakarta.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.persistence.criteria.BooleanExpression;
import org.hibernate.Internal;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.model.domain.EmbeddableDomainType;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.SemanticException;
import org.hibernate.query.criteria.JpaExpression;
import org.hibernate.query.criteria.JpaOrder;
import org.hibernate.query.criteria.JpaPredicate;
import org.hibernate.query.criteria.JpaQueryStructure;
import org.hibernate.query.criteria.JpaRoot;
import org.hibernate.query.criteria.JpaSelection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.spi.SemanticQueryWalker;
import org.hibernate.query.sqm.internal.SqmPathVisitor;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.query.sqm.tree.spi.SqmCacheable;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.SqmNode;
import org.hibernate.query.sqm.tree.spi.SqmRenderContext;
import org.hibernate.query.sqm.tree.spi.domain.SqmEntityValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPathWrapper;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClauseContainer;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.predicate.SqmPredicate;
import org.hibernate.query.sqm.tree.spi.predicate.SqmWhereClause;
import org.hibernate.query.sqm.tree.spi.predicate.SqmWhereClauseContainer;
import org.hibernate.spi.NavigablePath;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import static java.util.Collections.newSetFromMap;
import static java.util.Collections.singleton;
import static org.hibernate.internal.util.collections.CollectionHelper.isEmpty;

/**
 * Defines the commonality between a root query and a subquery.
 *
 * @author Steve Ebersole
 */
public class SqmQuerySpec<T> extends SqmQueryPart<T>
		implements SqmNode, SqmFromClauseContainer, SqmWhereClauseContainer, JpaQueryStructure<T> {
	private SqmFromClause fromClause;
	private SqmSelectClause selectClause;
	private @Nullable SqmWhereClause whereClause;

	private boolean hasPositionalGroupItem;
	private List<SqmExpression<?>> groupByClauseExpressions = Collections.emptyList();
	private @Nullable SqmPredicate havingClausePredicate;

	public SqmQuerySpec(@Nonnull NodeBuilder nodeBuilder) {
		super( nodeBuilder );
		// Enforce non-nullness of the fromClause
		this.fromClause = new SqmFromClause();
		this.selectClause = new SqmSelectClause( false, nodeBuilder );
	}

	public SqmQuerySpec(@Nonnull SqmQuerySpec<T> original, @Nonnull SqmCopyContext context) {
		super( original, context );
		this.fromClause = original.fromClause.copy( context );
		this.selectClause = original.selectClause.copy( context );
		if ( original.whereClause != null ) {
			this.whereClause = original.whereClause.copy( context );
		}
		this.hasPositionalGroupItem = original.hasPositionalGroupItem;
		if ( !original.groupByClauseExpressions.isEmpty() ) {
			this.groupByClauseExpressions = new ArrayList<>( original.groupByClauseExpressions.size() );
			for ( SqmExpression<?> groupByClauseExpression : original.groupByClauseExpressions ) {
				this.groupByClauseExpressions.add( groupByClauseExpression.copy( context ) );
			}
		}
		if ( original.havingClausePredicate != null ) {
			this.havingClausePredicate = original.havingClausePredicate.copy( context );
		}
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> copy(@Nonnull SqmCopyContext context) {
		final var existing = context.getCopy( this );
		if ( existing != null ) {
			return existing;
		}
		final SqmQuerySpec<T> querySpec = context.registerCopy( this, new SqmQuerySpec<>( nodeBuilder() ) );
		querySpec.fromClause = fromClause.copy( context );
		querySpec.selectClause = selectClause.copy( context );
		if ( whereClause != null ) {
			querySpec.whereClause = whereClause.copy( context );
		}
		querySpec.hasPositionalGroupItem = hasPositionalGroupItem;
		if ( !groupByClauseExpressions.isEmpty() ) {
			querySpec.groupByClauseExpressions = new ArrayList<>( groupByClauseExpressions.size() );
			for ( SqmExpression<?> groupByClauseExpression : groupByClauseExpressions ) {
				querySpec.groupByClauseExpressions.add( groupByClauseExpression.copy( context ) );
			}
		}
		if ( havingClausePredicate != null ) {
			querySpec.havingClausePredicate = havingClausePredicate.copy( context );
		}
		copyTo( querySpec, context );
		return querySpec;
	}

	@Nullable
	@Override
	public <X> X accept(@Nonnull SemanticQueryWalker<X> walker) {
		return walker.visitQuerySpec( this );
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> getFirstQuerySpec() {
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> getLastQuerySpec() {
		return this;
	}

	@Override
	public boolean isSimpleQueryPart() {
		return true;
	}

	@Nonnull
	@Override
	public SqmFromClause getFromClause() {
		return fromClause;
	}

	public void setFromClause(@Nullable SqmFromClause fromClause) {
		// Enforce non-nullness of the fromClause
		this.fromClause = fromClause == null ? new SqmFromClause() : fromClause;
	}

	public boolean producesUniqueResults() {
		if ( fromClause.getRoots().size() != 1 ) {
			return false;
		}
		final var sqmRoot = fromClause.getRoots().get( 0 );
		final var selections = selectClause.getSelections();
		if ( selections.size() != 1 || selections.get( 0 ).getSelectableNode() != sqmRoot ) {
			// If we select anything but the query root, let's be pessimistic about unique results
			return false;
		}
		return !altersCardinality( sqmRoot, false );
	}

	/**
	 * Does this query select its single root, and produce exactly one result for
	 * each instance of the root, when any fetched collection is disregarded? Then
	 * rows which repeat an instance of the root differ only in the elements of
	 * fetched collections, and so belong to the same result of the query, whether
	 * the root is selected alone, or along with other items, or as an argument of
	 * an instantiation.
	 * <p>
	 * This is never the case when the query selects a collection, or something
	 * which belongs to an element of a collection, since then each element of the
	 * collection is a distinct result. Nor is it the case when the query selects
	 * something by way of an outer join with a restriction, since the restriction
	 * might refer to an element of a fetched collection, or by way of a right or
	 * full join, since such a join produces results which have no instance of the
	 * root.
	 */
	@Override
	public boolean producesOneResultPerRoot() {
		if ( fromClause.getRoots().size() != 1 ) {
			return false;
		}
		final var sqmRoot = fromClause.getRoots().get( 0 );
		boolean selectsRoot = false;
		for ( var selection : selectClause.getSelections() ) {
			final var node = selection.getSelectableNode();
			if ( selectsCollection( node ) || selectsMoreThanStateOfRoot( node ) ) {
				return false;
			}
			selectsRoot = selectsRoot || selects( node, sqmRoot );
		}
		return selectsRoot && !altersCardinality( sqmRoot, true );
	}

	/**
	 * A query which selects nothing but entities, and state of the entities it
	 * selects, holds the same values in every row which repeats those entities.
	 * When nothing in its from clause multiplies its rows, but for the entities
	 * themselves, and whatever they are navigated from, such rows can't be told
	 * apart but for the elements of fetched collections, and so they are merged
	 * into one result, just as a list of the entities themselves holds each
	 * instance once.
	 */
	@Override
	public boolean mergesRepeatedEntities() {
		return producesOneResultPerRoot() || selectsOnlyEntitiesAndTheirState();
	}

	private boolean selectsOnlyEntitiesAndTheirState() {
		final List<SqmPath<?>> paths = new ArrayList<>();
		for ( var selection : selectClause.getSelections() ) {
			if ( !collectSelectedPaths( selection.getSelectableNode(), paths ) ) {
				return false;
			}
		}
		final Set<NavigablePath> entities = new HashSet<>();
		final Set<NavigablePath> navigated = new HashSet<>();
		for ( var path : paths ) {
			if ( path.getNodeType() instanceof EntityDomainType<?> ) {
				entities.add( path.getNavigablePath() );
				collectNavigatedPaths( path, navigated );
			}
		}
		if ( entities.isEmpty() ) {
			return false;
		}
		for ( var path : paths ) {
			if ( !isStateOfEntity( path, entities ) ) {
				return false;
			}
		}
		return joinsNothingElseWithRows( navigated );
	}

	/**
	 * Collect the paths selected by the given node, unless it selects something
	 * which is not a path, or a collection, or something which belongs to an
	 * element of a fetched collection.
	 */
	private static boolean collectSelectedPaths(
			@Nonnull SqmSelectableNode<?> node,
			@Nonnull List<SqmPath<?>> paths) {
		if ( node instanceof SqmPath<?> path ) {
			paths.add( path );
			return !( path instanceof SqmPluralValuedSimplePath<?> )
				&& !belongsToCollectionElement( path );
		}
		else {
			final boolean[] onlyPaths = { true };
			node.visitSubSelectableNodes( subnode -> {
				if ( subnode == node || !collectSelectedPaths( subnode, paths ) ) {
					onlyPaths[0] = false;
				}
			} );
			return onlyPaths[0];
		}
	}

	/**
	 * Is the given path one of the given entities, or does it navigate from one
	 * of them by way of singular attributes, so that it is determined by the
	 * entity?
	 */
	private static boolean isStateOfEntity(@Nonnull SqmPath<?> path, @Nonnull Set<NavigablePath> entities) {
		SqmPath<?> current = path;
		while ( current != null ) {
			if ( entities.contains( current.getNavigablePath() ) ) {
				return true;
			}
			else if ( !( current instanceof SqmPathWrapper<?, ?> )
					&& ( current instanceof SqmFrom<?, ?>
							? !isSingularJoin( current ) || isUndeterminedOuterJoin( current )
							: current instanceof SqmPluralValuedSimplePath<?> ) ) {
				// An element of a collection is not determined by the owner of the
				// collection, and nor is anything joined other than by an attribute
				return false;
			}
			current = navigatedFrom( current );
		}
		return false;
	}

	/**
	 * Collect the given path, along with every path from which it navigates.
	 */
	private static void collectNavigatedPaths(@Nonnull SqmPath<?> path, @Nonnull Set<NavigablePath> navigated) {
		SqmPath<?> current = path;
		while ( current != null ) {
			navigated.add( current.getNavigablePath() );
			if ( current instanceof SqmJoin<?, ?>
					&& !( current instanceof SqmAttributeJoin<?, ?> )
					&& !( current instanceof SqmPathWrapper<?, ?> ) ) {
				// Something which is joined, but not by way of an attribute, navigates from nothing
				return;
			}
			current = navigatedFrom( current );
		}
	}

	/**
	 * Is every element of the from clause one of the given paths, or else a join
	 * which can't multiply the rows of the query, since it is fetched, or is an
	 * inner or left join of a singular attribute?
	 */
	private boolean joinsNothingElseWithRows(@Nonnull Set<NavigablePath> navigated) {
		final List<SqmFrom<?, ?>> fromNodes = new ArrayList<>();
		for ( var root : fromClause.getRoots() ) {
			if ( !navigated.contains( root.getNavigablePath() ) ) {
				return false;
			}
			fromNodes.add( root );
		}
		while ( !fromNodes.isEmpty() ) {
			final var fromNode = fromNodes.remove( fromNodes.size() - 1 );
			for ( var sqmJoin : fromNode.getSqmJoins() ) {
				if ( !navigated.contains( sqmJoin.getNavigablePath() )
						&& !( sqmJoin instanceof SqmAttributeJoin<?, ?> join && join.isFetched() )
						&& !( isSingularJoin( sqmJoin ) && !addsRows( sqmJoin ) ) ) {
					return false;
				}
				fromNodes.add( sqmJoin );
			}
			fromNodes.addAll( fromNode.getSqmTreats() );
		}
		return true;
	}

	/**
	 * The path from which the given path navigates, or the path of the enclosing
	 * query which it correlates, or the path which it treats.
	 */
	@Nullable
	private static SqmPath<?> navigatedFrom(@Nonnull SqmPath<?> path) {
		return path instanceof SqmPathWrapper<?, ?> wrapper
				? wrapper.getWrappedPath()
				: path.getLhs();
	}

	private static boolean isSingularJoin(@Nonnull SqmPath<?> path) {
		return path instanceof SqmAttributeJoin<?, ?> join
			&& !join.getAttribute().isCollection();
	}

	/**
	 * Is the given path a right or full join? Then it produces rows for which
	 * there is no instance of the entity from which it navigates.
	 */
	private static boolean addsRows(@Nonnull SqmPath<?> path) {
		return path instanceof SqmJoin<?, ?> join
			&& ( join.getSqmJoinType() == SqmJoinType.RIGHT
				|| join.getSqmJoinType() == SqmJoinType.FULL );
	}

	/**
	 * Is the given path an outer join which is not determined by the entity from
	 * which it navigates? A left join with a restriction produces a null whenever
	 * its restriction is not satisfied, whatever the restriction refers to, and
	 * a right or full join produces instances which belong to no such entity.
	 */
	private static boolean isUndeterminedOuterJoin(@Nonnull SqmPath<?> path) {
		return path instanceof SqmJoin<?, ?> join
			&& ( addsRows( join )
				|| join.getSqmJoinType() == SqmJoinType.LEFT && join.getJoinPredicate() != null );
	}

	/**
	 * Does this query select just its root, which is its only root, and the same
	 * entity as the root of the given query? Then a row of this query and a row
	 * of the given query are the same row when they hold the same instance.
	 */
	public boolean selectsSameRootAs(@Nonnull SqmQuerySpec<?> querySpec) {
		final var roots = fromClause.getRoots();
		final var selections = selectClause.getSelections();
		if ( roots.size() != 1 || selections.size() != 1 ) {
			return false;
		}
		else {
			final var root = roots.get( 0 );
			final var otherRoots = querySpec.getFromClause().getRoots();
			return selections.get( 0 ).getSelectableNode() == root
				&& !otherRoots.isEmpty()
				&& root.getEntityName().equals( otherRoots.get( 0 ).getEntityName() );
		}
	}

	private static boolean selects(@Nonnull SqmSelectableNode<?> node, @Nonnull SqmRoot<?> sqmRoot) {
		if ( node == sqmRoot ) {
			return true;
		}
		else {
			final boolean[] selected = { false };
			node.visitSubSelectableNodes( subnode -> {
				if ( subnode != node && selects( subnode, sqmRoot ) ) {
					selected[0] = true;
				}
			} );
			return selected[0];
		}
	}

	private static boolean selectsCollection(@Nonnull SqmSelectableNode<?> node) {
		if ( node instanceof SqmPluralValuedSimplePath<?> ) {
			return true;
		}
		else {
			final boolean[] selected = { false };
			node.visitSubSelectableNodes( subnode -> {
				if ( subnode != node && selectsCollection( subnode ) ) {
					selected[0] = true;
				}
			} );
			return selected[0];
		}
	}

	/**
	 * Does the given node refer to something which is not determined by the root
	 * of the query, since it belongs to an element of a collection, or navigates
	 * from an outer join with a restriction, or from a right or full join?
	 */
	private static boolean selectsMoreThanStateOfRoot(@Nonnull SqmSelectableNode<?> node) {
		final boolean[] selected = { false };
		node.accept( new SqmPathVisitor( path -> {
			if ( belongsToCollectionElement( path ) || navigatesFromUndeterminedOuterJoin( path ) ) {
				selected[0] = true;
			}
		} ) );
		return selected[0];
	}

	/**
	 * Whether a fetched collection contributes selected values or restrictions,
	 * instead of just initializing an association. Such explicit fetch joins
	 * retain their existing behavior when ordinary collection fetches are moved
	 * outside the query which determines the results.
	 */
	public boolean referencesCollectionFetches() {
		if ( !containsCollectionFetches() ) {
			return false;
		}
		final boolean[] referenced = { false };
		final var visitor = new SqmPathVisitor( path -> {
			if ( belongsToCollectionElement( path ) ) {
				referenced[0] = true;
			}
		} ) {
			@Override
			public Object visitGroupByClause(List<SqmExpression<?>> expressions) {
				for ( var expression : expressions ) {
					visitExpression( expression );
				}
				return expressions;
			}

			@Override
			public Object visitSortSpecification(SqmSortSpecification specification) {
				visitExpression( specification.getSortExpression() );
				return specification;
			}

			private void visitExpression(SqmExpression<?> expression) {
				// Aliased expressions have already been visited in the select clause.
				if ( !( expression instanceof SqmAliasedNodeRef ) ) {
					expression.accept( this );
				}
			}
		};
		visitor.visitSelectClause( selectClause );
		visitor.visitWhereClause( whereClause );
		visitor.visitHavingClause( havingClausePredicate );
		visitor.visitGroupByClause( groupByClauseExpressions );
		final List<SqmFrom<?, ?>> fromNodes = new ArrayList<>( fromClause.getRoots() );
		while ( !fromNodes.isEmpty() ) {
			final var from = fromNodes.remove( fromNodes.size() - 1 );
			for ( var join : from.getSqmJoins() ) {
				if ( !( join instanceof SqmAttributeJoin<?, ?> attributeJoin && attributeJoin.isFetched() )
						&& belongsToCollectionElement( join ) ) {
					return true;
				}
				if ( join.getJoinPredicate() != null ) {
					join.getJoinPredicate().accept( visitor );
				}
				fromNodes.add( join );
			}
			fromNodes.addAll( from.getSqmTreats() );
		}
		return referenced[0];
	}

	private static boolean navigatesFromUndeterminedOuterJoin(@Nonnull SqmPath<?> path) {
		SqmPath<?> current = path;
		while ( current != null ) {
			if ( isUndeterminedOuterJoin( current ) ) {
				return true;
			}
			current = navigatedFrom( current );
		}
		return false;
	}

	/**
	 * Is the given path a fetched collection join, or does it navigate from a
	 * fetched collection join, or from an implicitly joined collection?
	 */
	private static boolean belongsToCollectionElement(@Nonnull SqmPath<?> path) {
		SqmPath<?> current = path;
		while ( current != null ) {
			if ( current instanceof SqmAttributeJoin<?, ?> join
					? join.isFetched() && join.getAttribute().isCollection()
					: current != path && current instanceof SqmPluralValuedSimplePath<?> ) {
				return true;
			}
			current = navigatedFrom( current );
		}
		return false;
	}

	private static boolean altersCardinality(@Nonnull SqmRoot<?> sqmRoot, boolean ignoreCollectionFetches) {
		final List<SqmFrom<?, ?>> fromNodes =
				new ArrayList<>( sqmRoot.getSqmJoins().size() + 1 );
		fromNodes.add( sqmRoot );
		while ( !fromNodes.isEmpty() ) {
			final var fromNode = fromNodes.remove( fromNodes.size() - 1 );
			for ( var sqmJoin : fromNode.getSqmJoins() ) {
				if ( sqmJoin instanceof SqmAttributeJoin<?, ?> join ) {
					if ( join.getAttribute().isCollection()
							&& !( ignoreCollectionFetches && join.isFetched() ) ) {
						// Collection joins always alter cardinality
						return true;
					}
				}
				else {
					// For now, consider all non-attribute joins as cardinality altering
					return true;
				}
				fromNodes.add( sqmJoin );
			}
			fromNodes.addAll( fromNode.getSqmTreats() );
		}
		return false;
	}

	public boolean containsCollectionFetches() {
		final List<SqmFrom<?, ?>> fromNodes = new ArrayList<>( fromClause.getRoots() );
		while ( !fromNodes.isEmpty() ) {
			final var fromNode = fromNodes.remove( fromNodes.size() - 1 );
			for ( var sqmJoin : fromNode.getSqmJoins() ) {
				if ( sqmJoin instanceof SqmAttributeJoin<?, ?> join ) {
					if ( join.isFetched() && join.getAttribute().isCollection() ) {
						return true;
					}
				}
				fromNodes.add( sqmJoin );
			}
			fromNodes.addAll( fromNode.getSqmTreats() );
		}
		return false;
	}

	@Nonnull
	public SqmSelectClause getSelectClause() {
		return selectClause;
	}

	public void setSelectClause(@Nonnull SqmSelectClause selectClause) {
		this.selectClause = selectClause;
	}

	@Override
	public @Nullable SqmWhereClause getWhereClause() {
		return whereClause;
	}

	public void setWhereClause(@Nullable SqmWhereClause whereClause) {
		this.whereClause = whereClause;
	}

	@Override
	public void applyPredicate(@Nullable SqmPredicate predicate) {
		if ( predicate != null ) {
			if ( whereClause == null ) {
				whereClause = new SqmWhereClause( nodeBuilder() );
			}

			whereClause.applyPredicate( predicate );
		}
	}

	public boolean hasPositionalGroupItem() {
		return hasPositionalGroupItem;
	}

	@Nonnull
	public List<SqmExpression<?>> getGroupByClauseExpressions() {
		return groupByClauseExpressions;
	}

	public void setGroupByClauseExpressions(@Nullable List<SqmExpression<?>> groupByClauseExpressions) {
		this.hasPositionalGroupItem = false;
		if ( groupByClauseExpressions == null ) {
			this.groupByClauseExpressions = Collections.emptyList();
		}
		else {
			this.groupByClauseExpressions = groupByClauseExpressions;
			for ( int i = 0; i < groupByClauseExpressions.size(); i++ ) {
				if ( groupByClauseExpressions.get( i ) instanceof SqmAliasedNodeRef ) {
					this.hasPositionalGroupItem = true;
					break;
				}
			}
		}
	}

	public @Nullable SqmPredicate getHavingClausePredicate() {
		return havingClausePredicate;
	}

	public void setHavingClausePredicate(@Nullable SqmPredicate havingClausePredicate) {
		this.havingClausePredicate = havingClausePredicate;
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// JPA

	@Override
	public boolean isDistinct() {
		return getSelectClause().isDistinct();
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setDistinct(boolean distinct) {
		getSelectClause().makeDistinct( distinct );
		return this;
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public JpaSelection<T> getSelection() {
		return (JpaSelection<T>) getSelectClause().resolveJpaSelection();
	}

	/**
	 * The single root selected by a criteria query with no explicit selection.
	 */
	@Nonnull
	public SqmRoot<?> getImplicitSelection() {
		final var roots = fromClause.getRoots();
		return switch ( roots.size() ) {
			case 0 -> throw new IllegalArgumentException( "Criteria did not define any query roots" );
			case 1 -> roots.get( 0 );
			default -> throw new IllegalArgumentException( "Criteria has multiple query roots" );
		};
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setSelection(@Nonnull JpaSelection<T> selection) {
		final var selectClause = getSelectClause();
		// NOTE: this call comes from JPA which inherently supports just
		// a single (possibly "compound") selection.
		// We have this special case where we return the SqmSelectClause
		// itself if it doesn't have exactly 1 item
		if ( selection instanceof SqmSelectClause sqmSelectClause ) {
			if ( selection != selectClause ) {
				final var selections = sqmSelectClause.getSelections();
				selectClause.setSelection( selections.get( 0 ).getSelectableNode() );
				for ( int i = 1; i < selections.size(); i++ ) {
					selectClause.addSelection( selections.get( i ) );
				}
			}
		}
		else {
			selectClause.setSelection( (SqmSelectableNode<?>) selection );
		}
		return this;
	}

	@Override
	@Nonnull
	public Set<SqmRoot<?>> getRoots() {
		assert getFromClause() != null;
		return new HashSet<>( getFromClause().getRoots() );
	}

	@Override
	@Nonnull
	public List<SqmRoot<?>> getRootList() {
		assert getFromClause() != null;
		return getFromClause().getRoots();
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> addRoot(@Nonnull JpaRoot<?> root) {
		if ( getFromClause() == null ) {
			setFromClause( new SqmFromClause() );
		}
		getFromClause().addRoot( (SqmRoot<?>) root );
		return this;
	}

	@Override
	public @Nullable SqmPredicate getRestriction() {
		final var whereClause = getWhereClause();
		return whereClause == null ? null : whereClause.getPredicate();
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setRestriction(@Nullable JpaPredicate restriction) {
		if ( restriction == null ) {
			setWhereClause( null );
		}
		else {
			SqmWhereClause whereClause = getWhereClause();
			if ( whereClause == null ) {
				setWhereClause( whereClause = new SqmWhereClause( nodeBuilder() ) );
			}
			whereClause.setPredicate( (SqmPredicate) restriction );
		}
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setRestriction(@Nullable Expression<Boolean> restriction) {
		if ( restriction == null ) {
			setWhereClause( null );
		}
		else {
			SqmWhereClause whereClause = getWhereClause();
			if ( whereClause == null ) {
				setWhereClause( whereClause = new SqmWhereClause( nodeBuilder() ) );
			}
			whereClause.setPredicate( nodeBuilder().wrap( restriction ) );
		}
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setRestriction(@Nonnull BooleanExpression... restrictions) {
		if ( restrictions.length == 0 ) {
			setWhereClause( null );
		}
		else {
			SqmWhereClause whereClause = getWhereClause();
			if ( whereClause == null ) {
				setWhereClause( whereClause = new SqmWhereClause( nodeBuilder() ) );
			}
			whereClause.setPredicate( nodeBuilder().wrap( restrictions ) );
		}
		return this;
	}

	@Nonnull
	public SqmQuerySpec<T> setRestriction(@Nonnull Predicate... restrictions) {
		if ( restrictions == null ) {
			throw new IllegalArgumentException( "The predicate array cannot be null" );
		}
		else if ( restrictions.length == 0 ) {
			setWhereClause( null );
		}
		else {
			final var whereClause = resetWhereClause();
			for ( var restriction : restrictions ) {
				whereClause.applyPredicate( (SqmPredicate) restriction );
			}
		}
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setRestriction(@Nonnull List<Predicate> restrictions) {
		if ( restrictions == null ) {
			throw new IllegalArgumentException( "The predicate list cannot be null" );
		}
		else if ( restrictions.isEmpty() ) {
			setWhereClause( null );
		}
		else {
			final var whereClause = resetWhereClause();
			for ( var restriction : restrictions ) {
				whereClause.applyPredicate( (SqmPredicate) restriction );
			}
		}
		return this;
	}

	@Nonnull
	private SqmWhereClause resetWhereClause() {
		final var whereClause = getWhereClause();
		if ( whereClause == null ) {
			final var newWhereClause = new SqmWhereClause( nodeBuilder() );
			setWhereClause( newWhereClause );
			return newWhereClause;
		}
		else {
			whereClause.setPredicate( null );
			return whereClause;
		}
	}

	@Nonnull
	@Override
	public List<SqmExpression<?>> getGroupingExpressions() {
		return groupByClauseExpressions;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setGroupingExpressions(@Nonnull List<? extends Expression<?>> groupExpressions) {
		this.hasPositionalGroupItem = false;
		this.groupByClauseExpressions = new ArrayList<>( groupExpressions.size() );
		for ( var groupExpression : groupExpressions ) {
			if ( groupExpression instanceof SqmAliasedNodeRef ) {
				this.hasPositionalGroupItem = true;
			}
			this.groupByClauseExpressions.add( (SqmExpression<?>) groupExpression );
		}
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setGroupingExpressions(@Nonnull Expression<?>... groupExpressions) {
		this.hasPositionalGroupItem = false;
		this.groupByClauseExpressions = new ArrayList<>( groupExpressions.length );
		for ( var groupExpression : groupExpressions ) {
			if ( groupExpression instanceof SqmAliasedNodeRef ) {
				this.hasPositionalGroupItem = true;
			}
			this.groupByClauseExpressions.add( (SqmExpression<?>) groupExpression );
		}
		return this;
	}

	@Override
	public @Nullable SqmPredicate getGroupRestriction() {
		return havingClausePredicate;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setGroupRestriction(@Nullable JpaPredicate restriction) {
		havingClausePredicate = (SqmPredicate) restriction;
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setGroupRestriction(@Nullable Expression<Boolean> restriction) {
		havingClausePredicate = restriction == null ? null : nodeBuilder().wrap( restriction );
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setGroupRestriction(@Nullable Predicate... restrictions) {
		havingClausePredicate = restrictions == null ? null : nodeBuilder().wrap( restrictions );
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setGroupRestriction(@Nullable BooleanExpression... restrictions) {
		havingClausePredicate = restrictions == null ? null : nodeBuilder().wrap( restrictions );
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setGroupRestriction(@Nonnull List<Predicate> restrictions) {
		havingClausePredicate = nodeBuilder().wrap( restrictions );
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setSortSpecifications(@Nonnull List<? extends JpaOrder> sortSpecifications) {
		super.setSortSpecifications( sortSpecifications );
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setOffset(@Nullable JpaExpression<? extends Number> offset) {
		setOffsetExpression( (SqmExpression<? extends Number>) offset );
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setFetch(@Nullable JpaExpression<? extends Number> fetch) {
		setFetchExpression( (SqmExpression<? extends Number>) fetch );
		return this;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> setFetch(@Nullable JpaExpression<? extends Number> fetch, @Nonnull FetchClauseType fetchClauseType) {
		setFetchExpression( (SqmExpression<? extends Number>) fetch, fetchClauseType );
		return this;
	}

	@Override
	public void validateQueryStructureAndFetchOwners() {
		validateFetchOwners();
	}

	public void validateFetchOwners() {
		if ( getFromClause() != null ) {
			final Set<SqmFrom<?, ?>> selectedFromSet;
			final var roots = getFromClause().getRoots();
			if ( selectClause.getSelections().isEmpty() ) {
				if ( isEmpty( roots ) ) {
					throw new SemanticException( "No query roots were specified", (String) null );
				}
				else {
					selectedFromSet = singleton( roots.get( 0 ) );
				}
			}
			else {
				selectedFromSet = newSetFromMap( new IdentityHashMap<>( selectClause.getSelections().size() ) );
				for ( var selection : selectClause.getSelections() ) {
					collectSelectedFromSet( selectedFromSet, selection.getSelectableNode() );
				}
			}

			for ( var root : roots ) {
				validateFetchOwners( selectedFromSet, root );
				for ( var sqmTreat : root.getSqmTreats() ) {
					validateFetchOwners( selectedFromSet, sqmTreat );
				}
			}
		}
	}

	private void collectSelectedFromSet(@Nonnull Set<SqmFrom<?, ?>> selectedFromSet, @Nonnull SqmSelectableNode<?> selectableNode) {
		if ( selectableNode instanceof SqmJpaCompoundSelection<?> compoundSelection ) {
			for ( var selectionItem : compoundSelection.getSelectionItems() ) {
				collectSelectedFromSet( selectedFromSet, selectionItem );
			}
		}
		else if ( selectableNode instanceof SqmDynamicInstantiation<?> instantiation ) {
			for ( var selectionItem : instantiation.getArguments() ) {
				collectSelectedFromSet( selectedFromSet, selectionItem.getSelectableNode() );
			}
		}
		else if ( selectableNode instanceof SqmFrom<?, ?> from ) {
			collectSelectedFromSet( selectedFromSet, from );
		}
		else if ( selectableNode instanceof SqmEntityValuedSimplePath<?> path ) {
			if ( CollectionPart.Nature.fromNameExact( path.getReferencedPathSource().getPathName() ) != null
					&& path.getLhs() instanceof SqmFrom<?, ?> from ) {
				collectSelectedFromSet( selectedFromSet, from );
			}
		}
	}

	private void collectSelectedFromSet(@Nonnull Set<SqmFrom<?, ?>> selectedFromSet, @Nonnull SqmFrom<?, ?> sqmFrom) {
		selectedFromSet.add( sqmFrom );
		for ( var sqmJoin : sqmFrom.getSqmJoins() ) {
			if ( sqmJoin.getReferencedPathSource().getPathType() instanceof EmbeddableDomainType<?> ) {
				collectSelectedFromSet( selectedFromSet, sqmJoin );
			}
		}

		for ( var sqmTreat : sqmFrom.getSqmTreats() ) {
			collectSelectedFromSet( selectedFromSet, sqmTreat );
		}
	}

	private void validateFetchOwners(@Nonnull Set<SqmFrom<?, ?>> selectedFromSet, @Nonnull SqmFrom<?, ?> joinContainer) {
		for ( var sqmJoin : joinContainer.getSqmJoins() ) {
			if ( sqmJoin instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
				if ( attributeJoin.isFetched() ) {
					assertFetchOwner( selectedFromSet, attributeJoin.getLhs(), sqmJoin );
					// Only need to check the first level
					continue;
				}
			}
			for ( var sqmTreat : sqmJoin.getSqmTreats() ) {
				if ( sqmTreat instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
					if ( attributeJoin.isFetched() ) {
						assertFetchOwner( selectedFromSet, attributeJoin.getLhs(), attributeJoin );
						// Only need to check the first level
						continue;
					}
				}
				validateFetchOwners( selectedFromSet, sqmTreat );
			}
			validateFetchOwners( selectedFromSet, sqmJoin );
		}
	}

	private void assertFetchOwner(@Nonnull Set<SqmFrom<?, ?>> selectedFromSet, @Nonnull SqmFrom<?, ?> owner, @Nonnull SqmJoin<?, ?> fetchJoin) {
		if ( !selectedFromSet.contains( owner ) ) {
			throw new SemanticException(
					"Query specified join fetching, but the owner " +
							"of the fetched association was not present in the select list " +
							"[" + fetchJoin.asLoggableText() + "]", (String) null
			);
		}
	}

	@Override
	public void appendHqlString(@Nonnull StringBuilder hql, @Nonnull SqmRenderContext context) {
		final var selections = selectClause.getSelections();
		if ( selections.isEmpty() && selectClause.isDistinct() ) {
			hql.append( "select distinct " );
			getImplicitSelection().appendHqlString( hql, context );
		}
		else if ( !selections.isEmpty() ) {
			hql.append( "select " );
			if ( selectClause.isDistinct() ) {
				hql.append( "distinct " );
			}
			selections.get( 0 ).appendHqlString( hql, context );
			for ( int i = 1; i < selections.size(); i++ ) {
				hql.append( ", " );
				selections.get( i ).appendHqlString( hql, context );
			}
		}
		final var correlatedJoinPredicates = fromClause.appendHqlFromClause( hql, context );
		final var wherePredicate = whereClause == null ? null : whereClause.getPredicate();
		if ( correlatedJoinPredicates.isEmpty() ) {
			if ( wherePredicate != null ) {
				hql.append( " where " );
				wherePredicate.appendHqlString( hql, context );
			}
		}
		else {
			String separator = " where (";
			for ( var joinPredicate : correlatedJoinPredicates ) {
				hql.append( separator );
				joinPredicate.appendHqlString( hql, context );
				hql.append( ')' );
				separator = " and (";
			}
			if ( wherePredicate != null ) {
				hql.append( separator );
				wherePredicate.appendHqlString( hql, context );
				hql.append( ')' );
			}
		}
		if ( !groupByClauseExpressions.isEmpty() ) {
			hql.append( " group by " );
			groupByClauseExpressions.get( 0 ).appendHqlString( hql, context );
			for ( int i = 1; i < groupByClauseExpressions.size(); i++ ) {
				hql.append( ", " );
				groupByClauseExpressions.get( i ).appendHqlString( hql, context );
			}
		}
		final var havingClausePredicate = this.havingClausePredicate;
		if ( havingClausePredicate != null ) {
			hql.append( " having " );
			havingClausePredicate.appendHqlString( hql, context );
		}

		super.appendHqlString( hql, context );
	}

	@Override
	protected void appendHqlString(
			@Nonnull SqmSortSpecification sortSpecification,
			@Nonnull StringBuilder hql,
			@Nonnull SqmRenderContext context) {
		if ( sortSpecification.isIgnoreCase()
				&& sortSpecification.getSortExpression() instanceof SqmAliasedNodeRef nodeRef
				&& nodeRef.getNavigablePath() == null ) {
			// HQL cannot ignore case when ordering by the position
			// of a select item, so render the select item itself
			final var items = selectClause.getSelectionItems();
			final int position = nodeRef.getPosition();
			if ( position >= 1 && position <= items.size() ) {
				sortSpecification.appendHqlString( hql, context, items.get( position - 1 ) );
				return;
			}
		}
		super.appendHqlString( sortSpecification, hql, context );
	}

	@Internal
	public boolean whereClauseContains(@Nonnull NavigablePath navigablePath, @Nonnull SqmToSqlAstConverter sqlAstConverter) {
		if ( whereClause == null ) {
			return false;
		}
		else {
			return isSameOrParent( navigablePath,
					sqlAstConverter.resolveMetadata( this,
							SqmUtil::getWhereClauseNavigablePaths ) );
		}
	}

	@Internal
	public boolean groupByClauseContains(@Nullable NavigablePath navigablePath, @Nonnull SqmToSqlAstConverter sqlAstConverter) {
		if ( groupByClauseExpressions.isEmpty() ) {
			return false;
		}
		else {
			return isSameOrChildren( navigablePath,
					sqlAstConverter.resolveMetadata( this,
							SqmUtil::getGroupByNavigablePaths ) );
		}
	}

	@Internal
	public boolean orderByClauseContains(@Nullable NavigablePath navigablePath, @Nonnull SqmToSqlAstConverter sqlAstConverter) {
		final var orderByClause = getOrderByClause();
		if ( orderByClause == null
				|| orderByClause.getSortSpecifications().isEmpty() ) {
			return false;
		}
		else {
			return isSameOrChildren( navigablePath,
					sqlAstConverter.resolveMetadata( this,
							SqmUtil::getOrderByNavigablePaths ) );
		}
	}

	private boolean isSameOrChildren(@Nullable NavigablePath navigablePath, @Nonnull List<NavigablePath> navigablePaths) {
		for ( var path : navigablePaths ) {
			if ( path.isParentOrEqual( navigablePath ) ) {
				return true;
			}
		}
		return false;
	}

	private boolean isSameOrParent(@Nonnull NavigablePath navigablePath, @Nonnull List<NavigablePath> navigablePaths) {
		for ( var path : navigablePaths ) {
			if ( navigablePath.isParentOrEqual( path ) ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean equals(@Nullable Object object) {
		return object instanceof SqmQuerySpec<?> that
			&& super.equals( object )
			&& fromClause.equals( that.fromClause )
			&& selectClause.equals( that.selectClause )
			&& Objects.equals( whereClause, that.whereClause )
			&& Objects.equals( groupByClauseExpressions, that.groupByClauseExpressions )
			&& Objects.equals( havingClausePredicate, that.havingClausePredicate );
	}

	@Override
	public int hashCode() {
		int result = super.hashCode();
		result = 31 * result + fromClause.hashCode();
		result = 31 * result + selectClause.hashCode();
		result = 31 * result + Objects.hashCode( whereClause );
		result = 31 * result + Objects.hashCode( groupByClauseExpressions );
		result = 31 * result + Objects.hashCode( havingClausePredicate );
		return result;
	}

	@Override
	public boolean isCompatible(@Nullable Object object) {
		return object instanceof SqmQuerySpec<?> that
			&& super.isCompatible( object )
			&& fromClause.isCompatible( that.fromClause )
			&& selectClause.isCompatible( that.selectClause )
			&& SqmCacheable.areCompatible( whereClause, that.whereClause )
			&& SqmCacheable.areCompatible( groupByClauseExpressions, that.groupByClauseExpressions )
			&& SqmCacheable.areCompatible( havingClausePredicate, that.havingClausePredicate );
	}

	@Override
	public int cacheHashCode() {
		int result = super.cacheHashCode();
		result = 31 * result + fromClause.cacheHashCode();
		result = 31 * result + selectClause.cacheHashCode();
		result = 31 * result + SqmCacheable.cacheHashCode( whereClause );
		result = 31 * result + SqmCacheable.cacheHashCode( groupByClauseExpressions );
		result = 31 * result + SqmCacheable.cacheHashCode( havingClausePredicate );
		return result;
	}
}
