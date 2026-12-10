package org.hibernate.query.sqm.sql.internal;

import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nullable;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.query.SortDirection;
import org.hibernate.query.sqm.mutation.internal.SqmInsertStrategyHelper;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.transform.ExpressionReplacementWalker;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.expression.AggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.QueryTransformer;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.from.AbstractTableGroup;
import org.hibernate.sql.ast.spi.query.from.CollectionTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoinProducer;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.results.internal.ResolvedSqlSelection;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.BasicType;

import static java.util.Collections.emptyList;
import static org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer.addResultRowIdentifierSelection;
import static org.hibernate.metamodel.mapping.EntityDiscriminatorMapping.DISCRIMINATOR_ROLE_NAME;
import static org.hibernate.dialect.function.spi.WindowFunctionSupport.Feature.WINDOW_FUNCTIONS;
import static org.hibernate.sql.ast.spi.query.SqlAstTreeHelper.hasFetchedPluralReachable;
import static org.hibernate.sql.ast.spi.query.from.SqlAstJoinType.*;

/**
 * Deals with many-valued join fetches in a query with pagination or a limit.
 * <p>
 * Pushes the offset/fetch of a top-level {@code QuerySpec} down into a derived
 * table over the root entity, leaving fetch joins of plural attributes on the
 * outer query so the limit applies to parent rows rather than to the cartesian
 * product of root and collection rows.
 * <p>
 * In the simplest case, given an HQL query
 * <pre>
 *     from Book b left join fetch b.authors where b.year = :y order by b.isbn
 * </pre>
 * with {@code setMaxResults(n)}, the resulting SQL is
 * <pre>
 *     select ... from (select b.&#42; from Book b
 *                          where b.year = ? order by b.isbn limit ?) b
 *                 left join Author a on a.book_isbn = b.isbn
 *                 order by b.isbn
 * </pre>
 * The transformer reuses the original primary root's primary table alias as the
 * derived table identification variable, so existing column references in the
 * outer that point at the primary root resolve through it without rewriting.
 * <p>
 * For more complex queries — multiple roots, non-fetch joins referenced in the
 * outer SELECT or ORDER BY — the inner derived table also has to expose those
 * additional aliases' columns. Those aliases are <em>absorbed</em>: their
 * referenced columns are projected from the inner with prefixed names, the
 * derived table column-list aliases them, and a walker rewrites every outer
 * {@code ColumnReference} that pointed at an absorbed alias to instead address
 * the derived table.
 * <p>
 * A selected value which involves a subquery, and which does not depend on a
 * fetched collection, is computed in the derived table, and exposed as one of
 * its columns, since the tables of the subquery cannot be absorbed.
 * <p>
 * Predicates and order-by elements may not reference fetched collection
 * elements (an HQL constraint we depend on here).
 * <p>
 * For tuple and constructor queries with collection fetch profiles, the same
 * separation preserves the original query rows even without pagination. Only
 * the joins contributed by profiles move outside. A hidden row number assigned
 * inside the derived table lets the result consumer load every collection row
 * while assembling each query result once. Explicit non-fetch joins remain
 * inside, so their duplicate results retain distinct row numbers.
 * <p>
 * The rows of the derived table are also numbered when the query itself joins
 * a collection which an entity graph or fetch profile fetches. The join of the
 * query remains inside, where it determines the rows which are paginated, and
 * so the derived table has a row for each element of the collection. The fetch
 * join outside then produces every element once for each of those rows, and
 * the row number lets a collection take its elements from just one of them.
 * <p>
 * When the database can't number the rows of a query, the derived table holds
 * the identifiers of the elements which make up each row in place of the row
 * number, and they identify the row instead.
 *
 * @author Gavin King
 */
public class CollectionFetchPaginationQueryTransformer implements QueryTransformer {
	private final boolean groupRowsByOwnerForScroll;
	private final boolean numberQueryRows;
	private final boolean computeInDerivedTable;
	private final Set<TableGroup> profileCollectionFetches;
	private final @Nullable ResultRowIdentifierQueryTransformer rowIdentifiers;

	public CollectionFetchPaginationQueryTransformer(boolean groupRowsByOwnerForScroll) {
		this( groupRowsByOwnerForScroll, false );
	}

	public CollectionFetchPaginationQueryTransformer(boolean groupRowsByOwnerForScroll, boolean numberQueryRows) {
		this( groupRowsByOwnerForScroll, numberQueryRows, numberQueryRows, null, null );
	}

	public CollectionFetchPaginationQueryTransformer(
			boolean groupRowsByOwnerForScroll, Set<TableGroup> profileCollectionFetches) {
		this(
				groupRowsByOwnerForScroll,
				profileCollectionFetches != null,
				profileCollectionFetches != null,
				profileCollectionFetches,
				null
		);
	}

	/**
	 * A transformer which identifies the rows of the derived table by the given
	 * identifiers of the elements which make them up, instead of numbering them.
	 */
	public CollectionFetchPaginationQueryTransformer(
			boolean groupRowsByOwnerForScroll,
			@Nonnull ResultRowIdentifierQueryTransformer rowIdentifiers) {
		this( groupRowsByOwnerForScroll, true, true, null, rowIdentifiers );
	}

	/**
	 * A transformer for a {@code distinct} query which computes a value across
	 * its rows, with an aggregate or window function. The value is computed in
	 * the derived table, where the rows which the fetched collections add don't
	 * change it. The rows of the derived table are distinct, and are neither
	 * numbered nor identified.
	 */
	public static CollectionFetchPaginationQueryTransformer forDistinctRows(boolean groupRowsByOwnerForScroll) {
		return new CollectionFetchPaginationQueryTransformer( groupRowsByOwnerForScroll, false, true, null, null );
	}

	private CollectionFetchPaginationQueryTransformer(
			boolean groupRowsByOwnerForScroll,
			boolean numberQueryRows,
			boolean computeInDerivedTable,
			@Nullable Set<TableGroup> profileCollectionFetches,
			@Nullable ResultRowIdentifierQueryTransformer rowIdentifiers) {
		this.groupRowsByOwnerForScroll = groupRowsByOwnerForScroll;
		this.numberQueryRows = numberQueryRows;
		this.computeInDerivedTable = computeInDerivedTable;
		this.profileCollectionFetches = profileCollectionFetches;
		this.rowIdentifiers = rowIdentifiers;
	}

	/**
	 * Whether the rows of a derived table can be numbered, either by a window
	 * function, or by a native function.
	 */
	public static boolean canNumberQueryRows(@Nonnull SessionFactoryImplementor factory) {
		return factory.getJdbcServices().getDialect().getWindowFunctionSupport().supports( WINDOW_FUNCTIONS )
			|| factory.getQueryEngine().getSqmFunctionRegistry().findFunctionDescriptor( "rownum" ) != null;
	}

	/**
	 * Whether a collection of the given kind holds an element once for each row
	 * it is read from, so that it must take its elements from just one row of a
	 * query which repeats its owner.
	 */
	public static boolean isBag(@Nonnull CollectionClassification classification) {
		return classification == CollectionClassification.BAG
			|| classification == CollectionClassification.ID_BAG;
	}

	@Override
	public QuerySpec transform(CteContainer cteContainer, QuerySpec querySpec, SqmToSqlAstConverter converter) {
		final var operand = operand( querySpec );
		// If we discovered a column reference that does not belong to either the
		// future outer query or the remaining inner query, this transformer can't
		// safely rewrite the shape. Leave the query unchanged in that case.
		return operand == null ? querySpec : transform( operand, converter );
	}

