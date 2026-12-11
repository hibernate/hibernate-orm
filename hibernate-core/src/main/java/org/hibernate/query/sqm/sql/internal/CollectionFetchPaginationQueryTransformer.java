package org.hibernate.query.sqm.sql.internal;

import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nullable;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.query.SortDirection;
import org.hibernate.spi.NavigablePath;
import org.hibernate.query.sqm.mutation.internal.SqmInsertStrategyHelper;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.transform.ExpressionReplacementWalker;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.AggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSimpleExpression;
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
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.java.JavaType;

import static java.util.Collections.emptyList;
import static org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer.addResultRowIdentifierSelection;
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
 * The derived table projects the column expressions needed by the outer
 * selections, ordering, and fetched joins. These include expressions from
 * the root entity and any other roots or joins which remain inside. Every
 * expression has a generated column name, and a walker rewrites outer
 * references to use that name. Formulas and custom read expressions are
 * therefore evaluated in the inner query and read as columns by the outer
 * query. Unused lazy attributes are not added to the projection. References
 * which render the same SQL share a column of the derived table, and each is
 * still read according to its own mapping.
 * <p>
 * A selected value which involves a subquery, and which does not depend on a
 * fetched collection, is computed in the derived table, and exposed as one of
 * its columns, since the tables of the subquery cannot be absorbed. So is a
 * value which is selected, or by which the query is ordered, if it has a case
 * expression which guards a formula or custom read expression, since the
 * formula must not be evaluated for the rows which the case expression excludes.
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
 * <p>
 * The from clause need not begin with an entity. When it begins with a subquery,
 * a CTE, or a set-returning function, and a collection of an entity joined to it
 * is fetched, the derived table takes its alias, and the rows of the query are
 * numbered, since it has no identifier.
 *
 * @author Gavin King
 */
public class CollectionFetchPaginationQueryTransformer {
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

