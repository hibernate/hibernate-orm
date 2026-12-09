package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nonnull;

import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.query.SortDirection;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.sql.internal.EntityValuedPathInterpretation;
import org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.query.sqm.sql.spi.SqmTranslation;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.AggregateFunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSimpleExpression;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.ExtractUnit;
import org.hibernate.sql.ast.spi.query.expression.FunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.ast.spi.query.expression.UnaryOperation;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.predicate.BetweenPredicate;
import org.hibernate.sql.ast.spi.query.predicate.BooleanExpressionPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.LikePredicate;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.entity.EntityResult;
import org.hibernate.sql.results.graph.instantiation.internal.ArgumentDomainResult;
import org.hibernate.sql.results.graph.instantiation.internal.DynamicInstantiationResultImpl;
import org.hibernate.sql.results.internal.ResultRowIdentifierSelection;

import static org.hibernate.sql.Template.TEMPLATE;

/**
 * Prepares incremental collection fetching, returning false when list execution is needed.
 */
final class CollectionFetchScrollValidator {
	private static final Set<String> DETERMINISTIC_FUNCTIONS = Set.of(
			"abs",
			"lower",
			"upper",
			"length",
			"character_length",
			"concat",
			"substring",
			"coalesce",
			"nullif",
			"mod",
			"floor",
			"ceiling",
			"round",
			"sqrt",
			"trim",
			"cast",
			"left",
			"right",
			"extract",
			"year",
			"month",
			"day",
			"hour",
			"minute",
			"second",
			"replace",
			"locate",
			"position",
			"str",
			"power",
			"not"
	);

	private CollectionFetchScrollValidator() {
	}

	static boolean prepare(
			SqmTranslation<SelectStatement> translation,
			SqmSelectStatement<?> sqm,
			DomainQueryExecutionContext executionContext
	) {
		final var statement = translation.getSqlAst();
		final var results = statement.getDomainResultDescriptors();
		if ( results.stream().noneMatch( CollectionFetchScrollValidator::hasCollectionFetches ) ) {
			return true;
		}
		final var options = executionContext.getQueryOptions();
		if ( sqm.getQueryPart() instanceof SqmQueryGroup<?> || statement.getQueryPart() instanceof QueryGroup ) {
			return false;
		}
		final var spec = (QuerySpec) statement.getQueryPart();
		// This transformation groups collection rows by the original result row,
		// preserving tuple values and duplicate results independently of entity keys.
		final var rowIdentifiers = new ArrayList<Expression>();
		for ( var selection : spec.getSelectClause().getSqlSelections() ) {
			if ( selection instanceof ResultRowIdentifierSelection ) {
				rowIdentifiers.add( selection.getExpression() );
			}
		}
		if ( !rowIdentifiers.isEmpty() ) {
			// The rows of a result are grouped by its identifier, as long as they're
			// read together, before rows of the query are ordered by fetched elements
			return isOrderedByRowIdentifiers( spec, rowIdentifiers );
		}
		if ( results.size() != 1 || !(results.get( 0 ) instanceof EntityResult<?> entity) ) {
			return false;
		}
		final var resultType = executionContext.getResultType();
		if ( options.getTupleTransformer() != null
				|| resultType != null && !resultType.isAssignableFrom( entity.getResultJavaType().getJavaTypeClass() ) ) {
			return false;
		}
		final var group = translation.getFromClauseAccess().findTableGroup( entity.getNavigablePath() );
		if ( group == null ) {
			return false;
		}
		final var restrictedJoins = new HashSet<NavigablePath>();
		sqm.getQuerySpec().getFromClause().getRoots().forEach( root -> collectRestrictedJoins( root, restrictedJoins ) );
		return new Ordering( spec, group, entity.getReferencedMappingContainer(), restrictedJoins ).prepare();
	}