	private @Nonnull QuerySpec transform(@Nonnull Operand operand, @Nonnull SqmToSqlAstConverter converter) {
		final var querySpec = operand.querySpec();
		final String primaryAlias = operand.primaryAlias();
		applyInnerJoinFetchPredicates( querySpec, operand.movedJoins(), converter );
		// The inner SELECT is rebuilt from scratch, but the outer query still has to
		// project the original domain results. Capture them before the inner rewrite.
		final var originalSelections =
				new ArrayList<>( querySpec.getSelectClause().getSqlSelections() );
		final var columnNames = rebuildInnerSelect( operand );
		addProjectedExpressions( querySpec, primaryAlias, columnNames, operand.projectedExpressions() );
		detachMovedJoins( operand.movedJoins() );
		flattenSortSpecifications( querySpec );
		final var originalSortSpecifications =
				prepareInnerSortSpecifications( querySpec, operand.outerAliases(), primaryAlias, columnNames );
		var inner = querySpec.asSubQuery();
		final List<ColumnReference> resultRowIdentifiers;
		if ( rowIdentifiers != null ) {
			resultRowIdentifiers = identifyQueryRows( inner, primaryAlias, columnNames, rowIdentifiers );
		}
		else if ( numberQueryRows ) {
			final var numbered = numberQueryRows( inner, converter, operand.primaryRoot(),
					primaryAlias, operand.primaryTableExpression(), columnNames );
			inner = numbered.querySpec();
			resultRowIdentifiers = List.of( numbered.rowIdentifier() );
		}
		else {
			resultRowIdentifiers = emptyList();
		}
		return outerQuerySpec(
				querySpec.isRoot(),
				operand,
				inner,
				originalSelections,
				columnNames,
				originalSortSpecifications,
				resultRowIdentifiers,
				converter
		);
	}

	/**
	 * Push the offset and fetch of a set operation whose operands fetch collections
	 * into a derived table over the set operation itself, with the fetch joins of
	 * plural attributes moved to an outer query. Given
	 * <pre>
	 *     (select b from Book b left join fetch b.authors where b.year = :y
	 *      union select b from Book b left join fetch b.authors where b.price &lt; :p)
	 *     order by 1
	 * </pre>
	 * with {@code setMaxResults(n)}, the resulting SQL is
	 * <pre>
	 *     select ... from (select b.&#42; from (select b.&#42; from Book b where b.year = ?
	 *                                       union select b.&#42; from Book b where b.price &lt; ?) b
	 *                          order by b.isbn limit ?) b
	 *                 left join Author a on a.book_isbn = b.isbn
	 *                 order by 1
	 * </pre>
	 * Every operand is rewritten to the inner query which this transformer produces
	 * for a query without a set operation. The operands must agree on the root entity
	 * and on the columns their inner queries expose, which holds when they have the
	 * same join fetches, as HQL requires. The outer query is built from the first
	 * operand, whose selections the domain results of the statement refer to.
	 * <p>
	 * The operands need not agree on the type of the join which fetches a collection.
	 * An operand with an inner join fetch keeps only the roots which have an element,
	 * by a predicate of its own, and the outer query always uses a left join.
	 * <p>
	 * The rows of the set operation are limited by a query of their own, and not
	 * by an offset and fetch of the set operation itself, since not every database
	 * correctly joins a derived table which is a limited set operation.
	 *
	 * @return the outer query, or the given query group if it cannot be rewritten
	 */
	public @Nonnull QueryPart transform(@Nonnull QueryGroup queryGroup, @Nonnull SqmToSqlAstConverter converter) {
		final List<Operand> operands = new ArrayList<>();
		if ( !collectOperands( queryGroup, operands ) ) {
			return queryGroup;
		}
		final var first = operands.get( 0 );
		final List<List<SqlSelection>> originalSelections = new ArrayList<>( operands.size() );
		for ( var operand : operands ) {
			originalSelections.add( new ArrayList<>( operand.querySpec().getSelectClause().getSqlSelections() ) );
		}
		final var originalSortSpecifications =
				resolveSortSpecifications( queryGroup, originalSelections.get( 0 ) );
		if ( originalSortSpecifications == null ) {
			return queryGroup;
		}
		List<String> columnNames = null;
		for ( var operand : operands ) {
			applyInnerJoinFetchPredicates( operand.querySpec(), operand.movedJoins(), converter );
			final var operandColumnNames = rebuildInnerSelect( operand );
			detachMovedJoins( operand.movedJoins() );
			if ( columnNames == null ) {
				// The derived tables expose the columns under the names of the first operand
				columnNames = operandColumnNames;
			}
		}
		// An operand with an inner join fetch now has the effect of that join in a
		// predicate of its own. The joins of the outer query are shared by every
		// operand, and must not discard the rows of an operand with a left join fetch.
		for ( var moved : first.movedJoins() ) {
			final var join = moved.join();
			if ( join.getJoinType() == INNER && join.getPredicate() != null ) {
				join.setJoinType( LEFT );
			}
		}
		final var innerSortSpecifications =
				queryGroup.hasOffsetOrFetchClause()
						? prepareInnerSortSpecifications(
								originalSortSpecifications,
								operands,
								originalSelections,
								columnNames
						)
						// Only the outer query needs ordering when no rows are being limited.
						: List.<SortSpecification>of();
		final var primaryAlias = first.primaryAlias();
		final var inner = new QuerySpec( false, 1 );
		inner.getFromClause().addRoot( createDerivedRoot(
				converter,
				first.primaryRoot(),
				primaryAlias,
				first.primaryTableExpression(),
				new ArrayList<>( columnNames ),
				new QueryGroup( false, queryGroup.getSetOperator(), queryGroup.getQueryParts() )
		) );
		final var innerSelections = first.querySpec().getSelectClause().getSqlSelections();
		for ( int i = 0; i < columnNames.size(); i++ ) {
			inner.getSelectClause().addSqlSelection( new ResolvedSqlSelection(
					i,
					derivedColumn( primaryAlias, columnNames.get( i ), innerSelections.get( i ) ),
					(BasicType<?>) innerSelections.get( i ).getExpressionType().getSingleJdbcMapping()
			) );
		}
		for ( var sort : innerSortSpecifications ) {
			inner.addSortSpecification( sort );
		}
		inner.setOffsetClauseExpression( queryGroup.getOffsetClauseExpression() );
		inner.setFetchClauseExpression( queryGroup.getFetchClauseExpression(), queryGroup.getFetchClauseType() );
		return outerQuerySpec(
				queryGroup.isRoot(),
				first,
				inner,
				originalSelections.get( 0 ),
				columnNames,
				originalSortSpecifications,
				emptyList(),
				converter
		);
	}

	private static @Nonnull ColumnReference derivedColumn(
			@Nonnull String alias,
			@Nonnull String columnName,
			@Nonnull SqlSelection selection) {
		return new ColumnReference(
				alias,
				columnName,
				false,
				null,
				selection.getExpressionType().getSingleJdbcMapping()
		);
	}

	private boolean collectOperands(@Nonnull QueryGroup queryGroup, @Nonnull List<Operand> operands) {
		final List<QuerySpec> querySpecs = new ArrayList<>();
		for ( var queryPart : queryGroup.getQueryParts() ) {
			// An operand which is ordered or limited itself has rows we can't identify
			// with the rows of its root entity once its fetch joins are moved out
			if ( queryPart.hasSortSpecifications() || queryPart.hasOffsetOrFetchClause() ) {
				return false;
			}
			queryPart.visitQuerySpecs( querySpecs::add );
		}
		for ( var querySpec : querySpecs ) {
			final var operand =
					querySpec.hasSortSpecifications() || querySpec.hasOffsetOrFetchClause()
							? null
							: operand( querySpec );
			if ( operand == null
					|| !operand.projectedExpressions().isEmpty()
					|| !operands.isEmpty() && !operand.exposesSameColumnsAs( operands.get( 0 ) ) ) {
				return false;
			}
			operands.add( operand );
		}
		return !operands.isEmpty();
	}

