package org.hibernate.query.sqm.tree.spi.select;

import jakarta.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.persistence.criteria.BooleanExpression;
import org.hibernate.Internal;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaCteCriteria;
import org.hibernate.query.criteria.JpaExpression;
import org.hibernate.query.criteria.JpaSelection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.spi.SemanticQueryWalker;
import org.hibernate.query.sqm.spi.SqmQuerySource;
import org.hibernate.query.sqm.internal.ParameterCollector;
import org.hibernate.query.sqm.internal.SqmPathVisitor;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.predicate.SqmPredicate;

import java.util.HashMap;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.SqmVisitableNode;
import org.hibernate.query.sqm.tree.spi.domain.SqmEntityValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.domain.SqmPathWrapper;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralPartJoin;
import org.hibernate.query.sqm.tree.spi.domain.SqmTreatedPath;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tuple.internal.AnonymousTupleType;
import org.hibernate.spi.NavigablePath;
import static org.hibernate.query.sqm.internal.SqmMappingModelHelper.resolveMappingModelExpressible;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.metamodel.EntityType;

import static java.util.Collections.emptySet;
import static java.util.Collections.newSetFromMap;
import static java.util.Collections.unmodifiableList;
import static java.util.Collections.unmodifiableSet;
import static org.hibernate.query.sqm.internal.SqmAggregateFunctionChecker.hasAggregateFunctions;
import static org.hibernate.query.sqm.spi.SqmQuerySource.CRITERIA;
import static org.hibernate.query.sqm.tree.spi.SqmCopyContext.noParamCopyContext;
import static org.hibernate.query.sqm.tree.spi.SqmJoinType.FULL;
import static org.hibernate.query.sqm.tree.spi.SqmJoinType.LEFT;
import static org.hibernate.query.sqm.tree.spi.SqmJoinType.RIGHT;
import static org.hibernate.query.sqm.tree.spi.jpa.ParameterCollector.collectParameters;

/**
 * @author Steve Ebersole
 */
