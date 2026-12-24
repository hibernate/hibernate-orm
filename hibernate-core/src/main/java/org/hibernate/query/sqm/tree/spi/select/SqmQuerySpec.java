package org.hibernate.query.sqm.tree.spi.select;

import jakarta.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.annotation.Nonnull;
import jakarta.persistence.criteria.BooleanExpression;
import jakarta.persistence.criteria.From;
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
import org.hibernate.query.sqm.spi.BaseSemanticQueryWalker;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.spi.SemanticQueryWalker;
import org.hibernate.query.sqm.internal.SqmCollectionFetchValidator;
import org.hibernate.query.sqm.internal.SqmPathVisitor;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.query.sqm.tree.spi.SqmCacheable;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.SqmNode;
import org.hibernate.query.sqm.tree.spi.SqmRenderContext;
import org.hibernate.query.sqm.tree.spi.SqmVisitableNode;
import org.hibernate.query.sqm.tree.spi.domain.AbstractSqmFrom;
import org.hibernate.query.sqm.tree.spi.domain.SqmBasicValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmEmbeddedValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmElementAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmEntityValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmFkExpression;
import org.hibernate.query.sqm.tree.spi.domain.SqmFunctionRoot;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexAggregateFunction;
import org.hibernate.query.sqm.tree.spi.domain.SqmIndexedCollectionAccessPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPathWrapper;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmOver;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCrossJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmEntityJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClauseContainer;
import org.hibernate.query.sqm.tree.spi.from.SqmFunctionJoin;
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
		final SqmQuerySpec<T> querySpec =
				context.registerCopy( this, new SqmQuerySpec<>( nodeBuilder() ) );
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

	/**
	 * The items which this query selects, which, when its select clause is empty,
	 * as it is for a criteria query with no explicit selection, is its first root.
	 */
	private @Nonnull List<? extends SqmSelectableNode<?>> selectedNodes() {
		final var selections = selectClause.getSelections();
		if ( selections.isEmpty() ) {
			final var roots = fromClause.getRoots();
			return roots.isEmpty() ? List.of() : List.of( roots.get( 0 ) );
		}
		else {
			final List<SqmSelectableNode<?>> nodes = new ArrayList<>( selections.size() );
			for ( var selection : selections ) {
				nodes.add( selection.getSelectableNode() );
			}
			return nodes;
		}
	}

	public boolean producesUniqueResults() {
		if ( fromClause.getRoots().size() != 1 ) {
			return false;
		}
		final var sqmRoot = fromClause.getRoots().get( 0 );
		final var selections = selectedNodes();
		if ( selections.size() != 1 || selections.get( 0 ) != sqmRoot ) {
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
	 * might depend on another query root, or by way of a right or
	 * full join, since such a join produces results which have no instance of the
	 * root. Nor when the query computes a value from several of its rows, since the
	 * rows which a fetched collection adds then change the value.
	 */
	@Override
	public boolean producesOneResultPerRoot() {
		if ( fromClause.getRoots().size() != 1 ) {
			return false;
		}
		final var sqmRoot = fromClause.getRoots().get( 0 );
		boolean selectsRoot = false;
		for ( var node : selectedNodes() ) {
			if ( selectsCollection( node ) || selectsMoreThanStateOfRoot( node ) ) {
				return false;
			}
			selectsRoot = selectsRoot || selects( node, sqmRoot );
		}
		return selectsRoot
			&& !altersCardinality( sqmRoot, true )
			&& !computesAcrossRows();
	}

	/**
	 * Does this query group its rows, or select or order by an aggregate or window
	 * function, whose value depends on rows of the query other than the row it
	 * belongs to? A subquery is evaluated for each row, and so it does not count.
	 */
	public boolean computesAcrossRows() {
		if ( groupsRows() ) {
			return true;
		}
		final var walker = new AcrossRowsWalker();
		for ( var node : selectedNodes() ) {
			node.accept( walker );
		}
		return walker.acrossRows || ordersAcrossRows();
	}

	/**
	 * Is this query ordered by an aggregate or window function? One which refers to
	 * an element of a fetched collection orders the rows which the fetch adds, and
	 * so it does not count.
	 */
	private boolean ordersAcrossRows() {
		final var orderByClause = getOrderByClause();
		if ( orderByClause != null ) {
			for ( var sortSpecification : orderByClause.getSortSpecifications() ) {
				// a reference to an item of the select clause was already considered
				if ( !( sortSpecification.getSortExpression() instanceof SqmAliasedNodeRef ) ) {
					final var walker = new OrderAcrossRowsWalker();
					sortSpecification.getSortExpression().accept( walker );
					if ( walker.acrossRows && !walker.refersToFetchedCollection ) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private boolean groupsRows() {
		return !getGroupByClauseExpressions().isEmpty() || getHavingClausePredicate() != null;
	}

	private static class AcrossRowsWalker extends BaseSemanticQueryWalker {
		boolean acrossRows;

		@Override
		public Object visitOver(@Nonnull SqmOver<?> over) {
			acrossRows = true;
			return super.visitOver( over );
		}

		@Override
		public Object visitFunction(@Nonnull SqmFunction<?> sqmFunction) {
			switch ( sqmFunction.getFunctionDescriptor().getFunctionKind() ) {
				case AGGREGATE, ORDERED_SET_AGGREGATE, WINDOW -> acrossRows = true;
				case NORMAL, SET_RETURNING -> {
				}
			}
			return super.visitFunction( sqmFunction );
		}

		@Override
		public Object visitSubQueryExpression(@Nonnull SqmSubQuery<?> expression) {
			return expression;
		}
	}

	private static final class OrderAcrossRowsWalker extends AcrossRowsWalker {
		boolean refersToFetchedCollection;

		private Object visitPath(SqmPath<?> path) {
			for ( SqmPath<?> part = path; part != null; part = part.getLhs() ) {
				// a fetched association which is not a collection adds no rows
				if ( part instanceof SqmAttributeJoin<?, ?> join && join.isFetched() && isCollectionJoin( join ) ) {
					refersToFetchedCollection = true;
				}
			}
			return path;
		}

		@Override
		public Object visitQualifiedAttributeJoin(SqmAttributeJoin<?, ?> join) {
			return visitPath( join );
		}

		@Override
		public Object visitBasicValuedPath(SqmBasicValuedSimplePath<?> path) {
			return visitPath( path );
		}

		@Override
		public Object visitEmbeddableValuedPath(SqmEmbeddedValuedSimplePath<?> path) {
			return visitPath( path );
		}

		@Override
		public Object visitEntityValuedPath(SqmEntityValuedSimplePath<?> path) {
			return visitPath( path );
		}

		@Override
		public Object visitPluralValuedPath(SqmPluralValuedSimplePath<?> path) {
			return visitPath( path );
		}
	}

	/**
	 * Are the rows of this query which repeat the entities it selects just the rows
	 * which fetched collections add to one row of the query? Then they are merged
	 * into one result, since a fetch join never changes the number of results.
	 * <p>
	 * This is the case when the query {@linkplain #producesOneResultPerRoot produces
	 * one result for each instance of its root}. It is also the case when the query
	 * selects nothing but entities, and state of the entities it selects, and those
	 * entities determine every element of the from clause but for fetched joins, so
	 * that they identify the row of the query. An element is determined when it is
	 * one of the selected entities, or when it is joined by an inner, or unrestricted
	 * left, join of a singular attribute of a determined element, or when it owns a
	 * determined element by a one-to-many or one-to-one association, which is inner
	 * joined all the way from its root.
	 * <p>
	 * Otherwise, the rows which repeat the selected entities might belong to different
	 * rows of the query, which are different results, even when they hold the same
	 * values. For example, two holders which share an owner are two results of
	 * {@code select o from Holder h join h.owner o}, whether or not the query also
	 * fetches a collection of the owner.
	 */
	@Override
	public boolean mergesRepeatedEntities() {
		return producesOneResultPerRoot() || selectedEntitiesIdentifyRows();
	}

	private boolean selectedEntitiesIdentifyRows() {
		// when every selection is a path, only grouping and ordering compute values
		// across rows
		if ( groupsRows() || ordersAcrossRows() ) {
			return false;
		}
		final List<SqmPath<?>> paths = new ArrayList<>();
		for ( var node : selectedNodes() ) {
			if ( !collectSelectedPaths( node, paths ) ) {
				return false;
			}
		}
		final Set<NavigablePath> entities = new HashSet<>();
		final Set<SqmPath<?>> determined = newSetFromMap( new IdentityHashMap<>() );
		for ( var path : paths ) {
			if ( path.getNodeType() instanceof EntityDomainType<?> ) {
				entities.add( path.getNavigablePath() );
				determined.add( unwrapped( path ) );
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
		final List<SqmJoin<?, ?>> joins = new ArrayList<>();
		for ( var root : fromClause.getRoots() ) {
			collectJoinsOfRows( root, joins );
		}
		determine( joins, determined );
		for ( var root : fromClause.getRoots() ) {
			if ( !determined.contains( root ) ) {
				return false;
			}
		}
		for ( var join : joins ) {
			if ( !determined.contains( unwrapped( join ) ) ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Does the query select an implicitly joined collection element, or refer to
	 * one in a join predicate? Explicit collection fetches cannot be used in these
	 * positions, as checked by semantic validation.
	 */
	public boolean selectsElementsAsRows() {
		for ( var node : selectedNodes() ) {
			if ( selectsCollection( node ) || refersToCollectionElement( node ) ) {
				return true;
			}
		}
		final List<SqmJoin<?, ?>> joins = new ArrayList<>();
		for ( var root : fromClause.getRoots() ) {
			collectJoinsOfRows( root, joins );
		}
		for ( var join : joins ) {
			final var predicate = join.getJoinPredicate();
			if ( predicate != null && refersToCollectionElement( predicate ) ) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The elements of the from clause which belong to the rows of this query, that
	 * is, its roots, and every join but the joins which fetch a collection, and
	 * whatever is joined to those. Their identifiers identify a row of the query.
	 */
	public @Nonnull List<SqmFrom<?, ?>> getFromElementsOfRows() {
		final List<SqmJoin<?, ?>> joins = new ArrayList<>();
		final List<SqmFrom<?, ?>> elements = new ArrayList<>( fromClause.getRoots() );
		for ( var root : fromClause.getRoots() ) {
			collectJoinsOfRows( root, joins );
		}
		elements.addAll( joins );
		return elements;
	}

	private static boolean refersToCollectionElement(@Nonnull SqmVisitableNode node) {
		final boolean[] selected = { false };
		node.accept( new SqmPathVisitor( path -> {
			if ( belongsToCollectionElement( path ) ) {
				selected[0] = true;
			}
		} ) );
		return selected[0];
	}

	/**
	 * Collect the joins of the given element of the from clause which belong to the
	 * rows of the query, that is, every join but the joins which fetch a collection,
	 * and whatever is joined to those.
	 */
	private static void collectJoinsOfRows(
			@Nonnull SqmFrom<?, ?> from,
			@Nonnull List<SqmJoin<?, ?>> joins
	) {
		for ( var join : from.getSqmJoins() ) {
			if ( !( join instanceof SqmAttributeJoin<?, ?> attributeJoin
					&& attributeJoin.isFetched() && isCollectionJoin( join ) ) ) {
				joins.add( join );
				collectJoinsOfRows( join, joins );
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			collectJoinsOfRows( treat, joins );
		}
	}

	/**
	 * Add every element of the from clause which the given elements determine. A
	 * singular attribute determines its target, unless it is joined by a right or
	 * full join, or by a left join with a restriction. The element of a one-to-many
	 * association, or the target of a one-to-one association, determines its owner,
	 * as long as it is never null, since it is inner joined all the way from a root
	 * which is never null, since there is no right or full join.
	 */
	private static void determine(@Nonnull List<SqmJoin<?, ?>> joins, @Nonnull Set<SqmPath<?>> determined) {
		boolean nullableRoots = false;
		for ( var join : joins ) {
			if ( addsRows( join ) ) {
				nullableRoots = true;
			}
		}
		boolean changed = true;
		while ( changed ) {
			changed = false;
			for ( var join : joins ) {
				final var lhs = join.getLhs();
				if ( lhs != null && join instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
					final var owner = unwrapped( lhs );
					final var joined = unwrapped( join );
					if ( determined.contains( owner ) ) {
						if ( isSingularJoin( join ) && !isUndeterminedOuterJoin( join ) ) {
							changed = determined.add( joined ) || changed;
						}
					}
					else if ( determined.contains( joined )
							&& !nullableRoots
							&& identifiesOwner( attributeJoin )
							&& isInnerJoinedFromRoot( join ) ) {
						changed = determined.add( owner ) || changed;
					}
				}
			}
		}
	}

	/**
	 * Is there at most one owner for each element of the given association?
	 */
	private static boolean identifiesOwner(@Nonnull SqmAttributeJoin<?, ?> join) {
		return switch ( join.getAttribute().getAttributeClassification() ) {
			case ONE_TO_MANY, ONE_TO_ONE -> true;
			case MANY_TO_ONE, MANY_TO_MANY, ELEMENT_COLLECTION, EMBEDDED, BASIC, ANY -> false;
		};
	}

	private static boolean isInnerJoinedFromRoot(@Nonnull SqmJoin<?, ?> join) {
		SqmPath<?> current = join;
		while ( current instanceof SqmJoin<?, ?> currentJoin ) {
			if ( currentJoin.getSqmJoinType() != SqmJoinType.INNER ) {
				return false;
			}
			final var lhs = currentJoin.getLhs();
			if ( lhs == null ) {
				return true;
			}
			current = unwrapped( lhs );
		}
		return true;
	}

	/**
	 * The path which the given path treats, or else the given path.
	 */
	@Nonnull
	private static SqmPath<?> unwrapped(@Nonnull SqmPath<?> path) {
		SqmPath<?> current = path;
		while ( current instanceof SqmPathWrapper<?, ?> wrapper ) {
			current = wrapper.getWrappedPath();
		}
		return current;
	}

	private static boolean isCollectionJoin(@Nonnull SqmJoin<?, ?> join) {
		return join instanceof SqmAttributeJoin<?, ?> attributeJoin
			&& attributeJoin.getAttribute().isCollection();
	}

	/**
	 * Collect the paths selected by the given node, unless it selects something
	 * which is not a path, or a collection, or something which belongs to an
	 * element of an implicitly joined collection.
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
	 * Does this query order by scalar expressions involving only the entity
	 * it selects and its singular attributes?
	 */
	public boolean ordersByStateOfSelectedEntity() {
		if ( getSortSpecifications().isEmpty() ) {
			return true;
		}
		final var selections = selectedNodes();
		if ( selections.size() != 1 || !( selections.get( 0 ) instanceof SqmPath<?> entity ) || ordersAcrossRows() ) {
			return false;
		}
		final var entities = singleton( entity.getNavigablePath() );
		final var paths = new ArrayList<SqmPath<?>>();
		final var visitor = new ReferencedPathVisitor( paths::add );
		for ( var sort : getSortSpecifications() ) {
			if ( sort.getSortExpression() instanceof SqmPath<?> path ) {
				paths.add( path );
			}
			else {
				visitor.visitSortSpecification( sort );
			}
		}
		for ( var path : paths ) {
			if ( !isStateOfEntity( path, entities ) ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Also finds a root or join which is referred to by its alias alone, and
	 * the path which a foreign key, element, or index expression refers to.
	 */
	private static final class ReferencedPathVisitor extends SqmPathVisitor {
		private final Consumer<SqmPath<?>> pathConsumer;

		ReferencedPathVisitor(Consumer<SqmPath<?>> pathConsumer) {
			super( pathConsumer );
			this.pathConsumer = pathConsumer;
		}

		@Override
		public Object visitRootPath(SqmRoot<?> root) {
			pathConsumer.accept( root );
			return root;
		}

		@Override
		public Object visitRootFunction(SqmFunctionRoot<?> root) {
			return visitRootPath( root );
		}

		@Override
		public Object visitQualifiedFunctionJoin(SqmFunctionJoin<?> join) {
			pathConsumer.accept( join );
			return join;
		}

		@Override
		public Object visitCrossJoin(SqmCrossJoin<?, ?> join) {
			pathConsumer.accept( join );
			return join;
		}

		@Override
		public Object visitQualifiedEntityJoin(SqmEntityJoin<?, ?> join) {
			pathConsumer.accept( join );
			return join;
		}

		@Override
		public Object visitFkExpression(SqmFkExpression<?> fkExpression) {
			pathConsumer.accept( fkExpression.getLhs() );
			return fkExpression;
		}

		@Override
		public Object visitIndexedPluralAccessPath(SqmIndexedCollectionAccessPath<?> path) {
			pathConsumer.accept( path );
			return path;
		}

		@Override
		public Object visitElementAggregateFunction(SqmElementAggregateFunction<?> path) {
			pathConsumer.accept( path );
			return path;
		}

		@Override
		public Object visitIndexAggregateFunction(SqmIndexAggregateFunction<?> path) {
			pathConsumer.accept( path );
			return path;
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
	 * Does this query select just one of its roots, and the same entity as the
	 * selected root of the given query? A set operation which removes duplicates
	 * then treats rows holding the same instance as the same result.
	 */
	public boolean selectsSameRootAs(@Nonnull SqmQuerySpec<?> querySpec) {
		final var root = getSelectedRoot();
		final var otherRoot = querySpec.getSelectedRoot();
		return root != null && otherRoot != null
			&& root.getEntityName().equals( otherRoot.getEntityName() );
	}

	/**
	 * The entity root selected by this query, if it selects just one root.
	 * Other roots may restrict or repeat the selected root.
	 */
	public @Nullable SqmRoot<?> getSelectedRoot() {
		final var selections = selectedNodes();
		return selections.size() == 1
			&& selections.get( 0 ) instanceof SqmRoot<?> root
			&& root.getReferencedPathSource() instanceof EntityDomainType<?>
			&& fromClause.getRoots().contains( root )
					? root
					: null;
	}

	/**
	 * The entity root whose instances the results of this query are identified
	 * by, when the rows which repeat an instance of it are merged into one
	 * result: the {@linkplain #getSelectedRoot selected root}, or else the only
	 * root of a query which selects its root along with other items.
	 */
	public @Nullable SqmRoot<?> getResultRoot() {
		final var roots = fromClause.getRoots();
		return roots.size() == 1 && roots.get( 0 ).getReferencedPathSource() instanceof EntityDomainType<?>
				? roots.get( 0 )
				: getSelectedRoot();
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
	 * Does the given path navigate from an implicitly joined collection?
	 */
	private static boolean belongsToCollectionElement(@Nonnull SqmPath<?> path) {
		SqmPath<?> current = path;
		while ( current != null ) {
			if ( current != path && current instanceof SqmPluralValuedSimplePath<?> ) {
				return true;
			}
			current = navigatedFrom( current );
		}
		return false;
	}

	/**
	 * Does a join of the given element of the from clause multiply the rows of the query?
	 */
	private static boolean altersCardinality(
			@Nonnull SqmFrom<?, ?> from,
			boolean ignoreCollectionFetches
	) {
		for ( var sqmJoin : from.getSqmJoins() ) {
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
			if ( altersCardinality( sqmJoin, ignoreCollectionFetches ) ) {
				return true;
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			if ( altersCardinality( treat, ignoreCollectionFetches ) ) {
				return true;
			}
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

	@Internal
	@Nonnull
	public <X, Y> SqmFrom<X, Y> correlate(@Nonnull From<X, Y> parentFrom) {
		if ( parentFrom instanceof AbstractSqmFrom<X, Y> sqmFrom ) {
			final var correlated = sqmFrom.createCorrelation();
			addRoot( correlated.getCorrelatedRoot() );
			return correlated;
		}
		else {
			throw new IllegalArgumentException( "Cannot correlate from node [" + parentFrom + "]" );
		}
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
		SqmCollectionFetchValidator.validate( this );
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