	/**
	 * The sort specifications of a query group refer to the selections of its first
	 * query by position alone. Resolve them to those selections, as if they belonged
	 * to the first query, so that we know which of them depend on a moved join.
	 */
	private static @Nullable List<SortSpecification> resolveSortSpecifications(
			@Nonnull QueryGroup queryGroup,
			@Nonnull List<SqlSelection> originalSelections) {
		if ( !queryGroup.hasSortSpecifications() ) {
			return emptyList();
		}
		flattenSortSpecifications( queryGroup );
		final List<SortSpecification> sortSpecifications = new ArrayList<>();
		for ( var sort : queryGroup.getSortSpecifications() ) {
			if ( sort.getSortExpression() instanceof SqlSelectionExpression selectionExpression ) {
				final var selection = findSqlSelection(
						originalSelections,
						selectionExpression.getSelection().getValuesArrayPosition()
				);
				if ( selection == null ) {
					return null;
				}
				sortSpecifications.add( sort.withSortExpression( new SqlSelectionExpression( selection ) ) );
			}
			else {
				return null;
			}
		}
		return sortSpecifications;
	}

	private static @Nullable SqlSelection findSqlSelection(
			@Nonnull List<SqlSelection> sqlSelections,
			int valuesArrayPosition) {
		for ( var sqlSelection : sqlSelections ) {
			if ( sqlSelection.getValuesArrayPosition() == valuesArrayPosition ) {
				return sqlSelection;
			}
		}
		return null;
	}

	/**
	 * The sort specifications which order the rows of the set operation before
	 * they are limited. As for a single query, an ordering which depends on a
	 * moved join can only be applied by the outer query.
	 */
	private static @Nonnull List<SortSpecification> prepareInnerSortSpecifications(
			@Nonnull List<SortSpecification> originalSortSpecifications,
			@Nonnull List<Operand> operands,
			@Nonnull List<List<SqlSelection>> originalSelections,
			@Nonnull List<String> columnNames) {
		final var first = operands.get( 0 );
		final var innerSelections = first.querySpec().getSelectClause().getSqlSelections();
		final List<SortSpecification> innerSortSpecifications =
				new ArrayList<>( originalSortSpecifications.size() );
		for ( var sort : originalSortSpecifications ) {
			final var original = ( (SqlSelectionExpression) sort.getSortExpression() ).getSelection();
			if ( !sqlAstReferencesAnyAlias( original, first.outerAliases(), first.primaryAlias() ) ) {
				var selection = findSqlSelection( innerSelections, original.getExpression() );
				if ( selection == null ) {
					// Every operand must expose the expression which
					// occupies this position of its original selections
					final int index = originalSelections.get( 0 ).indexOf( original );
					final int position = columnNames.size();
					for ( int i = 0; i < operands.size(); i++ ) {
						final var operandSelection = originalSelections.get( i ).get( index );
						operands.get( i ).querySpec().getSelectClause().getSqlSelections().add(
								new ResolvedSqlSelection(
										position,
										operandSelection.getExpression(),
										(BasicType<?>) operandSelection.getExpressionType()
								)
						);
					}
					columnNames.add( "hib_gen_" + position );
					selection = innerSelections.get( position );
				}
				innerSortSpecifications.add( sort.withSortExpression( derivedColumn(
						first.primaryAlias(),
						columnNames.get( innerSelections.indexOf( selection ) ),
						selection
				) ) );
			}
		}
		return innerSortSpecifications;
	}

	/**
	 * A sort specification for an entity or embeddable value is a tuple of its
	 * columns, some of which might belong to a moved join. Sort by each column
	 * separately, so that the others can still order the inner query.
	 */
	private static void flattenSortSpecifications(@Nonnull QueryPart queryPart) {
		if ( queryPart.hasSortSpecifications() ) {
			final var sortSpecifications = queryPart.getSortSpecifications();
			final List<SortSpecification> flattened = new ArrayList<>( sortSpecifications.size() );
			for ( var sort : sortSpecifications ) {
				final var sqlTuple = SqlTupleContainer.getSqlTuple( sort.getSortExpression() );
				if ( sqlTuple == null ) {
					flattened.add( sort );
				}
				else {
					for ( var expression : sqlTuple.getExpressions() ) {
						flattened.add( sort.withSortExpression( expression ) );
					}
				}
			}
			sortSpecifications.clear();
			sortSpecifications.addAll( flattened );
		}
	}

	private @Nonnull QuerySpec outerQuerySpec(
			boolean root,
			@Nonnull Operand operand,
			@Nonnull QueryPart inner,
			@Nonnull List<SqlSelection> originalSelections,
			@Nonnull List<String> columnNames,
			@Nonnull List<SortSpecification> originalSortSpecifications,
			@Nonnull List<ColumnReference> resultRowIdentifiers,
			@Nonnull SqmToSqlAstConverter converter) {
		final String primaryAlias = operand.primaryAlias();
		final var outer = new QuerySpec( root, 1 );
		// the outer query returns the results, and locks the rows of its entities
		outer.applyLockingOf( operand.querySpec() );
		final var derivedRoot = createDerivedRoot(
				converter,
				operand.primaryRoot(),
				primaryAlias,
				operand.primaryTableExpression(),
				columnNames,
				inner
		);
		outer.getFromClause().addRoot( derivedRoot );
		final var rewriter =
				new ColumnReferenceRewriter( operand.absorption(), primaryAlias, operand.projectedExpressions() );
		reattachMovedJoins( derivedRoot, operand.movedJoins(), rewriter );
		addOuterSelections( outer, originalSelections, rewriter );
		for ( var resultRowIdentifier : resultRowIdentifiers ) {
			addResultRowIdentifierSelection( outer, resultRowIdentifier );
		}
		addOuterSortSpecifications(
				outer,
				originalSortSpecifications,
				operand.outerAliases(),
				primaryAlias,
				operand.primaryEntity(),
				rewriter,
				resultRowIdentifiers
		);
		return outer;
	}

	/**
	 * A query whose root entity can be isolated in a derived table, together
	 * with what must move out of that derived table, and what it must expose.
	 */
	private record Operand(
			@Nonnull QuerySpec querySpec,
			@Nonnull TableGroup primaryRoot,
			@Nonnull EntityMappingType primaryEntity,
			@Nonnull String primaryAlias,
			@Nonnull String primaryTableExpression,
			@Nonnull List<MovedJoin> movedJoins,
			@Nonnull Set<String> outerAliases,
			@Nonnull Map<Expression, ColumnReference> projectedExpressions,
			@Nonnull Map<AbsorbedKey, AbsorbedColumn> absorption) {

		boolean exposesSameColumnsAs(@Nonnull Operand operand) {
			if ( primaryEntity != operand.primaryEntity || absorption.size() != operand.absorption.size() ) {
				return false;
			}
			final var absorbedColumns = absorption.values().iterator();
			for ( var absorbedColumn : operand.absorption.values() ) {
				if ( absorbedColumns.next().jdbcMapping != absorbedColumn.jdbcMapping ) {
					return false;
				}
			}
			return true;
		}
	}