	/**
	 * Whether the given query is ordered by the identifiers of its rows before it
	 * is ordered by any element of a fetched collection.
	 */
	private static boolean isOrderedByRowIdentifiers(
			@Nonnull QuerySpec spec,
			@Nonnull List<Expression> rowIdentifiers) {
		final Set<String> fetchedAliases = new HashSet<>();
		for ( var root : spec.getFromClause().getRoots() ) {
			ResultRowIdentifierQueryTransformer.collectFetchedCollectionAliases( root, fetchedAliases );
		}
		final var unordered = new ArrayList<>( rowIdentifiers );
		final var sortSpecifications = spec.getSortSpecifications();
		if ( sortSpecifications != null ) {
			for ( var sortSpecification : sortSpecifications ) {
				if ( unordered.isEmpty() ) {
					return true;
				}
				final var expression = sortSpecification.getSortExpression();
				if ( !unordered.removeIf( identifier -> identifier.equals( expression )
						|| ResultRowIdentifierQueryTransformer.isSameColumn( expression, identifier ) )
						&& ResultRowIdentifierQueryTransformer.referencesAnyAlias( expression, fetchedAliases ) ) {
					return false;
				}
			}
		}
		return unordered.isEmpty();
	}

	private static void collectRestrictedJoins(SqmFrom<?, ?> from, Set<NavigablePath> restrictedJoins) {
		for ( var join : from.getSqmJoins() ) {
			if ( join.getJoinPredicate() != null ) {
				restrictedJoins.add( join.getNavigablePath() );
			}
			collectRestrictedJoins( join, restrictedJoins );
		}
		from.getSqmTreats().forEach( treat -> collectRestrictedJoins( treat, restrictedJoins ) );
	}

	private static final class Ordering {
		private final QuerySpec spec;
		private final Map<ColumnKey, ColumnReference> identifier = new LinkedHashMap<>();
		private final Set<ColumnKey> stable = new HashSet<>();
		private final Map<ColumnKey, ColumnReference> projectedColumns = new HashMap<>();
		private final Set<NavigablePath> restrictedJoins;
		private final int identifierColumnCount;

		Ordering(
				QuerySpec spec,
				TableGroup group,
				EntityMappingType mapping,
				Set<NavigablePath> restrictedJoins
		) {
			this.spec = spec;
			this.restrictedJoins = restrictedJoins;
			spec.getFromClause().getRoots().forEach( this::collectProjectedColumns );
			identifierColumnCount = mapping.getIdentifierMapping().getJdbcTypeCount();
			projectColumns( group, mapping.getIdentifierMapping() ).forEach( column -> identifier.put( key( column ), column ) );
			addEntity( group, mapping );
		}

		private void collectProjectedColumns(TableGroup group) {
			if ( group instanceof QueryPartTableGroup derived ) {
				final var reference = derived.getPrimaryTableReference();
				final var queryPart = reference.getQueryPart();
				if ( queryPart instanceof QuerySpec inner ) {
					final var selections = inner.getSelectClause().getSqlSelections();
					final var names = reference.getColumnNames();
					for ( int i = 0; i < selections.size(); i++ ) {
						final var column = plainColumn( selections.get( i ).getExpression() );
						if ( column != null ) {
							projectedColumns.put( key( column ), new ColumnReference(
									reference.getIdentificationVariable(),
									names.get( i ),
									false,
									null,
									column.getJdbcMapping()
							) );
						}
					}
				}
			}
			group.getTableGroupJoins().forEach( join -> collectProjectedColumns( join.getJoinedGroup() ) );
			group.getNestedTableGroupJoins().forEach( join -> collectProjectedColumns( join.getJoinedGroup() ) );
		}

		private List<ColumnReference> projectColumns(TableGroup group, ModelPart part) {
			return columns( group, part ).stream()
					.filter( column -> plainColumn( column ) != null )
					.map( column -> projectedColumns.getOrDefault( key( column ), column ) )
					.toList();
		}

		private void addEntity(TableGroup group, EntityMappingType mapping) {
			projectColumns( group, mapping.getIdentifierMapping() ).forEach( column -> stable.add( key( column ) ) );
			mapping.forEachAttributeMapping( attribute -> {
				if ( attribute instanceof ValuedModelPart ) {
					projectColumns( group, attribute ).forEach( column -> stable.add( key( column ) ) );
				}
			} );
			addJoins( group );
		}

		private void addJoins(TableGroup group) {
			group.getTableGroupJoins().forEach( this::addJoin );
			group.getNestedTableGroupJoins().forEach( this::addJoin );
		}