	/**
	 * A transformer for a set operation whose operands fetch collections. Every
	 * operand selects just an entity, and so computes no value across its rows,
	 * and the values it selects are computed by the outer query, from columns of
	 * the derived table. This matters for the discriminator of an entity with
	 * joined inheritance, which is an expression involving the tables of its
	 * subclasses, whose columns every operand exposes.
	 *
	 * @param numberQueryRows whether the rows of the set operation are numbered,
	 *                        as they must be when it returns an entity more than
	 *                        once
	 */
	public static CollectionFetchPaginationQueryTransformer forQueryGroup(
			boolean groupRowsByOwnerForScroll,
			boolean numberQueryRows) {
		return new CollectionFetchPaginationQueryTransformer(
				groupRowsByOwnerForScroll,
				numberQueryRows,
				false,
				null,
				null
		);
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


	/**
	 * Resolve the complete rewrite before changing the query. A missing operand
	 * means that some column cannot be placed in either the inner or outer query.
	 */
	public @Nullable QueryTransformer prepare(QuerySpec querySpec) {
		final var operand = operand( querySpec );
		return operand == null ? null : (cteContainer, ignored, converter) -> transform( operand, converter );
	}

	public boolean isRequired() {
		return numberQueryRows || computeInDerivedTable;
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
	 * @return the prepared rewrite, or null if the operands cannot be rewritten
	 */
	public @Nullable Function<SqmToSqlAstConverter, QueryPart> prepare(QueryGroup queryGroup) {
		final List<Operand> operands = new ArrayList<>();
		if ( !collectOperands( queryGroup, operands ) ) {
			return null;
		}
		final List<List<SqlSelection>> originalSelections = new ArrayList<>( operands.size() );
		for ( var operand : operands ) {
			originalSelections.add( new ArrayList<>( operand.querySpec().getSelectClause().getSqlSelections() ) );
		}
		final var originalSortSpecifications =
				resolveSortSpecifications( queryGroup, originalSelections.get( 0 ) );
		if ( originalSortSpecifications == null ) {
			return null;
		}
		return converter -> transform( queryGroup, operands, originalSelections, originalSortSpecifications, converter );
	}

	private QueryPart transform(
			QueryGroup queryGroup,
			List<Operand> operands,
			List<List<SqlSelection>> originalSelections,
			List<SortSpecification> originalSortSpecifications,
			SqmToSqlAstConverter converter
	) {
		final var first = operands.get( 0 );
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
		var inner = new QuerySpec( false, 1 );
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
		final List<ColumnReference> resultRowIdentifiers;
		if ( numberQueryRows ) {
			// Number the results of the set operation, so that UNION ALL keeps
			// repeated owners without also keeping the rows added by their fetches.
			final var numbered = numberQueryRows(
					inner,
					converter,
					first.primaryRoot(),
					primaryAlias,
					first.primaryTableExpression(),
					columnNames
			);
			inner = numbered.querySpec();
			resultRowIdentifiers = List.of( numbered.rowIdentifier() );
		}
		else {
			resultRowIdentifiers = emptyList();
		}
		return outerQuerySpec(
				queryGroup.isRoot(),
				first,
				inner,
				originalSelections.get( 0 ),
				columnNames,
				originalSortSpecifications,
				resultRowIdentifiers,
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
										// not always a basic type, since the discriminator
										// of an entity with joined inheritance has a type
										// of its own
										(BasicType<?>) operandSelection.getExpressionType().getSingleJdbcMapping()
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
				new ColumnReferenceRewriter( operand.absorption(), operand.projectedExpressions() );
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
	 * The primary root has no entity, and no table expression, when it is a
	 * subquery, a CTE, or a set-returning function.
	 */
	private record Operand(
			@Nonnull QuerySpec querySpec,
			@Nonnull TableGroup primaryRoot,
			@Nullable EntityMappingType primaryEntity,
			@Nonnull String primaryAlias,
			@Nullable String primaryTableExpression,
			@Nonnull List<MovedJoin> movedJoins,
			@Nonnull Set<String> outerAliases,
			@Nonnull Map<Expression, ColumnReference> projectedExpressions,
			@Nonnull Map<ColumnReference, ColumnReference> absorption) {

		/**
		 * The columns which the derived table exposes. References which
		 * render the same SQL share a column.
		 */
		@Nonnull List<ColumnReference> exposedColumns() {
			return List.copyOf( new LinkedHashSet<>( absorption.values() ) );
		}

		boolean exposesSameColumnsAs(@Nonnull Operand operand) {
			final var exposedColumns = exposedColumns();
			final var otherExposedColumns = operand.exposedColumns();
			if ( primaryEntity != operand.primaryEntity || exposedColumns.size() != otherExposedColumns.size() ) {
				return false;
			}
			for ( int i = 0; i < exposedColumns.size(); i++ ) {
				if ( exposedColumns.get( i ).getJdbcMapping() != otherExposedColumns.get( i ).getJdbcMapping() ) {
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
			return operand(
					querySpec,
					primaryRoot,
					primaryEntity,
					primaryTableReference.getIdentificationVariable(),
					primaryTableReference.getTableExpression()
			);
		}
		else if ( primaryRoot != null && !( primaryRoot.getModelPart() instanceof EntityMappingType ) ) {
			// A subquery, a CTE, or a set-returning function, joined to the entity
			// whose collection is fetched. It has no identifier, and so the rows of
			// the query are numbered in the derived table, which holds every root
			// and join of the query except for the fetched collections.
			final var primaryTableReference = primaryRoot.getPrimaryTableReference();
			final String primaryAlias =
					primaryTableReference == null ? null : primaryTableReference.getIdentificationVariable();
			return primaryAlias == null ? null : operand( querySpec, primaryRoot, null, primaryAlias, null );
		}
		else {
			return null;
		}
	}

	private @Nullable Operand operand(
			@Nonnull QuerySpec querySpec,
			@Nonnull TableGroup primaryRoot,
			@Nullable EntityMappingType primaryEntity,
			@Nonnull String primaryAlias,
			@Nullable String primaryTableExpression) {
		final var roots = querySpec.getFromClause().getRoots();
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
		final var absorption = collectAbsorption(
				querySpec,
				roots,
				movedJoins,
				outerAliases,
				projectedExpressions,
				primaryAlias,
				primaryEntity
		);
		return absorption == null
				? null
				: new Operand(
						querySpec,
						primaryRoot,
						primaryEntity,
						primaryAlias,
						primaryTableExpression,
						movedJoins,
						outerAliases,
						projectedExpressions,
						absorption
				);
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
		// can't be exposed by the derived table to the outer query. So is a value
		// with a case expression which guards a formula, since a formula which the
		// derived table exposes as a column is evaluated for every one of its rows.
		for ( var selection : querySpec.getSelectClause().getSqlSelections() ) {
			final var expression = selection.getExpression();
			if ( expression.getColumnReference() == null
					&& ( computeInDerivedTable || containsSubquery( expression ) || guardsFormula( expression ) )
					&& !sqlAstReferencesAnyAlias( expression, outerAliases, primaryAlias ) ) {
				projectedExpressions.put( expression, new ColumnReference(
						primaryAlias, "hibernate_expr_" + selection.getValuesArrayPosition(),
						false, null, expression.getExpressionType().getSingleJdbcMapping() ) );
			}
		}
		// A value by which the query is ordered, and which is computed across its
		// rows, by an aggregate or window function, is always computed in the
		// derived table, since the outer query has the rows which the fetched
		// collections add, and does not group them. So is a value with a case
		// expression which guards a formula.
		if ( querySpec.hasSortSpecifications() ) {
			final var sortSpecifications = querySpec.getSortSpecifications();
			for ( int i = 0; i < sortSpecifications.size(); i++ ) {
				final var expression = sortSpecifications.get( i ).getSortExpression();
				if ( !( expression instanceof SqlSelectionExpression )
						&& !projectedExpressions.containsKey( expression )
						&& ( computesAcrossRows( expression ) || guardsFormula( expression ) )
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

	/**
	 * Whether the given expression has a case expression which guards a formula
	 * or custom read expression. If the derived table exposed the formula as a
	 * column, the formula would be evaluated for the rows which the case
	 * expression excludes, and so the whole expression is evaluated in the
	 * derived table instead.
	 */
	private static boolean guardsFormula(Expression expression) {
		class Walker extends AbstractSqlAstWalker {
			boolean found = false;
			int caseExpressions = 0;

			@Override
			public void visitCaseSearchedExpression(CaseSearchedExpression caseSearchedExpression) {
				caseExpressions++;
				super.visitCaseSearchedExpression( caseSearchedExpression );
				caseExpressions--;
			}

			@Override
			public void visitCaseSimpleExpression(CaseSimpleExpression caseSimpleExpression) {
				caseExpressions++;
				super.visitCaseSimpleExpression( caseSimpleExpression );
				caseExpressions--;
			}

			@Override
			public void visitColumnReference(ColumnReference columnReference) {
				if ( caseExpressions > 0
						&& ( columnReference.isColumnExpressionFormula()
								|| columnReference.getReadExpression() != null ) ) {
					found = true;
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
			@Nullable String primaryTableExpr,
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

	private @Nullable Map<ColumnReference, ColumnReference> collectAbsorption(
			QuerySpec querySpec,
			List<TableGroup> roots,
			List<MovedJoin> movedJoins,
			Set<String> outerAliases,
			Map<Expression, ColumnReference> projectedExpressions,
			String primaryAlias,
			@Nullable EntityMappingType primaryEntity
	) {
		final Map<ColumnReference, ColumnReference> absorption = new LinkedHashMap<>();
		final var collector = new AbsorbedColumnCollector( outerAliases, primaryAlias, absorption );
		collectAbsorbedReferences( querySpec, movedJoins, collector, projectedExpressions );
		if ( groupRowsByOwnerForScroll && !numberQueryRows && primaryEntity != null ) {
			// The outer query also orders by the owner identifier to keep its rows together.
			primaryEntity.getIdentifierMapping().forEachSelectable( (index, selectable) ->
					collector.visitColumnReference( new ColumnReference( primaryAlias, selectable ) ) );
		}
		return allAbsorbedAliasesRemainInner( roots, absorption ) ? absorption : null;
	}

	private static void collectAbsorbedReferences(
			QuerySpec querySpec,
			List<MovedJoin> movedJoins,
			AbsorbedColumnCollector collector,
			Map<Expression, ColumnReference> projectedExpressions) {
		// Project the references needed by the outer query, including references to
		// the primary alias. Walking the SQL expressions avoids selecting unused lazy
		// attributes, and lets the outer query read formulas and custom read expressions
		// from the derived table instead of evaluating them again.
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
		// A moved fetch join must still be able to refer to its parent, whether
		// the parent is the primary root or a fetched singular association.
		for ( var moved : movedJoins ) {
			final var predicate = moved.join().getPredicate();
			if ( predicate != null ) {
				predicate.accept( collector );
			}
		}
	}

	private static boolean allAbsorbedAliasesRemainInner(
			List<TableGroup> roots,
			Map<ColumnReference, ColumnReference> absorption
	) {
		final Set<String> innerAliases = new HashSet<>();
		for ( var root : roots ) {
			collectAliases( root, innerAliases );
		}
		// the primary alias is in both - that's fine
		for ( var key : absorption.keySet() ) {
			if ( !innerAliases.contains( key.getQualifier() ) ) {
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
		final var selections = operand.querySpec().getSelectClause().getSqlSelections();
		selections.clear();
		final List<String> columnNames = new ArrayList<>();
		final Set<ColumnReference> exposedColumns = new HashSet<>();
		for ( var entry : operand.absorption().entrySet() ) {
			// References which render the same SQL share a column of the derived table
			if ( exposedColumns.add( entry.getValue() ) ) {
				final var expression = entry.getKey();
				selections.add( new ResolvedSqlSelection(
						selections.size(),
						expression,
						(BasicType<?>) expression.getJdbcMapping()
				) );
				columnNames.add( entry.getValue().getColumnExpression() );
			}
		}
		return columnNames;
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
											.getSingleJdbcMapping()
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
			@Nullable String primaryTableExpr,
			List<String> columnNames,
			@Nonnull QueryPart inner) {
		// Reuse the root alias for the derived table and its projected expressions.
		return new QueryPartTableGroup(
				primaryRoot.getNavigablePath(),
				null,
				new SelectStatement( inner ),
				primaryAlias,
				columnNames,
				primaryTableExpr == null ? new HashSet<>() : new HashSet<>( Set.of( primaryTableExpr ) ),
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
			// Keep the result positions, and the way each value is read, while
			// replacing references to inner columns with references to the
			// expressions projected by the derived table.
			if ( rewritten == expression ) {
				outer.getSelectClause().addSqlSelection( selection );
			}
			else {
				final var outerSelection = new RewrittenSqlSelection( selection, rewritten );
				outer.getSelectClause().addSqlSelection( outerSelection );
				rewriter.outerSelections.put( selection, outerSelection );
			}
		}
	}

	/**
	 * A selection of the outer query which reads its value just as the selection
	 * of the original query did, from an expression which was rewritten to refer
	 * to the derived table. The original selection might read with a Java type
	 * or a value extractor which its expression alone does not determine, as it
	 * does for an aggregate embeddable, or for a column which is mapped twice.
	 */
	private static class RewrittenSqlSelection extends SqlSelectionImpl {
		private final SqlSelection original;

		private RewrittenSqlSelection(SqlSelection original, Expression rewritten) {
			super(
					original.getJdbcResultSetIndex(),
					original.getValuesArrayPosition(),
					rewritten,
					original.isVirtual()
			);
			this.original = original;
		}

		@Override
		@SuppressWarnings("rawtypes")
		public ValueExtractor getJdbcValueExtractor() {
			return original.getJdbcValueExtractor();
		}

		@Override
		public JavaType<?> getJdbcJavaType() {
			return original.getJdbcJavaType();
		}
	}

	private void addOuterSortSpecifications(
			QuerySpec outer,
			List<SortSpecification> originalSortSpecifications,
			Set<String> outerAliases,
			String primaryAlias,
			@Nullable EntityMappingType primaryEntity,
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
				// A primary root which is not an entity has no identifier to order by
				if ( primaryEntity != null ) {
					addOwnerIdentifierSortSpecifications( outer, primaryAlias, primaryEntity, rewriter );
				}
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
			EntityMappingType primaryEntity,
			ColumnReferenceRewriter rewriter
	) {
		primaryEntity.getIdentifierMapping().forEachSelectable( (selectionIndex, selectableMapping) -> {
			final var identifierColumn = rewriter.rewrite( new ColumnReference( primaryAlias, selectableMapping ) );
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
		// A join which follows a moved fetch becomes a join of this group
		final var joins = group.getTableGroupJoins();
		for ( int i = 0; i < joins.size(); i++ ) {
			final var join = joins.get( i );
			final var joined = join.getJoinedGroup();
			if ( joined.isFetched()
					&& joined instanceof PluralTableGroup
					&& ( profileCollectionFetches == null || profileCollectionFetches.contains( joined ) ) ) {
				separateFollowingJoins( group, i );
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

	/**
	 * When a query has a join which is not the join of an attribute, such as the
	 * join of an entity, a subquery, or a CTE, its joins are rendered in the order
	 * in which they were written, and so each of them is a join of the table group
	 * of the join written before it. A join written after the fetch of a collection
	 * is then found among the joins of the fetched collection, or of something
	 * fetched along with it, even though it does not belong to the collection, and
	 * it must not move out of the derived table along with it. A join which is not
	 * a fetch belongs to the rows of the query. The fetch of another collection is
	 * moved by itself, since its predicate refers to its owner, which stays in the
	 * derived table.
	 * <p>
	 * So each such join becomes a join of the table group which the collection is
	 * joined to, directly after the join of the collection. Joins of the fetched
	 * collection may in turn follow such a join, and must stay with the collection.
	 * Separate those descendants too, preserving the order of the joins on each
	 * side of the derived table.
	 */
	private static void separateFollowingJoins(@Nonnull TableGroup group, int index) {
		final var joins = group.getTableGroupJoins();
		final var fetched = joins.get( index ).getJoinedGroup();
		final var next = index + 1 < joins.size() ? joins.get( index + 1 ) : null;
		final List<TableGroupJoin> fetchedJoins = new ArrayList<>();
		final List<TableGroupJoin> following = new ArrayList<>();
		separateJoins( fetched, fetched.getNavigablePath(), fetchedJoins, following );
		for ( var join : fetchedJoins ) {
			fetched.addTableGroupJoin( join );
		}
		for ( var join : following ) {
			if ( next == null ) {
				group.addTableGroupJoin( join );
			}
			else {
				group.prependTableGroupJoin( next.getNavigablePath(), join );
			}
		}
	}

	private static void separateJoins(
			@Nonnull TableGroup joined,
			@Nonnull NavigablePath fetchedPath,
			@Nonnull List<TableGroupJoin> fetched,
			@Nonnull List<TableGroupJoin> following
	) {
		for ( var join : new ArrayList<>( joined.getTableGroupJoins() ) ) {
			joined.removeTableGroupJoin( join );
			final var joinedGroup = join.getJoinedGroup();
			final List<TableGroupJoin> nested = new ArrayList<>();
			if ( fetchedPath.isParent( join.getNavigablePath() ) ) {
				fetched.add( join );
				separateJoins( joinedGroup, fetchedPath, nested, following );
			}
			else {
				following.add( join );
				separateJoins( joinedGroup, fetchedPath, fetched, nested );
			}
			// Descendants on the same side keep their parent. Descendants on the
			// other side are attached to the nearest ancestor on that side.
			for ( var nestedJoin : nested ) {
				joinedGroup.addTableGroupJoin( nestedJoin );
			}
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

	/**
	 * Collects references to columns which remain in the inner query and assigns
	 * them names in the derived table. A raw column is distinguished from a formula
	 * or custom read expression using the same column by the SQL which each renders,
	 * and references which render the same SQL share a column of the derived table.
	 */
	private static class AbsorbedColumnCollector extends AbstractSqlAstWalker {
		private final Set<String> outerAliases;
		private final String primaryAlias;
		private final Map<ColumnReference, ColumnReference> absorption;
		private final Map<ExposedColumnKey, ColumnReference> exposedColumns = new HashMap<>();

		/**
		 * What a reference to a column of the inner query renders, together with
		 * the transformation of its value, which the rendered SQL does not include.
		 */
		private record ExposedColumnKey(String expressionText, @Nullable ColumnValueTransformer valueTransformer) {
		}

		private AbsorbedColumnCollector(
				Set<String> outerAliases,
				String primaryAlias,
				Map<ColumnReference, ColumnReference> absorption
		) {
			this.outerAliases = outerAliases;
			this.primaryAlias = primaryAlias;
			this.absorption = absorption;
		}

		@Override
		public void visitColumnReference(ColumnReference columnReference) {
			final var qualifier = columnReference.getQualifier();
			if ( qualifier != null && ( primaryAlias.equals( qualifier ) || !outerAliases.contains( qualifier ) )
					&& !absorption.containsKey( columnReference ) ) {
				absorption.put(
						columnReference,
						exposedColumns.computeIfAbsent(
								new ExposedColumnKey(
										columnReference.getExpressionText(),
										columnReference.getValueTransformer()
								),
								key -> new ColumnReference(
										primaryAlias,
										"hibernate_col_" + exposedColumns.size(),
										false,
										null,
										columnReference.getJdbcMapping()
								)
						)
				);
			}
		}
	}

	/**
	 * Rewrites references to projected expressions to address the corresponding
	 * columns of the derived table.
	 */
	private static class ColumnReferenceRewriter extends ExpressionReplacementWalker {
		private final Map<ColumnReference, ColumnReference> absorption;
		private final Map<Expression, ColumnReference> projectedExpressions;
		// The selections of the outer query, by the selections which they replace
		private final Map<SqlSelection, SqlSelection> outerSelections = new IdentityHashMap<>();

		private ColumnReferenceRewriter(
				Map<ColumnReference, ColumnReference> absorption,
				Map<Expression, ColumnReference> projectedExpressions
		) {
			this.absorption = absorption;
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
				final var projectedColumn = absorption.get( columnReference );
				if ( projectedColumn != null ) {
					// A column which is mapped more than once is exposed
					// once, and each reference keeps its own mapping
					return (X) ( projectedColumn.getJdbcMapping() == columnReference.getJdbcMapping()
							? projectedColumn
							: new ColumnReference(
									projectedColumn.getQualifier(),
									projectedColumn.getColumnExpression(),
									false,
									null,
									columnReference.getJdbcMapping()
							) );
				}
			}
			else if ( expression instanceof SqlSelectionExpression selectionExpression ) {
				// An ordering by a selection is rendered from the expression of
				// the selection when it is not rendered as a position
				final var outerSelection = outerSelections.get( selectionExpression.getSelection() );
				if ( outerSelection != null ) {
					return (X) new SqlSelectionExpression( outerSelection );
				}
			}
			return expression;
		}
	}
}