	private @Nullable Operand operand(@Nonnull QuerySpec querySpec) {
		final var roots = querySpec.getFromClause().getRoots();
		final var primaryRoot = primaryRoot( roots );
		if ( primaryRoot instanceof AbstractTableGroup
				&& primaryRoot.getModelPart() instanceof EntityMappingType primaryEntity
				&& primaryRoot.getPrimaryTableReference() instanceof NamedTableReference primaryTableReference ) {
			final String primaryAlias = primaryTableReference.getIdentificationVariable();
			final var movedJoins = collectMovedJoins( primaryRoot );
			// The collections fetched for the other roots are also joined outside
			// the derived table, so that they don't multiply the rows it limits
			for ( var root : roots ) {
				if ( root != primaryRoot ) {
					collectMovedPluralFetches( root, movedJoins );
				}
			}
			// Aliases that will still be directly reachable from the outer query after
			// the plural fetch joins are moved there. Anything else referenced by the
			// outer query has to be projected through the derived table first.
			final var outerAliases = collectOuterAliases( primaryAlias, movedJoins );
			final var projectedExpressions = collectProjectedExpressions( querySpec, outerAliases, primaryAlias );
			final var absorption = collectAbsorption( querySpec, roots, movedJoins, outerAliases, projectedExpressions );
			return absorption == null
					? null
					: new Operand(
							querySpec,
							primaryRoot,
							primaryEntity,
							primaryAlias,
							primaryTableReference.getTableExpression(),
							movedJoins,
							outerAliases,
							projectedExpressions,
							absorption
					);
		}
		else {
			return null;
		}
	}

	private Map<Expression, ColumnReference> collectProjectedExpressions(
			QuerySpec querySpec, Set<String> outerAliases, String primaryAlias) {
		final Map<Expression, ColumnReference> projectedExpressions = new LinkedHashMap<>();
		// When the rows are numbered, or distinct, they are the rows of the query
		// without its fetched collections, and so every value which does not depend
		// on a fetched collection is computed in the derived table, over just those
		// rows, which matters for an aggregate or window function. A value which
		// involves a subquery is always computed in the derived table, since the
		// tables of the subquery are not tables of the query, and so their columns
		// can't be exposed by the derived table to the outer query.
		for ( var selection : querySpec.getSelectClause().getSqlSelections() ) {
			final var expression = selection.getExpression();
			if ( expression.getColumnReference() == null
					&& ( computeInDerivedTable || containsSubquery( expression ) )
					&& !sqlAstReferencesAnyAlias( expression, outerAliases, primaryAlias ) ) {
				projectedExpressions.put( expression, new ColumnReference(
						primaryAlias, "hibernate_expr_" + selection.getValuesArrayPosition(),
						false, null, expression.getExpressionType().getSingleJdbcMapping() ) );
			}
		}
		// A value by which the query is ordered, and which is computed across its
		// rows, by an aggregate or window function, is always computed in the
		// derived table, since the outer query has the rows which the fetched
		// collections add, and does not group them
		if ( querySpec.hasSortSpecifications() ) {
			final var sortSpecifications = querySpec.getSortSpecifications();
			for ( int i = 0; i < sortSpecifications.size(); i++ ) {
				final var expression = sortSpecifications.get( i ).getSortExpression();
				if ( !( expression instanceof SqlSelectionExpression )
						&& !projectedExpressions.containsKey( expression )
						&& computesAcrossRows( expression )
						&& !sqlAstReferencesAnyAlias( expression, outerAliases, primaryAlias ) ) {
					projectedExpressions.put( expression, new ColumnReference(
							primaryAlias, "hibernate_sort_" + i,
							false, null, expression.getExpressionType().getSingleJdbcMapping() ) );
				}
			}
		}
		return projectedExpressions;
	}

	/**
	 * Whether the given expression is computed across the rows of its query, by
	 * an aggregate or window function. A subquery is evaluated for each row, and
	 * so it does not count.
	 */
	private static boolean computesAcrossRows(Expression expression) {
		class Walker extends AbstractSqlAstWalker {
			boolean found = false;

			@Override
			public void visitOver(Over<?> over) {
				found = true;
			}

			@Override
			public void visitSelfRenderingExpression(SelfRenderingExpression expression) {
				if ( expression instanceof AggregateFunctionExpression ) {
					found = true;
				}
				else {
					super.visitSelfRenderingExpression( expression );
				}
			}

			@Override
			public void visitSelectStatement(SelectStatement statement) {
			}
		}
		final var walker = new Walker();
		expression.accept( walker );
		return walker.found;
	}

	/**
	 * Whether the given expression involves a subquery, which has tables of
	 * its own, and so can only be evaluated where the tables it is correlated
	 * with are available.
	 */
	private static boolean containsSubquery(Expression expression) {
		class Walker extends AbstractSqlAstWalker {
			boolean found = false;

			@Override
			public void visitSelectStatement(SelectStatement statement) {
				found = true;
			}
		}
		final var walker = new Walker();
		expression.accept( walker );
		return walker.found;
	}

	private static void addProjectedExpressions(
			QuerySpec querySpec,
			String primaryAlias,
			List<String> columnNames,
			Map<Expression, ColumnReference> projectedExpressions) {
		for ( var entry : projectedExpressions.entrySet() ) {
			var projected = entry.getValue();
			String name = projected.getColumnExpression();
			while ( columnNames.contains( name ) ) {
				name += "_";
			}
			if ( !name.equals( projected.getColumnExpression() ) ) {
				projected = new ColumnReference( primaryAlias, name, false, null, projected.getJdbcMapping() );
				entry.setValue( projected );
			}
			querySpec.getSelectClause().addSqlSelection( new ResolvedSqlSelection(
					columnNames.size(), entry.getKey(), (BasicType<?>) projected.getJdbcMapping() ) );
			columnNames.add( name );
		}
	}

	private record NumberedQuery(QuerySpec querySpec, ColumnReference rowIdentifier) {}

	private static NumberedQuery numberQueryRows(
			QuerySpec inner,
			SqmToSqlAstConverter converter,
			TableGroup primaryRoot,
			String primaryAlias,
			String primaryTableExpr,
			List<String> columnNames) {
		final var factory = converter.getLoadQueryInfluencers().getSessionFactory();
		final boolean windowFunctions = factory.getJdbcServices().getDialect()
				.getWindowFunctionSupport().supports( WINDOW_FUNCTIONS );
		// Apply DISTINCT before numbering, otherwise the row number defeats DISTINCT.
		// Native rownum functions also need to run after grouping and pagination.
		if ( inner.getSelectClause().isDistinct() || !windowFunctions ) {
			final var distinctRows = createDerivedRoot( converter, primaryRoot, primaryAlias,
					primaryTableExpr, new ArrayList<>( columnNames ), inner );
			final var numbered = new QuerySpec( false, 1 );
			numbered.getFromClause().addRoot( distinctRows );
			for ( int i = 0; i < columnNames.size(); i++ ) {
				final var type = (BasicType<?>) inner.getSelectClause().getSqlSelections().get( i )
						.getExpressionType().getSingleJdbcMapping();
				numbered.getSelectClause().addSqlSelection( new ResolvedSqlSelection(
						i, new ColumnReference( primaryAlias, columnNames.get( i ), false, null, type ), type ) );
			}
			inner = numbered;
		}
		// Number source rows before fetching expands them.
		final var type = factory.getTypeConfiguration().getBasicTypeForJavaType( Long.class );
		final var engine = factory.getQueryEngine();
		final var rowNumber = windowFunctions
				? SqmInsertStrategyHelper.createRowNumberingExpression( inner, factory )
				: engine.getSqmFunctionRegistry().findFunctionDescriptor( "rownum" )
						.generateSqmExpression( emptyList(), type, engine ).convertToSqlAst( converter );
		String columnName = "hibernate_row_nr";
		while ( columnNames.contains( columnName ) ) {
			columnName += "_";
		}
		inner.getSelectClause().addSqlSelection(
				new ResolvedSqlSelection( columnNames.size(), rowNumber, type ) );
		columnNames.add( columnName );
		return new NumberedQuery( inner, new ColumnReference( primaryAlias, columnName, false, null, type ) );
	}