		private void addJoin(TableGroupJoin join) {
			final var joined = join.getJoinedGroup();
			if ( joined.isInitialized()
					&& (join.getJoinType() == SqlAstJoinType.INNER || join.getJoinType() == SqlAstJoinType.LEFT)
					&& !restrictedJoins.contains( joined.getNavigablePath() ) ) {
				if ( joined.getModelPart() instanceof ToOneAttributeMapping toOne ) {
					addEntity( joined, toOne.getEntityMappingType() );
				}
				else if ( joined.getModelPart() instanceof EmbeddableValuedModelPart ) {
					addJoins( joined );
				}
			}
		}

		boolean prepare() {
			if ( identifier.size() != identifierColumnCount || identifier.isEmpty() ) {
				return false;
			}
			final var sorts = spec.hasSortSpecifications()
					? spec.getSortSpecifications() : new ArrayList<SortSpecification>();
			final var ordered = new HashSet<ColumnKey>();
			int explicitCount = 0;
			for ( var sort : sorts ) {
				if ( sort.isCollectionOrder() ) {
					break;
				}
				explicitCount++;
				if ( !ordered.containsAll( identifier.keySet() ) ) {
					for ( var expression : flatten( sort.getSortExpression() ) ) {
						if ( !supportedExpression( expression ) ) {
							return false;
						}
						final var column = plainColumn( expression );
						if ( column != null && !sort.isIgnoreCase() ) {
							ordered.add( key( column ) );
						}
					}
				}
			}
			final var missing = new ArrayList<SortSpecification>();
			identifier.forEach( (key, column) -> {
				if ( !ordered.contains( key ) ) {
					missing.add( new SortSpecification( column, SortDirection.ASCENDING ) );
				}
			} );
			if ( spec.hasSortSpecifications() ) {
				spec.getSortSpecifications().addAll( explicitCount, missing );
			}
			else {
				missing.forEach( spec::addSortSpecification );
			}
			return true;
		}

		private boolean supportedExpressions(Expression... expressions) {
			for ( var expression : expressions ) {
				if ( !supportedExpression( expression ) ) {
					return false;
				}
			}
			return true;
		}

		private boolean supportedExpression(Expression expression) {
			if ( expression == null ) {
				return true;
			}
			expression = unwrap( expression );
			final var column = plainColumn( expression );
			if ( column != null ) {
				return stable.contains( key( column ) );
			}
			if ( expression instanceof Predicate predicate ) {
				return supportedPredicate( predicate );
			}
			if ( expression instanceof ColumnReference ) {
				return false;
			}
			if ( expression instanceof Literal || expression instanceof JdbcParameter
					|| expression instanceof CastTarget || expression instanceof ExtractUnit ) {
				return true;
			}
			if ( SqlTupleContainer.getSqlTuple( expression ) != null ) {
				return supportedExpressions(
						SqlTupleContainer.getSqlTuple( expression ).getExpressions().toArray( Expression[]::new )
				);
			}
			if ( expression instanceof BinaryArithmeticExpression arithmetic ) {
				return supportedExpressions( arithmetic.getLeftHandOperand(), arithmetic.getRightHandOperand() );
			}
			if ( expression instanceof UnaryOperation unary ) {
				return supportedExpression( unary.getOperand() );
			}
			if ( expression instanceof CaseSearchedExpression searched ) {
				for ( var fragment : searched.getWhenFragments() ) {
					if ( !supportedPredicate( fragment.getPredicate() ) ) {
						return false;
					}
					if ( !supportedExpression( fragment.getResult() ) ) {
						return false;
					}
				}
				return supportedExpression( searched.getOtherwise() );
			}
			if ( expression instanceof CaseSimpleExpression simple ) {
				if ( !supportedExpression( simple.getFixture() ) ) {
					return false;
				}
				for ( var fragment : simple.getWhenFragments() ) {
					if ( !supportedExpressions( fragment.getCheckValue(), fragment.getResult() ) ) {
						return false;
					}
				}
				return supportedExpression( simple.getOtherwise() );
			}
			if ( expression instanceof FunctionExpression function
					&& !(function instanceof AggregateFunctionExpression) ) {
				if ( !DETERMINISTIC_FUNCTIONS.contains( function.getFunctionName() ) ) {
					return false;
				}
				for ( var argument : function.getArguments() ) {
					if ( !(argument instanceof Expression value) || !supportedExpression( value ) ) {
						return false;
					}
				}
				return true;
			}
			return false;
		}

