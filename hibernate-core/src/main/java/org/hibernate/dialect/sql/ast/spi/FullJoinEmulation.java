package org.hibernate.dialect.sql.ast.spi;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.criteria.Nulls;

import org.hibernate.Internal;
import org.hibernate.dialect.function.SqlFunction;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.EntityAssociationMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.ModelPartContainer;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.metamodel.mapping.transform.internal.SqlColumnTransformer.ComputedColumn;
import org.hibernate.query.SortDirection;
import org.hibernate.query.sqm.BinaryArithmeticOperator;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.function.SelfRenderingAggregateFunctionSqlAstExpression;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTableGroup;
import org.hibernate.sql.ast.spi.query.expression.AggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Distinct;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.FunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.JdbcLiteral;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.ParameterizedSqlExpression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.from.CollectionTableGroup;
import org.hibernate.sql.ast.spi.query.from.DelegatingTableGroup;
import org.hibernate.sql.ast.spi.query.from.DerivedTableReference;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.FunctionTableGroup;
import org.hibernate.sql.ast.spi.query.from.FunctionTableReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.OneToManyTableGroup;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableReference;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.ValuesTableGroup;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.transform.DerivedTableProjection;
import org.hibernate.sql.ast.spi.transform.ExpressionReplacementWalker;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import static java.util.Collections.emptyList;
import static org.hibernate.dialect.sql.ast.spi.NullOrderingSupport.Capability.NULLS_FIRST_LAST;
import static org.hibernate.dialect.sql.ast.spi.SetOperationSupport.Capability.DUPLICATE_SELECT_ITEMS;
import static org.hibernate.dialect.sql.ast.spi.SetOperationSupport.Capability.UNION_IN_SUBQUERY;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.JOIN_PREDICATE_CORRELATION;
import static org.hibernate.dialect.sql.ast.spi.ValuesListSupport.Context.QUERY;
import static org.hibernate.internal.util.collections.CollectionHelper.combine;
import static org.hibernate.query.internal.NullsHelper.isDefaultOrdering;
import static org.hibernate.query.sqm.ComparisonOperator.EQUAL;
import static org.hibernate.query.sqm.ComparisonOperator.LESS_THAN;
import static org.hibernate.query.sqm.ComparisonOperator.LESS_THAN_OR_EQUAL;
import static org.hibernate.query.sqm.SetOperator.EXCEPT_ALL;
import static org.hibernate.query.sqm.SetOperator.UNION;
import static org.hibernate.query.sqm.SetOperator.UNION_ALL;
import static org.hibernate.sql.ast.internal.ColumnQualifierCollectorSqlAstWalker.determineColumnQualifiers;
import static org.hibernate.sql.ast.spi.analysis.AggregateFunctionChecker.hasAggregateFunctions;
import static org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer.getSqlTuple;
import static org.hibernate.sql.ast.spi.query.from.SqlAstJoinType.CROSS;
import static org.hibernate.sql.ast.spi.query.from.SqlAstJoinType.FULL;
import static org.hibernate.sql.ast.spi.query.from.SqlAstJoinType.INNER;
import static org.hibernate.sql.ast.spi.query.from.SqlAstJoinType.LEFT;
import static org.hibernate.sql.ast.spi.query.from.SqlAstJoinType.RIGHT;
import static org.hibernate.sql.ast.spi.query.predicate.Predicate.combinePredicates;
import static org.hibernate.sql.spi.SqlAppender.COMMA_SEPARATOR;
import static org.hibernate.sql.spi.SqlAppender.NO_SEPARATOR;

/**
* Emulates ANSI {@code FULL JOIN} using set operators.
*
* @author Gavin King
*/
public final class FullJoinEmulation {

	private static final String PARTITION_COLUMN = "partno";
	private static final String FIRST_PARTITION_COLUMN = "firstpart";
	private static final String ROW_MARKER_COLUMN = "fj_row";

	private final AbstractSqlAstTranslator<?> translator;
	private final boolean reevaluatesOuterJoinPredicates;
	private UnionPlan unionPlan;
	private List<Expression> fullJoinEmulationExtraSelections;
	private IdentityHashMap<SortSpecification, int[]> fullJoinEmulationNullPrecedenceSelectionIndexes;
	private boolean renderingFullJoinEmulationBranch;

	public FullJoinEmulation(AbstractSqlAstTranslator<?> translator) {
		this( translator, false );
	}

	@Internal
	public FullJoinEmulation(AbstractSqlAstTranslator<?> translator, boolean reevaluatesOuterJoinPredicates) {
		this.translator = translator;
		this.reevaluatesOuterJoinPredicates = reevaluatesOuterJoinPredicates;
	}

	public boolean renderFullJoinEmulationBranchIfNeeded(QuerySpec querySpec, Consumer<QuerySpec> renderQuerySpec) {
		final var sides = unionPlan == null ? null : unionPlan.branches.get( querySpec );
		if ( sides == null ) {
			return false;
		}
		renderFullJoinEmulationBranch( querySpec, sides, renderQuerySpec );
		return true;
	}

	public boolean emulateFullJoinWithUnionIfNeeded(QuerySpec querySpec) {
		return emulateFullJoinIfNeeded( querySpec, false );
	}

	/// Use a window to identify unmatched rows when an anti-join would repeat a volatile input.
	@Internal
	public boolean emulateFullJoinWithWindowIfNeeded(QuerySpec source) {
		return emulateFullJoinIfNeeded( source, true );
	}

	/// Keep volatile matches below a subsequent full join on databases that
	/// otherwise rescan one side of a native full join.
	@Internal
	public static boolean windowVolatileFullJoinChain(AbstractSqlAstTranslator<?> translator, QuerySpec source) {
		final var roots = source.getFromClause().getRoots();
		if ( roots.size() != 1 ) {
			return false;
		}
		final var root = roots.get( 0 );
		if ( root.getTableGroupJoins().isEmpty() ) {
			return false;
		}
		final var joins = new ArrayList<TableGroupJoin>();
		if ( flattenJoins( root, joins ) < 2 ) {
			return false;
		}
		final int last = lastFullJoinIndex( joins );
		final var predicate = joins.get( last ).getPredicate();
		if ( predicate != null && !determineColumnQualifiers( predicate ).isEmpty() ) {
			return false;
		}
		for ( int i = 0; i < last; i++ ) {
			final var join = joins.get( i );
			if ( join.getJoinType() == FULL && isPotentiallyVolatile( join.getPredicate() ) ) {
				final var helper = new FullJoinEmulation( translator );
				final var window = helper.windowedJoin( source, roots, new JoinPrefix( root, joins ), false );
				if ( window != null ) {
					window.clauses().getFromClause().addRoot( window.rows() );
					window.clauses().accept( translator );
					return true;
				}
				break;
			}
		}
		return false;
	}

	private boolean emulateFullJoinIfNeeded(QuerySpec querySpec, boolean allowWindowFunctions) {
		final var from = querySpec.getFromClause();
		if ( from == null || from.queryTableGroupJoins( join -> join.getJoinType() == FULL ? join : null ) == null ) {
			return false;
		}
		final var fullJoins = new ArrayList<FullJoinEmulationInfo>();
		for ( var root : from.getRoots() ) {
			collectFullJoins( root, fullJoins );
		}
		if ( !emulateInFromClause( querySpec, fullJoins.size(), allowWindowFunctions ) ) {
			emulateFullJoinWithUnion( querySpec, fullJoins );
		}
		return true;
	}

	private boolean emulateInFromClause(QuerySpec source, int fullJoinCount, boolean allowWindowFunctions) {
		final var roots = source.getFromClause().getRoots();
		final var query = new QuerySpec( source.isRoot(), roots.size() );
		// Each independent root may need its own window. Carry the rewritten
		// expressions forward so that later projections keep earlier aliases.
		var clauses = source;
		TableGroup firstWindow = null;
		Predicate restriction = null;
		int emulatedJoinCount = 0;
		for ( var root : roots ) {
			final var joins = new ArrayList<TableGroupJoin>();
			final int count = flattenJoins( root, joins );
			if ( count == 0 ) {
				query.getFromClause().addRoot( root );
				continue;
			}
			emulatedJoinCount += count;
			final var prefix = new JoinPrefix( root, joins );
			if ( allowWindowFunctions && fullJoinCount == 1 && roots.size() == 1
					&& emulateCorrelatedAggregate( source, prefix ) ) {
				return true;
			}
			if ( firstWindow != null && requiresSingleEvaluation( joins ) ) {
				final var product = independentProduct( clauses, roots, firstWindow, prefix );
				if ( product != null ) {
					clauses = product.clauses();
					firstWindow = product.rows();
					continue;
				}
			}
			final var window = allowWindowFunctions
					? windowedJoin( clauses, roots, prefix, false )
					: null;
			if ( window != null ) {
				clauses = window.clauses();
				if ( firstWindow == null ) {
					firstWindow = window.rows();
				}
				else {
					query.getFromClause().addRoot( window.rows() );
				}
				continue;
			}
			final var emulatedRoot = createEmulatedRoot( createJoinPrefix( root, joins ) );
			query.getFromClause().addRoot( emulatedRoot.tableGroup() );
			restriction = combinePredicates( restriction, emulatedRoot.restriction() );
		}
		if ( emulatedJoinCount != fullJoinCount ) {
			// A nested full join cannot be moved outside its enclosing operand.
			return false;
		}
		if ( firstWindow != null ) {
			final var siblings = query.getFromClause().getRoots();
			if ( !siblings.isEmpty() ) {
				final var present = joinOtherRoots( firstWindow, siblings );
				clauses = copyWithoutFromClause( clauses, combinePredicates( present, restriction ) );
			}
			clauses.getFromClause().addRoot( firstWindow );
			clauses.accept( translator );
			return true;
		}
		copyQueryClauses( source, query );
		if ( useXmlTableEmulation() && translator.getCurrentQueryPart() != null ) {
			copyLocalAggregateSelections( source, query );
		}
		else {
			copyOrderAndOffsetFetch( source, query );
			source.getSelectClause().getSqlSelections().forEach( query.getSelectClause()::addSqlSelection );
		}
		query.applyPredicate( applyRestriction( restriction, source.getWhereClauseRestrictions() ) );
		query.accept( translator );
		return true;
	}