	/**
	 * Select the identifiers of the elements which make up each row of the query
	 * in the derived table, and return the columns of the derived table which then
	 * identify its rows.
	 */
	private static List<ColumnReference> identifyQueryRows(
			QuerySpec inner,
			String primaryAlias,
			List<String> columnNames,
			ResultRowIdentifierQueryTransformer rowIdentifiers) {
		final List<ColumnReference> identifiers = new ArrayList<>();
		for ( var column : rowIdentifiers.identifierColumns() ) {
			final var type = (BasicType<?>) column.getJdbcMapping();
			String columnName = "hibernate_row_id";
			while ( columnNames.contains( columnName ) ) {
				columnName += "_";
			}
			inner.getSelectClause().addSqlSelection(
					new ResolvedSqlSelection( columnNames.size(), column, type ) );
			columnNames.add( columnName );
			identifiers.add( new ColumnReference( primaryAlias, columnName, false, null, type ) );
		}
		return identifiers;
	}

	private List<MovedJoin> collectMovedJoins(TableGroup primaryRoot) {
		// Only plural fetched joins move to the outer — they are the
		// cartesian-product source we're trying to escape. Fetched singular
		// joins stay inside the inner so their columns can drive the
		// pagination's ORDER BY (e.g. {@code order by p.name} where {@code p}
		// is a fetched {@code @ManyToOne}); their columns get absorbed into
		// the derived table for the outer SELECT to reach. Plural fetches
		// nested under fetched singulars are also moved out — the parent
		// singular's table reference stays inner, and the plural's join
		// predicate gets absorbed-rewritten through the derived alias.
		final List<MovedJoin> movedJoins = new ArrayList<>();
		collectMovedPluralFetches( primaryRoot, movedJoins );
		return movedJoins;
	}

	private static Set<String> collectOuterAliases(String primaryAlias, List<MovedJoin> movedJoins) {
		final Set<String> outerAliases = new HashSet<>();
		outerAliases.add( primaryAlias );
		for ( var moved : movedJoins ) {
			collectAliases( moved.join().getJoinedGroup(), outerAliases );
		}
		return outerAliases;
	}

	private static @Nullable Map<AbsorbedKey, AbsorbedColumn> collectAbsorption(
			QuerySpec querySpec,
			List<TableGroup> roots,
			List<MovedJoin> movedJoins,
			Set<String> outerAliases,
			Map<Expression, ColumnReference> projectedExpressions) {
		final Map<AbsorbedKey, AbsorbedColumn> absorption = new LinkedHashMap<>();
		final var collector = new AbsorbedColumnCollector( outerAliases, absorption );
		collectAbsorbedReferences( querySpec, movedJoins, collector, projectedExpressions );
		return allAbsorbedAliasesRemainInner( roots, absorption ) ? absorption : null;
	}

	private static void collectAbsorbedReferences(
			QuerySpec querySpec,
			List<MovedJoin> movedJoins,
			AbsorbedColumnCollector collector,
			Map<Expression, ColumnReference> projectedExpressions) {
		// Walk the original outer content for any ColumnReference whose qualifier
		// is neither the primary alias nor inside a moved-out join. Those qualifiers
		// belong to TableGroups that stay in the inner — they need to be "absorbed"
		// into the derived table.
		for ( var selection : querySpec.getSelectClause().getSqlSelections() ) {
			if ( !projectedExpressions.containsKey( selection.getExpression() ) ) {
				selection.getExpression().accept( collector );
			}
		}
		if ( querySpec.hasSortSpecifications() ) {
			for ( var sort : querySpec.getSortSpecifications() ) {
				final var sortExpression = sort.getSortExpression();
				if ( sortExpression instanceof SqlSelectionExpression sqlSelection ) {
					if ( !projectedExpressions.containsKey( sqlSelection.getSelection().getExpression() ) ) {
						sqlSelection.getSelection().accept( collector );
					}
				}
				else if ( !projectedExpressions.containsKey( sortExpression ) ) {
					sortExpression.accept( collector );
				}
			}
		}
		// Moved fetch joins' predicates reference the join target (the parent
		// alias) plus the moved alias itself. For direct moves the parent is
		// the primary alias, and no rewriting is needed; for nested moves the
		// parent is a fetched singular's alias that is inner-only and gets
		// absorbed into the derived table here.
		for ( var moved : movedJoins ) {
			final var predicate = moved.join().getPredicate();
			if ( predicate != null ) {
				predicate.accept( collector );
			}
		}
	}

	private static boolean allAbsorbedAliasesRemainInner(
			List<TableGroup> roots,
			Map<AbsorbedKey, AbsorbedColumn> absorption) {
		final Set<String> innerAliases = new HashSet<>();
		for ( var root : roots ) {
			collectAliases( root, innerAliases );
		}
		// the primary alias is in both - that's fine
		for ( var key : absorption.keySet() ) {
			if ( !innerAliases.contains( key.qualifier() ) ) {
				// The rewriter only knows how to remap inner-only aliases through the
				// derived table. If an absorbed qualifier is not even part of the inner
				// query tree, this query shape is outside what this transformer supports.
				return false;
			}
		}
		return true;
	}

	private static void applyInnerJoinFetchPredicates(
			QuerySpec querySpec,
			List<MovedJoin> movedJoins,
			SqmToSqlAstConverter converter) {
		// Inner join fetches act as a filter on the parent rows (only parents that
		// have at least one matching child appear). To keep that semantics when the
		// fetch join moves to the outer, add an EXISTS predicate to the inner
		// referencing the joined group, so the inner pagination only sees parents
		// that would have matched the inner join.
		final var typeConfiguration = converter.getCreationContext().getTypeConfiguration();
		final var integerType = typeConfiguration.getBasicTypeForJavaType( Integer.class );
		final var booleanType = typeConfiguration.getBasicTypeForJavaType( Boolean.class );
		assert integerType != null;
		for ( var moved : movedJoins ) {
			final var join = moved.join();
			if ( join.getJoinType() == INNER && join.getPredicate() != null ) {
				final var existsSpec = new QuerySpec( false, 1 );
				existsSpec.getFromClause().addRoot( existsRootTableGroup( join ) );
				existsSpec.getSelectClause().addSqlSelection(
						new ResolvedSqlSelection(
								0,
								new QueryLiteral<>( 1, integerType ),
								integerType
						)
				);
				existsSpec.applyPredicate( join.getPredicate() );
				querySpec.applyPredicate(
						new ExistsPredicate(
								new SelectStatement( existsSpec ),
								false,
								booleanType
						)
				);
			}
		}
	}

	private static TableGroup existsRootTableGroup(TableGroupJoin join) {
		final var joinedGroup = join.getJoinedGroup();
		if ( joinedGroup instanceof CollectionTableGroup collectionTableGroup
				&& canUseCollectionTableOnlyExists( collectionTableGroup, join.getPredicate() ) ) {
			return createCollectionTableOnlyGroup( collectionTableGroup );
		}
		else {
			return joinedGroup;
		}
	}

	private static boolean canUseCollectionTableOnlyExists(
			CollectionTableGroup collectionTableGroup,
			org.hibernate.sql.ast.spi.query.predicate.Predicate joinPredicate) {
		final var pluralAttribute = collectionTableGroup.getModelPart();
		if ( !pluralAttribute.getCollectionDescriptor().isManyToMany() ) {
			return false;
		}
		else {
			final Set<String> nestedAliases = new HashSet<>();
			collectJoinedAliases( collectionTableGroup, nestedAliases );
			return !sqlAstReferencesAnyAlias( joinPredicate, nestedAliases, null )
				&& hasOnlySimpleJoinPredicates( collectionTableGroup );
		}
	}

	private static void collectJoinedAliases(TableGroup group, Set<String> aliases) {
		for ( var tableGroupJoin : group.getTableGroupJoins() ) {
			collectAliases( tableGroupJoin.getJoinedGroup(), aliases );
		}
		for ( var tableGroupJoin : group.getNestedTableGroupJoins() ) {
			collectAliases( tableGroupJoin.getJoinedGroup(), aliases );
		}
	}