		private boolean supportedPredicate(Predicate predicate) {
			if ( predicate == null || predicate.isEmpty() ) {
				return true;
			}
			if ( predicate instanceof GroupedPredicate grouped ) {
				return supportedPredicate( grouped.getSubPredicate() );
			}
			if ( predicate instanceof NegatedPredicate negated ) {
				return supportedPredicate( negated.getPredicate() );
			}
			if ( predicate instanceof Junction junction ) {
				for ( var part : junction.getPredicates() ) {
					if ( !supportedPredicate( part ) ) {
						return false;
					}
				}
				return true;
			}
			if ( predicate instanceof ComparisonPredicate comparison ) {
				return supportedExpressions( comparison.getLeftHandExpression(), comparison.getRightHandExpression() );
			}
			if ( predicate instanceof NullnessPredicate nullness ) {
				return supportedExpression( nullness.getExpression() );
			}
			if ( predicate instanceof BooleanExpressionPredicate bool ) {
				return supportedExpression( bool.getExpression() );
			}
			if ( predicate instanceof BetweenPredicate between ) {
				return supportedExpressions( between.getExpression(), between.getLowerBound(), between.getUpperBound() );
			}
			if ( predicate instanceof LikePredicate like ) {
				return supportedExpressions( like.getMatchExpression(), like.getPattern(), like.getEscapeCharacter() );
			}
			if ( predicate instanceof InListPredicate inList ) {
				return supportedExpression( inList.getTestExpression() )
						&& supportedExpressions( inList.getListExpressions().toArray( Expression[]::new ) );
			}
			return false;
		}

	}

	private static List<ColumnReference> columns(TableGroup group, ModelPart part) {
		final var columns = new ArrayList<ColumnReference>();
		part.forEachSelectable( (i, selectable) -> {
			final var table = group.getTableReference( selectable.getContainingTableExpression() );
			if ( table != null && !selectable.isFormula() ) {
				columns.add( new ColumnReference( table, selectable ) );
			}
		} );
		return columns;
	}

	private static Expression unwrap(Expression expression) {
		if ( expression instanceof EntityValuedPathInterpretation<?> entity ) {
			return unwrap( entity.getSqlExpression() );
		}
		if ( expression instanceof SqlSelectionExpression selection ) {
			return unwrap( selection.getSelection().getExpression() );
		}
		if ( expression instanceof SqmParameterInterpretation parameter ) {
			return unwrap( parameter.getResolvedExpression() );
		}
		return expression;
	}

	private static List<Expression> flatten(Expression expression) {
		expression = unwrap( expression );
		final var tuple = SqlTupleContainer.getSqlTuple( expression );
		if ( tuple == null ) {
			return List.of( expression );
		}
		final var expressions = new ArrayList<Expression>();
		tuple.getExpressions().forEach( element -> expressions.addAll( flatten( element ) ) );
		return expressions;
	}

	private static ColumnReference plainColumn(Expression expression) {
		final var column = unwrap( expression ).getColumnReference();
		return column != null && !column.isColumnExpressionFormula()
				&& (column.getReadExpression() == null || column.getReadExpression().equals( TEMPLATE + '.' + column.getColumnExpression() ))
				? column : null;
	}

	private static ColumnKey key(ColumnReference column) {
		return new ColumnKey( column.getQualifier(), column.getColumnExpression() );
	}

	private static boolean hasCollectionFetches(DomainResult<?> result) {
		if ( result instanceof ArgumentDomainResult<?> argument ) {
			return hasCollectionFetches( argument.getDomainResult() );
		}
		if ( result instanceof DynamicInstantiationResultImpl<?> instantiation ) {
			return instantiation.getArgumentResults().stream().anyMatch( CollectionFetchScrollValidator::hasCollectionFetches );
		}
		final var parent = result.asFetchParent();
		return parent != null && parent.containsCollectionFetches();
	}

	private record ColumnKey(String qualifier, String column) {
	}
}