public class SqmSelectStatement<T> extends AbstractSqmSelectQuery<T>
		implements JpaCriteriaQuery<T>, SqmStatement<T>, ParameterCollector {
	private final SqmQuerySource querySource;

	private @Nullable Set<SqmParameter<?>> parameters;

	public SqmSelectStatement(@Nonnull NodeBuilder nodeBuilder) {
		this( SqmQuerySource.HQL, nodeBuilder );
	}

	public SqmSelectStatement(@Nonnull SqmQuerySource querySource, @Nonnull NodeBuilder nodeBuilder) {
		//noinspection unchecked
		super( (Class<T>) Object.class, nodeBuilder );
		this.querySource = querySource;
	}

	public SqmSelectStatement(@Nonnull Class<T> resultJavaType, @Nonnull SqmQuerySource querySource, @Nonnull NodeBuilder nodeBuilder) {
		super( resultJavaType, nodeBuilder );
		this.querySource = querySource;
	}

	public SqmSelectStatement(
			@Nonnull SqmQueryPart<T> queryPart,
			@Nonnull Class<T> resultType,
			@Nonnull SqmQuerySource querySource,
			@Nonnull NodeBuilder builder) {
		super( queryPart, resultType, builder );
		this.querySource = querySource;
	}

	public SqmSelectStatement(
			@Nonnull SqmQueryPart<T> queryPart,
			@Nonnull Class<T> resultType,
			@Nonnull Map<String, SqmCteStatement<?>> cteStatements,
			@Nonnull SqmQuerySource querySource,
			@Nonnull NodeBuilder builder) {
		super( queryPart, cteStatements, resultType, builder );
		this.querySource = querySource;
	}

	/**
	 * @implNote This form is used from the criteria query API.
	 */
	public SqmSelectStatement(@Nonnull Class<T> resultJavaType, @Nonnull NodeBuilder nodeBuilder) {
		super( resultJavaType, nodeBuilder );
		this.querySource = CRITERIA;
	}

	/**
	 * @implNote This form is used when transforming HQL to criteria.
	 *           All it does is change the SqmQuerySource to CRITERIA
	 *           in order to allow correct parameter handing.
	 */
	public SqmSelectStatement(@Nonnull SqmSelectStatement<T> original) {
		this( original, original.getResultType() );
	}

	/**
	 * @implNote This form is used when transforming HQL to criteria with
	 * an explicit result type. All it does is change the SqmQuerySource
	 * to CRITERIA in order to allow correct parameter handing.
	 */
	public SqmSelectStatement(@Nonnull SqmSelectStatement<T> original, @Nonnull Class<T> resultType) {
		super( original.getQueryPart(),
				original.getCteStatementMap(),
				resultType,
				original.nodeBuilder() );
		this.querySource = CRITERIA;
	}

	private SqmSelectStatement(
			@Nonnull NodeBuilder builder,
			@Nonnull Map<String, SqmCteStatement<?>> cteStatements,
			@Nonnull Class<T> resultType,
			@Nonnull SqmQuerySource querySource,
			@Nullable Set<SqmParameter<?>> parameters) {
		super( builder, cteStatements, resultType );
		this.querySource = querySource;
		this.parameters = parameters;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> copy(@Nonnull SqmCopyContext context) {
		final var existing = context.getCopy( this );
		return existing != null ? existing : createCopy( context, getResultType() );
	}

	@Nonnull
	@Internal
	public <X> SqmSelectStatement<X> createCopy(@Nonnull SqmCopyContext context, @Nonnull Class<X> resultType) {
		final Set<SqmParameter<?>> hqlParameters = this.parameters;
		final Set<SqmParameter<?>> parameters;
		if ( hqlParameters == null ) {
			parameters = null;
		}
		else {
			parameters = new LinkedHashSet<>( hqlParameters.size() );
			for ( SqmParameter<?> parameter : hqlParameters ) {
				parameters.add( parameter.copy( context ) );
			}
		}
		final var newQuerySource = context.getQuerySource();
		//noinspection unchecked
		final SqmSelectStatement<X> statement = (SqmSelectStatement<X>) context.registerCopy(
				this,
				new SqmSelectStatement<>(
						nodeBuilder(),
						copyCteStatements( context ),
						resultType,
						newQuerySource == null ? getQuerySource() : newQuerySource,
						parameters
				)
		);
		//noinspection unchecked
		statement.setQueryPart( (SqmQueryPart<X>) getQueryPart().copy( context ) );
		return statement;
	}

	public void validateResultType(@Nullable Class<?> resultType) {
		SqmUtil.validateQueryReturnType( getQueryPart(), resultType );
	}

	@Nonnull
	@Override
	public NodeBuilder getCriteriaBuilder() {
		return nodeBuilder();
	}

	@Nonnull
	@Override
	public List<Order> getOrderList() {
		return unmodifiableList( getQueryPart().getSortSpecifications() );
	}

	@Nonnull
	@Override
	public SqmQuerySource getQuerySource() {
		return querySource;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> getQuerySpec() {
		if ( querySource == CRITERIA ) {
			if ( getQueryPart() instanceof SqmQuerySpec<T> querySpec ) {
				return querySpec;
			}
			throw new IllegalStateException(
					"Query group can't be treated as query spec. Use JpaSelectCriteria#getQueryPart to access query group details"
			);
		}
		else {
			return super.getQuerySpec();
		}
	}

	public boolean producesUniqueResults() {
		// For query groups we have to assume that duplicates are possible
		return !( getQueryPart() instanceof SqmQuerySpec<?> querySpec )
			|| querySpec.producesUniqueResults();
	}

	/**
	 * @see SqmQueryPart#producesOneResultPerRoot()
	 */
	public boolean producesOneResultPerRoot() {
		return getQueryPart().producesOneResultPerRoot();
	}

	/**
	 * @see SqmQueryPart#mergesRepeatedEntities()
	 */
	public boolean mergesRepeatedEntities() {
		return getQueryPart().mergesRepeatedEntities();
	}

	public boolean containsCollectionFetches() {
		return containsCollectionFetches( getQueryPart() );
	}

	private boolean containsCollectionFetches(@Nonnull SqmQueryPart<?> queryPart) {
		if ( queryPart instanceof SqmQuerySpec<?> querySpec ) {
			return querySpec.containsCollectionFetches();
		}
		else if ( queryPart instanceof SqmQueryGroup<?> queryGroup ) {
			// We only have to check the first one
			return containsCollectionFetches( queryGroup.getQueryParts().get( 0 ) );
		}
		else {
			throw new IllegalStateException("No SqmQueryPart");
		}
	}

	public boolean usesDistinct() {
		return usesDistinct( getQueryPart() );
	}

	private boolean usesDistinct(@Nonnull SqmQueryPart<?> queryPart) {
		if ( queryPart instanceof SqmQuerySpec<?> querySpec ) {
			return querySpec.getSelectClause().isDistinct();
		}
		else if ( queryPart instanceof SqmQueryGroup<?> queryGroup ) {
			// We only have to check the first one
			return usesDistinct( queryGroup.getQueryParts().get( 0 ) );
		}
		else {
			throw new IllegalStateException("No SqmQueryPart");
		}
	}

	@Nonnull
	@Override
	public Set<SqmParameter<?>> getSqmParameters() {
		if ( querySource == CRITERIA ) {
			assert parameters == null : "SqmSelectStatement (as Criteria) should not have collected parameters";
			return collectParameters( this );
		}
		else {
			return parameters == null ? emptySet() : unmodifiableSet( parameters );
		}
	}

	@Nonnull
	@Override
	public ParameterResolutions resolveParameters() {
		return SqmUtil.resolveParameters( this );
	}

	@Nullable
	@Override
	public <X> X accept(@Nonnull SemanticQueryWalker<X> walker) {
		return walker.visitSelectStatement( this );
	}

	@Override
	public void addParameter(@Nonnull SqmParameter<?> parameter) {
		if ( parameters == null ) {
			parameters = new LinkedHashSet<>();
		}
		parameters.add( parameter );
	}

	@Nonnull
	@Override
	protected <X> JpaCteCriteria<X> withInternal(@Nonnull String name, @Nonnull AbstractQuery<X> criteria) {
		if ( criteria instanceof SqmSubQuery<?> ) {
			throw new IllegalArgumentException(
					"Invalid query type provided to root query 'with' method, "
					+ "expecting a root query to use as CTE instead found a subquery"
			);
		}
		return super.withInternal( name, criteria );
	}

	@Nonnull
	@Override
	protected <X> JpaCteCriteria<X> withInternal(
			@Nonnull String name,
			@Nonnull AbstractQuery<X> baseCriteria,
			boolean unionDistinct,
			@Nonnull Function<JpaCteCriteria<X>,
			AbstractQuery<X>> recursiveCriteriaProducer) {
		if ( baseCriteria instanceof SqmSubQuery<?> ) {
			throw new IllegalArgumentException(
					"Invalid query type provided to root query 'with' method, "
					+ "expecting a root query to use as CTE instead found a subquery"
			);
		}
		return super.withInternal( name, baseCriteria, unionDistinct, recursiveCriteriaProducer );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// JPA

	@Nonnull
	@Override
	public SqmSelectStatement<T> distinct(boolean distinct) {
		super.distinct( distinct );
		return this;
	}

	@Nonnull
	@Override
	public Set<ParameterExpression<?>> getParameters() {
		// At this level, the number of parameters may still be growing as
		// nodes are added to the Criteria, so we recalculate this every time.
		// For a finalized set of parameters, use resolveParameters() instead
		assert querySource == SqmQuerySource.CRITERIA;
		return SqmUtil.getParameters( this );
	}

	@Nonnull
	@Override
	public <U> SqmSubQuery<U> subquery(@Nonnull EntityType<U> type) {
		return new SqmSubQuery<>( this, type, nodeBuilder() );
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public SqmSelectStatement<T> select(@Nonnull Selection<? extends T> selection) {
		if ( nodeBuilder().isJpaQueryComplianceEnabled() ) {
			checkSelectionIsJpaCompliant( selection );
		}
		getQuerySpec().setSelection( (JpaSelection<T>) adjustSelection( selection ) );
		return this;
	}

	@Nonnull
	private Selection<? extends T> adjustSelection(@Nonnull Selection<? extends T> selection) {
		if ( selection instanceof SqmPluralValuedSimplePath<?> pluralPath
				&& pluralPath.isMapAttributeAccess() ) {
			return pluralPath.get( CollectionPart.Nature.ELEMENT.getName() );
		}
		else {
			return selection;
		}
	}

	@Nonnull
	@Override @Deprecated
	public SqmSelectStatement<T> multiselect(@Nonnull Selection<?>... selections) {
		if ( nodeBuilder().isJpaQueryComplianceEnabled() ) {
			for ( Selection<?> selection : selections ) {
				checkSelectionIsJpaCompliant( selection );
			}
		}
		getQuerySpec().getSelectClause()
				.setSelection( (SqmSelectableNode<?>) getResultSelection( selections ) );
		return this;
	}

	@Nonnull
	@Override @Deprecated
	public SqmSelectStatement<T> multiselect(@Nonnull List<Selection<?>> selectionList) {
		if ( nodeBuilder().isJpaQueryComplianceEnabled() ) {
			for ( Selection<?> selection : selectionList ) {
				checkSelectionIsJpaCompliant( selection );
			}
		}
		getQuerySpec().getSelectClause()
				.setSelection( (SqmSelectableNode<?>) getResultSelection( selectionList ) );
		return this;
	}

	@Nonnull
	private JpaSelection<?> getResultSelection(@Nonnull List<Selection<?>> selections) {
		final Class<T> resultType = getResultType();
		if ( resultType == Object.class ) {
			return switch ( selections.size() ) {
				case 0 -> throw new IllegalArgumentException(
						"empty selections passed to criteria query typed as Object" );
				case 1 -> (JpaSelection<?>) selections.get( 0 );
				default -> nodeBuilder().array( selections );
			};
		}
		else if ( Tuple.class.isAssignableFrom( resultType ) ) {
			return nodeBuilder().tuple( selections );
		}
		else if ( resultType.isArray() ) {
			return nodeBuilder().array( resultType, selections );
		}
		else {
			return nodeBuilder().construct( resultType, selections );
		}
	}

	private void checkSelectionIsJpaCompliant(@Nonnull Selection<?> selection) {
		if ( selection instanceof SqmSubQuery<?> ) {
			throw new IllegalStateException(
					"The JPA specification does not support subqueries in select clauses. " +
							"Please disable the JPA query compliance if you want to use this feature." );
		}
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> orderBy(@Nonnull Order... orders) {
		final SqmOrderByClause sqmOrderByClause = new SqmOrderByClause( orders.length );
		for ( Order order : orders ) {
			sqmOrderByClause.addSortSpecification( (SqmSortSpecification) order );
		}
		getQueryPart().setOrderByClause( sqmOrderByClause );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> orderBy(@Nonnull List<Order> orders) {
		final SqmOrderByClause sqmOrderByClause = new SqmOrderByClause( orders.size() );
		for ( Order order : orders ) {
			sqmOrderByClause.addSortSpecification( (SqmSortSpecification) order );
		}
		getQueryPart().setOrderByClause( sqmOrderByClause );
		return this;
	}

	@Nonnull
	@Override
	public <U> SqmSubQuery<U> subquery(@Nonnull Class<U> type) {
		return new SqmSubQuery<>( this, type, nodeBuilder() );
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> where(@Nonnull Expression<Boolean> restriction) {
		super.where( restriction );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> where(@Nonnull BooleanExpression... restrictions) {
		super.where( restrictions );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> where(@Nonnull List<? extends Expression<Boolean>> restrictions) {
		super.where( restrictions );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> groupBy(@Nonnull Expression<?>... expressions) {
		super.groupBy( expressions );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> groupBy(@Nonnull List<Expression<?>> grouping) {
		super.groupBy( grouping );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> having(@Nonnull Expression<Boolean> booleanExpression) {
		super.having( booleanExpression );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> having(@Nonnull BooleanExpression... restrictions) {
		super.having( restrictions );
		return this;
	}

	@Nonnull
	@Override
	public SqmSelectStatement<T> having(@Nonnull List<? extends Expression<Boolean>> restrictions) {
		super.having( restrictions );
		return this;
	}

	@Override
	public @Nullable JpaExpression<Number> getOffset() {
		//noinspection unchecked
		return (JpaExpression<Number>) getQueryPart().getOffset();
	}

	@Nonnull
	@Override
	public JpaCriteriaQuery<T> offset(@Nullable JpaExpression<? extends Number> offset) {
		validateComplianceFetchOffset();
		getQueryPart().setOffset( offset );
		return this;
	}

	@Nonnull
	@Override
	public JpaCriteriaQuery<T> offset(@Nullable Number offset) {
		validateComplianceFetchOffset();
		getQueryPart().setOffset( nodeBuilder().value( offset ) );
		return this;
	}

	@Override
	public @Nullable JpaExpression<Number> getFetch() {
		//noinspection unchecked
		return (JpaExpression<Number>) getQueryPart().getFetch();
	}

	@Nonnull
	@Override
	public JpaCriteriaQuery<T> fetch(@Nullable JpaExpression<? extends Number> fetch) {
		validateComplianceFetchOffset();
		getQueryPart().setFetch( fetch );
		return this;
	}

	@Nonnull
	@Override
	public JpaCriteriaQuery<T> fetch(
			@Nullable JpaExpression<? extends Number> fetch,
			@Nonnull FetchClauseType fetchClauseType) {
		validateComplianceFetchOffset();
		getQueryPart().setFetch( fetch, fetchClauseType );
		return this;
	}

	@Nonnull
	@Override
	public JpaCriteriaQuery<T> fetch(@Nullable Number fetch) {
		validateComplianceFetchOffset();
		getQueryPart().setFetch( nodeBuilder().value( fetch ) );
		return this;
	}

	@Nonnull
	@Override
	public JpaCriteriaQuery<T> fetch(@Nullable Number fetch, @Nonnull FetchClauseType fetchClauseType) {
		validateComplianceFetchOffset();
		getQueryPart().setFetch( nodeBuilder().value( fetch ), fetchClauseType );
		return this;
	}

	@Nonnull
	@Override
	public FetchClauseType getFetchClauseType() {
		return getQueryPart().getFetchClauseType();
	}

	private void validateComplianceFetchOffset() {
		if ( nodeBuilder().isJpaQueryComplianceEnabled() ) {
			throw new IllegalStateException(
					"The JPA specification does not support the fetch or offset clause. " +
							"Please disable the JPA query compliance if you want to use this feature." );
		}
	}

	@Override
	@Nonnull
	public SqmSelectStatement<Long> createCountQuery() {
		final SqmSelectStatement<Long> copy = createCopy( noParamCopyContext(), Long.class );
		final SqmQueryPart<Long> queryPart = copy.getQueryPart();
		preserveOrderByExpressions( queryPart );
		if ( queryPart instanceof SqmQuerySpec<?> querySpec
				&& querySpec.getGroupingExpressions().isEmpty()
				&& querySpec.getHavingClausePredicate() == null
				&& querySpec.getFetch() == null && querySpec.getOffset() == null
				&& !hasAggregateFunctions( querySpec )
				// the selection does not contribute any joins, so it may be replaced
				&& !selectsImplicitJoins( querySpec ) ) {
			if ( !querySpec.isDistinct() && removesFetchJoins( querySpec ) ) {
				// a fetch join never adds results, but an inner fetch
				// join of a collection removes the results which have
				// no element, so test for the existence of an element
				replaceFetchJoins( copy, querySpec );
				querySpec.getSelectClause().setSelection( nodeBuilder().count() );
				querySpec.setOrderByClause( null );
				return copy;
			}
			final boolean countRoots = countsRoots( querySpec );
			if ( countRoots || !querySpec.isDistinct() ) {
				// we can just remove any fetch joins and
				// replace the select list with count(*),
				// or with a count of the distinct roots,
				// when each root has just one result
				for ( SqmRoot<?> root : querySpec.getRootList() ) {
					root.removeLeftFetchJoins();
				}
				querySpec.setDistinct( false );
				querySpec.getSelectClause().setSelection(
						countRoots
								? nodeBuilder().countDistinct( querySpec.getRootList().get( 0 ) )
								: nodeBuilder().count()
				);
				querySpec.setOrderByClause( null );
				return copy;
			}
		}
		// we have to wrap query in an outer query, where a fetch join
		// would just be a join, which might add rows, so remove fetch
		// joins from the query wherever we can
		removeFetchJoins( copy, queryPart );
		//TODO: do some deeper analysis for unions (simplify their select lists)
		// An entity-valued selection becomes a foreign key in a derived query.
		// Make its join explicit before that optimization can omit it.
		makeSelectedJoinsExplicit( queryPart );
		aliasSelections( queryPart );
		final SqmSelectStatement<Long> query = nodeBuilder().createQuery( Long.class );
		final SqmSubQuery<?> subquery = new SqmSubQuery<>( query, queryPart, Long.class, nodeBuilder() );
		query.from( subquery );
		query.select( nodeBuilder().count() );
		if ( subquery.getFetch() == null && subquery.getOffset() == null ) {
			subquery.getQueryPart().setOrderByClause( null );
		}
		query.addCteStatements( copy.getCteStatementMap() );
		return query;
	}

	private void preserveOrderByExpressions(SqmQueryPart<?> queryPart) {
		if ( queryPart instanceof SqmQuerySpec<?> querySpec
				&& !querySpec.isDistinct()
				&& querySpec.getFetch() == null && querySpec.getOffset() == null ) {
			// Removing ORDER BY must preserve aggregates and implicit joins which
			// affect the result count. Keep those expressions in the projection.
			for ( var sort : querySpec.getSortSpecifications() ) {
				final var expression = sortExpressionToPreserve( sort.getSortExpression() );
				if ( expression != null
						&& ( querySpec.getGroupingExpressions().isEmpty() && hasAggregateFunctions( expression )
							|| hasImplicitJoins( expression ) ) ) {
					querySpec.getSelectClause().addSelection( new SqmSelection<>(
							expression,
							nodeBuilder()
					) );
				}
			}
		}
	}

	private static @Nullable SqmExpression<?> sortExpressionToPreserve(SqmExpression<?> expression) {
		if ( expression instanceof SqmAliasedNodeRef ) {
			// The referenced expression is already in the select list.
			return null;
		}
		if ( expression instanceof SqmEntityValuedSimplePath<?> path && isSortedByKey( path ) ) {
			// Sorting by a to-one may use its foreign key or a left join, whereas
			// selecting it would require an inner join. Only preserve its owner.
			return path.getLhs();
		}
		return expression;
	}

	private static boolean isSortedByKey(SqmEntityValuedSimplePath<?> path) {
		final var lhs = path.getLhs();
		if ( lhs.getReferencedPathSource() instanceof AnonymousTupleType<?> ) {
			// A derived table or CTE exposes just the key of an entity.
			return true;
		}
		final var metamodel = path.nodeBuilder().getMappingMetamodel();
		var mapping = resolveMappingModelExpressible( path, metamodel, p -> null );
		if ( mapping == null && lhs.getNodeType() instanceof EntityDomainType<?> entityType ) {
			// The owner is itself an entity exposed by a derived table or CTE.
			mapping = metamodel.getEntityDescriptor( entityType.getHibernateEntityName() )
					.findSubPart( path.getReferencedPathSource().getPathName(), null );
		}
		return mapping instanceof ToOneAttributeMapping toOne
			&& toOne.getSideNature() == ForeignKeyDescriptor.Nature.KEY;
	}

	private static void makeSelectedJoinsExplicit(SqmQueryPart<?> queryPart) {
		if ( queryPart instanceof SqmQuerySpec<?> querySpec ) {
			final var joins = new HashMap<NavigablePath, SqmFrom<?, ?>>();
			for ( var selection : querySpec.getSelectClause().getSelections() ) {
				makeSelectedJoinsExplicit( selection.getSelectableNode(), joins );
			}
		}
		else {
			for ( var part : ( (SqmQueryGroup<?>) queryPart ).getQueryParts() ) {
				makeSelectedJoinsExplicit( part );
			}
		}
	}

	private static void makeSelectedJoinsExplicit(
			SqmSelectableNode<?> node,
			Map<NavigablePath, SqmFrom<?, ?>> joins
	) {
		if ( node instanceof SqmEntityValuedSimplePath<?> path ) {
			// A selected TREAT returns null for other subtypes, without filtering
			// those rows. Only its underlying association must be joined here.
			joinPath(
					path instanceof SqmTreatedPath<?, ?> treatedPath ? treatedPath.getWrappedPath() : path,
					joins
			);
		}
		else if ( node instanceof SqmPluralValuedSimplePath<?> path ) {
			// A collection is selected once for each row of its owner, and the
			// derived query selects the owner in its place. See aliasSelection().
			makeSelectedJoinsExplicit( path.getLhs(), joins );
		}
		else {
			node.visitSubSelectableNodes( child -> {
				if ( child != node ) {
					makeSelectedJoinsExplicit( child, joins );
				}
			} );
		}
	}

	private static SqmFrom<?, ?> joinPath(SqmPath<?> path, Map<NavigablePath, SqmFrom<?, ?>> joins) {
		if ( path instanceof SqmFrom<?, ?> from ) {
			return from;
		}
		final var existing = joins.get( path.getNavigablePath() );
		if ( existing != null ) {
			return existing;
		}
		final var join = path instanceof SqmTreatedPath<?, ?> treatedPath
				? joinTreatedPath( treatedPath, joins )
				: joinPath( joinPath( path.getLhs(), joins ), path );
		joins.put( path.getNavigablePath(), join );
		return join;
	}

	private static <L> SqmFrom<?, ?> joinPath(SqmFrom<?, L> lhs, SqmPath<?> path) {
		final var pathSource = path.getReferencedPathSource();
		final var nature = CollectionPart.Nature.fromNameExact( pathSource.getPathName() );
		if ( nature == null ) {
			return lhs.join( pathSource.getPathName() );
		}
		else if ( nature == CollectionPart.Nature.ELEMENT ) {
			// A join of a collection joins its elements.
			return lhs;
		}
		// A map key is part of the collection join,
		// not an association attribute of the element entity.
		final var join = new SqmPluralPartJoin<>( lhs, pathSource, null, SqmJoinType.INNER, path.nodeBuilder() );
		lhs.addSqmJoin( join );
		return join;
	}

	@SuppressWarnings("unchecked")
	private static <T, S extends T> SqmFrom<?, S> joinTreatedPath(
			SqmTreatedPath<T, S> path,
			Map<NavigablePath, SqmFrom<?, ?>> joins
	) {
		final var joined = (SqmFrom<?, T>) joinPath( path.getWrappedPath(), joins );
		return joined.treatAs( path.getJavaType() );
	}

	private static boolean selectsImplicitJoins(@Nonnull SqmQuerySpec<?> querySpec) {
		for ( var selection : querySpec.getSelectClause().getSelections() ) {
			if ( hasImplicitJoins( selection.getSelectableNode() ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasImplicitJoins(@Nonnull SqmVisitableNode node) {
		final boolean[] implicitJoins = { false };
		node.accept( new SqmPathVisitor( path -> {
			// A collection itself is not joined, but its owner might be.
			final SqmPath<?> start = path instanceof SqmPluralValuedSimplePath<?> ? path.getLhs() : path;
			for ( SqmPath<?> current = start; current != null && !( current instanceof SqmFrom<?, ?> ); ) {
				if ( current.getNodeType() instanceof EntityDomainType<?>
						|| current instanceof SqmPluralValuedSimplePath<?> ) {
					implicitJoins[0] = true;
					break;
				}
				current = current instanceof SqmPathWrapper<?, ?> wrapper
						? wrapper.getWrappedPath()
						: current.getLhs();
			}
		} ) );
		return implicitJoins[0];
	}

	/**
	 * Remove the fetch joins of every query of the given query part, wherever
	 * they {@linkplain #removesFetchJoins may be removed}.
	 */
	private void removeFetchJoins(@Nonnull SqmSelectStatement<?> statement, @Nonnull SqmQueryPart<?> queryPart) {
		if ( queryPart.isSimpleQueryPart() ) {
			final SqmQuerySpec<?> querySpec = queryPart.getFirstQuerySpec();
			if ( removesFetchJoins( querySpec ) ) {
				replaceFetchJoins( statement, querySpec );
			}
		}
		else {
			for ( var part : ( (SqmQueryGroup<?>) queryPart ).getQueryParts() ) {
				removeFetchJoins( statement, part );
			}
		}
	}

	/**
	 * Remove the fetch joins of the given query, replacing each inner fetch
	 * join of a collection with a test for the existence of an element.
	 */
	private void replaceFetchJoins(@Nonnull SqmSelectStatement<?> statement, @Nonnull SqmQuerySpec<?> querySpec) {
		for ( SqmRoot<?> root : querySpec.getRootList() ) {
			root.removeFetchJoins( fetch -> querySpec.applyPredicate( existsElement( statement, fetch ) ) );
		}
	}

	/**
	 * Whether every fetch join of the given query may be removed from its count
	 * query, replacing each inner fetch join of a collection with a test for the
	 * existence of an element. That's the case when nothing but other fetch joins
	 * refers to what a fetch join fetches, and when an inner fetch join of a
	 * collection, and every inner fetch join below it, is unrestricted.
	 */
	private static boolean removesFetchJoins(@Nonnull SqmQuerySpec<?> querySpec) {
		final Set<SqmFrom<?, ?>> fetched = newSetFromMap( new IdentityHashMap<>() );
		final List<SqmJoin<?, ?>> otherJoins = new ArrayList<>();
		for ( var root : querySpec.getRootList() ) {
			if ( !collectRemovedFetches( root, fetched, otherJoins, false ) ) {
				return false;
			}
		}
		if ( fetched.isEmpty() ) {
			return false;
		}
		final boolean[] refersToFetched = { false };
		final var visitor = new SqmPathVisitor( path -> {
			for ( SqmPath<?> lhs = path; lhs != null; lhs = lhs.getLhs() ) {
				if ( fetched.contains( lhs ) ) {
					refersToFetched[0] = true;
				}
			}
		} );
		for ( var selection : querySpec.getSelectClause().getSelections() ) {
			selection.getSelectableNode().accept( visitor );
		}
		final var restriction = querySpec.getRestriction();
		if ( restriction != null ) {
			restriction.accept( visitor );
		}
		for ( var expression : querySpec.getGroupByClauseExpressions() ) {
			expression.accept( visitor );
		}
		final var having = querySpec.getHavingClausePredicate();
		if ( having != null ) {
			having.accept( visitor );
		}
		final var orderByClause = querySpec.getOrderByClause();
		if ( orderByClause != null ) {
			for ( var sortSpecification : orderByClause.getSortSpecifications() ) {
				sortSpecification.getSortExpression().accept( visitor );
			}
		}
		for ( var join : otherJoins ) {
			final var predicate = join.getJoinPredicate();
			if ( predicate != null ) {
				predicate.accept( visitor );
			}
		}
		return !refersToFetched[0];
	}

	/**
	 * Collect the left fetch joins and the inner fetch joins of collections of the
	 * given element of the from clause, and whatever belongs to them, which are
	 * removed from the count query, and the joins which are kept.
	 *
	 * @return {@code false} if a removed fetch join can't be removed
	 */
	private static boolean collectRemovedFetches(
			@Nonnull SqmFrom<?, ?> from,
			@Nonnull Set<SqmFrom<?, ?>> fetched,
			@Nonnull List<SqmJoin<?, ?>> otherJoins,
			boolean treated) {
		for ( var join : from.getSqmJoins() ) {
			final boolean left = join.getSqmJoinType() == LEFT;
			if ( join instanceof SqmAttributeJoin<?, ?> attributeJoin && attributeJoin.isFetched()
					&& ( left || attributeJoin.getAttribute().isCollection() ) ) {
				// an element of a treated collection can't be tested by correlation
				if ( !left && treated || !collectFetched( join, fetched, left ) ) {
					return false;
				}
			}
			else {
				otherJoins.add( join );
				if ( !collectRemovedFetches( join, fetched, otherJoins, treated ) ) {
					return false;
				}
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			if ( !collectRemovedFetches( treat, fetched, otherJoins, true ) ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Collect the given fetch join, and the fetch joins below it.
	 *
	 * @return {@code false} if a join below it is not a fetch join, or something
	 *         below it is treated, or if it is tested for existence, but it or an
	 *         inner fetch join below it is restricted
	 */
	private static boolean collectFetched(
			@Nonnull SqmJoin<?, ?> fetch,
			@Nonnull Set<SqmFrom<?, ?>> fetched,
			boolean removedOnly) {
		if ( !removedOnly && fetch.getJoinPredicate() != null
				|| !fetch.getSqmTreats().isEmpty() ) {
			return false;
		}
		fetched.add( fetch );
		for ( var join : fetch.getSqmJoins() ) {
			if ( !( join instanceof SqmAttributeJoin<?, ?> attributeJoin && attributeJoin.isFetched() )
					|| !collectFetched( join, fetched, removedOnly || join.getSqmJoinType() == LEFT ) ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * A test for the existence of an element of the collection which the given
	 * inner fetch join fetches, and of whatever the inner fetch joins below it
	 * fetch.
	 */
	private @Nonnull SqmPredicate existsElement(
			@Nonnull SqmSelectStatement<?> statement,
			@Nonnull SqmAttributeJoin<?, ?> fetch) {
		final var subquery = statement.subquery( Integer.class );
		final SqmFrom<?, ?> owner = subquery.correlate( fetch.getLhs() );
		joinFetched( owner.join( fetch.getAttribute().getName() ), fetch );
		subquery.select( nodeBuilder().literal( 1 ) );
		return nodeBuilder().exists( subquery );
	}

	private static void joinFetched(@Nonnull SqmFrom<?, ?> join, @Nonnull SqmFrom<?, ?> fetch) {
		for ( var nested : fetch.getSqmJoins() ) {
			if ( nested.getSqmJoinType() != LEFT && nested instanceof SqmAttributeJoin<?, ?> attributeJoin ) {
				joinFetched( join.join( attributeJoin.getAttribute().getName() ), attributeJoin );
			}
		}
	}

	/**
	 * Whether the list of results of the given query holds just one result for
	 * each instance of its root, even though its rows might repeat the root,
	 * either because the rows of fetched collections are merged into the result
	 * for the root, or because the query selects nothing but distinct roots.
	 */
	private static boolean countsRoots(@Nonnull SqmQuerySpec<?> querySpec) {
		if ( querySpec.containsCollectionFetches() && querySpec.producesOneResultPerRoot() ) {
			return true;
		}
		else {
			// A right or full join produces null roots, which a
			// count of the distinct roots would not include
			return querySpec.isDistinct()
				&& selectsOnlyRoot( querySpec )
				&& !hasRightOrFullJoin( querySpec.getRootList().get( 0 ) );
		}
	}

	private static boolean selectsOnlyRoot(@Nonnull SqmQuerySpec<?> querySpec) {
		final var roots = querySpec.getRootList();
		final var selections = querySpec.getSelectClause().getSelections();
		return roots.size() == 1
			&& selections.size() == 1
			&& selections.get( 0 ).getSelectableNode() == roots.get( 0 );
	}

	private static boolean hasRightOrFullJoin(@Nonnull SqmFrom<?, ?> from) {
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

	@Override
	@Nonnull
	public SqmSelectStatement<Boolean> createExistsQuery() {
		final SqmSelectStatement<?> copy = createCopy( noParamCopyContext(), Object.class );
		final SqmQueryPart<?> queryPart = copy.getQueryPart();
		if ( queryPart instanceof SqmQuerySpec<?> querySpec ) {
			if ( querySpec.getFetch() == null && querySpec.getOffset() == null ) {
				querySpec.setDistinct( false );
			}
			preserveOrderByExpressions( queryPart );
			if ( !querySpec.isDistinct()
					&& querySpec.getGroupingExpressions().isEmpty()
					&& querySpec.getHavingClausePredicate() == null
					&& !hasAggregateFunctions( querySpec )
					&& !selectsImplicitJoins( querySpec ) ) {
				for ( var root : querySpec.getRootList() ) {
					root.removeLeftFetchJoins();
				}
				// An order by clause which is kept may refer to an item of the select list
				resolveSelectionReferences( querySpec );
				querySpec.getSelectClause().setSelection( nodeBuilder().literal( 1 ) );
			}
		}
		makeSelectedJoinsExplicit( queryPart );
		//TODO: do some deeper analysis for unions (simplify their select lists)
		aliasSelections( queryPart );
		if ( queryPart.getFetchExpression() == null && queryPart.getOffsetExpression() == null ) {
			queryPart.setOrderByClause( null );
		}
		final SqmSelectStatement<Boolean> query = nodeBuilder().createQuery( Boolean.class );
		@SuppressWarnings("unchecked")
		final var queryPartObject = (SqmQueryPart<Object>) queryPart;
		final SqmSubQuery<?> subquery;
		if ( hasLimitOverDistinctRows( queryPart ) ) {
			// MySQL and MariaDB ignore distinct and group by in an exists subquery
			// even when the subquery has a limit, so the rows go in a derived table.
			final SqmSubQuery<Integer> outer = query.subquery( Integer.class );
			outer.from( new SqmSubQuery<>( outer, queryPartObject, Object.class, nodeBuilder() ) );
			outer.select( nodeBuilder().literal( 1 ) );
			subquery = outer;
		}
		else {
			subquery = new SqmSubQuery<>( copy, queryPartObject, Object.class, nodeBuilder() );
		}
		query.select( nodeBuilder().exists( subquery ) );
		query.addCteStatements( copy.getCteStatementMap() );
		return query;
	}

	private static boolean hasLimitOverDistinctRows(SqmQueryPart<?> queryPart) {
		return ( queryPart.getFetchExpression() != null || queryPart.getOffsetExpression() != null )
			&& !( queryPart instanceof SqmQuerySpec<?> querySpec
					&& !querySpec.isDistinct()
					&& querySpec.getGroupingExpressions().isEmpty()
					&& querySpec.getHavingClausePredicate() == null
					&& !hasAggregateFunctions( querySpec ) );
	}

	/**
	 * Add synthetic aliases to all elements of the {@code select}
	 * list, allowing the query to be reused as a subquery.
	 */
	private <S> void aliasSelections(@Nonnull SqmQueryPart<S> queryPart) {
		if ( queryPart.isSimpleQueryPart() ) {
			final SqmQuerySpec<S> querySpec = queryPart.getFirstQuerySpec();
			final SqmSelectClause selectClause = querySpec.getSelectClause();
			if ( selectClause.getSelections().isEmpty() ) {
				// The subquery needs an explicit select list.
				selectClause.setSelection( querySpec.getImplicitSelection() );
			}
			// The select list is flattened and its duplicates removed, and
			// so an item of the order by clause may not refer to its position.
			resolveSelectionReferences( querySpec );
			final LinkedHashSet<JpaSelection<?>> newSelections = new LinkedHashSet<>();
			aliasSelection( querySpec.getSelection(), newSelections );
			final JpaSelection<?> selection =
					newSelections.size() == 1
							? newSelections.iterator().next()
							: nodeBuilder().tuple( newSelections.toArray( new JpaSelection<?>[0] ) );
			//noinspection unchecked
			querySpec.setSelection( (JpaSelection<S>) selection );
		}
		else {
			( (SqmQueryGroup<?>) queryPart ).getQueryParts().forEach( this::aliasSelections );
		}
	}

	private static void resolveSelectionReferences(@Nonnull SqmQuerySpec<?> querySpec) {
		final var orderByClause = querySpec.getOrderByClause();
		if ( orderByClause != null && orderByClause.hasPositionalSortItem() ) {
			final var selections = querySpec.getSelectClause().getSelections();
			final List<SqmSortSpecification> sortSpecifications = new ArrayList<>();
			for ( var sort : orderByClause.getSortSpecifications() ) {
				if ( sort.getSortExpression() instanceof SqmAliasedNodeRef ref
						&& ref.getNavigablePath() == null
						&& ref.getPosition() <= selections.size()
						&& selections.get( ref.getPosition() - 1 ).getSelectableNode()
								instanceof SqmExpression<?> expression
						&& !expression.isCompoundSelection() ) {
					sortSpecifications.add( new SqmSortSpecification(
							expression,
							sort.getSortDirection(),
							sort.getNullPrecedence(),
							sort.isIgnoreCase()
					) );
				}
				else {
					sortSpecifications.add( sort );
				}
			}
			orderByClause.setSortSpecifications( sortSpecifications );
		}
	}

	private void aliasSelection(@Nonnull JpaSelection<?> selection, @Nonnull LinkedHashSet<JpaSelection<?>> newSelections) {
		if ( selection.isCompoundSelection() || selection instanceof SqmDynamicInstantiation<?> ) {
			for ( JpaSelection<?> selectionItem : selection.getSelectionItems() ) {
				aliasSelection( selectionItem, newSelections );
			}
		}
		else if ( selection instanceof SqmPluralValuedSimplePath<?> path ) {
			// A collection cannot be selected by a derived query. It is selected
			// once for each row of its owner, which is selected in its place.
			aliasSelection( path.getLhs(), newSelections );
		}
		// careful, if we don't want to reinsert the same selection
		// with a different hash (because we modified the alias) or
		// we'll get a broken LinkedHashSet containing dupe elements
		else if ( !newSelections.contains( selection ) ) {
			newSelections.add( selection.alias( "c" + newSelections.size() ) );
		}
	}

	private int aliasCounter = 0;

	@Nonnull
	@Override
	public String generateAlias() {
		return "var_" + (++aliasCounter);
	}
}