	private static boolean hasOnlySimpleJoinPredicates(TableGroup group) {
		for ( var join : group.getTableGroupJoins() ) {
			if ( !hasOnlySimpleJoinPredicates( join ) ) {
				return false;
			}
		}
		for ( var join : group.getNestedTableGroupJoins() ) {
			if ( !hasOnlySimpleJoinPredicates( join ) ) {
				return false;
			}
		}
		return true;
	}

	private static boolean hasOnlySimpleJoinPredicates(TableGroupJoin join) {
		final var predicate = join.getPredicate();
		if ( predicate != null ) {
			final var modelPart = join.getJoinedGroup().getModelPart();
			if ( !(modelPart instanceof TableGroupJoinProducer joinProducer)
					|| !joinProducer.isSimpleJoinPredicate( predicate ) ) {
				return false;
			}
		}
		return hasOnlySimpleJoinPredicates( join.getJoinedGroup() );
	}

	private static CollectionTableGroup createCollectionTableOnlyGroup(CollectionTableGroup collectionTableGroup) {
		final var strippedGroup = new CollectionTableGroup(
				collectionTableGroup.canUseInnerJoins(),
				collectionTableGroup.getNavigablePath(),
				collectionTableGroup.getModelPart(),
				collectionTableGroup.isFetched(),
				collectionTableGroup.getSourceAlias(),
				collectionTableGroup.getPrimaryTableReference(),
				true,
				collectionTableGroup.getSqlAliasBase(),
				s -> false,
				null,
				collectionTableGroup.getModelPart().getCollectionDescriptor().getFactory()
		);
		for ( var tableReferenceJoin : collectionTableGroup.getTableReferenceJoins() ) {
			strippedGroup.addTableReferenceJoin( tableReferenceJoin );
		}
		return strippedGroup;
	}

	private static @Nonnull List<String> rebuildInnerSelect(@Nonnull Operand operand) {
		return rebuildInnerSelect(
				operand.querySpec(),
				operand.primaryEntity(),
				operand.primaryTableExpression(),
				operand.primaryAlias(),
				operand.absorption()
		);
	}

	private static List<String> rebuildInnerSelect(
			QuerySpec querySpec,
			EntityMappingType primaryEntity,
			String primaryTableExpr,
			String primaryAlias,
			Map<AbsorbedKey, AbsorbedColumn> absorption) {
		// Rebuild inner SELECT: primary entity's primary table columns (kept under their
		// original names so outer refs to the primary alias resolve naturally) and
		// absorbed columns (renamed to <alias>_<col> in the derived column list).
		// The returned columnNames list must stay in lockstep with the inner SELECT
		// projection order because QueryPartTableGroup uses it as the derived table's
		// explicit column list.
		final List<String> columnNames = new ArrayList<>();
		querySpec.getSelectClause().getSqlSelections().clear();
		addPrimaryTableSelections( querySpec, primaryEntity, primaryTableExpr, primaryAlias, columnNames );
		addAbsorbedSelections( querySpec, absorption, columnNames );
		return columnNames;
	}

	private static void addPrimaryTableSelections(
			QuerySpec querySpec,
			EntityMappingType primaryEntity,
			String primaryTableExpr,
			String primaryAlias,
			List<String> columnNames) {
		final Set<String> seen = new HashSet<>();
		// Joined inheritance with no @DiscriminatorColumn synthesizes a CASE
		// expression on the subtype tables and exposes it through a placeholder
		// selectable DISCRIMINATOR_ROLE_NAME. The CASE itself is in the outer
		// SELECT and AbsorbedColumnCollector picks up its component column refs,
		// so the inner doesn't need (and can't render) this placeholder.
		seen.add( DISCRIMINATOR_ROLE_NAME );
		final List<SqlSelection> sqlSelections = querySpec.getSelectClause().getSqlSelections();
		class Projector implements SelectableConsumer {
			@Override
			public void accept(int idx, @Nonnull SelectableMapping selectable) {
				if ( primaryTableExpr.equals( selectable.getContainingTableExpression() ) ) {
					final String columnName = selectable.getSelectableName();
					if ( seen.add( columnName ) ) {
						sqlSelections.add(
								new ResolvedSqlSelection(
										sqlSelections.size(),
										new ColumnReference( primaryAlias, selectable ),
										(BasicType<?>) selectable.getJdbcMapping()
								)
						);
						columnNames.add( columnName );
					}
				}
			}
		}
		final var projector = new Projector();
		primaryEntity.getIdentifierMapping().forEachSelectable( projector );
		final var discriminatorMapping = primaryEntity.getDiscriminatorMapping();
		if ( discriminatorMapping != null ) {
			discriminatorMapping.forEachSelectable( projector );
		}
		final var versionMapping = primaryEntity.getVersionMapping();
		if ( versionMapping != null ) {
			versionMapping.forEachSelectable( projector );
		}
		// The outer query also reads attributes declared by subclasses of the query root.
		primaryEntity.visitSubTypeAttributeMappings( attribute -> attribute.forEachSelectable( projector ) );
	}

	private static void addAbsorbedSelections(
			QuerySpec querySpec,
			Map<AbsorbedKey, AbsorbedColumn> absorption,
			List<String> columnNames) {
		final List<SqlSelection> sqlSelections = querySpec.getSelectClause().getSqlSelections();
		for ( var entry : absorption.entrySet() ) {
			final var absorbedKey = entry.getKey();
			final var absorbedColumn = entry.getValue();
			// A formula is an expression, which is not usable as the name of a column
			String exposedName = absorbedKey.qualifier() + "_"
					+ ( absorbedColumn.formula ? "formula" : absorbedKey.columnName() );
			while ( columnNames.contains( exposedName ) ) {
				exposedName += "_";
			}
			// Expose the absorbed column under a stable derived-table column name and
			// remember that name so outer ColumnReferences can be rewritten to it.
			sqlSelections.add(
					new ResolvedSqlSelection(
							sqlSelections.size(),
							new ColumnReference(
									absorbedKey.qualifier(),
									absorbedKey.columnName(),
									absorbedColumn.formula,
									absorbedColumn.readExpression,
									absorbedColumn.jdbcMapping
							),
							(BasicType<?>) absorbedColumn.jdbcMapping
					)
			);
			columnNames.add( exposedName );
			absorbedColumn.exposedName = exposedName;
		}
	}

	private static void detachMovedJoins(List<MovedJoin> movedJoins) {
		// Detach the moved (fetched) plural joins from whichever group they were
		// attached to in the inner — the primary root for direct fetches, or a
		// fetched-singular's group for nested fetches.
		for ( var moved : movedJoins ) {
			moved.parent().removeTableGroupJoin( moved.join() );
		}
	}

	private static List<SortSpecification> prepareInnerSortSpecifications(
			QuerySpec querySpec,
			Set<String> outerAliases,
			String primaryAlias,
			List<String> columnNames) {
		// Split sort specs: those that reference an alias that's now in the outer
		// (e.g. the synthetic ORDER BY Hibernate adds on a fetched collection's FK)
		// can't stay on the inner — they'd reference a TableGroup we just removed.
		// We keep all original sort specs to apply on the outer; only the
		// inner-resolvable ones stay in the inner for deterministic LIMIT.
		if ( !querySpec.hasSortSpecifications() ) {
			return emptyList();
		}
		else {
			final var sortSpecifications = querySpec.getSortSpecifications();
			final var originalSortSpecifications = new ArrayList<>( sortSpecifications );
			if ( !querySpec.hasOffsetOrFetchClause() ) {
				// Only the outer query needs ordering when no rows are being limited.
				sortSpecifications.clear();
				return originalSortSpecifications;
			}
			final List<SortSpecification> innerSortSpecifications =
					new ArrayList<>( originalSortSpecifications.size() );
			for ( var sort : originalSortSpecifications ) {
				final var sortExpression = sort.getSortExpression();
				if ( sortExpression instanceof SqlSelectionExpression selectionExpression ) {
					if ( !sqlAstReferencesAnyAlias( selectionExpression.getSelection(), outerAliases, primaryAlias ) ) {
						SqlSelection selection = findSqlSelection(
								querySpec.getSelectClause().getSqlSelections(),
								selectionExpression.getSelection().getExpression()
						);
						if ( selection == null ) {
							selection = new ResolvedSqlSelection(
									columnNames.size(),
									selectionExpression.getSelection().getExpression(),
									(BasicType<?>) selectionExpression.getSelection().getExpressionType()
							);
							querySpec.getSelectClause().getSqlSelections().add( selection );
							columnNames.add( "hib_gen_" + columnNames.size() );
						}
						innerSortSpecifications.add( sort.withSortExpression( new SqlSelectionExpression( selection ) ) );
					}
				}
				else {
					if ( !referencesMovedAlias( sort, outerAliases, primaryAlias ) ) {
						innerSortSpecifications.add( sort );
					}
				}
			}
			sortSpecifications.clear();
			sortSpecifications.addAll( innerSortSpecifications );
			return originalSortSpecifications;
		}
	}