	private static boolean requiresSingleEvaluation(List<TableGroupJoin> joins) {
		final int lastFull = lastFullJoinIndex( joins );
		for ( int i = 0; i <= lastFull; i++ ) {
			final var join = joins.get( i );
			final var group = originalGroup( join.getJoinedGroup() );
			if ( i < lastFull && ( group instanceof QueryPartTableGroup || group instanceof CteTableGroup ) ) {
				return true;
			}
			if ( isPotentiallyVolatile( join.getPredicate() ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean isPotentiallyVolatile(Predicate predicate) {
		if ( !requiresGuard( predicate ) ) {
			return false;
		}
		final var detector = new AbstractSqlAstWalker() {
			boolean volatileExpression;

			@Override
			public void visitColumnReference(ColumnReference column) {
				// A formula can hide a volatile SQL function from the AST walker.
				volatileExpression |= column.isColumnExpressionFormula() || column.getValueTransformer() != null;
			}

			@Override
			public void visitSelfRenderingExpression(SelfRenderingExpression expression) {
				if ( expression instanceof FunctionExpression function
						&& "coalesce".equals( function.getFunctionName() ) ) {
					// Coalesce is deterministic, but its arguments might not be.
					super.visitSelfRenderingExpression( expression );
				}
				else {
					volatileExpression = true;
				}
			}
		};
		predicate.accept( detector );
		return detector.volatileExpression;
	}

	private record WindowedRoot(QuerySpec clauses, TableGroup rows) {}

	// A nested loop over two windows can rescan the inner window for every
	// outer row. Evaluate the second join in a separate UNION ALL arm and
	// use its identifier pairs as membership markers for the product.
	private WindowedRoot independentProduct(
			QuerySpec source,
			List<TableGroup> roots,
			TableGroup first,
			JoinPrefix prefix
	) {
		if ( prefix.joins.stream().skip( 1 ).anyMatch( FullJoinEmulation::preservesRightSide )
				|| !isEntityTable( prefix.root )
				|| !translator.getDialect().getSetOperationSupport().supports( UNION_IN_SUBQUERY ) ) {
			return null;
		}
		final var join = prefix.joins.get( 0 );
		final var right = join.getJoinedGroup();
		if ( join.getJoinType() != FULL || !isEntityTable( right ) ) {
			return null;
		}
		final var left = withoutJoins( prefix.root );
		final var matches = windowedJoinCandidates( prefix.before( 0 ), join );
		if ( !canUseDerivedTable( matches, prefix.root, roots ) ) {
			return null;
		}
		final var alias = left.getPrimaryTableReference().getIdentificationVariable();
		final var keys = new DerivedTableProjection( "rows_" + alias );
		keyColumns( left ).forEach( keys::projectColumn );
		keyColumns( right ).forEach( keys::projectColumn );
		final var pairs = filterWindowedRows( left, matches, keys, alias );
		final var markers = new QuerySpec( false );
		markers.getFromClause().addRoot( pairs );
		keys.selectColumns( markers.getSelectClause() );
		markers.getSelectClause().addSqlSelection( literal( 1 ) );

		final var productAlias = "product_" + alias;
		final var columns = new DerivedTableProjection( "rows_" + productAlias );
		final var rewriter = new WindowedRows( columns );
		final var grid = new QuerySpec( false );
		grid.getFromClause().addRoot( first );
		grid.getFromClause().visitTableReferences(
				table -> rewriter.sourceAliases.add( table.getIdentificationVariable() )
		);
		rewriter.sourceAliases.add( alias );
		rewriter.sourceAliases.add( right.getPrimaryTableReference().getIdentificationVariable() );
		final var clauses = rewriter.rewriteClauses( source );
		final var remaining = prefix.joins.stream().skip( 1 ).map( rewriter::rewriteJoin ).toList();
		final var recovered = new ArrayList<TableGroupJoin>();
		rewriter.recoverAlias( left, recovered );
		rewriter.recoverAlias( right, recovered );
		for ( var preceding : first.getTableGroupJoins() ) {
			rewriter.recoverAlias( preceding.getJoinedGroup(), recovered );
		}
		if ( rewriter.requiresOriginalScope || !rewriter.requiredAliases.isEmpty() ) {
			return null;
		}
		addCandidatePairs( grid, first, left, join );
		keys.applySelections( grid.getSelectClause() );
		grid.getSelectClause().addSqlSelection( literal( 0 ) );
		final var rows = filterProduct( left, keys, grid, markers, columns, productAlias );
		recovered.forEach( rows::addTableGroupJoin );
		remaining.forEach( rows::addTableGroupJoin );
		return new WindowedRoot( clauses, rows );
	}

	// Enumerate pairs and both null extensions. A simple conjunct, for
	// example an identifier equality, can narrow the pairs before the window.
	private void addCandidatePairs(QuerySpec grid, TableGroup first, TableGroup left, TableGroupJoin join) {
		final var right = join.getJoinedGroup();
		final var slots = createPartitionTable( left, 3, "slots_" );
		final var slot = partitionColumn( slots );
		first.addTableGroupJoin( new TableGroupJoin( left.getNavigablePath(), LEFT, slots, null ) );
		final var leftOnly = new ComparisonPredicate( slot, EQUAL, literal( 1 ) );
		final var rightOnly = new ComparisonPredicate( slot, EQUAL, literal( 2 ) );
		final var on = join.getPredicate();
		final var pairs = new Junction();
		pairs.add( new ComparisonPredicate( slot, EQUAL, literal( 0 ) ) );
		if ( on instanceof Junction conjunction && conjunction.getNature() == Junction.Nature.CONJUNCTION ) {
			for ( var predicate : conjunction.getPredicates() ) {
				if ( isSimpleComparison( predicate ) ) {
					pairs.add( predicate );
				}
			}
		}
		first.addTableGroupJoin( new TableGroupJoin(
				left.getNavigablePath(),
				LEFT,
				left,
				new NegatedPredicate( rightOnly )
		) );
		first.addTableGroupJoin( new TableGroupJoin( right.getNavigablePath(), LEFT, right, or( rightOnly, pairs ) ) );
		grid.applyPredicate( or( rightOnly, new NullnessPredicate( keyExpression( left ), true ) ) );
		grid.applyPredicate( or( leftOnly, new NullnessPredicate( keyExpression( right ), true ) ) );
	}

	private TableGroup filterProduct(
			TableGroup left,
			DerivedTableProjection keys,
			QuerySpec grid,
			QuerySpec markers,
			DerivedTableProjection columns,
			String productAlias
	) {
		// A grid row (tag 0) survives exactly when its key has a marker
		// (tag 1). The markers themselves never satisfy tag < max(tag).
		final var alias = left.getPrimaryTableReference().getIdentificationVariable();
		final var names = keys.getColumnNames();
		names.add( PARTITION_COLUMN );
		for ( int i = 0; i < columns.size(); i++ ) {
			final var column = columns.get( i );
			names.add( "v" + i );
			grid.getSelectClause().addSqlSelection( column.selection().getExpression() );
			markers.getSelectClause().addSqlSelection( new JdbcLiteral<>( null, column.reference().getJdbcMapping() ) );
		}
		final var union = new QueryGroup( false, UNION_ALL, List.of( grid, markers ) );
		final var input = createDerivedTable( left, union, "pairs_" + alias, names );
		final var partition = new ArrayList<Expression>();
		for ( int i = 0; i < keys.size(); i++ ) {
			partition.add( new ColumnReference(
					input.getPrimaryTableReference(),
					names.get( i ),
					keys.get( i ).reference().getJdbcMapping()
			) );
		}
		final var marked = new QuerySpec( false );
		marked.getFromClause().addRoot( input );
		final var tag = partitionColumn( input );
		final var present = new ParameterizedSqlExpression( "max(?)", List.of( tag ), translator.getIntegerType() );
		marked.getSelectClause().addSqlSelection( tag );
		marked.getSelectClause().addSqlSelection( new Over<>( present, partition, emptyList() ) );
		final var values = new DerivedTableProjection( "rows_" + productAlias );
		for ( int i = 0; i < columns.size(); i++ ) {
			values.projectColumn( new ColumnReference(
					input.getPrimaryTableReference(),
					"v" + i,
					columns.get( i ).reference().getJdbcMapping()
			) );
		}
		return filterWindowedRows( left, marked, values, productAlias, LESS_THAN );
	}

	private WindowedRoot windowedJoin(
			QuerySpec source,
			List<TableGroup> roots,
			JoinPrefix prefix,
			boolean windowedRoot
	) {
		final var originalRoot = prefix.root;
		final var first = prefix.joins.get( 0 );
		// Keep a derived input on the driving side. The inner side of a
		// nested loop can be evaluated once per row of the outer side.
		if ( !windowedRoot && first.getJoinType() == FULL && isEntityTable( prefix.root )
				&& first.getJoinedGroup().getPrimaryTableReference() instanceof QueryPartTableReference
				&& !( reevaluatesOuterJoinPredicates && isPotentiallyVolatile( first.getPredicate() ) )
				&& !first.getJoinedGroup().isLateral() ) {
			final var reversed = new ArrayList<>( prefix.joins );
			reversed.set( 0, new TableGroupJoin(
					prefix.root.getNavigablePath(),
					FULL,
					withoutJoins( prefix.root ),
					first.getPredicate()
			) );
			prefix = new JoinPrefix( first.getJoinedGroup(), reversed );
		}
		final var joins = prefix.joins;
		final boolean mustReuseMatches = windowedRoot || requiresSingleEvaluation( joins )
				|| prefix.root.getPrimaryTableReference() instanceof QueryPartTableReference;
		if ( !mustReuseMatches && !( prefix.root instanceof CteTableGroup ) ) {
			return null;
		}
		for ( int i = 0; i < joins.size(); i++ ) {
			final var join = joins.get( i );
			if ( join.getJoinType() != FULL && !( join.getJoinType() == RIGHT
					&& ( windowedRoot || isPotentiallyVolatile( join.getPredicate() ) ) ) ) {
				continue;
			}
			final var right = join.getJoinedGroup();
			if ( !canIdentifyRows( right ) ) {
				return null;
			}
			// Reversing a single join to an entity already avoids a rescan.
			if ( !mustReuseMatches && joins.size() == 1 && !isDerivedOperand( right ) ) {
				return null;
			}
			return windowedJoin( source, roots, originalRoot, prefix, i );
		}
		return null;
	}

	private static boolean canIdentifyRows(TableGroup group) {
		final var original = originalGroup( group );
		return group.getPrimaryTableReference() instanceof QueryPartTableReference
				|| original instanceof CteTableGroup
				|| group.getModelPart() instanceof EntityValuedModelPart
				|| original instanceof OneToManyTableGroup
				|| original instanceof CollectionTableGroup collection
					&& ( collection.getElementTableGroup() == null
						|| hasNestedElement( collection )
							&& collection.getNestedTableGroupJoins().get( 0 ).getJoinType() == INNER );
	}

	private JoinChain leftOperand(JoinPrefix left) {
		for ( var join : left.joins ) {
			if ( join.getJoinType() == RIGHT ) {
				// A right join can null-extend the root. Test for the presence
				// of the whole left operand instead of testing the root id.
				return new JoinChain( left.root, markedJoinGroup( left.root, left.joins ), 2 );
			}
		}
		final var chain = left.root.getPrimaryTableReference() instanceof QueryPartTableReference rows
				&& !left.root.isLateral()
				&& translator.getDialect().getSetOperationSupport().supports( UNION_IN_SUBQUERY )
				? new JoinChain( left.root, rows )
				: new JoinChain( left.root, 2 );
		for ( var join : left.joins ) {
			chain.joinExistingPartitions( join, true );
		}
		return chain;
	}

	// A derived table has no key, so number its rows before joining it,
	// keeping duplicates and even all-null rows distinct.
	private Operand keyedOperand(TableGroupJoin join, List<Expression> partitionKeys) {
		final var group = join.getJoinedGroup();
		if ( group.getPrimaryTableReference() instanceof QueryPartTableReference
				|| originalGroup( group ) instanceof CteTableGroup ) {
			final var numbered = createNumberedTable( group );
			partitionKeys.add( numbered.ordinal() );
			return numbered.operand();
		}
		else if ( originalGroup( group ) instanceof CollectionTableGroup collection ) {
			return keyedCollection( collection, join, partitionKeys );
		}
		else {
			partitionKeys.addAll( keyColumns( group ) );
			return createOperand( group );
		}
	}

	// Select the partition number and the first partition in which each right row occurs.
	private QuerySpec windowedJoinCandidates(JoinPrefix left, TableGroupJoin join) {
		final var partitionKeys = new ArrayList<Expression>();
		final var right = keyedOperand( join, partitionKeys );
		final boolean matchedPairs = needsMatchedPairs( left, join );
		if ( reevaluatesOuterJoinPredicates && !matchedPairs && join.getJoinType() == FULL
				&& isEntityTable( left.root ) && isPotentiallyVolatile( join.getPredicate() )
				&& left.joins.stream().allMatch( preceding -> preceding.getJoinType() == LEFT
						&& !preceding.getJoinedGroup().isLateral()
						&& preceding.getJoinedGroup().getPrimaryTableReference() instanceof QueryPartTableReference
						&& !isPotentiallyVolatile( preceding.getPredicate() ) ) ) {
			final var leftKeys = new ArrayList<Expression>( keyColumns( left.root ) );
			final var candidates = filterCandidatePairs( left, join, right, leftKeys );
			final var part = partitionColumn( candidates.getFromClause().getRoots().get( 0 ) );
			final var minimum = new ParameterizedSqlExpression( "min(?)", List.of( part ), translator.getIntegerType() );
			final var first = new CaseSearchedExpression( translator.getIntegerType() );
			first.when( new ComparisonPredicate( part, EQUAL, literal( 2 ) ), new Over<>( minimum, leftKeys, emptyList() ) );
			first.otherwise( new Over<>( minimum, partitionKeys, emptyList() ) );
			candidates.getSelectClause().addSqlSelection( part );
			candidates.getSelectClause().addSqlSelection( first );
			return candidates;
		}
		final var chain = leftOperand( left );
		final var match = matchedPairs
				? joinMatchedPairs( chain, left, join )
				: chain.partitionMatch( LESS_THAN_OR_EQUAL, join.getPredicate() );
		final var candidates = chain.joinCandidates( join, right, match );
		final var partitionNumber = chain.partitionNumber;
		candidates.getSelectClause().addSqlSelection( partitionNumber );
		final var firstPartition = new ParameterizedSqlExpression(
				"min(?)",
				List.of( partitionNumber ),
				translator.getIntegerType()
		);
		final var first = new Over<>( firstPartition, partitionKeys, emptyList() );
		if ( join.getJoinType() == RIGHT ) {
			// Reject left-only rows after computing the window. A null-rejecting
			// WHERE predicate permits an inner join and a rescan of the left side.
			final var matched = new CaseSearchedExpression( translator.getIntegerType() );
			matched.when( right.present(), first );
			candidates.getSelectClause().addSqlSelection( matched );
		}
		else {
			candidates.getSelectClause().addSqlSelection( first );
		}
		return candidates;
	}

	// A numbered link or derived row has no stable key for a second scan.
	// Test the pair in WHERE, outside the outer join's repeated ON checks.
	// Partition zero contains matches, one and two the two null extensions.
	private QuerySpec filterCandidatePairs(
			JoinPrefix left,
			TableGroupJoin join,
			Operand right,
			List<Expression> leftKeys
	) {
		final var slots = createPartitionTable( left.root, 3, "fj_" );
		final var part = partitionColumn( slots );
		final var leftPresent = new NullnessPredicate( keyExpression( left.root ), true );
		final var rightOnly = new ComparisonPredicate( part, EQUAL, literal( 1 ) );
		final var leftOnly = new ComparisonPredicate( part, EQUAL, literal( 2 ) );
		slots.addTableGroupJoin( new TableGroupJoin(
				left.root.getNavigablePath(),
				LEFT,
				withoutJoins( left.root ),
				new NegatedPredicate( rightOnly )
		) );
		for ( var preceding : left.joins ) {
			final var numbered = createNumberedTable( preceding.getJoinedGroup() );
			leftKeys.add( numbered.ordinal() );
			slots.addTableGroupJoin( new TableGroupJoin(
					preceding.getNavigablePath(),
					LEFT,
					numbered.group(),
					combinePredicates( leftPresent, preceding.getPredicate() )
			) );
		}
		final var pairs = new Junction();
		pairs.add( new ComparisonPredicate( part, EQUAL, literal( 0 ) ) );
		pairs.add( leftPresent );
		if ( join.getPredicate() instanceof Junction on && on.getNature() == Junction.Nature.CONJUNCTION ) {
			for ( var predicate : on.getPredicates() ) {
				if ( isSimpleComparison( predicate ) ) {
					pairs.add( predicate );
				}
			}
		}
		slots.addTableGroupJoin( new TableGroupJoin(
				join.getNavigablePath(),
				LEFT,
				right.group(),
				or( rightOnly, pairs )
		) );
		final var candidates = new QuerySpec( false );
		candidates.getFromClause().addRoot( slots );
		final var realPair = new Junction();
		realPair.add( new ComparisonPredicate( part, EQUAL, literal( 0 ) ) );
		realPair.add( leftPresent );
		realPair.add( right.present() );
		candidates.applyPredicate( or(
				guardedPredicate( realPair, join.getPredicate() ),
				or( combinePredicates( rightOnly, right.present() ), combinePredicates( leftOnly, leftPresent ) )
		) );
		return candidates;
	}

	private Operand keyedCollection(
			CollectionTableGroup collection,
			TableGroupJoin join,
			List<Expression> partitionKeys
	) {
		final var mapping = collection.getModelPart();
		final var element = collection.getElementTableGroup();
		final var link = element == null ? join.getJoinedGroup() : createLinkTable( collection );
		if ( element == null && mapping.getIndexDescriptor() == null && mapping.getIdentifierDescriptor() == null ) {
			final var numbered = createNumberedTable( link );
			partitionKeys.add( numbered.ordinal() );
			return numbered.operand();
		}
		final var semantics = mapping.getCollectionDescriptor().getCollectionSemantics();
		if ( semantics.getCollectionClassification() == CollectionClassification.BAG ) {
			// Identical links in a bag can have different matches.
			final var numbered = numberBagLinks( link, collection, join );
			partitionKeys.add( numbered.ordinal() );
			return numbered.operand();
		}
		else if ( mapping.getIdentifierDescriptor() != null ) {
			partitionKeys.addAll( keyColumns( collection, mapping.getIdentifierDescriptor() ) );
		}
		else {
			partitionKeys.addAll( keyColumns( collection, mapping.getKeyDescriptor() ) );
			partitionKeys.addAll( mapping.getIndexDescriptor() == null
					? keyColumns( element )
					: keyColumns( collection, mapping.getIndexDescriptor() ) );
		}
		if ( element == null ) {
			return new Operand( link, new NullnessPredicate( partitionKeys.get( 0 ), true ) );
		}
		joinElement( link, collection, join );
		return new Operand( link, new NullnessPredicate( keyExpression( element ), true ) );
	}

	private NumberedTable numberBagLinks(TableGroup link, CollectionTableGroup collection, TableGroupJoin join) {
		final var nested = collection.getNestedTableGroupJoins();
		if ( !( collection.getModelPart().getElementDescriptor() instanceof EntityAssociationMapping association )
				|| nested.size() == 1 && association.isSimpleJoinPredicate( nested.get( 0 ).getPredicate() ) ) {
			final var numbered = createNumberedTable( link );
			joinElement( numbered.group(), collection, join );
			return numbered;
		}
		// Restrictions can reference unmapped link columns. Apply them before
		// projecting just the foreign keys, then recover the element by its key.
		joinElement( link, collection, join );
		final var numbered = createNumberedTable( link );
		final var element = collectionElement( nested.get( 0 ), join );
		final var key = association.getForeignKeyDescriptor();
		final var on = new Junction();
		key.visitTargetSelectables( (i, target) -> on.add( new ComparisonPredicate(
				new ColumnReference( element.getPrimaryTableReference(), target ),
				EQUAL,
				new ColumnReference( numbered.group().getPrimaryTableReference(), key.getSelectable( i ) )
		) ) );
		numbered.group().addNestedTableGroupJoin( new TableGroupJoin( element.getNavigablePath(), INNER, element, on ) );
		return numbered;
	}

	private boolean emulateCorrelatedAggregate(QuerySpec source, JoinPrefix prefix) {
		if ( translator.getCurrentQueryPart() == null
				|| !source.getGroupByClauseExpressions().isEmpty() || source.getHavingClauseRestrictions() != null
				|| prefix.joins.size() != 1 ) {
			return false;
		}
		final var selections = source.getSelectClause().getSqlSelections();
		if ( selections.size() != 1 || !hasAggregateFunctions( selections.get( 0 ).getExpression() ) ) {
			return false;
		}
		final var join = prefix.joins.get( 0 );
		if ( !canIdentifyRows( join.getJoinedGroup() ) || !isPotentiallyVolatile( join.getPredicate() )
				|| !translator.hasTableReferenceInQueryStack( determineColumnQualifiers( join.getPredicate() ) ) ) {
			return false;
		}
		return emulateCorrelatedCount( source, prefix, join )
			|| emulateCorrelatedKeyJoin( source, prefix.root, join );
	}

	// A derived table would hide the outer reference. For an ungrouped count
	// we can discard the extra right rows arithmetically in the original scope:
	// subtract one per matched right key, even if several left rows matched it.
	private boolean emulateCorrelatedCount(QuerySpec source, JoinPrefix prefix, TableGroupJoin join) {
		final var partitionKeys = new ArrayList<Expression>();
		final var right = keyedOperand( join, partitionKeys );
		final QuerySpec candidates;
		final Predicate matched;
		final NullExtension nullRight;
		if ( reevaluatesOuterJoinPredicates && isEntityTable( prefix.root ) && isEntityTable( join.getJoinedGroup() ) ) {
			candidates = filterCandidatePairs( prefix.before( 0 ), join, right, emptyList() );
			final var part = partitionColumn( candidates.getFromClause().getRoots().get( 0 ) );
			matched = new ComparisonPredicate( part, EQUAL, literal( 0 ) );
			nullRight = new NullExtension( join.getJoinedGroup() );
		}
		else {
			final var chain = new JoinChain( prefix.root, 2 );
			final var match = chain.partitionMatch( LESS_THAN_OR_EQUAL, join.getPredicate() );
			candidates = chain.joinCandidates( join, right, match );
			matched = combinePredicates( new GroupedPredicate( chain.restriction ), right.present() );
			nullRight = null;
		}
		final var key = partitionKeys.size() == 1 ? partitionKeys.get( 0 ) : new SqlTuple( partitionKeys, null );
		final var nullExtend = new NullExtension( prefix.root );
		final var rewriter = new ExpressionReplacementWalker() {
			boolean unsupported;

			@Override
			public void visitOver(Over<?> over) {
				unsupported = true;
				keepExpression( over );
			}

			@Override
			public void visitSelectStatement(SelectStatement statement) {
				unsupported = true;
				keepExpression( statement );
			}

			@Override
			public void visitSelfRenderingExpression(SelfRenderingExpression expression) {
				// Rewrite aggregates wherever they occur in the scalar expression.
				// The walker retains the enclosing function's renderer and type.
				if ( !( expression instanceof AggregateFunctionExpression ) ) {
					super.visitSelfRenderingExpression( expression );
					return;
				}
				if ( !( expression instanceof SelfRenderingAggregateFunctionSqlAstExpression<?> count )
						|| !"count".equals( count.getFunctionName() ) || count.getArguments().size() != 1
						|| !( count.getArguments().get( 0 ) instanceof Expression argument )
						|| argument instanceof Distinct || getSqlTuple( argument ) != null ) {
					unsupported = true;
					keepExpression( expression );
					return;
				}
				final var where = source.getWhereClauseRestrictions();
				final var filter = where == null ? count.getFilter()
						: combinePredicates( new GroupedPredicate( where ), count.getFilter() );
				var result = localAggregate( count, argument, filter );
				result = nullExtend.subtractMatches( count, result, key, matched, filter );
				if ( nullRight != null ) {
					result = nullRight.subtractMatches( count, result, keyExpression( prefix.root ), matched, filter );
				}
				keepExpression( result );
			}
		};
		final var selection = source.getSelectClause().getSqlSelections().get( 0 );
		final var result = rewriter.replaceExpressions( selection.getExpression() );
		if ( rewriter.unsupported || nullExtend.unsupported || nullRight != null && nullRight.unsupported ) {
			return false;
		}
		candidates.getSelectClause().addSqlSelection( result );
		copyQueryClauses( source, candidates );
		copyOrderAndOffsetFetch( source, candidates );
		candidates.accept( translator );
		return true;
	}

	// For an equality of identifiers, each row has at most one possible partner.
	// Pair the keys before testing the correlated condition. A failed test splits
	// a pair into two rows; a successful test or an unpaired key needs just one.
	// This lets the original aggregate (including DISTINCT) see only real rows.
	private boolean emulateCorrelatedKeyJoin(QuerySpec source, TableGroup left, TableGroupJoin join) {
		final var right = join.getJoinedGroup();
		if ( !isEntityTable( left ) || !isEntityTable( right ) ) {
			return false;
		}
		final var leftKeys = keyColumns( left );
		final var rightKeys = keyColumns( right );
		if ( leftKeys.size() != rightKeys.size() ) {
			return false;
		}
		final var equality = new Junction();
		for ( int i = 0; i < leftKeys.size(); i++ ) {
			final var lhs = leftKeys.get( i );
			final var rhs = rightKeys.get( i );
			if ( !isSimpleOperand( lhs ) || !isSimpleOperand( rhs ) || lhs.getJdbcMapping() != rhs.getJdbcMapping()
					|| !hasKeyEquality( join.getPredicate(), lhs, rhs ) ) {
				return false;
			}
			equality.add( new ComparisonPredicate( lhs, EQUAL, rhs ) );
		}

		final var alias = matchAlias( left );
		final var projection = new DerivedTableProjection( alias );
		final var leftJoin = joinByKey( left, projection );
		final var rightJoin = joinByKey( right, projection );
		final var paired = combinePredicates(
				new NullnessPredicate( projection.projectColumn( leftKeys.get( 0 ) ).reference(), true ),
				new NullnessPredicate( projection.projectColumn( rightKeys.get( 0 ) ).reference(), true )
		);
		final var rewriter = new WindowedRows( projection );
		rewriter.sourceAliases.add( left.getPrimaryTableReference().getIdentificationVariable() );
		rewriter.sourceAliases.add( right.getPrimaryTableReference().getIdentificationVariable() );
		final var predicate = rewriter.replaceExpressions( join.getPredicate() );
		if ( rewriter.requiresOriginalScope || !rewriter.requiredAliases.isEmpty() ) {
			return false;
		}
		final var pairs = new QuerySpec( false );
		final var keyJoin = new TableGroupJoin( join.getNavigablePath(), FULL, right, equality );
		pairs.getFromClause().addRoot( new JoinPrefix( left, List.of( keyJoin ) ) );
		projection.applySelections( pairs.getSelectClause() );
		final var rows = createDerivedTable( left, pairs, alias, projection.getColumnNames() );
		final var slots = reevaluatesOuterJoinPredicates
				? splitPairsWithJsonTable( rows, paired, predicate )
				: splitPairs( rows, paired, predicate );
		final var part = partitionColumn( slots );
		final var single = new NullnessPredicate( part );
		leftJoin.applyPredicate( or( single, new ComparisonPredicate( part, EQUAL, literal( 0 ) ) ) );
		rightJoin.applyPredicate( or( single, new ComparisonPredicate( part, EQUAL, literal( 1 ) ) ) );
		rows.addTableGroupJoin( leftJoin );
		rows.addTableGroupJoin( rightJoin );
		final var query = copyWithoutFromClause( source );
		query.getFromClause().addRoot( rows );
		query.accept( translator );
		return true;
	}

	private TableGroup splitPairs(TableGroup rows, Predicate paired, Predicate predicate) {
		final var marker = createPartitionTable( rows, 1, "matched_" );
		rows.addTableGroupJoin( new TableGroupJoin(
				rows.getNavigablePath(),
				LEFT,
				marker,
				guardedPredicate( paired, predicate )
		) );
		final var slots = createPartitionTable( rows, 2, "slots_" );
		rows.addTableGroupJoin( new TableGroupJoin(
				rows.getNavigablePath(),
				LEFT,
				slots,
				combinePredicates( new GroupedPredicate( paired ), new NullnessPredicate( partitionColumn( marker ) ) )
		) );
		return slots;
	}

	// MariaDB rechecks outer join predicates. JSON_TABLE can reference both
	// the pair and the outer query, so evaluate the condition in its input.
	// Only a rejected pair needs two slots; LEFT JOIN preserves an empty array.
	private TableGroup splitPairsWithJsonTable(TableGroup rows, Predicate paired, Predicate predicate) {
		final var function = new SelfRenderingFunctionSqlAstExpression<>(
				"json_table",
				(sql, arguments, type, walker) -> {
					sql.appendSql( "json_table(case when not(" );
					arguments.get( 0 ).accept( walker );
					sql.appendSql( ") then '[]' when " );
					arguments.get( 1 ).accept( walker );
					sql.appendSql( " then '[]' else '[0,1]' end,'$[*]' columns(partno int path '$'))" );
				},
				List.of( paired, predicate ),
				null,
				null
		);
		final var slots = new FunctionTableGroup(
				rows.getNavigablePath(),
				null,
				function,
				"slots_" + rows.getPrimaryTableReference().getIdentificationVariable(),
				emptyList(),
				Set.of(),
				false,
				false,
				false,
				translator.getSessionFactory()
		);
		rows.addTableGroupJoin( new TableGroupJoin( rows.getNavigablePath(), LEFT, slots ) );
		return slots;
	}

	private static boolean hasKeyEquality(Predicate on, ColumnReference left, ColumnReference right) {
		if ( on instanceof GroupedPredicate group ) {
			return hasKeyEquality( group.getSubPredicate(), left, right );
		}
		if ( on instanceof Junction junction && junction.getNature() == Junction.Nature.CONJUNCTION ) {
			return junction.getPredicates().stream().anyMatch( predicate -> hasKeyEquality( predicate, left, right ) );
		}
		if ( on instanceof ComparisonPredicate comparison && comparison.getOperator() == EQUAL ) {
			final var lhs = comparison.getLeftHandExpression();
			final var rhs = comparison.getRightHandExpression();
			final var leftTuple = getSqlTuple( lhs );
			final var rightTuple = getSqlTuple( rhs );
			if ( leftTuple == null || rightTuple == null ) {
				return comparesKeys( left, right, lhs, rhs );
			}
			for ( int i = 0; i < leftTuple.getExpressions().size(); i++ ) {
				if ( comparesKeys( left, right, leftTuple.getExpressions().get( i ), rightTuple.getExpressions().get( i ) ) ) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean comparesKeys(ColumnReference left, ColumnReference right, Expression lhs, Expression rhs) {
		final var first = lhs.getColumnReference();
		final var second = rhs.getColumnReference();
		return left.equals( first ) && right.equals( second ) || left.equals( second ) && right.equals( first );
	}

	// Evaluate a count argument or restriction as it would appear on the
	// null-extended row. Keep scalar functions intact: coalesce(), for example,
	// may return a non-null result even with all left columns set to null.
	private static final class NullExtension extends ExpressionReplacementWalker {
		private final Set<String> aliases = new HashSet<>();
		private boolean unsupported;

		NullExtension(TableGroup left) {
			aliases.add( left.getPrimaryTableReference().getIdentificationVariable() );
			for ( var join : left.getTableReferenceJoins() ) {
				aliases.add( join.getJoinedTableReference().getIdentificationVariable() );
			}
		}

		// Subtract each matched key only once, and only if the corresponding
		// null-extended row would pass the filter and contribute to the count.
		Expression subtractMatches(
				SelfRenderingAggregateFunctionSqlAstExpression<?> count,
				Expression result,
				Expression key,
				Predicate matched,
				Predicate filter
		) {
			var eligible = replaceExpressions( filter );
			final var argument = (Expression) count.getArguments().get( 0 );
			if ( !( argument instanceof Star ) ) {
				eligible = combinePredicates( new NullnessPredicate( replaceExpressions( argument ), true ), eligible );
			}
			final var subtract = combinePredicates( new GroupedPredicate( matched ), eligible );
			return new BinaryArithmeticExpression(
					result,
					BinaryArithmeticOperator.SUBTRACT,
					localAggregate( count, new Distinct( key ), subtract ),
					(BasicValuedMapping) count.getExpressionType()
			);
		}

		@Override
		public void visitBinaryArithmeticExpression(BinaryArithmeticExpression arithmetic) {
			switch ( arithmetic.getOperator() ) {
				case DIVIDE, DIVIDE_PORTABLE, QUOT, MODULO ->
						unsupported |= mayChangeValue( arithmetic.getRightHandOperand() );
			}
			super.visitBinaryArithmeticExpression( arithmetic );
		}

		// A column can only become null, but a computed argument can acquire
		// a new value (e.g. a zero divisor) on a row we would later subtract.
		private boolean mayChangeValue(SqlAstNode argument) {
			return argument instanceof Expression expression && !isSimpleOperand( expression )
					&& operandQualifier( expression ) == null
					&& determineColumnQualifiers( expression ).stream().anyMatch( aliases::contains );
		}

		@Override
		public void visitColumnReference(ColumnReference column) {
			unsupported |= column.isColumnExpressionFormula() || column.getValueTransformer() != null;
			keepExpression( aliases.contains( column.getQualifier() )
					? new JdbcLiteral<>( null, column.getJdbcMapping() )
					: column );
		}

		@Override
		public void visitSelfRenderingExpression(SelfRenderingExpression expression) {
			// A second evaluation of a sequence or opaque SQL fragment can
			// disagree with the original count. Do not duplicate it.
			if ( expression instanceof SelfRenderingFunctionSqlAstExpression<?> function
					&& !function.getArguments().isEmpty() && !( function.getFunctionRenderer() instanceof SqlFunction ) ) {
				switch ( function.getFunctionName() ) {
					case "cast", "mod" -> unsupported |= function.getArguments().stream().anyMatch( this::mayChangeValue );
				}
				super.visitSelfRenderingExpression( expression );
			}
			else {
				unsupported = true;
				keepExpression( expression );
			}
		}

		@Override
		public void visitSelectStatement(SelectStatement statement) {
			unsupported = true;
			keepExpression( statement );
		}

		@Override
		public void visitFilterPredicate(FilterPredicate filter) {
			unsupported = true;
			keepExpression( filter );
		}
	}

	private static Expression localAggregate(
			SelfRenderingAggregateFunctionSqlAstExpression<?> aggregate,
			Expression argument,
			Predicate filter
	) {
		return new SelfRenderingAggregateFunctionSqlAstExpression<>(
				aggregate.getFunctionName(),
				aggregate.getFunctionRenderer(),
				List.of( argument ),
				filter,
				aggregate.getType(),
				aggregate.getExpressionType()
		);
	}

	private boolean canUseDerivedTable(QuerySpec candidates, TableGroup root, List<TableGroup> roots) {
		// The candidate table cannot see enclosing query aliases or the mutation target.
		final var mutation = translator.getCurrentDmlStatement();
		if ( mutation == null && translator.getCurrentQueryPart() == null && roots.size() == 1 ) {
			return true;
		}
		final var qualifiers = determineColumnQualifiers( candidates );
		if ( mutation != null && qualifiers.contains( mutation.getTargetTable().getIdentificationVariable() )
				|| translator.hasTableReferenceInQueryStack( qualifiers ) ) {
			return false;
		}
		return roots.size() == 1 || independentSiblings( roots, root, candidates.getFromClause(), qualifiers );
	}

	private WindowedRoot windowedJoin(
			QuerySpec source,
			List<TableGroup> roots,
			TableGroup originalRoot,
			JoinPrefix prefix,
			int index
	) {
		final var join = prefix.joins.get( index );
		final var candidates = windowedJoinCandidates( prefix.before( index ), join );
		// Reversing the inputs doesn't change which FROM root owns the join.
		if ( !canUseDerivedTable( candidates, originalRoot, roots ) ) {
			return null;
		}

		// Keep the window below subsequent joins, WHERE, grouping and pagination.
		final var alias = prefix.root.getPrimaryTableReference().getIdentificationVariable();
		final var projection = new DerivedTableProjection( "rows_" + alias );
		final var rewriter = new WindowedRows( projection );
		candidates.getFromClause().visitTableReferences(
				table -> rewriter.sourceAliases.add( table.getIdentificationVariable() )
		);
		var query = rewriter.rewriteClauses( source );
		final var remaining = prefix.joins.subList( index + 1, prefix.joins.size() );
		var joins = remaining.stream().map( rewriter::rewriteJoin ).toList();
		final TableGroup rows;
		if ( rewriter.requiresOriginalScope ) {
			rows = recoverEntityRows( prefix.before( index + 1 ), candidates, alias );
			if ( rows == null ) {
				return null;
			}
			query = copyWithoutFromClause( source );
			joins = remaining;
		}
		else {
			// A mapped formula needs its owning alias after the window. Keep
			// projecting other operands, including those without an entity key.
			final var recovered = new ArrayList<TableGroupJoin>();
			if ( !rewriter.requiredAliases.isEmpty() ) {
				rewriter.recoverAlias( prefix.root, recovered );
				for ( var preceding : prefix.joins.subList( 0, index + 1 ) ) {
					rewriter.recoverAlias( preceding.getJoinedGroup(), recovered );
				}
				if ( !rewriter.requiredAliases.isEmpty() ) {
					return null;
				}
			}
			rows = filterWindowedRows( prefix.root, candidates, projection, alias );
			recovered.forEach( rows::addTableGroupJoin );
		}
		joins.forEach( rows::addTableGroupJoin );
		// Reversing the next full join can rescan the window for every right
		// row. Keep the previous matches on the left of the next window.
		if ( joins.stream().anyMatch( FullJoinEmulation::preservesRightSide ) ) {
			final var remainingJoins = new JoinPrefix( rows, rows.getTableGroupJoins() );
			final var next = windowedJoin( query, List.of( rows ), remainingJoins, true );
			if ( next != null ) {
				return next;
			}
		}
		return new WindowedRoot( query, rows );
	}

	// A comma join lets H2 rescan the window for every row of another root.
	// Keep the window on the left and discard the null row of an empty root.
	private Predicate joinOtherRoots(TableGroup rows, List<TableGroup> roots) {
		final var present = new Junction();
		for ( var other : roots ) {
			final var joins = new ArrayList<TableGroupJoin>();
			flattenJoins( other, joins );
			final var operand = joins.isEmpty() ? createOperand( other ) : markedJoinGroup( other, joins );
			rows.addTableGroupJoin( new TableGroupJoin( other.getNavigablePath(), LEFT, operand.group(), null ) );
			present.add( operand.present() );
		}
		return present;
	}

	private static boolean independentSiblings(
			List<TableGroup> roots,
			TableGroup root,
			FromClause candidates,
			Set<String> qualifiers
	) {
		final var siblings = new FromClause();
		for ( var sibling : roots ) {
			if ( sibling != root ) {
				if ( sibling.isLateral() || !( isEntityTable( sibling ) || isDerivedOperand( sibling ) ) ) {
					return false;
				}
				siblings.addRoot( sibling );
			}
		}
		// Neither side may refer to an alias across the new derived table boundary.
		return !referencesTable( siblings, qualifiers )
				&& !referencesTable( candidates, determineColumnQualifiers( siblings ) );
	}

	private static boolean referencesTable(FromClause from, Set<String> qualifiers) {
		return from.queryTableReferences( table ->
				qualifiers.contains( table.getIdentificationVariable() ) ? table : null ) != null;
	}

	// A formula or SQL fragment needs the original aliases. Recover each table
	// independently by its identifier, since an outer join may null-extend any of them.
	private TableGroup recoverEntityRows(JoinPrefix prefix, QuerySpec matches, String alias) {
		if ( !isEntityTable( prefix.root ) ) {
			return null;
		}
		final var keys = new DerivedTableProjection( "rows_" + alias );
		final var joins = new ArrayList<TableGroupJoin>();
		joins.add( joinByKey( prefix.root, keys ) );
		for ( var join : prefix.joins ) {
			final var group = join.getJoinedGroup();
			if ( !join.isInitialized() || !isEntityTable( group ) ) {
				return null;
			}
			joins.add( joinByKey( group, keys ) );
		}
		final var rows = filterWindowedRows( prefix.root, matches, keys, alias );
		joins.forEach( rows::addTableGroupJoin );
		return rows;
	}

	private static TableGroupJoin joinByKey(TableGroup group, DerivedTableProjection projection) {
		final var key = new Junction();
		for ( var column : keyColumns( group ) ) {
			key.add( new ComparisonPredicate( column, EQUAL, projection.projectColumn( column ).reference() ) );
		}
		return new TableGroupJoin( group.getNavigablePath(), LEFT, withoutJoins( group ), key );
	}

	private static boolean isEntityTable(TableGroup group) {
		return group.getModelPart() instanceof EntityValuedModelPart
				&& group.getPrimaryTableReference() instanceof NamedTableReference
				&& group.getTableReferenceJoins().isEmpty()
				// Navigating an embedded id can introduce a virtual group without joining a table.
				&& group.getNestedTableGroupJoins().stream().allMatch( join ->
						join.getJoinedGroup().isVirtual() && !join.getJoinedGroup().hasRealJoins() );
	}

	private boolean needsMatchedPairs(JoinPrefix left, TableGroupJoin join) {
		if ( !reevaluatesOuterJoinPredicates || !isEntityTable( left.root ) || !isEntityTable( join.getJoinedGroup() ) ) {
			return false;
		}
		// Only repeat the preceding joins if their rows have identifiers
		// and their predicates give the same answer on a second evaluation.
		for ( var preceding : left.joins ) {
			if ( !preceding.isInitialized() || !isEntityTable( preceding.getJoinedGroup() )
					|| requiresGuard( preceding.getPredicate() ) ) {
				return false;
			}
		}
		return isPotentiallyVolatile( join.getPredicate() );
	}

	// MariaDB rechecks the ON condition after marking the first match. A volatile
	// predicate can then reject the row without producing a null-extended row.
	// Materialize the matching identifier pairs so that only key comparisons
	// are repeated. DISTINCT prevents merging and preserves every entity pair.
	private Predicate joinMatchedPairs(JoinChain chain, JoinPrefix left, TableGroupJoin join) {
		final var right = join.getJoinedGroup();
		final var pairs = new QuerySpec( false );
		pairs.getFromClause().addRoot( left );
		pairs.getFromClause().addRoot( right );
		pairs.applyPredicate( join.getPredicate() );
		final var keys = new MatchKeys( right, pairs );
		// An outer join can null-extend either side. Identify the whole left row
		// so that two rows sharing the same root do not share volatile matches.
		final var comparison = left.joins.isEmpty() ? EQUAL : ComparisonOperator.NOT_DISTINCT_FROM;
		final var leftMatch = new Junction();
		keys.add( leftMatch, keyColumns( left.root ), comparison );
		for ( var preceding : left.joins ) {
			keys.add( leftMatch, keyColumns( preceding.getJoinedGroup() ), comparison );
		}
		final var rightMatch = new Junction();
		keys.add( rightMatch, keyColumns( right ), EQUAL );
		// At least one left identifier is non-null except in the right-only partition.
		chain.addJoin( join, LEFT, keys.table(), leftMatch );
		return rightMatch;
	}

	private final class MatchKeys {
		private final TableGroup right;
		private final QuerySpec matches;
		private final String alias;
		private final List<String> names = new ArrayList<>();
		private int keyIndex;

		MatchKeys(TableGroup right, QuerySpec matches) {
			this.right = right;
			this.matches = matches;
			alias = matchAlias( right );
			matches.getSelectClause().makeDistinct( true );
		}

		Predicate addMarker() {
			names.add( "matched_row" );
			matches.getSelectClause().addSqlSelection( literal( 1 ) );
			final var marker = new ColumnReference( alias, "matched_row", false, null, translator.getIntegerType() );
			return new NullnessPredicate( marker );
		}

		void add(Junction on, List<ColumnReference> columns, ComparisonOperator comparison) {
			for ( var column : columns ) {
				final var name = "k" + keyIndex++;
				names.add( name );
				matches.getSelectClause().addSqlSelection( column );
				final var projected = new ColumnReference( alias, name, false, null, column.getJdbcMapping() );
				on.add( new ComparisonPredicate( column, comparison, projected ) );
			}
		}

		TableGroup table() {
			return createDerivedTable( right, matches, alias, names );
		}
	}

	private record NumberedTable(TableGroup group, ColumnReference ordinal) {
		Operand operand() {
			return new Operand( group, new NullnessPredicate( ordinal, true ) );
		}
	}

	private NumberedTable createNumberedTable(TableGroup group) {
		final var longType = translator.getSessionFactory().getTypeConfiguration().getBasicTypeForJavaType( Long.class );
		final var rowNumber = new ParameterizedSqlExpression( "row_number()", emptyList(), longType );
		return projectWithMarker( group, new Over<>( rowNumber, emptyList(), emptyList() ) );
	}

	private NumberedTable projectWithMarker(TableGroup group, Expression markerExpression) {
		final var input = new QuerySpec( false );
		input.getFromClause().addRoot( group );
		final var table = group.getPrimaryTableReference();
		final var names = new ArrayList<String>();
		if ( table instanceof QueryPartTableReference derived ) {
			names.addAll( derived.getColumnNames() );
			final var selections = derived.getQueryPart().getFirstQuerySpec().getSelectClause().getSqlSelections();
			for ( int i = 0; i < names.size(); i++ ) {
				final var mapping = selections.get( i ).getExpressionType().getSingleJdbcMapping();
				input.getSelectClause().addSqlSelection( new ColumnReference( derived, names.get( i ), mapping ) );
			}
		}
		else if ( group.getModelPart() instanceof PluralAttributeMapping bag ) {
			// Project the link columns before joining the element. A shared
			// foreign key column must occur only once in the derived table.
			final SelectableConsumer project = (i, column) -> {
				if ( !names.contains( column.getSelectionExpression() ) ) {
					names.add( column.getSelectionExpression() );
					input.getSelectClause().addSqlSelection( new ColumnReference( table, column ).withoutValueTransformer() );
				}
			};
			bag.getKeyDescriptor().forEachSelectable( project );
			bag.getElementDescriptor().forEachSelectable( project );
		}
		else {
			group.getModelPart().forEachSelectable( (i, column) -> {
				names.add( column.getSelectionExpression() );
				input.getSelectClause().addSqlSelection( new ColumnReference( table, column ) );
			} );
		}
		final var marker = addRowMarker( names );
		input.getSelectClause().addSqlSelection( markerExpression );
		final var numbered = createDerivedTable( group, input, table.getIdentificationVariable(), names );
		final var ordinal = new ColumnReference(
				numbered.getPrimaryTableReference(),
				marker,
				markerExpression.getExpressionType().getSingleJdbcMapping()
		);
		return new NumberedTable( numbered, ordinal );
	}

	private static String addRowMarker(List<String> names) {
		var marker = ROW_MARKER_COLUMN;
		while ( names.stream().anyMatch( marker::equalsIgnoreCase ) ) {
			marker += "_";
		}
		names.add( marker );
		return marker;
	}

	private QueryPartTableGroup createDerivedTable(
			TableGroup root,
			QueryPart query,
			String alias,
			List<String> columnNames
	) {
		return new QueryPartTableGroup(
				root.getNavigablePath(),
				null,
				new SelectStatement( query ),
				alias,
				columnNames,
				false,
				false,
				translator.getSessionFactory()
		);
	}

	private TableGroup filterWindowedRows(
			TableGroup root,
			QuerySpec candidates,
			DerivedTableProjection projection,
			String alias
	) {
		return filterWindowedRows( root, candidates, projection, alias, EQUAL );
	}

	private TableGroup filterWindowedRows(
			TableGroup root,
			QuerySpec candidates,
			DerivedTableProjection projection,
			String alias,
			ComparisonOperator comparison
	) {
		final var names = projection.getColumnNames();
		final var candidateNames = new ArrayList<>( List.of( PARTITION_COLUMN, FIRST_PARTITION_COLUMN ) );
		candidateNames.addAll( names );
		final var matches = createDerivedTable( root, candidates, "matches_" + alias, candidateNames );
		final var table = matches.getPrimaryTableReference();
		final var filtered = new QuerySpec( false );
		filtered.getFromClause().addRoot( matches );
		final var part = new ColumnReference( table, PARTITION_COLUMN, translator.getIntegerType() );
		final var first = new ColumnReference( table, FIRST_PARTITION_COLUMN, translator.getIntegerType() );
		filtered.applyPredicate( new ComparisonPredicate( part, comparison, first ) );
		for ( int i = 0; i < projection.size(); i++ ) {
			final var column = projection.get( i );
			candidates.getSelectClause().addSqlSelection( column.selection().getExpression() );
			filtered.getSelectClause().addSqlSelection(
					new ColumnReference( table, names.get( i ), column.reference().getJdbcMapping() )
			);
		}
		if ( names.isEmpty() ) {
			names.add( "dummy" );
			filtered.getSelectClause().addSqlSelection( literal( 1 ) );
		}
		return createDerivedTable( root, filtered, "rows_" + alias, names );
	}

	// Only references outside the candidate query need to use the projected columns.
	private final class WindowedRows extends DerivedTableProjection.Rewriter {
		private final DerivedTableProjection projection;
		private final Set<String> sourceAliases = new HashSet<>();
		private final Set<String> requiredAliases = new HashSet<>();
		private boolean requiresOriginalScope;

		WindowedRows(DerivedTableProjection projection) {
			super( projection );
			this.projection = projection;
		}

		private void recoverAlias(TableGroup group, List<TableGroupJoin> joins) {
			if ( group.isInitialized() && isEntityTable( group )
					&& requiredAliases.remove( group.getPrimaryTableReference().getIdentificationVariable() ) ) {
				joins.add( joinByKey( group, projection ) );
			}
		}

		@Override
		protected <X extends SqlAstNode> X replaceExpression(X expression) {
			if ( expression instanceof ColumnReference column ) {
				if ( !sourceAliases.contains( column.getQualifier() ) ) {
					return expression;
				}
				if ( column.isColumnExpressionFormula() || column.getValueTransformer() != null ) {
					// Projecting the expression would evaluate it even on rejected rows.
					requiredAliases.add( column.getQualifier() );
					return expression;
				}
				projection.projectColumn( column );
			}
			return super.replaceExpression( expression );
		}

		@Override
		public void visitColumnReference(ColumnReference column) {
			// A later table function may compute its value from columns inside the window.
			if ( column.getValueTransformer() instanceof ComputedColumn computed
					&& !sourceAliases.contains( column.getQualifier() ) ) {
				final var value = rewrite( computed.expression() );
				keepExpression( value == computed.expression() ? column : new ColumnReference(
						column.getQualifier(),
						column.getColumnExpression(),
						column.getSelectablePath(),
						false,
						new ComputedColumn( value ),
						column.getJdbcMapping()
				) );
			}
			else {
				super.visitColumnReference( column );
			}
		}

		@Override
		public void visitSelectStatement(SelectStatement statement) {
			final var copy = new SelectStatement(
					rewriteSubquery( statement.getQueryPart() ),
					statement.getDomainResultDescriptors()
			);
			// A CTE definition can correlate to the same projected columns as the subquery.
			// Sharing its container would also change the original query if we fall back.
			statement.getCteObjects().values().forEach( copy::addCteObject );
			for ( var cte : statement.getCteStatements().values() ) {
				if ( cte.getCteDefinition() instanceof SelectStatement definition ) {
					final var rewritten = new CteStatement(
							cte.getCteTable(),
							replaceExpressions( definition ),
							cte.getMaterialization(),
							cte.getSearchClauseKind(),
							cte.getSearchBySpecifications(),
							cte.getSearchColumn(),
							cte.getCycleColumns(),
							cte.getCycleMarkColumn(),
							cte.getCyclePathColumn(),
							cte.getCycleValue(),
							cte.getNoCycleValue()
					);
					if ( cte.isRecursive() ) {
						rewritten.setRecursive();
					}
					copy.addCteStatement( rewritten );
				}
				else {
					requiresOriginalScope = true;
				}
			}
			keepExpression( copy );
		}

		@Override
		public void visitFilterPredicate(FilterPredicate filter) {
			requiresOriginalScope = true;
			keepExpression( filter );
		}

		@Override
		public void visitSqlFragmentPredicate(SqlFragmentPredicate predicate) {
			requiresOriginalScope = true;
			keepExpression( predicate );
		}

		private QueryPart rewriteSubquery(QueryPart part) {
			if ( part instanceof QueryGroup group ) {
				final var parts = group.getQueryParts().stream().map( this::rewriteSubquery ).toList();
				final var copy = new QueryGroup( group.isRoot(), group.getSetOperator(), parts );
				copy.setOrderByInherited( group.isOrderByInherited() );
				rewriteOrderAndPagination( group, copy );
				return copy;
			}
			final var source = (QuerySpec) part;
			// A local table can shadow an alias of the enclosing query.
			final var nested = new WindowedRows( projection );
			nested.sourceAliases.addAll( sourceAliases );
			source.getFromClause().visitTableReferences(
					table -> nested.sourceAliases.remove( table.getIdentificationVariable() )
			);
			final var query = nested.rewriteClauses( source );
			for ( var root : source.getFromClause().getRoots() ) {
				query.getFromClause().addRoot( nested.rewriteGroup( root ) );
			}
			requiresOriginalScope |= nested.requiresOriginalScope;
			requiredAliases.addAll( nested.requiredAliases );
			return query;
		}

		private TableGroup rewriteGroup(TableGroup group) {
			if ( !group.isInitialized() ) {
				return group;
			}
			if ( group.isLateral() && group.getPrimaryTableReference() instanceof FunctionTableReference ) {
				// Function arguments and column read expressions may refer to the original aliases.
				requiresOriginalScope = true;
				return group;
			}
			final var joins = group.getTableGroupJoins();
			final var rewritten = joins.stream().map( this::rewriteJoin ).toList();
			if ( group.isLateral() && group.getPrimaryTableReference() instanceof QueryPartTableReference derived ) {
				final var lateral = new QueryPartTableGroup(
						group.getNavigablePath(),
						(TableGroupProducer) group.getModelPart(),
						replaceExpressions( derived.getStatement() ),
						derived.getIdentificationVariable(),
						derived.getColumnNames(),
						true,
						group.canUseInnerJoins(),
						translator.getSessionFactory()
				);
				rewritten.forEach( lateral::addTableGroupJoin );
				group.getNestedTableGroupJoins().forEach( join -> lateral.addNestedTableGroupJoin( rewriteJoin( join ) ) );
				return lateral;
			}
			return rewritten.equals( joins ) ? group : new JoinPrefix( group, rewritten ).forRendering();
		}

		private TableGroupJoin rewriteJoin(TableGroupJoin join) {
			final var group = rewriteGroup( join.getJoinedGroup() );
			final var predicate = replaceExpressions( join.getPredicate() );
			return group == join.getJoinedGroup() && predicate == join.getPredicate()
					? join
					: new TableGroupJoin( join.getNavigablePath(), join.getJoinType(), group, predicate );
		}

		private QuerySpec rewriteClauses(QuerySpec source) {
			final var query = new QuerySpec( source.isRoot() );
			query.applyLockingOf( source );
			query.getSelectClause().makeDistinct( source.getSelectClause().isDistinct() );
			for ( var selection : source.getSelectClause().getSqlSelections() ) {
				query.getSelectClause().addSqlSelection( rewriteSelection( selection ) );
			}
			query.applyPredicate( replaceExpressions( source.getWhereClauseRestrictions() ) );
			query.setGroupByClauseExpressions(
					source.getGroupByClauseExpressions().stream().map( this::rewrite ).toList()
			);
			query.setHavingClauseRestrictions( replaceExpressions( source.getHavingClauseRestrictions() ) );
			rewriteOrderAndPagination( source, query );
			return query;
		}

		private void rewriteOrderAndPagination(QueryPart source, QueryPart target) {
			source.visitSortSpecifications( sort -> target.addSortSpecification( replaceExpressions( sort ) ) );
			target.setOffsetClauseExpression( rewrite( source.getOffsetClauseExpression() ) );
			target.setFetchClauseExpression( rewrite( source.getFetchClauseExpression() ), source.getFetchClauseType() );
		}
	}

	private QuerySpec copyWithoutFromClause(QuerySpec source) {
		return copyWithoutFromClause( source, null );
	}

	private QuerySpec copyWithoutFromClause(QuerySpec source, Predicate restriction) {
		final var query = new QuerySpec( source.isRoot() );
		copyQueryClauses( source, query );
		copyOrderAndOffsetFetch( source, query );
		source.getSelectClause().getSqlSelections().forEach( query.getSelectClause()::addSqlSelection );
		query.applyPredicate( restriction );
		query.applyPredicate( source.getWhereClauseRestrictions() );
		return query;
	}

	private static void copyQueryClauses(QuerySpec source, QuerySpec query) {
		query.getSelectClause().makeDistinct( source.getSelectClause().isDistinct() );
		query.setGroupByClauseExpressions( source.getGroupByClauseExpressions() );
		query.setHavingClauseRestrictions( source.getHavingClauseRestrictions() );
		query.applyLockingOf( source );
	}

	// When neither native VALUES nor its UNION ALL emulation can supply
	// partitions in a subquery, use the XMLTABLE strategy and its ASE guards.
	private boolean useXmlTableEmulation() {
		final var dialect = translator.getDialect();
		return !dialect.getValuesListSupport().supports( QUERY )
				&& !dialect.getSetOperationSupport().supports( UNION_IN_SUBQUERY )
				&& translator.getSessionFactory().getQueryEngine().getSqmFunctionRegistry()
						.findSetReturningFunctionDescriptor( "xmltable" ) != null;
	}

	// ASE disallows direct outer column references in aggregate arguments.
	// A scalar subquery gives the reference its own scope and reads the
	// current row even when the outer projection is volatile or nullable.
	private void copyLocalAggregateSelections(QuerySpec source, QuerySpec query) {
		final var localAliases = new HashSet<String>();
		source.getFromClause().visitTableReferences( table -> localAliases.add( table.getIdentificationVariable() ) );
		final var rewriter = new ExpressionReplacementWalker() {
			private boolean inAggregate;

			@Override
			public void visitSelfRenderingExpression(SelfRenderingExpression expression) {
				// In count(*) + outer.id, outer.id must remain constant for the group.
				final boolean previous = inAggregate;
				inAggregate |= expression instanceof AggregateFunctionExpression;
				super.visitSelfRenderingExpression( expression );
				inAggregate = previous;
			}

			@Override
			public void visitSelectStatement(SelectStatement statement) {
				keepExpression( statement );
			}

			@Override
			public void visitColumnReference(ColumnReference column) {
				final var alias = column.getQualifier();
				if ( inAggregate && alias != null && !localAliases.contains( alias )
						&& translator.hasTableReferenceInQueryStack( Set.of( alias ) ) ) {
					final var scalar = new QuerySpec( false );
					scalar.getSelectClause().addSqlSelection( column );
					keepExpression( new SelectStatement( scalar ) );
				}
				else {
					keepExpression( column );
				}
			}
		};
		for ( var selection : source.getSelectClause().getSqlSelections() ) {
			final var expression = selection.getExpression();
			if ( hasAggregateFunctions( expression ) ) {
				query.getSelectClause().addSqlSelection( new SqlSelectionImpl(
						selection.getJdbcResultSetIndex(),
						selection.getValuesArrayPosition(),
						rewriter.replaceExpressions( expression ),
						selection.isVirtual()
				) );
			}
			else {
				query.getSelectClause().addSqlSelection( selection );
			}
		}
		final var having = source.getHavingClauseRestrictions();
		if ( having != null && hasAggregateFunctions( having ) ) {
			query.setHavingClauseRestrictions( rewriter.replaceExpressions( having ) );
		}
		source.visitSortSpecifications( sort -> query.addSortSpecification(
				hasAggregateFunctions( sort.getSortExpression() ) ? rewriter.replaceExpressions( sort ) : sort
		) );
		query.setOffsetClauseExpression( source.getOffsetClauseExpression() );
		query.setFetchClauseExpression( source.getFetchClauseExpression(), source.getFetchClauseType() );
	}

	// The anti-join scans the left operand again. A full join is symmetric,
	// so put the physical table on the left and evaluate the derived root once.
	private static JoinPrefix createJoinPrefix(TableGroup root, List<TableGroupJoin> joins) {
		final var first = joins.get( 0 );
		final var right = first.getJoinedGroup();
		if ( first.getJoinType() == FULL && ( root instanceof QueryPartTableGroup || root instanceof CteTableGroup )
				&& right.getModelPart() instanceof EntityValuedModelPart
				&& !isDerivedOperand( right ) ) {
			final var left = withoutJoins( root );
			joins.set( 0, new TableGroupJoin( root.getNavigablePath(), FULL, left, first.getPredicate() ) );
			return new JoinPrefix( right, joins );
		}
		return new JoinPrefix( root, joins );
	}

	// Ordinary joins follow their enclosing group in SQL. Nested joins stay inside it.
	private static int flattenJoins(TableGroup root, List<TableGroupJoin> joins) {
		int count = 0;
		for ( var join : root.getTableGroupJoins() ) {
			final var group = join.getJoinedGroup();
			if ( group.isVirtual() && join.getJoinType() == FULL ) {
				count += flattenJoins( group, joins );
				continue;
			}
			if ( join.getJoinType() == FULL ) {
				// COUNT(*) need not reference the element, but the join still
				// preserves it. Resolve lazy groups before reading their predicates.
				group.getPrimaryTableReference();
				if ( group instanceof CollectionTableGroup collection && collection.getElementTableGroup() != null ) {
					collection.getElementTableGroup().getPrimaryTableReference();
				}
				count++;
			}
			if ( group.getTableGroupJoins().isEmpty() ) {
				joins.add( join );
			}
			else {
				// Preserve unmatched owners and elements, never the link alone.
				joins.add( new TableGroupJoin(
						join.getNavigablePath(),
						isCollectionTableJoin( join ) ? LEFT : join.getJoinType(),
						withoutJoins( group ),
						join.getPredicate()
				) );
			}
			if ( join.getJoinType() == FULL && group instanceof CollectionTableGroup collection
					&& hasNestedElement( collection ) ) {
				// The element belongs inside the collection operand. Its ordinary joins follow it.
				count += flattenJoins( collection.getElementTableGroup(), joins );
			}
			count += flattenJoins( group, joins );
		}
		return count;
	}

	private static boolean isCollectionTableJoin(TableGroupJoin join) {
		if ( join.getJoinType() == FULL && join.getJoinedGroup() instanceof CollectionTableGroup collection ) {
			for ( var child : collection.getTableGroupJoins() ) {
				if ( child.getJoinType() == FULL && child.getJoinedGroup() == collection.getElementTableGroup() ) {
					return true;
				}
			}
		}
		return false;
	}

	private static int lastFullJoinIndex(List<TableGroupJoin> joins) {
		int lastFull = joins.size() - 1;
		while ( lastFull >= 0 && joins.get( lastFull ).getJoinType() != FULL ) {
			lastFull--;
		}
		return lastFull;
	}

	private record EmulatedRoot(TableGroup tableGroup, Predicate restriction) {}

	private EmulatedRoot createEmulatedRoot(JoinPrefix prefix) {
		final var joins = prefix.joins;
		final int lastFull = lastFullJoinIndex( joins );
		if ( lastFull < 0 ) {
			// A match check can have a prefix with no full joins.
			return new EmulatedRoot( prefix.forRendering(), null );
		}

		// After the last full join we can use ordinary joins again.
		final var chain = new JoinChain( prefix.root, partitionCount( joins, lastFull ) );
		final int lastGuardIndex = lastJoinNeedingMatchKeys( joins, lastFull );
		for ( int i = 0; i <= lastFull; i++ ) {
			final var join = joins.get( i );
			if ( preservesRightSide( join ) ) {
				chain.addPartition( join, prefix.before( i ), i < lastGuardIndex );
			}
			else {
				chain.joinExistingPartitions( join, false );
			}
		}
		for ( int i = lastFull + 1; i < joins.size(); i++ ) {
			chain.joinAfterLastPartition( joins.get( i ) );
		}
		return new EmulatedRoot( chain.partitions, chain.restriction );
	}

	// A later guarded ON or a trailing right join consumes the accumulated restriction.
	// Keep NOT EXISTS in WHERE when possible, but don't move it into an unsupported ON.
	private int lastJoinNeedingMatchKeys(List<TableGroupJoin> joins, int lastFull) {
		// A later ON guard would correlate the anti-join to the nested
		// element table. Use matching keys when native correlation is unsafe.
		if ( translator.getDialect().getSubquerySupport().supports( JOIN_PREDICATE_CORRELATION )
				&& ( translator.getNestedJoinCorrelation() == AbstractSqlAstTranslator.NestedJoinCorrelation.NATIVE
						|| joins.stream().noneMatch( join -> originalGroup( join.getJoinedGroup() ) instanceof CollectionTableGroup ) )
				&& !( useXmlTableEmulation() && hasDerivedOperand( joins, lastFull ) ) ) {
			return -1;
		}
		int lastGuard = -1;
		for ( int i = 1; i < joins.size(); i++ ) {
			final var join = joins.get( i );
			if ( i > lastFull && join.getJoinType() == RIGHT ) {
				return i;
			}
			if ( requiresGuard( join.getPredicate() ) ) {
				lastGuard = i;
			}
		}
		return lastGuard;
	}

	private static TableGroup originalGroup(TableGroup group) {
		return group instanceof JoinPrefix wrapped ? wrapped.getTableGroup() : group;
	}

	private static boolean hasDerivedOperand(List<TableGroupJoin> joins, int lastFull) {
		for ( int i = 0; i <= lastFull; i++ ) {
			final var join = joins.get( i );
			if ( preservesRightSide( join ) && isDerivedOperand( join.getJoinedGroup() ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean isDerivedOperand(TableGroup group) {
		return group instanceof CteTableGroup || group.getPrimaryTableReference() instanceof DerivedTableReference;
	}

	private static boolean preservesRightSide(TableGroupJoin join) {
		return join.getJoinType() == FULL || join.getJoinType() == RIGHT;
	}

	private static int partitionCount(List<TableGroupJoin> joins, int lastFull) {
		int count = 1;
		for ( int i = 0; i <= lastFull; i++ ) {
			if ( preservesRightSide( joins.get( i ) ) ) {
				count++;
			}
		}
		return count;
	}

	/**
	 * Builds the joins of a single root. Partition zero starts with the root
	 * rows. Each full or right join starts another partition for its unmatched
	 * rows, with all earlier tables null-extended. The restriction identifies
	 * the rows that belong to the result after the joins processed so far.
	 */
	private final class JoinChain {
		private final TableGroup partitions;
		private final ColumnReference partitionNumber;
		private int currentPartition;
		private Predicate restriction;

		JoinChain(TableGroup root, int count) {
			this( root, createOperand( withoutJoins( root ) ), count );
		}

		// Joining the preceding window to two partition rows can evaluate it
		// twice. Append the single null-extended row for the next partition
		// instead, even when the preceding window returned no rows.
		JoinChain(TableGroup root, QueryPartTableReference rows) {
			final var input = new QuerySpec( false );
			input.getFromClause().addRoot( withoutJoins( root ) );
			final var extra = new QuerySpec( false );
			final var names = new ArrayList<>( rows.getColumnNames() );
			final var selections = rows.getQueryPart().getFirstQuerySpec().getSelectClause().getSqlSelections();
			for ( int i = 0; i < names.size(); i++ ) {
				final var type = selections.get( i ).getExpressionType().getSingleJdbcMapping();
				input.getSelectClause().addSqlSelection( new ColumnReference( rows, names.get( i ), type ) );
				extra.getSelectClause().addSqlSelection( new JdbcLiteral<>( null, type ) );
			}
			final var marker = addRowMarker( names );
			input.getSelectClause().addSqlSelection( literal( 0 ) );
			extra.getSelectClause().addSqlSelection( literal( 1 ) );
			partitions = createDerivedTable(
					root,
					new QueryGroup( false, UNION_ALL, List.of( input, extra ) ),
					rows.getIdentificationVariable(),
					names
			);
			partitionNumber = new ColumnReference( partitions.getPrimaryTableReference(), marker, translator.getIntegerType() );
			restriction = new ComparisonPredicate( partitionNumber, EQUAL, literal( 0 ) );
		}

		JoinChain(TableGroup root, Operand left, int count) {
			partitions = createPartitionTable( root, count, "fj_" );
			partitionNumber = partitionColumn( partitions );
			final var rootPartition = new ComparisonPredicate( partitionNumber, EQUAL, literal( 0 ) );
			partitions.addTableGroupJoin( new TableGroupJoin( root.getNavigablePath(), LEFT, left.group(), rootPartition ) );
			restriction = combinePredicates( rootPartition, left.present() );
		}

		QuerySpec joinCandidates(TableGroupJoin join, Operand right, Predicate match) {
			final var rightOnly = new ComparisonPredicate( partitionNumber, EQUAL, literal( 1 ) );
			addJoin( join, LEFT, right.group(), or( rightOnly, match ) );
			final var candidates = new QuerySpec( false );
			candidates.getFromClause().addRoot( partitions );
			candidates.applyPredicate( or( restriction, combinePredicates( rightOnly, right.present() ) ) );
			return candidates;
		}

		void addPartition(TableGroupJoin join, JoinPrefix prefix, boolean needsMatchKeys) {
			currentPartition++;
			final var newPartition = new ComparisonPredicate( partitionNumber, EQUAL, literal( currentPartition ) );
			final var match = partitionMatch( LESS_THAN, join.getPredicate() );
			final var group = join.getJoinedGroup();
			final var original = originalGroup( group );
			final Predicate present;
			final Predicate unmatched;
			if ( original instanceof CollectionTableGroup collection && hasNestedElement( collection ) ) {
				present = new NullnessPredicate( keyExpression( collection.getElementTableGroup() ), true );
				unmatched = joinCollection(
						partitions,
						prefix,
						collection,
						join,
						match,
						newPartition,
						needsMatchKeys
				);
			}
			else {
				final var right = createOperand( group );
				present = right.present();
				addJoin( join, LEFT, right.group(), or( newPartition, match ) );
				unmatched = createUnmatchedPredicate( partitions, prefix, join, newPartition, needsMatchKeys );
			}
			if ( join.getJoinType() == RIGHT ) {
				requireMatch( present );
			}
			final var rightOnly = combinePredicates( newPartition, present );
			restriction = or( restriction, combinePredicates( rightOnly, unmatched ) );
		}

		void joinExistingPartitions(TableGroupJoin join, boolean windowed) {
			final var group = join.getJoinedGroup();
			if ( !join.isInitialized() || group.isVirtual() ) {
				partitions.addTableGroupJoin( join );
				return;
			}
			// Use a left join so that later partitions survive with a null left side.
			final var match = partitionMatch( LESS_THAN_OR_EQUAL, join.getPredicate() );
			if ( join.getJoinType() == LEFT ) {
				addJoin( join, LEFT, group, match );
			}
			else {
				// Number the derived input before the join. A separate marker table
				// lets TiDB reevaluate a volatile projection for each left row.
				final var right = windowed && !group.isLateral()
						&& group.getPrimaryTableReference() instanceof QueryPartTableReference
						? createNumberedTable( group ).operand()
						: createOperand( group );
				addJoin( join, LEFT, right.group(), match );
				requireMatch( right.present() );
			}
		}

		private Predicate partitionMatch(ComparisonOperator operator, Predicate on) {
			// Only simple comparisons can safely run against a rejected row.
			if ( requiresGuard( on ) ) {
				return guardedPredicate( restriction, on );
			}
			final var active = new ComparisonPredicate( partitionNumber, operator, literal( currentPartition ) );
			return on == null || on.isEmpty() ? active : combinePredicates( active, on );
		}

		private void requireMatch(Predicate present) {
			// Do not append to a junction already used by the preceding ON clause.
			restriction = combinePredicates( new GroupedPredicate( restriction ), present );
		}

		void joinAfterLastPartition(TableGroupJoin join) {
			final var on = join.getPredicate();
			if ( join.getJoinType() == RIGHT ) {
				// Applying the restriction in WHERE would discard unmatched right rows.
				addJoin( join, RIGHT, join.getJoinedGroup(), applyRestriction( restriction, on ) );
				restriction = null;
			}
			else if ( restriction != null && requiresGuard( on ) ) {
				addJoin( join, join.getJoinType(), join.getJoinedGroup(), guardedPredicate( restriction, on ) );
			}
			else {
				partitions.addTableGroupJoin( join );
			}
		}

		private void addJoin(TableGroupJoin join, SqlAstJoinType type, TableGroup group, Predicate predicate) {
			partitions.addTableGroupJoin( new TableGroupJoin( join.getNavigablePath(), type, group, predicate ) );
		}
	}

	private static boolean requiresGuard(Predicate predicate) {
		return predicate != null && !predicate.isEmpty() && !isSimpleComparison( predicate );
	}

	private Predicate applyRestriction(Predicate restriction, Predicate predicate) {
		if ( restriction == null ) {
			return predicate;
		}
		if ( predicate == null || predicate.isEmpty() ) {
			return restriction;
		}
		return isSimpleComparison( predicate )
				? combinePredicates( restriction, predicate )
				: guardedPredicate( restriction, predicate );
	}

	// SQL may evaluate conjuncts in either order. A candidate eliminated by
	// the anti-join must never reach an expression like 1 / (a.id - b.id).
	private Predicate guardedPredicate(Predicate restriction, Predicate predicate) {
		final var test = new CaseSearchedExpression( translator.getIntegerType() );
		test.when( new NegatedPredicate( restriction ), literal( 0 ) );
		final var condition = useXmlTableEmulation()
				? guardSybaseDivisors( restriction, predicate )
				: predicate;
		test.when( condition, literal( 1 ) );
		test.otherwise( literal( 0 ) );
		return new ComparisonPredicate( test, EQUAL, literal( 1 ) );
	}

	// ASE can evaluate an arithmetic expression before testing its WHEN
	// condition in a correlated NOT EXISTS. Make the divisor itself null
	// for rejected rows, leaving division by zero on real rows unchanged.
	private static Predicate guardSybaseDivisors(Predicate restriction, Predicate predicate) {
		return new ExpressionReplacementWalker() {
			@Override
			public void visitSelectStatement(SelectStatement statement) {
				keepExpression( statement );
			}

			@Override
			public void visitFilterPredicate(FilterPredicate filter) {
				keepExpression( filter );
			}

			@Override
			public void visitBinaryArithmeticExpression(BinaryArithmeticExpression arithmetic) {
				final var operator = arithmetic.getOperator();
				switch ( operator ) {
					case DIVIDE, DIVIDE_PORTABLE, QUOT, MODULO -> {
						final var divisor = new CaseSearchedExpression( arithmetic.getExpressionType() );
						divisor.when( restriction, replaceExpressions( arithmetic.getRightHandOperand() ) );
						keepExpression( new BinaryArithmeticExpression(
								replaceExpressions( arithmetic.getLeftHandOperand() ),
								operator,
								divisor,
								arithmetic.getExpressionType()
						) );
					}
					default -> super.visitBinaryArithmeticExpression( arithmetic );
				}
			}
		}.replaceExpressions( predicate );
	}

	private record Operand(TableGroup group, Predicate present) {}

	private Operand markedJoinGroup(TableGroup root, List<TableGroupJoin> joins) {
		// Keep every join inside the operand so a right join cannot null-extend
		// the marker and a sibling join cannot discard rows from the window.
		if ( root instanceof CteTableGroup ) {
			final var copy = withoutJoins( root );
			joins.forEach( copy::addNestedTableGroupJoin );
			return markedOperand( copy );
		}
		final var nested = combine( root.getNestedTableGroupJoins(), joins );
		return markedOperand( new JoinPrefix( root, emptyList() ) {
			@Override
			public boolean isRealTableGroup() {
				return true;
			}

			@Override
			public List<TableGroupJoin> getNestedTableGroupJoins() {
				return nested;
			}

			@Override
			public void visitNestedTableGroupJoins(Consumer<TableGroupJoin> consumer) {
				nested.forEach( consumer );
			}
		} );
	}

	private Operand createOperand(TableGroup group) {
		if ( group.isLateral() && group.getPrimaryTableReference() instanceof QueryPartTableReference derived
				&& derived.getQueryPart() instanceof QuerySpec source ) {
			// A nested CROSS JOIN would hide the preceding aliases from the lateral
			// query, or attach its emulated correlation predicate to the wrong join.
			final var query = copyWithoutFromClause( source );
			source.getFromClause().visitRoots( query.getFromClause()::addRoot );
			query.getSelectClause().addSqlSelection( literal( 1 ) );
			final var names = new ArrayList<>( derived.getColumnNames() );
			final var markerName = addRowMarker( names );
			final var marked = new QueryPartTableGroup(
					group.getNavigablePath(),
					(TableGroupProducer) group.getModelPart(),
					new SelectStatement( derived.getStatement(), query, emptyList() ),
					derived.getIdentificationVariable(),
					names,
					true,
					group.canUseInnerJoins(),
					translator.getSessionFactory()
			);
			final var marker = new ColumnReference(
					marked.getPrimaryTableReference(),
					markerName,
					translator.getIntegerType()
			);
			return new Operand( marked, new NullnessPredicate( marker, true ) );
		}
		if ( isDerivedOperand( group ) ) {
			// Keep the marker in the same projection as the derived columns.
			// Otherwise ASE must join a second XMLTABLE inside the outer join.
			if ( useXmlTableEmulation() && group.getNestedTableGroupJoins().isEmpty() ) {
				return projectWithMarker( group, literal( 1 ) ).operand();
			}
			// A CTE or derived row may have no non-null columns. Null-extend
			// a single-row marker together with it, leaving its projections intact.
			return markedOperand( group );
		}
		if ( !group.getTableReferenceJoins().isEmpty() ) {
			// Null-extend mandatory superclass and secondary tables together.
			return markedOperand( group );
		}
		return new Operand( group, new NullnessPredicate( keyExpression( group ), true ) );
	}

	private Operand markedOperand(TableGroup group) {
		final var marker = createPartitionTable( group, 1, "fj_row_" );
		marker.addNestedTableGroupJoin( new TableGroupJoin( group.getNavigablePath(), CROSS, group ) );
		return new Operand( marker, new NullnessPredicate( partitionColumn( marker ), true ) );
	}

	private static boolean hasNestedElement(CollectionTableGroup collection) {
		final var nested = collection.getNestedTableGroupJoins();
		return !nested.isEmpty()
			&& nested.get( 0 ).getJoinedGroup() == collection.getElementTableGroup()
			&& ( nested.get( 0 ).getJoinType() == INNER
					|| nested.size() == 1 && nested.get( 0 ).getJoinType() == RIGHT );
	}

	private static TableGroup collectionElement(TableGroupJoin element, TableGroupJoin join) {
		// flattenJoins() already placed the element's ordinary joins after the full join.
		return join.getJoinType() == FULL && !element.getJoinedGroup().getTableGroupJoins().isEmpty()
				? new JoinPrefix( element.getJoinedGroup(), emptyList() )
				: element.getJoinedGroup();
	}

	private TableGroup createLinkTable(CollectionTableGroup collection) {
		return new StandardTableGroup(
				false,
				collection.getNavigablePath(),
				collection.getModelPart(),
				collection.getSourceAlias(),
				collection.getPrimaryTableReference(),
				null,
				translator.getSessionFactory()
		);
	}

	private static void joinElement(TableGroup link, CollectionTableGroup collection, TableGroupJoin join) {
		final var nested = collection.getNestedTableGroupJoins();
		final var element = nested.get( 0 );
		link.addNestedTableGroupJoin( new TableGroupJoin(
				element.getNavigablePath(),
				INNER,
				collectionElement( element, join ),
				element.getPredicate()
		) );
		// Restrictions may be on the element join or on a separate single-row
		// join. Both must filter the link before it can produce an unmatched row.
		for ( int i = 1; i < nested.size(); i++ ) {
			link.addNestedTableGroupJoin( nested.get( i ) );
		}
	}

	// An ON condition referring to the element requires a grouped operand.
	// Only a right join inside that operand preserves unlinked elements.
	private Predicate joinCollection(
			TableGroup partitions,
			JoinPrefix prefix,
			CollectionTableGroup collection,
			TableGroupJoin join,
			Predicate match,
			Predicate newPartition,
			boolean needsMatchKeys
	) {
		final var element = collection.getNestedTableGroupJoins().get( 0 );
		final var link = createLinkTable( collection );
		if ( element.getJoinType() == INNER ) {
			joinElement( link, collection, join );
			partitions.addTableGroupJoin( new TableGroupJoin(
					collection.getNavigablePath(),
					LEFT,
					link,
					or( newPartition, match )
			) );
			return createUnmatchedPredicate( partitions, prefix, join, newPartition, needsMatchKeys );
		}
		final var elementGroup = collectionElement( element, join );
		final var rows = createPartitionTable( link, 2, "fj_" );
		final var partitionNumber = partitionColumn( rows );
		final var linked = new ComparisonPredicate( partitionNumber, EQUAL, literal( 0 ) );
		final var elementOnly = new ComparisonPredicate( partitionNumber, EQUAL, literal( 1 ) );
		rows.addNestedTableGroupJoin( new TableGroupJoin(
				link.getNavigablePath(),
				LEFT,
				link,
				linked
		) );
		rows.addNestedTableGroupJoin( new TableGroupJoin(
				element.getNavigablePath(),
				INNER,
				elementGroup,
				or( elementOnly, element.getPredicate() )
		) );
		partitions.addTableGroupJoin( new TableGroupJoin(
				collection.getNavigablePath(),
				LEFT,
				rows,
				or( combinePredicates( newPartition, elementOnly ), combinePredicates( linked, match ) )
		) );
		final var matches = new QuerySpec( false );
		final var left = createEmulatedRoot( prefix );
		matches.getFromClause().addRoot( left.tableGroup() );
		matches.getFromClause().addRoot( link );
		matches.applyPredicate( new GroupedPredicate( element.getPredicate() ) );
		matches.applyPredicate( applyRestriction( left.restriction(), join.getPredicate() ) );
		if ( needsMatchKeys ) {
			return joinMatchingKeys( partitions, matches, elementGroup, newPartition );
		}
		return notExists( matches );
	}

	private ColumnReference partitionColumn(TableGroup partitions) {
		return new ColumnReference( partitions.getPrimaryTableReference(), PARTITION_COLUMN, translator.getIntegerType() );
	}

	private TableGroup createPartitionTable(TableGroup root, int size, String prefix) {
		final var alias = prefix + root.getPrimaryTableReference().getIdentificationVariable();
		if ( useXmlTableEmulation() ) {
			return createSybasePartitionTable( root, size, alias );
		}
		final var values = new ArrayList<Values>( size );
		for ( int i = 0; i < size; i++ ) {
			values.add( new Values( List.of( literal( i ) ) ) );
		}
		return new ValuesTableGroup(
				root.getNavigablePath(),
				null,
				values,
				alias,
				List.of( PARTITION_COLUMN ),
				false,
				translator.getSessionFactory()
		);
	}

	// ASE cannot emulate a values table with UNION inside a subquery.
	// Use the same row source as SybaseASEGenerateSeriesFunction.
	private TableGroup createSybasePartitionTable(TableGroup root, int size, String alias) {
		final var xml = new StringBuilder( "<r>" );
		for ( int i = 0; i < size; i++ ) {
			xml.append( "<a>" ).append( i ).append( "</a>" );
		}
		final var table = "xmltable('/r/a' passing '" + xml + "</r>' columns " + PARTITION_COLUMN + " int path '.')";
		return createNamedTableGroup( root, new NamedTableReference( table, alias ) );
	}

	private TableGroup createNamedTableGroup(TableGroup root, NamedTableReference table) {
		return new StandardTableGroup(
				false,
				root.getNavigablePath(),
				null,
				table.getIdentificationVariable(),
				table,
				null,
				translator.getSessionFactory()
		);
	}

	private Predicate notExists(QuerySpec matches) {
		matches.getSelectClause().addSqlSelection( literal( 1 ) );
		return new ExistsPredicate( matches, true, null );
	}

	private Predicate createUnmatchedPredicate(
			TableGroup partitions,
			JoinPrefix prefix,
			TableGroupJoin join,
			Predicate newPartition,
			boolean needsMatchKeys
	) {
		// A preceding FULL or RIGHT join retains every row of its right operand.
		// If the key comparison rejects nulls, that table alone is enough for
		// the anti-join. Avoid recursively rendering the whole prefix.
		final var previous = prefix.joins.isEmpty() ? null : prefix.joins.get( prefix.joins.size() - 1 );
		final var left = previous == null ? prefix.root : previous.getJoinedGroup();
		final boolean matchLeftOnly = ( previous == null || preservesRightSide( previous ) )
				&& isEqualityBetweenOperands( left, join );
		final var root = matchLeftOnly ? left : prefix.root;
		if ( root.getTableReferenceJoins().isEmpty()
				&& root.getNestedTableGroupJoins().isEmpty()
				&& !( root instanceof CteTableGroup )
				&& root.getPrimaryTableReference() instanceof NamedTableReference table
				&& table.getAsOfTransactionIdentifier() == null ) {
			final var predicate = matchLeftOnly ? join.getPredicate() : rootMatchPredicate( table, prefix.joins, join );
			// A derived table of matching keys cannot see an enclosing query.
			if ( matchLeftOnly || isSimpleComparison( predicate )
					|| needsMatchKeys && prefix.joins.isEmpty() && predicate instanceof ComparisonPredicate
							&& translator.hasTableReferenceInQueryStack( determineColumnQualifiers( predicate ) ) ) {
				final var alias = matchAlias( join.getJoinedGroup() );
				return addAntiJoin( partitions, root, table, alias, newPartition, predicate );
			}
		}
		final var matches = new QuerySpec( false );
		final var emulatedRoot = createEmulatedRoot( prefix );
		matches.getFromClause().addRoot( emulatedRoot.tableGroup() );
		matches.applyPredicate( applyRestriction( emulatedRoot.restriction(), join.getPredicate() ) );
		final var right = join.getJoinedGroup();
		if ( needsMatchKeys && ( right.getModelPart() instanceof EntityValuedModelPart || isDerivedOperand( right ) ) ) {
			return joinMatchingKeys( partitions, matches, right, newPartition );
		}
		return notExists( matches );
	}

	private static String matchAlias(TableGroup group) {
		return "match_" + group.getPrimaryTableReference().getIdentificationVariable();
	}

	private static boolean isEqualityBetweenOperands(TableGroup left, TableGroupJoin join) {
		if ( !( join.getPredicate() instanceof ComparisonPredicate comparison ) || comparison.getOperator() != EQUAL ) {
			return false;
		}
		final var lhs = operandQualifier( comparison.getLeftHandExpression() );
		final var rhs = operandQualifier( comparison.getRightHandExpression() );
		if ( lhs == null || rhs == null ) {
			return false;
		}
		final var leftAlias = left.getPrimaryTableReference().getIdentificationVariable();
		final var rightAlias = join.getJoinedGroup().getPrimaryTableReference().getIdentificationVariable();
		return lhs.equals( leftAlias ) && rhs.equals( rightAlias )
			|| rhs.equals( leftAlias ) && lhs.equals( rightAlias );
	}

	// Identify the table on which a null-propagating expression depends.
	// The arithmetic itself is left untouched, including the order of subtraction.
	private static String operandQualifier(Expression expression) {
		if ( expression instanceof BinaryArithmeticExpression arithmetic ) {
			switch ( arithmetic.getOperator() ) {
				case ADD, SUBTRACT, MULTIPLY -> {
					final var left = arithmetic.getLeftHandOperand();
					final var right = arithmetic.getRightHandOperand();
					if ( isSimpleOperand( right ) && right.getColumnReference() == null ) {
						return operandQualifier( left );
					}
					if ( isSimpleOperand( left ) && left.getColumnReference() == null ) {
						return operandQualifier( right );
					}
				}
			}
			return null;
		}
		final var column = expression.getColumnReference();
		return column != null && isSimpleOperand( expression ) ? column.getQualifier() : null;
	}

	// Make the right side local to the match query, then anti-join its distinct keys.
	// This leaves only an IS NULL check for subsequent join predicates.
	private Predicate joinMatchingKeys(
			TableGroup partitions,
			QuerySpec matches,
			TableGroup right,
			Predicate newPartition
	) {
		matches.getFromClause().addRoot( right );
		final var keys = new MatchKeys( right, matches );
		final boolean derived = isDerivedOperand( right );
		final List<ColumnReference> matchColumns;
		if ( derived ) {
			// A derived row has no non-null identifier. Compare its projected
			// values null-safely, testing a separate marker for match presence.
			matchColumns = new ArrayList<>();
			right.getModelPart().forEachSelectable( (i, column) ->
					matchColumns.add( new ColumnReference( right.getPrimaryTableReference(), column ) ) );
		}
		else {
			matchColumns = keyColumns( right );
		}
		final var unmatched = keys.addMarker();
		final var on = new Junction();
		on.add( newPartition );
		keys.add( on, matchColumns, derived ? ComparisonOperator.NOT_DISTINCT_FROM : EQUAL );
		partitions.addTableGroupJoin( new TableGroupJoin( right.getNavigablePath(), LEFT, keys.table(), on ) );
		return unmatched;
	}

	private Predicate addAntiJoin(
			TableGroup partitions,
			TableGroup root,
			NamedTableReference table,
			String alias,
			Predicate newPartition,
			Predicate predicate
	) {
		final var reference = new NamedTableReference( table.getTableExpression(), alias );
		final var match = new JoinPrefix( root, emptyList() ) {
			@Override
			public TableReference getPrimaryTableReference() {
				return reference;
			}
		};
		final var rewriter = new ExpressionReplacementWalker() {
			@Override
			@SuppressWarnings("unchecked")
			protected <X extends SqlAstNode> X replaceExpression(X expression) {
				if ( expression instanceof ColumnReference column
						&& table.getIdentificationVariable().equals( column.getQualifier() ) ) {
					return (X) column.withoutValueTransformer( alias );
				}
				return expression;
			}
		};
		partitions.addTableGroupJoin( new TableGroupJoin(
				root.getNavigablePath(),
				LEFT,
				match,
				combinePredicates( newPartition, rewriter.replaceExpressions( predicate ) )
		) );
		return rewriter.replaceExpressions( new NullnessPredicate( keyExpression( root ) ) );
	}

	// A chain of left and full joins retains every root value. In a self
	// join, coalescing the same column from another occurrence cannot add
	// a new non-null value. For equality we can therefore check membership
	// just once against the root. A right or inner join breaks this invariant.
	private static Predicate rootMatchPredicate(
			NamedTableReference table,
			List<TableGroupJoin> prefix,
			TableGroupJoin join
	) {
		final var on = join.getPredicate();
		if ( prefix.isEmpty() || on == null ) {
			return on;
		}
		if ( prefix.stream().anyMatch( j -> j.getJoinType() != LEFT && j.getJoinType() != FULL ) ) {
			return null;
		}
		final var alias = join.getJoinedGroup().getPrimaryTableReference().getIdentificationVariable();
		final var predicates = on instanceof Junction junction && junction.getNature() == Junction.Nature.CONJUNCTION
				? junction.getPredicates() : List.of( on );
		final var result = new Junction();
		boolean foundRootEquality = false;
		for ( var predicate : predicates ) {
			if ( !( predicate instanceof ComparisonPredicate comparison ) ) {
				return null;
			}
			final var lhs = comparison.getLeftHandExpression();
			final var rhs = comparison.getRightHandExpression();
			final boolean leftIsLocal = isLocalOperand( lhs, alias );
			final boolean rightIsLocal = isLocalOperand( rhs, alias );
			if ( leftIsLocal && rightIsLocal ) {
				result.add( predicate );
			}
			else if ( !foundRootEquality && comparison.getOperator() == EQUAL && ( leftIsLocal || rightIsLocal ) ) {
				final var column = rootColumn( leftIsLocal ? rhs : lhs, table, prefix );
				if ( column == null ) {
					return null;
				}
				result.add( new ComparisonPredicate( column, EQUAL, leftIsLocal ? lhs : rhs ) );
				foundRootEquality = true;
			}
			else {
				return null;
			}
		}
		return foundRootEquality ? result : null;
	}

	private static boolean isLocalOperand(Expression expression, String alias) {
		final var column = expression.getColumnReference();
		return column == null ? isSimpleOperand( expression ) : alias.equals( column.getQualifier() );
	}

	private static ColumnReference rootColumn(
			Expression expression,
			NamedTableReference table,
			List<TableGroupJoin> prefix
	) {
		if ( !( expression instanceof FunctionExpression function ) || !"coalesce".equals( function.getFunctionName() ) ) {
			final var column = expression.getColumnReference();
			return column != null && table.getIdentificationVariable().equals( column.getQualifier() ) ? column : null;
		}

		// Only the anti-join tests membership. Keep the original argument order
		// for matching rows, where two non-null arguments may have different values.
		ColumnReference first = null;
		for ( var argument : function.getArguments() ) {
			if ( !( argument instanceof Expression value ) || !isSimpleOperand( value ) ) {
				return null;
			}
			final var column = value.getColumnReference();
			if ( column == null || !isSameTable( table, prefix, column.getQualifier(), first == null ) ) {
				return null;
			}
			if ( first == null ) {
				first = column;
			}
			else if ( !first.getColumnExpression().equals( column.getColumnExpression() ) ) {
				return null;
			}
		}
		return first == null ? null : first.withoutValueTransformer( table.getIdentificationVariable() );
	}

	private static boolean isSameTable(
			NamedTableReference table,
			List<TableGroupJoin> prefix,
			String qualifier,
			boolean mustPreserveAllRows
	) {
		if ( table.getIdentificationVariable().equals( qualifier ) ) {
			return true;
		}
		for ( var join : prefix ) {
			if ( join.isInitialized()
					&& join.getJoinedGroup().getPrimaryTableReference() instanceof NamedTableReference other
					&& other.getIdentificationVariable().equals( qualifier ) ) {
				return ( !mustPreserveAllRows || join.getJoinType() == FULL && isEntityTable( join.getJoinedGroup() ) )
						&& other.getTableExpression().equals( table.getTableExpression() )
						&& other.getAsOfTransactionIdentifier() == null;
			}
		}
		return false;
	}

	private static boolean isSimpleComparison(Predicate predicate) {
		if ( predicate instanceof Junction junction ) {
			return junction.getPredicates().stream().allMatch( FullJoinEmulation::isSimpleComparison );
		}
		return predicate instanceof ComparisonPredicate comparison
				&& isSimpleOperand( comparison.getLeftHandExpression() )
				&& isSimpleOperand( comparison.getRightHandExpression() );
	}

	private static boolean isSimpleOperand(Expression expression) {
		final var column = expression.getColumnReference();
		return column != null && !column.isColumnExpressionFormula() && column.getValueTransformer() == null
			|| expression instanceof JdbcParameter
			|| expression instanceof SqmParameterInterpretation
			|| expression instanceof Literal;
	}

	private QueryLiteral<Integer> literal(int value) {
		return new QueryLiteral<>( value, translator.getIntegerType() );
	}

	private static Predicate or(Predicate left, Predicate right) {
		return new Junction( Junction.Nature.DISJUNCTION, List.of( left, right ), null );
	}

	private static TableGroup withoutJoins(TableGroup root) {
		return new JoinPrefix( root, emptyList() ).forRendering();
	}

	/**
	 * A view of a root and just the joins preceding a match check. Leave the
	 * original table group intact since it is shared by the other partitions.
	 */
	private static class JoinPrefix extends DelegatingTableGroup {
		private final TableGroup root;
		private final List<TableGroupJoin> joins;

		JoinPrefix(TableGroup root, List<TableGroupJoin> joins) {
			this.root = root;
			this.joins = joins;
		}

		JoinPrefix before(int index) {
			return new JoinPrefix( root, joins.subList( 0, index ) );
		}

		TableGroup forRendering() {
			// Translators recognize CTEs by their table group type when deciding whether to inline them.
			if ( root instanceof CteTableGroup cte ) {
				final var copy = new CteTableGroup(
						cte.canUseInnerJoins(),
						cte.getNavigablePath(),
						cte.getSqlAliasBase(),
						(TableGroupProducer) cte.getModelPart(),
						(NamedTableReference) cte.getPrimaryTableReference()
				);
				cte.getNestedTableGroupJoins().forEach( copy::addNestedTableGroupJoin );
				joins.forEach( copy::addTableGroupJoin );
				return copy;
			}
			return this;
		}

		@Override
		protected TableGroup getTableGroup() {
			return root;
		}

		@Override
		public boolean isVirtual() {
			return root.isVirtual();
		}

		@Override
		public List<TableGroupJoin> getTableGroupJoins() {
			return joins;
		}

		@Override
		public void visitTableGroupJoins(Consumer<TableGroupJoin> consumer) {
			joins.forEach( consumer );
		}
	}

	public boolean renderSelectClauseIfNeeded(SelectClause selectClause) {
		if ( renderingFullJoinEmulationBranch
				&& fullJoinEmulationExtraSelections != null ) {
			// Clause.SELECT is already current: this is called from a renderSelectClause
			// override, within the scope entered by visitSelectClause
			translator.appendSql( "select " );
			if ( selectClause.isDistinct() ) {
				translator.appendSql( "distinct " );
			}
			translator.renderSelectItems( selectClause );
			translator.renderVirtualSelections( selectClause );
			renderFullJoinEmulationAdditionalSelectItems( selectClause, translator.needsSelectAliases() );
			return true;
		}
		return false;
	}

	private void renderFullJoinEmulationOrderBy(List<SortSpecification> sortSpecifications) {
		if ( sortSpecifications != null && !sortSpecifications.isEmpty() ) {
			translator.appendSql( " order by " );
			String separator = NO_SEPARATOR;
			for ( SortSpecification sortSpecification : sortSpecifications ) {
				translator.appendSql( separator );
				renderFullJoinEmulationSortSpecification( sortSpecification );
				separator = COMMA_SEPARATOR;
			}
		}
	}

	public boolean isFullJoinEmulationQueryPart(QueryPart queryPart) {
		return unionPlan != null && unionPlan.branches.containsKey( queryPart );
	}

	public boolean hasActiveFullJoinEmulation() {
		return unionPlan != null;
	}

	public int countRenderedSelectItemsIncludingEmulationSelections(QuerySpec querySpec) {
		int count = countRenderedSelectItems( querySpec.getSelectClause() );
		if ( fullJoinEmulationExtraSelections != null
				&& isFullJoinEmulationQueryPart( querySpec ) ) {
			count += fullJoinEmulationExtraSelections.size();
		}
		return count;
	}

	public void renderOrderByIfNeeded(
			QueryPart queryPart,
			List<SortSpecification> sortSpecifications,
			Consumer<List<SortSpecification>> renderDefaultOrderBy) {
		if ( !isFullJoinEmulationQueryPart( queryPart ) ) {
			if ( isFullJoinEmulationOrderBy( queryPart, sortSpecifications ) ) {
				renderFullJoinEmulationOrderBy( sortSpecifications );
			}
			else {
				renderDefaultOrderBy.accept( sortSpecifications );
			}
		}
	}

	private boolean isFullJoinEmulationOrderBy(QueryPart queryPart, List<SortSpecification> sortSpecifications) {
		return unionPlan != null
			&& ( queryPart == unionPlan.queryGroup
				// Some dialects (e.g. Sybase ASE) render ORDER BY outside the query group scope.
				|| sortSpecifications == unionPlan.queryGroup.getSortSpecifications() );
	}

	private void emulateFullJoinWithUnion(QuerySpec querySpec, List<FullJoinEmulationInfo> fullJoins) {
		if ( hasAggregateFunctions( querySpec ) || !querySpec.getGroupByClauseExpressions().isEmpty()
				|| querySpec.getHavingClauseRestrictions() != null ) {
			aggregateUnionRows( querySpec, fullJoins );
			return;
		}
		final var extraSelections =
				collectFullJoinEmulationExtraSelections( querySpec,
						countRenderedSelectItems( querySpec.getSelectClause() ) );
		if ( !extraSelections.isEmpty() ) {
			if ( querySpec.getSelectClause().isDistinct() // TODO: we could easily remove this limitation
					|| !querySpec.getGroupByClauseExpressions().isEmpty()
					|| querySpec.getHavingClauseRestrictions() != null ) {
				throw new UnsupportedOperationException(
						"Full join emulation requires order by expressions to be in the select list for grouped or distinct queries"
				);
			}
			fullJoinEmulationExtraSelections = extraSelections;
		}

		try {
			unionPlan = new UnionPlan( querySpec, fullJoins );
			copyOrderAndOffsetFetch( querySpec, unionPlan.queryGroup );
			unionPlan.queryGroup.accept( translator );
		}
		finally {
			unionPlan = null;
			fullJoinEmulationExtraSelections = null;
			fullJoinEmulationNullPrecedenceSelectionIndexes = null;
		}
	}

	// Aggregating the branches independently splits groups and counts a
	// distinct value once per branch. Union the input rows before grouping.
	private void aggregateUnionRows(QuerySpec source, List<FullJoinEmulationInfo> fullJoins) {
		final var root = source.getFromClause().getRoots().get( 0 );
		final var alias = "joined_" + root.getPrimaryTableReference().getIdentificationVariable();
		final var columns = new DerivedTableProjection( alias );
		final var rewriter = new WindowedRows( columns );
		source.getFromClause().visitTableReferences(
				table -> rewriter.sourceAliases.add( table.getIdentificationVariable() )
		);
		final var outer = rewriter.rewriteClauses( source );
		if ( rewriter.requiresOriginalScope || !rewriter.requiredAliases.isEmpty() ) {
			throw new UnsupportedOperationException( "Cannot move an alias-dependent expression outside a full join union" );
		}
		final var input = new QuerySpec( false );
		source.getFromClause().visitRoots( input.getFromClause()::addRoot );
		if ( columns.size() == 0 ) {
			columns.append( literal( 1 ), "dummy" );
		}
		columns.applySelections( input.getSelectClause() );
		try {
			unionPlan = new UnionPlan( input, fullJoins );
			outer.getFromClause().addRoot( createDerivedTable( root, unionPlan.queryGroup, alias, columns.getColumnNames() ) );
			translator.renderStandardQuerySpec( outer );
		}
		finally {
			unionPlan = null;
		}
	}

	// Each leaf shares the original joins. Record its join types by query identity
	// while building the set operation, so rendering never has to scan the leaves.
	private final class UnionPlan {
		private final List<FullJoinEmulationInfo> fullJoins;
		private final IdentityHashMap<QuerySpec, SqlAstJoinType[]> branches = new IdentityHashMap<>();
		private final QueryGroup queryGroup;
		private final QuerySpec base = new QuerySpec( true );
		private final SqlAstJoinType[] sides;

		UnionPlan(QuerySpec source, List<FullJoinEmulationInfo> fullJoins) {
			this.fullJoins = fullJoins;
			// asSubQuery() shares the sort list and WHERE predicate. Keep ordering
			// on the set operation and never append to a shared conjunction.
			copyQueryClauses( source, base );
			source.getFromClause().visitRoots( base.getFromClause()::addRoot );
			source.getSelectClause().getSqlSelections().forEach( base.getSelectClause()::addSqlSelection );
			if ( source.getWhereClauseRestrictions() != null ) {
				base.applyPredicate( new GroupedPredicate( source.getWhereClauseRestrictions() ) );
			}
			final var lock = source.getMutationLock();
			if ( lock != null ) {
				base.applyMutationLock( lock.target(), lock.kind(), lock.columns() );
			}
			sides = new SqlAstJoinType[fullJoins.size()];
			if ( translator.getDialect().getSetOperationSupport().supports( EXCEPT_ALL ) ) {
				queryGroup = exceptAll( 0, source.isRoot() );
			}
			else {
				final var parts = new ArrayList<QuerySpec>();
				addDisjointBranches( parts, new Predicate[sides.length], 0 );
				// Disjoint join rows may still project the same values across branches.
				final var operator = source.getSelectClause().isDistinct() ? UNION : UNION_ALL;
				queryGroup = new QueryGroup( source.isRoot(), operator, parts );
			}
		}

		private QuerySpec branch() {
			final var query = base.asSubQuery();
			branches.put( query, sides.clone() );
			return query;
		}

		private QueryGroup exceptAll(int index, boolean root) {
			final var left = operand( index, LEFT );
			final var right = operand( index, RIGHT );
			final var inner = operand( index, INNER );
			final var union = new QueryGroup( false, UNION_ALL, List.of( left, right ) );
			return new QueryGroup( root, EXCEPT_ALL, List.of( union, inner ) );
		}

		private QueryPart operand(int index, SqlAstJoinType side) {
			sides[index] = side;
			return index + 1 == sides.length ? branch() : exceptAll( index + 1, false );
		}

		private void addDisjointBranches(List<QuerySpec> parts, Predicate[] predicates, int index) {
			if ( index == sides.length ) {
				final var query = branch();
				// The first (all-left) branch needs no restriction. Every other branch
				// selects a particular combination of present and absent left rows.
				if ( !parts.isEmpty() ) {
					final var restriction = new Junction();
					for ( var predicate : predicates ) {
						restriction.add( predicate );
					}
					query.applyPredicate( restriction );
				}
				parts.add( query );
			}
			else {
				final var key = keyExpression( fullJoins.get( index ).leftTableGroup() );
				sides[index] = LEFT;
				predicates[index] = new NullnessPredicate( key, true );
				addDisjointBranches( parts, predicates, index + 1 );
				sides[index] = RIGHT;
				predicates[index] = new NullnessPredicate( key );
				addDisjointBranches( parts, predicates, index + 1 );
			}
		}
	}

	private static void copyOrderAndOffsetFetch(QuerySpec source, QueryPart target) {
		source.visitSortSpecifications( target::addSortSpecification );
		target.setOffsetClauseExpression( source.getOffsetClauseExpression() );
		target.setFetchClauseExpression( source.getFetchClauseExpression(), source.getFetchClauseType() );
	}

	private void renderFullJoinEmulationBranch(QuerySpec querySpec, SqlAstJoinType[] joinSides, Consumer<QuerySpec> renderQuerySpec) {
		applyFullJoinJoinType( joinSides );
		final boolean previousRenderingBranch = renderingFullJoinEmulationBranch;
		renderingFullJoinEmulationBranch = true;
		try {
			if ( translator.getDialect().getSetOperationSupport().supports( DUPLICATE_SELECT_ITEMS ) ) {
				renderQuerySpec.accept( querySpec );
			}
			else {
				translator.withRowNumbering( null, true,
						() -> renderQuerySpec.accept( querySpec ) );
			}
		}
		finally {
			renderingFullJoinEmulationBranch = previousRenderingBranch;
			restoreFullJoinJoinType();
		}
	}

	private void applyFullJoinJoinType(SqlAstJoinType[] joinTypes) {
		for ( int i = 0; i < unionPlan.fullJoins.size(); i++ ) {
			unionPlan.fullJoins.get( i ).join().setJoinType( joinTypes[i] );
		}
	}

	private void restoreFullJoinJoinType() {
		for ( var info : unionPlan.fullJoins ) {
			info.join().setJoinType( FULL );
		}
	}

	private static void collectFullJoins(TableGroup group, List<FullJoinEmulationInfo> fullJoins) {
		collectFullJoins( group, group.getTableGroupJoins(), fullJoins );
		collectFullJoins( group, group.getNestedTableGroupJoins(), fullJoins );
	}

	private static void collectFullJoins(
			TableGroup leftTableGroup,
			List<TableGroupJoin> joins,
			List<FullJoinEmulationInfo> fullJoins
	) {
		for ( var join : joins ) {
			if ( join.getJoinType() == FULL && !join.getJoinedGroup().isVirtual() ) {
				fullJoins.add( new FullJoinEmulationInfo( leftTableGroup, join ) );
			}
			final var joinedGroup = join.getJoinedGroup();
			if ( joinedGroup != null ) {
				collectFullJoins( joinedGroup, fullJoins );
			}
		}
	}

	private static Expression keyExpression(TableGroup group) {
		final var part = getValuedModelPart( group.getModelPart() );
		final var columns = keyColumns( group, part );
		return columns.size() == 1 ? columns.get( 0 ) : new SqlTuple( columns, part );
	}

	private static ValuedModelPart getValuedModelPart(ModelPartContainer modelPart) {
		if ( modelPart instanceof EntityMappingType mappingType ) {
			return mappingType.getIdentifierMapping();
		}
		else if ( modelPart instanceof EntityValuedModelPart entityValuedModelPart ) {
			return entityValuedModelPart.getEntityMappingType().getIdentifierMapping();
		}
		else if ( modelPart instanceof PluralAttributeMapping pluralAttributeMapping ) {
			if ( pluralAttributeMapping.getCollectionDescriptor().isOneToMany()
					&& pluralAttributeMapping.getElementDescriptor() instanceof EntityValuedModelPart element ) {
				// An unassociated element has a null owner key.
				return element.getEntityMappingType().getIdentifierMapping();
			}
			return pluralAttributeMapping.getKeyDescriptor();
		}
		else if ( modelPart instanceof ValuedModelPart directValuedModelPart ) {
			return directValuedModelPart;
		}
		else {
			throw new UnsupportedOperationException(
					"Full join emulation requires a table group with selectable columns but got: "
					+ modelPart.getPartName()
			);
		}
	}

	private static List<ColumnReference> keyColumns(TableGroup group) {
		return keyColumns( group, getValuedModelPart( group.getModelPart() ) );
	}

	private static List<ColumnReference> keyColumns(TableGroup tableGroup, ValuedModelPart valuedModelPart) {
		final var columnReferences = new ArrayList<ColumnReference>( valuedModelPart.getJdbcTypeCount() );
		valuedModelPart.forEachSelectable( (selectionIndex, selectableMapping) -> {
			final var tableReference = tableGroup.resolveTableReference(
					tableGroup.getNavigablePath(),
					valuedModelPart,
					selectableMapping.getContainingTableExpression()
			);
			columnReferences.add( new ColumnReference( tableReference, selectableMapping ) );
		} );

		return columnReferences;
	}

	private void renderFullJoinEmulationSortSpecification(SortSpecification sortSpecification) {
		final var tuple = getSqlTuple( sortSpecification.getSortExpression() );
		final int[] sortSelectionIndexes = sortSpecification.getSortSelectionIndexes();
		final int[] nullPrecedenceSelectionIndexes =
				fullJoinEmulationNullPrecedenceSelectionIndexes == null
						? null
						: fullJoinEmulationNullPrecedenceSelectionIndexes.get( sortSpecification );
		final int count = tuple == null ? 1 : tuple.getExpressions().size();
		String separator = NO_SEPARATOR;
		for ( int i = 0; i < count; i++ ) {
			translator.appendSql( separator );
			renderFullJoinEmulationSortExpression(
					sortSpecification,
					sortSelectionIndexes[i],
					nullPrecedenceSelectionIndexes == null ? -1 : nullPrecedenceSelectionIndexes[i]
			);
			separator = COMMA_SEPARATOR;
		}
	}

	private void renderFullJoinEmulationSortExpression(
			SortSpecification sortSpecification,
			int sortSelectionIndex,
			int nullPrecedenceSelectionIndex) {
		if ( sortSpecification.isIgnoreCase() ) {
			throw new UnsupportedOperationException( "Full join emulation does not support ignore case ordering for union queries" );
		}
		if ( sortSelectionIndex < 0 ) {
			throw new UnsupportedOperationException( "Full join emulation requires order by expressions to be in the select list for union queries" );
		}

		final var sortOrder = sortSpecification.getSortOrder();
		final var nullPrecedence = resolveRenderedNullPrecedence( sortSpecification );
		final boolean renderNullPrecedence = nullPrecedence != null;
		final boolean supportsNullPrecedence = renderNullPrecedence
				&& translator.getDialect().getNullOrderingSupport().supports( NULLS_FIRST_LAST );
		if ( renderNullPrecedence && !supportsNullPrecedence ) {
			if ( nullPrecedenceSelectionIndex < 0 ) {
				throw new IllegalStateException( "Full join emulation null precedence index is missing for union query ordering" );
			}
			translator.appendSql( nullPrecedenceSelectionIndex + 1 );
			translator.appendSql( COMMA_SEPARATOR );
		}

		translator.appendSql( sortSelectionIndex + 1 );

		if ( sortOrder == SortDirection.DESCENDING ) {
			translator.appendSql( " desc" );
		}
		else if ( sortOrder == SortDirection.ASCENDING && renderNullPrecedence && supportsNullPrecedence ) {
			translator.appendSql( " asc" );
		}

		if ( renderNullPrecedence && supportsNullPrecedence ) {
			translator.appendSql( " nulls " );
			translator.appendSql( nullPrecedence == Nulls.LAST ? "last" : "first" );
		}
	}

	private void renderFullJoinEmulationAdditionalSelectItems(SelectClause selectClause, boolean forceSelectAliases) {
		final boolean renderSelectAliases = forceSelectAliases
				|| !translator.getDialect().getSetOperationSupport().supports( DUPLICATE_SELECT_ITEMS );
		final int aliasOffset = countRenderedSelectItems( selectClause );
		String separator = aliasOffset > 0 ? COMMA_SEPARATOR : NO_SEPARATOR;
		int aliasIndex = 0;
		for ( var extraExpression : fullJoinEmulationExtraSelections ) {
			translator.appendSql( separator );
			translator.renderSelectExpression( extraExpression );
			if ( renderSelectAliases ) {
				translator.appendSql( ' ' );
				translator.appendSql( 'c' );
				translator.appendSql( aliasOffset + aliasIndex );
			}
			aliasIndex++;
			separator = COMMA_SEPARATOR;
		}
	}

	public static int countRenderedSelectItems(SelectClause selectClause) {
		int count = 0;
		for ( var sqlSelection : selectClause.getSqlSelections() ) {
			if ( !sqlSelection.isVirtual() ) {
				final var tuple = getSqlTuple( sqlSelection.getExpression() );
				if ( tuple != null ) {
					count += tuple.getExpressions().size();
				}
				else {
					count++;
				}
			}
		}
		return count;
	}

	private List<Expression> collectFullJoinEmulationExtraSelections(QuerySpec querySpec, int selectItemCount) {
		final var sortSpecifications = querySpec.getSortSpecifications();
		if ( sortSpecifications == null || sortSpecifications.isEmpty() ) {
			return emptyList();
		}
		else {
			final List<Expression> extraSelections = new ArrayList<>();
			IdentityHashMap<SortSpecification, int[]> nullPrecedenceSelectionIndexes = null;
			for ( var sortSpecification : sortSpecifications ) {
				resolveSortSelectionIndexes( sortSpecification, selectItemCount, extraSelections );
				final var nullPrecedence = resolveRenderedNullPrecedence( sortSpecification );
				if ( nullPrecedence != null
						&& !translator.getDialect().getNullOrderingSupport().supports( NULLS_FIRST_LAST ) ) {
					if ( nullPrecedenceSelectionIndexes == null ) {
						nullPrecedenceSelectionIndexes = new IdentityHashMap<>();
					}
					resolveSortNullPrecedenceSelectionIndexes(
							sortSpecification,
							nullPrecedence,
							selectItemCount,
							extraSelections,
							nullPrecedenceSelectionIndexes
					);
				}
			}
			fullJoinEmulationNullPrecedenceSelectionIndexes = nullPrecedenceSelectionIndexes;
			return extraSelections;
		}
	}

	private void resolveSortSelectionIndexes(
			SortSpecification sortSpecification,
			int selectItemCount,
			List<Expression> extraSelections) {
		final int[] sortSelectionIndexes = sortSpecification.getSortSelectionIndexes();
		final var expressions = getSortExpressions( sortSpecification );
		for ( int i = 0; i < expressions.size(); i++ ) {
			if ( sortSelectionIndexes[i] < 0 ) {
				extraSelections.add( expressions.get( i ) );
				sortSelectionIndexes[i] = selectItemCount + extraSelections.size() - 1;
			}
		}
	}

	private void resolveSortNullPrecedenceSelectionIndexes(
			SortSpecification sortSpecification,
			Nulls nullPrecedence,
			int selectItemCount,
			List<Expression> extraSelections,
			IdentityHashMap<SortSpecification, int[]> nullPrecedenceSelectionIndexes) {
		final var expressions = getSortExpressions( sortSpecification );
		final int[] indexes = new int[expressions.size()];
		for ( int i = 0; i < expressions.size(); i++ ) {
			extraSelections.add( createSortNullPrecedenceEmulationExpression( expressions.get( i ), nullPrecedence ) );
			indexes[i] = selectItemCount + extraSelections.size() - 1;
		}
		nullPrecedenceSelectionIndexes.put( sortSpecification, indexes );
	}

	private List<? extends Expression> getSortExpressions(SortSpecification sortSpecification) {
		final var sortExpression = sortSpecification.getSortExpression();
		final int[] sortSelectionIndexes = sortSpecification.getSortSelectionIndexes();
		if ( sortSelectionIndexes == null ) {
			throw new IllegalStateException( "SortSpecification is missing selection indexes" );
		}
		final var tuple = getSqlTuple( sortExpression );
		final var expressions = tuple == null ? List.of( sortExpression ) : tuple.getExpressions();
		if ( sortSelectionIndexes.length != expressions.size() ) {
			throw new IllegalStateException( "SortSpecification selection indexes size mismatch" );
		}
		return expressions;
	}

	private Nulls resolveRenderedNullPrecedence(SortSpecification sortSpecification) {
		final var sortOrder = sortSpecification.getSortOrder();
		Nulls nullPrecedence = sortSpecification.getNullPrecedence();
		if ( nullPrecedence == null || nullPrecedence == Nulls.NONE ) {
			nullPrecedence =
					translator.getSessionFactory().getSessionFactoryOptions()
							.getDefaultNullPrecedence();
		}
		if ( isDefaultOrdering( nullPrecedence, sortOrder,
				translator.getDialect().getNullOrderingSupport().getDefaultOrdering() ) ) {
			return null;
		}
		return nullPrecedence;
	}

	private Expression createSortNullPrecedenceEmulationExpression(Expression sortExpression, Nulls nullPrecedence) {
		final var integerType = translator.getIntegerType();
		return new CaseSearchedExpression(
				integerType,
				List.of( new CaseSearchedExpression.WhenFragment(
						new NullnessPredicate( sortExpression ),
						new QueryLiteral<>( nullPrecedence == Nulls.FIRST ? 0 : 1, integerType )
				) ),
				new QueryLiteral<>( nullPrecedence == Nulls.FIRST ? 1 : 0, integerType )
		);
	}

	private record FullJoinEmulationInfo(TableGroup leftTableGroup, TableGroupJoin join) {}
}
