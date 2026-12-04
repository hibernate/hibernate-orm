package org.hibernate.query.sqm.tree.spi.select;

import jakarta.annotation.Nullable;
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
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;

import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.metamodel.EntityType;

import static java.util.Collections.emptySet;
import static java.util.Collections.unmodifiableList;
import static java.util.Collections.unmodifiableSet;
import static org.hibernate.query.sqm.spi.SqmQuerySource.CRITERIA;
import static org.hibernate.query.sqm.tree.spi.SqmCopyContext.noParamCopyContext;
import static org.hibernate.query.sqm.tree.spi.expression.Compatibility.isWrapper;
import static org.hibernate.query.sqm.tree.spi.expression.Compatibility.primitiveEquivalent;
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
		final var resultSelection = selections.length == 1 && isMatchingScalarSelection( selections[0] )
				? selections[0]
				: getResultSelection( selections );
		getQuerySpec().getSelectClause().setSelection( (SqmSelectableNode<?>) resultSelection );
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
		else if ( selections.size() == 1 && isMatchingScalarSelection( selections.get( 0 ) ) ) {
			return (JpaSelection<?>) selections.get( 0 );
		}
		else {
			return nodeBuilder().construct( resultType, selections );
		}
	}

	private boolean isMatchingScalarSelection(Selection<?> selection) {
		// Reuse a matching scalar value while preserving constructor projections for user-defined types.
		final Class<T> resultType = getResultType();
		final boolean wrapperResult = isWrapper( resultType );
		if ( ( resultType == String.class || wrapperResult )
				&& selection instanceof JpaSelection<?> jpaSelection
				&& !jpaSelection.isCompoundSelection() ) {
			final var selectionType = jpaSelection.getJavaTypeIfKnown();
			return selectionType == resultType || wrapperResult && selectionType == primitiveEquivalent( resultType );
		}
		return false;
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
		//TODO: detect queries with no 'group by', but aggregate functions
		//      in 'select' list (we don't even need to hit the database to
		//      know they return exactly one row)
		if ( queryPart instanceof SqmQuerySpec<?> querySpec
				&& !querySpec.isDistinct()
				&& querySpec.getGroupingExpressions().isEmpty() ) {
			// we can just remove any fetch joins and
			// replace the select list with count(*)
			for ( SqmRoot<?> root : querySpec.getRootList() ) {
				root.removeLeftFetchJoins();
			}
			querySpec.getSelectClause().setSelection( nodeBuilder().count() );
			if ( querySpec.getFetch() == null && querySpec.getOffset() == null ) {
				querySpec.setOrderByClause( null );
			}
			return copy;
		}
		else {
			// we have to wrap query in an outer query
			//TODO: do some deeper analysis for unions (simplify their select lists)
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
	}

	@Override
	@Nonnull
	public SqmSelectStatement<Boolean> createExistsQuery() {
		final SqmSelectStatement<?> copy = createCopy( noParamCopyContext(), Object.class );
		final SqmQueryPart<?> queryPart = copy.getQueryPart();
		//TODO: detect queries with no 'group by', but aggregate functions
		//      in 'select' list (we don't even need to hit the database to
		//      know they return exactly one row)
		if ( queryPart.isSimpleQueryPart() ) {
			final SqmQuerySpec<?> querySpec = (SqmQuerySpec<?>) queryPart;
			querySpec.setDistinct( false );
			if ( querySpec.getGroupingExpressions().isEmpty() ) {
				for ( SqmRoot<?> root : querySpec.getRootList() ) {
					root.removeLeftFetchJoins();
				}
				querySpec.getSelectClause().setSelection( nodeBuilder().literal( 1 ) );
			}
		}
		//TODO: do some deeper analysis for unions (simplify their select lists)
		aliasSelections( queryPart );
		@SuppressWarnings("unchecked")
		final SqmSubQuery<?> subquery =
				new SqmSubQuery<>( copy, (SqmQueryPart<Object>) queryPart, Object.class, nodeBuilder() );
		final SqmSelectStatement<Boolean> query = nodeBuilder().createQuery( Boolean.class );
		query.select( nodeBuilder().exists( subquery ) );
		if ( subquery.getFetch() == null && subquery.getOffset() == null ) {
			subquery.getQueryPart().setOrderByClause( null );
		}
		query.addCteStatements( getCteStatementMap() );
		return query;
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

	private void aliasSelection(@Nonnull JpaSelection<?> selection, @Nonnull LinkedHashSet<JpaSelection<?>> newSelections) {
		if ( selection.isCompoundSelection() || selection instanceof SqmDynamicInstantiation<?> ) {
			for ( JpaSelection<?> selectionItem : selection.getSelectionItems() ) {
				aliasSelection( selectionItem, newSelections );
			}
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