	private static @Nullable SqlSelection findSqlSelection(List<SqlSelection> sqlSelections, Expression expression) {
		for ( SqlSelection sqlSelection : sqlSelections ) {
			final var selectionExpression = sqlSelection.getExpression();
			if ( selectionExpression == expression ) {
				return sqlSelection;
			}
			else if ( selectionExpression instanceof ColumnReference columnReference
				&& expression.equals( columnReference ) ) {
				return sqlSelection;
			}
		}
		return null;
	}

	private static QueryPartTableGroup createDerivedRoot(
			SqmToSqlAstConverter converter,
			TableGroup primaryRoot,
			String primaryAlias,
			String primaryTableExpr,
			List<String> columnNames,
			@Nonnull QueryPart inner) {
		// Reuse the original root alias as the derived-table alias so existing outer
		// references to the root can keep using that qualifier unchanged.
		return new QueryPartTableGroup(
				primaryRoot.getNavigablePath(),
				null,
				new SelectStatement( inner ),
				primaryAlias,
				columnNames,
				new HashSet<>( Set.of( primaryTableExpr ) ),
				false,
				true,
				converter.getLoadQueryInfluencers().getSessionFactory()
		);
	}

	private static void reattachMovedJoins(
			QueryPartTableGroup derivedRoot,
			List<MovedJoin> movedJoins,
			ColumnReferenceRewriter rewriter) {
		// Add outer SELECT items and reattach moved fetch joins, rewriting any
		// absorbed-alias ColumnReferences.
		for ( var moved : movedJoins ) {
			final var join = moved.join();
			final var originalPredicate = join.getPredicate();
			if ( originalPredicate == null ) {
				derivedRoot.addTableGroupJoin( join );
			}
			else {
				final var rewrittenPredicate = rewriter.replaceExpressions( originalPredicate );
				if ( rewrittenPredicate == originalPredicate ) {
					derivedRoot.addTableGroupJoin( join );
				}
				else {
					// Predicates carry a TableGroup reference at construction time.
					// Rebuild the join with the rewritten predicate so the outer's
					// JOIN ON addresses derived-alias columns (e.g. for subclass
					// roots where the parent FK references a now-absorbed super
					// table's PK, or for nested fetches where the predicate
					// references the parent fetched singular's alias).
					derivedRoot.addTableGroupJoin( new TableGroupJoin(
							join.getNavigablePath(),
							join.getJoinType(),
							join.getJoinedGroup(),
							rewrittenPredicate
					) );
				}
			}
		}
	}

	private static void addOuterSelections(
			QuerySpec outer,
			List<SqlSelection> originalSelections,
			ColumnReferenceRewriter rewriter) {
		for ( var selection : originalSelections ) {
			final var expression = selection.getExpression();
			final var rewritten = rewriter.rewrite( expression );
			// Most original select expressions can be reused as-is because the derived
			// table keeps the root alias. Only expressions that touched absorbed aliases
			// need to be rebuilt against the derived-table column names.
			outer.getSelectClause()
					.addSqlSelection( rewritten == expression
							? selection
							: new SqlSelectionImpl(
									selection.getJdbcResultSetIndex(),
									selection.getValuesArrayPosition(),
									rewritten,
									selection.isVirtual()
							)
					);
		}
	}

	private void addOuterSortSpecifications(
			QuerySpec outer,
			List<SortSpecification> originalSortSpecifications,
			Set<String> outerAliases,
			String primaryAlias,
			EntityMappingType primaryEntity,
			ColumnReferenceRewriter rewriter,
			List<ColumnReference> resultRowIdentifiers) {
		// Scroll()/getResultStream() groups fetched rows into a logical result only
		// while the root entity key stays consecutive. When collection ordering
		// moved to the outer query (for example, via @OrderBy on the fetched
		// collection), sorting only by child columns can interleave rows from
		// different parents. Stabilize the outer row order by inserting the root
		// identifier between the root-level ordering and the moved collection
		// ordering. List execution does not need this.
		if ( groupRowsByOwnerForScroll ) {
			final int ownerIdInsertionIndex =
					findOwnerIdInsertionIndex( originalSortSpecifications, outerAliases, primaryAlias );
			for ( int i = 0; i < ownerIdInsertionIndex; i++ ) {
				addOuterSortSpecification( outer, originalSortSpecifications.get( i ), rewriter );
			}
			if ( resultRowIdentifiers.isEmpty() ) {
				addOwnerIdentifierSortSpecifications( outer, primaryAlias, primaryEntity );
			}
			else {
				for ( var resultRowIdentifier : resultRowIdentifiers ) {
					outer.addSortSpecification( new SortSpecification( resultRowIdentifier, SortDirection.ASCENDING ) );
				}
			}
			for ( int i = ownerIdInsertionIndex; i < originalSortSpecifications.size(); i++ ) {
				addOuterSortSpecification( outer, originalSortSpecifications.get( i ), rewriter );
			}
		}
		else {
			// Outer ORDER BY mirrors the original (full) sort specs, with absorbed
			// column references rewritten through the derived alias.
			for ( var sort : originalSortSpecifications ) {
				addOuterSortSpecification( outer, sort, rewriter );
			}
		}
	}

	private static int findOwnerIdInsertionIndex(
			List<SortSpecification> originalSortSpecifications,
			Set<String> outerAliases,
			String primaryAlias) {
		int lastOuterIndex = -1;
		for ( int i = 0; i < originalSortSpecifications.size(); i++ ) {
			var sortSpecification = originalSortSpecifications.get( i );
			if ( !referencesMovedAlias( sortSpecification, outerAliases, primaryAlias ) ) {
				lastOuterIndex = i;
			}
		}
		return lastOuterIndex + 1;
	}

	private static void addOwnerIdentifierSortSpecifications(
			QuerySpec outer,
			String primaryAlias,
			EntityMappingType primaryEntity) {
		primaryEntity.getIdentifierMapping().forEachSelectable( (selectionIndex, selectableMapping) -> {
			final var identifierColumn = new ColumnReference( primaryAlias, selectableMapping );
			if ( !hasSortExpression( outer.getSortSpecifications(), identifierColumn ) ) {
				outer.addSortSpecification( new SortSpecification( identifierColumn, SortDirection.ASCENDING ) );
			}
		} );
	}

	private static boolean referencesMovedAlias(
			SortSpecification sortSpecification,
			Set<String> outerAliases,
			String primaryAlias) {
		// outerAliases contains the aliases introduced by moved fetch joins. If a sort
		// expression touches one of them, it cannot stay on the inner query after the
		// join is detached there.
		return sqlAstReferencesAnyAlias( sortSpecification.getSortExpression(), outerAliases, primaryAlias );
	}

	private static void addOuterSortSpecification(
			QuerySpec outer,
			SortSpecification sort,
			ColumnReferenceRewriter rewriter) {
		final var sortExpression = sort.getSortExpression();
		final var rewritten = rewriter.rewrite( sortExpression );
		outer.addSortSpecification( sort.withSortExpression( rewritten ) );
	}

	private static boolean hasSortExpression(List<SortSpecification> sortSpecifications, Expression expression) {
		if ( sortSpecifications != null ) {
			for ( var sortSpecification : sortSpecifications ) {
				if ( expression.equals( sortSpecification.getSortExpression() ) ) {
					return true;
				}
			}
		}
		return false;
	}

	private static @Nullable TableGroup primaryRoot(List<TableGroup> roots) {
		for ( var root : roots ) {
			if ( hasFetchedPluralReachable( root ) ) {
				return root;
			}
		}
		return null;
	}

	/**
	 * Collect every fetched plural {@code TableGroupJoin} reachable from
	 * {@code group} either directly, through a chain of fetched singulars,
	 * through an embeddable, or through joins which are not fetched, pairing
	 * each with its parent {@code TableGroup} so the rewrite can detach it
	 * from the right place. A join which is not fetched stays in the inner
	 * query, where it belongs to the rows being limited, and the columns of
	 * a joined entity which the moved fetch or the outer query refers to are
	 * absorbed.
	 */
	private void collectMovedPluralFetches(@Nonnull TableGroup group, @Nonnull List<MovedJoin> out) {
		for ( var join : group.getTableGroupJoins() ) {
			final var joined = join.getJoinedGroup();
			if ( joined.isFetched()
					&& joined instanceof PluralTableGroup
					&& ( profileCollectionFetches == null || profileCollectionFetches.contains( joined ) ) ) {
				out.add( new MovedJoin( group, join ) );
			}
			else {
				// Walk through fetched singulars, through embeddables, and through
				// joins which are not fetched, looking for nested plural fetches.
				collectMovedPluralFetches( joined, out );
			}
		}
		// An implicit join in an ON clause is a nested join of its parent
		for ( var join : group.getNestedTableGroupJoins() ) {
			collectMovedPluralFetches( join.getJoinedGroup(), out );
		}
	}

	private record MovedJoin(TableGroup parent, TableGroupJoin join) {
	}

	static boolean sqlAstReferencesAnyAlias(
			SqlAstNode node,
			Set<String> aliases,
			String except) {
		class Walker extends AbstractSqlAstWalker {
			boolean found = false;
			@Override
			public void visitColumnReference(ColumnReference columnReference) {
				final String qualifier = columnReference.getQualifier();
				if ( qualifier != null
						&& !qualifier.equals( except )
						&& aliases.contains( qualifier ) ) {
					found = true;
				}
			}
		}
		final var walker = new Walker();
		node.accept( walker );
		return walker.found;
	}

	static void collectAliases(TableGroup group, Set<String> aliases) {
		// Don't initialize a lazy table group unnecessarily for this rewrite
		if ( !( group instanceof LazyTableGroup lazyTableGroup ) || lazyTableGroup.isInitialized() ) {
			final var primary = group.getPrimaryTableReference();
			if ( primary != null ) {
				aliases.add( primary.getIdentificationVariable() );
			}
			for ( var referenceJoin : group.getTableReferenceJoins() ) {
				aliases.add( referenceJoin.getJoinedTableReference().getIdentificationVariable() );
			}
			for ( var tableGroupJoin : group.getTableGroupJoins() ) {
				collectAliases( tableGroupJoin.getJoinedGroup(), aliases );
			}
			for ( var tableGroupJoin : group.getNestedTableGroupJoins() ) {
				collectAliases( tableGroupJoin.getJoinedGroup(), aliases );
			}
		}
	}

	private record AbsorbedKey(String qualifier, String columnName) {
	}

	private static class AbsorbedColumn {
		final JdbcMapping jdbcMapping;
		final String readExpression;
		final boolean formula;
		String exposedName;
		private AbsorbedColumn(JdbcMapping jdbcMapping, String readExpression, boolean formula) {
			this.jdbcMapping = jdbcMapping;
			this.readExpression = readExpression;
			this.formula = formula;
		}
	}

	/**
	 * Walks expressions looking for {@code ColumnReference}s whose qualifier is
	 * not in the {@code outerAliases} set; each unique (qualifier, column) pair
	 * is recorded for absorption into the derived table.
	 */
	private static class AbsorbedColumnCollector extends AbstractSqlAstWalker {
		private final Set<String> outerAliases;
		private final Map<AbsorbedKey, AbsorbedColumn> absorption;

		private AbsorbedColumnCollector(Set<String> outerAliases, Map<AbsorbedKey, AbsorbedColumn> absorption) {
			this.outerAliases = outerAliases;
			this.absorption = absorption;
		}

		@Override
		public void visitColumnReference(ColumnReference columnReference) {
			final String qualifier = columnReference.getQualifier();
			if ( qualifier != null && !outerAliases.contains( qualifier ) ) {
				absorption.computeIfAbsent(
						new AbsorbedKey( qualifier, columnReference.getColumnExpression() ),
						k -> new AbsorbedColumn(
								columnReference.getJdbcMapping(),
								columnReference.getReadExpression(),
								columnReference.isColumnExpressionFormula()
						)
				);
			}
		}
	}

	/**
	 * Rewrites {@code ColumnReference}s pointing at an absorbed alias to instead
	 * address the derived table under the prefixed column name.
	 */
	private static class ColumnReferenceRewriter extends ExpressionReplacementWalker {
		private final Map<AbsorbedKey, AbsorbedColumn> absorption;
		private final String primaryAlias;
		private final Map<Expression, ColumnReference> projectedExpressions;
		// Reuse rewritten ColumnReference instances so repeated visits to the same
		// expression tree keep object identity where possible.
		private final Map<ColumnReference, ColumnReference> cache = new HashMap<>();

		private ColumnReferenceRewriter(
				Map<AbsorbedKey, AbsorbedColumn> absorption,
				String primaryAlias,
				Map<Expression, ColumnReference> projectedExpressions) {
			this.absorption = absorption;
			this.primaryAlias = primaryAlias;
			this.projectedExpressions = projectedExpressions;
		}

		private Expression rewrite(Expression expression) {
			return replaceExpressions( expression );
		}

		@Override
		public void visitOver(Over<?> over) {
			// A window function is computed in the derived table, over the rows of
			// the query without its fetched collections, and exposed as a column
			assert false : "window function was not computed in the derived table";
			super.visitOver( over );
		}

		@Override
		public void visitFilterPredicate(FilterPredicate predicate) {
			// The fetched table group moves with its rendered aliases and filter bindings.
			keepExpression( predicate );
		}

		@Override
		public void visitFilterFragmentPredicate(FilterPredicate.FilterFragmentPredicate predicate) {
			keepExpression( predicate );
		}

		@Override
		@SuppressWarnings("unchecked")
		protected <X extends SqlAstNode> X replaceExpression(X expression) {
			final var projected = projectedExpressions.get( expression );
			if ( projected != null ) {
				return (X) projected;
			}
			if ( expression instanceof ColumnReference columnReference ) {
				final String qualifier = columnReference.getQualifier();
				if ( qualifier != null ) {
					final var absorbedColumn =
							absorption.get( new AbsorbedKey( qualifier,
									columnReference.getColumnExpression() ) );
					if ( absorbedColumn != null ) {
						return (X) cache.computeIfAbsent(
								columnReference,
								original -> new ColumnReference(
										primaryAlias,
										absorbedColumn.exposedName,
										false,
										null,
										original.getJdbcMapping()
								)
						);
					}
				}
			}
			return expression;
		}
	}
}
