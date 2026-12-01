package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.SortDirection;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.sql.internal.EntityValuedPathInterpretation;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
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
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.expression.UnaryOperation;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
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
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.basic.BasicResult;
import org.hibernate.sql.results.graph.entity.EntityResult;
import org.hibernate.sql.results.graph.instantiation.internal.ArgumentDomainResult;
import org.hibernate.sql.results.graph.instantiation.internal.DynamicInstantiationResultImpl;
import org.hibernate.sql.results.internal.ResultRowIdentifierSelection;

import static org.hibernate.sql.Template.TEMPLATE;

/**
 * Prepare collection-fetch scrolling without buffering results. A logical row
 * must contain complete collections and selections that are constant for its key.
 */
final class CollectionFetchScrollValidator {
	private static final Set<String> DETERMINISTIC_FUNCTIONS = Set.of(
			"abs", "lower", "upper", "length", "character_length", "concat", "substring",
			"coalesce", "nullif", "mod", "floor", "ceiling", "round", "sqrt", "trim",
			"cast", "left", "right", "extract", "year", "month", "day", "hour", "minute", "second",
			"replace", "locate", "position", "str", "power" );

	private CollectionFetchScrollValidator() {
	}

	static void prepare(SelectStatement statement, SqmSelectStatement<?> sqm) {
		final var results = statement.getDomainResultDescriptors();
		if ( results.stream().noneMatch( CollectionFetchScrollValidator::hasCollectionFetches ) ) {
			return;
		}
		final var part = statement.getQueryPart();
		if ( part instanceof QuerySpec spec && spec.getSelectClause().getSqlSelections().stream()
				.anyMatch( selection -> selection instanceof ResultRowIdentifierSelection ) ) {
			// The fetch-profile transformation groups by the original logical query row,
			// including tuple selections which may vary independently of the first entity.
			return;
		}
		final var firstInitializedResult = results.stream()
				.filter( CollectionFetchScrollValidator::hasResultInitializer ).findFirst().orElse( null );
		if ( !(firstInitializedResult instanceof EntityResult<?> entity) ) {
			throw failure( "the result has no entity key for grouping collection rows", sqm );
		}
		if ( part instanceof QuerySpec spec ) {
			final var proof = new Proof( spec, entity, sqm );
			proof.validateResults( results, sqm.getQueryPart().getFirstQuerySpec(), 0 );
			proof.order( part );
		}
		else {
			prepareGroup( (QueryGroup) part, results, entity, sqm );
		}
	}

	private static void prepareGroup(QueryGroup group, List<DomainResult<?>> results, EntityResult<?> entity, SqmSelectStatement<?> sqm) {
		final var first = group.getFirstQuerySpec();
		final var proof = new Proof( first, entity, sqm );
		// A restriction in one branch does not restrict the whole set operation.
		proof.fixed.clear();
		proof.stable.retainAll( proof.columnRoles.keySet() );
		proof.equivalents.clear();
		final var dependencies = proof.dependencySignatures();
		final var signatures = proof.resultSignatures( results );
		final List<QuerySpec> branches = new ArrayList<>();
		group.visitQuerySpecs( branches::add );
		final List<SqmQuerySpec<?>> sqmBranches = new ArrayList<>();
		collectQuerySpecs( sqm.getQueryPart(), sqmBranches );
		for ( int i = 0; i < branches.size(); i++ ) {
			final var branchProof = new Proof( branches.get( i ), entity, sqm );
			// If a transformation changes the number of branches, omit the expression
			// text rather than attributing the failure to an unrelated HQL selection.
			final var sqmBranch = sqmBranches.size() == branches.size() ? sqmBranches.get( i ) : null;
			branchProof.validateResults( results, sqmBranch, i + 1 );
			if ( !signatures.equals( branchProof.resultSignatures( results ) )
					|| !dependencies.equals( branchProof.dependencySignatures() ) ) {
				throw failure( "set-operation projections differ between branches for the same owner", sqm );
			}
		}
		proof.order( group );
	}

	private static void collectQuerySpecs(SqmQueryPart<?> part, List<SqmQuerySpec<?>> specs) {
		if ( part instanceof SqmQuerySpec<?> spec ) {
			specs.add( spec );
		}
		else {
			for ( var branch : ((SqmQueryGroup<?>) part).queryParts() ) {
				collectQuerySpecs( branch, specs );
			}
		}
	}

	private static IllegalQueryOperationException failure(String reason, SqmSelectStatement<?> sqm) {
		return new IllegalQueryOperationException(
				"Cannot stream or scroll this collection-fetch query because " + reason
						+ ". Order by the complete owner identifier before collection values and select only values "
						+ "that are constant for each owner, or use getResultList()", sqm.toHqlString(), null );
	}

	private static final class Proof {
		private final QuerySpec spec;
		private final SqmSelectStatement<?> sqm;
		private final Map<ColumnKey, ColumnReference> identifier = new LinkedHashMap<>();
		private final Set<ColumnKey> stable = new HashSet<>();
		private final Map<ColumnKey, ColumnKey> equivalents = new HashMap<>();
		private final Set<TableGroup> stableGroups = new HashSet<>();
		private final Map<TableGroup, String> groupRoles = new HashMap<>();
		private final Map<ColumnKey, String> columnRoles = new HashMap<>();
		private final Map<String, TableGroupJoin> dependencies = new LinkedHashMap<>();
		private final EntityResult<?> primaryResult;
		private final List<Set<ColumnKey>> uniqueKeys = new ArrayList<>();
		private final Map<ColumnKey, Object> fixed;

		Proof(QuerySpec spec, EntityResult<?> entity, SqmSelectStatement<?> sqm) {
			this.spec = spec;
			this.sqm = sqm;
			this.primaryResult = entity;
			var group = spec.getFromClause().findTableGroup( entity.getNavigablePath() );
			if ( group == null && spec.getFromClause().getRoots().size() == 1 ) {
				// Set-operation branches may use a different HQL alias for the same entity.
				final var root = spec.getFromClause().getRoots().get( 0 );
				if ( root.getModelPart() == entity.getReferencedMappingContainer() ) {
					group = root;
				}
			}
			if ( group == null ) {
				throw failure( "the collection owner cannot be identified", sqm );
			}
			final var mapping = entity.getReferencedMappingContainer();
			columns( group, mapping.getIdentifierMapping() ).forEach( column -> identifier.put( key( column ), column ) );
			if ( identifier.size() != mapping.getIdentifierMapping().getJdbcTypeCount() ) {
				throw failure( "the complete owner identifier cannot be resolved", sqm );
			}
			uniqueKeys.add( identifier.keySet() );
			final var naturalId = mapping.getNaturalIdMapping();
			if ( naturalId != null ) {
				final var naturalColumns = columns( group, naturalId );
				final boolean[] nullable = { false };
				naturalId.forEachSelectable( (i, selectable) -> nullable[0] |= selectable.isNullable() );
				if ( !nullable[0] && naturalColumns.size() == naturalId.getJdbcTypeCount() ) {
					final Set<ColumnKey> naturalKey = new HashSet<>();
					naturalColumns.forEach( column -> naturalKey.add( key( column ) ) );
					uniqueKeys.add( naturalKey );
				}
			}
			fixed = fixedColumns( spec.getWhereClauseRestrictions() );
			stable.addAll( fixed.keySet() );
			addEntity( group, mapping, "owner" );
		}

		private void addEntity(TableGroup group, EntityMappingType mapping, String role) {
			stableGroups.add( group );
			groupRoles.put( group, role );
			columns( group, mapping.getIdentifierMapping() ).forEach( column -> {
				stable.add( key( column ) );
				columnRoles.put( key( column ), role + ".{id}." + column.getColumnExpression() );
			} );
			mapping.forEachAttributeMapping( attribute -> {
				if ( attribute instanceof ValuedModelPart ) {
					columns( group, attribute ).forEach( column -> {
						stable.add( key( column ) );
						columnRoles.putIfAbsent( key( column ), role + "." + attribute.getAttributeName() + "." + column.getColumnExpression() );
					} );
				}
			} );
			int joinIndex = 0;
			for ( var join : group.getTableGroupJoins() ) {
				final int index = joinIndex++;
				final var joined = join.getJoinedGroup();
				if ( !joined.isInitialized() ) {
					continue;
				}
				if ( joined.getModelPart() instanceof ToOneAttributeMapping toOne ) {
					// A custom ON condition depending on another collection can make a
					// nullable to-one result vary between rows for the same owner.
					final Set<ColumnKey> allowed = new HashSet<>( stable );
					columns( joined, toOne.getEntityMappingType() ).forEach( column -> allowed.add( key( column ) ) );
					columns( joined, toOne.getEntityMappingType().getIdentifierMapping() ).forEach( column -> allowed.add( key( column ) ) );
					final boolean[] dependent = { true };
					if ( join.getPredicate() != null ) {
						join.getPredicate().accept( new AbstractSqlAstWalker() {
							@Override
							public void visitColumnReference(ColumnReference column) {
								dependent[0] &= allowed.contains( key( column ) );
							}

							@Override
							public void visitSelfRenderingExpression(org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression expression) {
								dependent[0] &= expression instanceof FunctionExpression function
										&& DETERMINISTIC_FUNCTIONS.contains( function.getFunctionName() );
								super.visitSelfRenderingExpression( expression );
							}

							@Override
							public void visitSqlFragmentPredicate(org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate predicate) {
								dependent[0] = false;
							}
						} );
					}
					if ( !dependent[0] ) {
						continue;
					}
					final var joinedRole = role + "." + toOne.getPartName() + "." + index;
					addEntity( joined, toOne.getEntityMappingType(), joinedRole );
					dependencies.put( joinedRole, join );
					if ( join.getJoinType() == SqlAstJoinType.INNER ) {
						collectEquivalences( join.getPredicate() );
					}
				}
				else if ( joined instanceof PluralTableGroup plural ) {
					// The foreign key back to this owner is constant within its rows.
					columns( joined, plural.getModelPart().getKeyDescriptor().getKeyPart() )
							.forEach( column -> stable.add( key( column ) ) );
					if ( join.getJoinType() == SqlAstJoinType.INNER ) {
						collectEquivalences( join.getPredicate() );
					}
				}
			}
		}

		private void collectEquivalences(Predicate predicate) {
			if ( predicate instanceof Junction junction && junction.getNature() == Junction.Nature.CONJUNCTION ) {
				junction.getPredicates().forEach( this::collectEquivalences );
			}
			else if ( predicate instanceof ComparisonPredicate comparison && comparison.getOperator() == ComparisonOperator.EQUAL ) {
				final var left = flatten( comparison.getLeftHandExpression() );
				final var right = flatten( comparison.getRightHandExpression() );
				if ( left.size() == right.size() ) {
					for ( int i = 0; i < left.size(); i++ ) {
						final var a = plainColumn( left.get( i ) );
						final var b = plainColumn( right.get( i ) );
						if ( a != null && b != null ) {
							final var ak = canonical( key( a ) );
							final var bk = canonical( key( b ) );
							if ( !ak.equals( bk ) ) {
								equivalents.put( bk, ak );
							}
						}
					}
				}
			}
		}

		private ColumnKey canonical(ColumnKey key) {
			while ( equivalents.containsKey( key ) ) {
				key = equivalents.get( key );
			}
			return key;
		}

		private boolean grouped(Set<ColumnKey> ordered) {
			final Set<ColumnKey> known = new HashSet<>();
			ordered.forEach( column -> known.add( canonical( column ) ) );
			fixed.keySet().forEach( column -> known.add( canonical( column ) ) );
			return uniqueKeys.stream().anyMatch( unique -> !unique.isEmpty()
					&& unique.stream().allMatch( column -> known.contains( canonical( column ) ) ) );
		}

		void validateResults(List<DomainResult<?>> results, SqmQuerySpec<?> sqmSpec, int branchNumber) {
			for ( int i = 0; i < results.size(); i++ ) {
				final var problem = resultProblem( results.get( i ) );
				if ( problem != null ) {
					final var selections = sqmSpec == null ? null : sqmSpec.getSelectClause().getSelections();
					final String item = selections != null && selections.size() == results.size()
							? " '" + selections.get( i ).getSelectableNode().toHqlString() + "'" : "";
					final String branch = branchNumber == 0 ? "" : "set-operation branch " + branchNumber + " ";
					throw failure( branch + "projection item " + (i + 1) + item + " " + problem, sqm );
				}
			}
		}

		private String resultProblem(DomainResult<?> result) {
			if ( result instanceof ArgumentDomainResult<?> argument ) {
				return resultProblem( argument.getDomainResult() );
			}
			if ( result instanceof DynamicInstantiationResultImpl<?> instantiation ) {
				for ( var argument : instantiation.getArgumentResults() ) {
					final var problem = resultProblem( argument );
					if ( problem != null ) {
						return problem;
					}
				}
				return null;
			}
			if ( result instanceof EntityResult<?> entity ) {
				final var group = spec.getFromClause().findTableGroup( entity.getNavigablePath() );
				return stableGroups.contains( group ) || group == null && result == primaryResult
						? null : "may vary within an owner and would be discarded";
			}
			final var positions = new BitSet();
			result.collectValueIndexesToCache( positions );
			for ( var selection : spec.getSelectClause().getSqlSelections() ) {
				if ( positions.get( selection.getValuesArrayPosition() ) ) {
					final var problem = expressionProblem( selection.getExpression(), Set.of() );
					if ( problem != null ) {
						return problem;
					}
					positions.clear( selection.getValuesArrayPosition() );
				}
			}
			return positions.isEmpty() ? null : "cannot be verified: its SQL selection cannot be resolved";
		}

		List<Object> resultSignatures(List<DomainResult<?>> results) {
			final List<Object> signatures = new ArrayList<>();
			for ( var result : results ) {
				if ( result == primaryResult ) {
					signatures.add( "owner" );
					continue;
				}
				if ( result instanceof EntityResult<?> entity ) {
					final var role = groupRoles.get( spec.getFromClause().findTableGroup( entity.getNavigablePath() ) );
					if ( role == null ) {
						throw failure( "a set-operation entity projection cannot be resolved", sqm );
					}
					signatures.add( "entity:" + role );
					continue;
				}
				final var positions = new BitSet();
				result.collectValueIndexesToCache( positions );
				for ( var selection : spec.getSelectClause().getSqlSelections() ) {
					if ( positions.get( selection.getValuesArrayPosition() ) ) {
						final var signature = expressionSignature( selection.getExpression() );
						if ( signature == null ) {
							throw failure( "a set-operation projection cannot be shown constant across branches", sqm );
						}
						signatures.add( signature );
						positions.clear( selection.getValuesArrayPosition() );
					}
				}
				if ( !positions.isEmpty() ) {
					throw failure( "a set-operation projection cannot be resolved", sqm );
				}
			}
			return signatures;
		}

		private Map<String, Object> dependencySignatures() {
			final Map<String, Object> signatures = new HashMap<>();
			dependencies.forEach( (role, join) -> signatures.put( role,
					List.of( join.getJoinType(), predicateSignature( join.getPredicate() ) ) ) );
			return signatures;
		}

		private Object predicateSignature(Predicate predicate) {
			if ( predicate == null || predicate.isEmpty() ) {
				return List.of();
			}
			if ( predicate instanceof GroupedPredicate grouped ) {
				return predicateSignature( grouped.getSubPredicate() );
			}
			if ( predicate instanceof Junction junction ) {
				final List<Object> signature = new ArrayList<>();
				signature.add( junction.getNature() );
				junction.getPredicates().forEach( part -> signature.add( predicateSignature( part ) ) );
				return signature;
			}
			if ( predicate instanceof ComparisonPredicate comparison ) {
				final var left = expressionSignature( comparison.getLeftHandExpression() );
				final var right = expressionSignature( comparison.getRightHandExpression() );
				if ( left != null && right != null ) {
					return List.of( comparison.getOperator(), left, right );
				}
			}
			throw failure( "a set-operation join cannot be shown equivalent across branches", sqm );
		}

		private Object expressionSignature(Expression expression) {
			expression = unwrap( expression );
			final var column = plainColumn( expression );
			if ( column != null ) {
				return columnRoles.get( key( column ) );
			}
			if ( expression instanceof Literal literal ) {
				return java.util.Arrays.asList( "literal", literal.getLiteralValue() );
			}
			if ( expression instanceof FunctionExpression function && DETERMINISTIC_FUNCTIONS.contains( function.getFunctionName() ) ) {
				final List<Object> signature = new ArrayList<>();
				signature.add( function.getFunctionName() );
				for ( var argument : function.getArguments() ) {
					final var value = argument instanceof Expression argumentExpression ? expressionSignature( argumentExpression ) : null;
					if ( value == null ) {
						return null;
					}
					signature.add( value );
				}
				return signature;
			}
			return null;
		}

		void order(QueryPart part) {
			final var sorts = part.hasSortSpecifications() ? new ArrayList<>( part.getSortSpecifications() ) : new ArrayList<SortSpecification>();
			int explicitCount = 0;
			while ( explicitCount < sorts.size() && !sorts.get( explicitCount ).isCollectionOrder() ) {
				explicitCount++;
			}
			final Set<ColumnKey> ordered = new HashSet<>();
			for ( int i = 0; i < explicitCount && !grouped( ordered ); i++ ) {
				final var sort = sorts.get( i );
				for ( var expression : flatten( sort.getSortExpression() ) ) {
					final var problem = expressionProblem( expression, Set.of() );
					if ( problem != null ) {
						final var requested = sqm.getQueryPart().getSortSpecifications();
						final String item = requested.size() == explicitCount
								? " '" + requested.get( i ).getSortExpression().toHqlString() + "'" : "";
						throw failure( "ORDER BY item " + (i + 1) + item + " " + problem, sqm );
					}
					final var column = plainColumn( expression );
					if ( column != null && !sort.isIgnoreCase() ) {
						ordered.add( key( column ) );
					}
					if ( grouped( ordered ) ) {
						break;
					}
				}
			}
			if ( !grouped( ordered ) ) {
				// Add tie-breakers after all requested ordering and before collection
				// mapping order. This changes only the order of otherwise tied owners.
				final var tieBreakers = new ArrayList<SortSpecification>();
				for ( var entry : identifier.entrySet() ) {
					if ( !ordered.contains( entry.getKey() ) && !fixed.containsKey( entry.getKey() ) ) {
						Expression expression = entry.getValue();
						if ( part instanceof QueryGroup ) {
							final var selection = spec.getSelectClause().getSqlSelections().stream()
									.filter( candidate -> entry.getValue().equals( plainColumn( candidate.getExpression() ) ) ).findFirst()
									.orElseThrow( () -> failure( "the set-operation owner identifier is not selected", sqm ) );
							expression = new SqlSelectionExpression( selection );
						}
						tieBreakers.add( new SortSpecification( expression, SortDirection.ASCENDING ) );
					}
				}
				if ( part.hasSortSpecifications() ) {
					part.getSortSpecifications().addAll( explicitCount, tieBreakers );
				}
				else {
					tieBreakers.forEach( part::addSortSpecification );
				}
			}
		}

		private String expressionsProblem(Set<String> localAliases, Expression... expressions) {
			for ( var expression : expressions ) {
				final var problem = expressionProblem( expression, localAliases );
				if ( problem != null ) {
					return problem;
				}
			}
			return null;
		}

		private String expressionProblem(Expression expression, Set<String> localAliases) {
			if ( expression == null ) {
				return null;
			}
			expression = unwrap( expression );
			final var column = plainColumn( expression );
			if ( column != null ) {
				return stable.contains( key( column ) ) || localAliases.contains( column.getQualifier() )
						? null : "may vary within an owner";
			}
			if ( expression instanceof ColumnReference ) {
				return "cannot be verified: formulas and custom SQL read expressions are not analyzed";
			}
			if ( expression instanceof Literal || expression instanceof JdbcParameter
					|| expression instanceof CastTarget || expression instanceof ExtractUnit ) {
				return null;
			}
			if ( SqlTupleContainer.getSqlTuple( expression ) != null ) {
				return expressionsProblem( localAliases,
						SqlTupleContainer.getSqlTuple( expression ).getExpressions().toArray( Expression[]::new ) );
			}
			if ( expression instanceof BinaryArithmeticExpression arithmetic ) {
				return expressionsProblem( localAliases, arithmetic.getLeftHandOperand(), arithmetic.getRightHandOperand() );
			}
			if ( expression instanceof UnaryOperation unary ) {
				return expressionProblem( unary.getOperand(), localAliases );
			}
			if ( expression instanceof CaseSearchedExpression searched ) {
				for ( var fragment : searched.getWhenFragments() ) {
					final var predicate = predicateProblem( fragment.getPredicate(), localAliases );
					if ( predicate != null ) {
						return predicate;
					}
					final var result = expressionProblem( fragment.getResult(), localAliases );
					if ( result != null ) {
						return result;
					}
				}
				return expressionProblem( searched.getOtherwise(), localAliases );
			}
			if ( expression instanceof CaseSimpleExpression simple ) {
				final var fixture = expressionProblem( simple.getFixture(), localAliases );
				if ( fixture != null ) {
					return fixture;
				}
				for ( var fragment : simple.getWhenFragments() ) {
					final var problem = expressionsProblem( localAliases, fragment.getCheckValue(), fragment.getResult() );
					if ( problem != null ) {
						return problem;
					}
				}
				return expressionProblem( simple.getOtherwise(), localAliases );
			}
			if ( expression instanceof FunctionExpression function ) {
				if ( !DETERMINISTIC_FUNCTIONS.contains( function.getFunctionName() ) ) {
					return "cannot be verified: determinism of function '" + function.getFunctionName() + "' is unknown";
				}
				for ( var argument : function.getArguments() ) {
					final var problem = argument instanceof Expression value
							? expressionProblem( value, localAliases )
							: "cannot be verified: unsupported argument of function '" + function.getFunctionName() + "'";
					if ( problem != null ) {
						return problem;
					}
				}
				return null;
			}
			if ( expression instanceof SelectStatement subquery ) {
				return collectionCountProblem( subquery );
			}
			return "cannot be verified: unsupported expression '" + expression.getClass().getSimpleName() + "'";
		}

		private String predicateProblem(Predicate predicate, Set<String> localAliases) {
			if ( predicate == null || predicate.isEmpty() ) {
				return null;
			}
			if ( predicate instanceof GroupedPredicate grouped ) {
				return predicateProblem( grouped.getSubPredicate(), localAliases );
			}
			if ( predicate instanceof NegatedPredicate negated ) {
				return predicateProblem( negated.getPredicate(), localAliases );
			}
			if ( predicate instanceof Junction junction ) {
				for ( var part : junction.getPredicates() ) {
					final var problem = predicateProblem( part, localAliases );
					if ( problem != null ) {
						return problem;
					}
				}
				return null;
			}
			if ( predicate instanceof ComparisonPredicate comparison ) {
				return expressionsProblem( localAliases, comparison.getLeftHandExpression(), comparison.getRightHandExpression() );
			}
			if ( predicate instanceof NullnessPredicate nullness ) {
				return expressionProblem( nullness.getExpression(), localAliases );
			}
			if ( predicate instanceof BooleanExpressionPredicate bool ) {
				return expressionProblem( bool.getExpression(), localAliases );
			}
			if ( predicate instanceof BetweenPredicate between ) {
				return expressionsProblem( localAliases, between.getExpression(), between.getLowerBound(), between.getUpperBound() );
			}
			if ( predicate instanceof LikePredicate like ) {
				return expressionsProblem( localAliases, like.getMatchExpression(), like.getPattern(), like.getEscapeCharacter() );
			}
			if ( predicate instanceof InListPredicate inList ) {
				final var problem = expressionProblem( inList.getTestExpression(), localAliases );
				return problem != null ? problem
						: expressionsProblem( localAliases, inList.getListExpressions().toArray( Expression[]::new ) );
			}
			return "cannot be verified: unsupported predicate '" + predicate.getClass().getSimpleName() + "'";
		}

		private String collectionCountProblem(SelectStatement subquery) {
			// size() is a correlated count, not a row-dependent value from the fetched join.
			// Prove the count shape and all correlations instead of allowing arbitrary subqueries.
			final String unsupported = "cannot be verified: unsupported subquery";
			if ( !(subquery.getQueryPart() instanceof QuerySpec countSpec)
					|| !subquery.getCteStatements().isEmpty()
					|| !countSpec.getGroupByClauseExpressions().isEmpty()
					|| countSpec.getHavingClauseRestrictions() != null
					|| countSpec.getOffsetClauseExpression() != null || countSpec.getFetchClauseExpression() != null
					|| countSpec.hasSortSpecifications()
					|| countSpec.getFromClause().getRoots().size() != 1
					|| countSpec.getSelectClause().getSqlSelections().size() != 1 ) {
				return unsupported;
			}
			final var selection = countSpec.getSelectClause().getSqlSelections().get( 0 ).getExpression();
			if ( !(selection instanceof AggregateFunctionExpression count)
					|| !count.getFunctionName().equals( "count" ) || count.getFilter() != null
					|| count.getArguments().size() != 1 || !(count.getArguments().get( 0 ) instanceof Star) ) {
				return unsupported;
			}
			final var root = countSpec.getFromClause().getRoots().get( 0 );
			if ( !(root.getModelPart() instanceof PluralAttributeMapping)
					|| !root.getTableGroupJoins().isEmpty() || !root.getNestedTableGroupJoins().isEmpty() ) {
				return unsupported;
			}
			final Set<String> localAliases = new HashSet<>();
			localAliases.add( root.getPrimaryTableReference().getIdentificationVariable() );
			root.getTableReferenceJoins().forEach( join -> localAliases.add( join.getJoinedTableReference().getIdentificationVariable() ) );
			for ( var join : root.getTableReferenceJoins() ) {
				final var problem = predicateProblem( join.getPredicate(), localAliases );
				if ( problem != null ) {
					return problem;
				}
			}
			return predicateProblem( countSpec.getWhereClauseRestrictions(), localAliases );
		}

	}

	private static List<ColumnReference> columns(TableGroup group, ModelPart part) {
		final List<ColumnReference> columns = new ArrayList<>();
		part.forEachSelectable( (i, selectable) -> {
			final var table = group.getTableReference( selectable.getContainingTableExpression() );
			if ( table != null && !selectable.isFormula() ) {
				columns.add( new ColumnReference( table, selectable ) );
			}
		} );
		return columns;
	}

	private static Map<ColumnKey, Object> fixedColumns(Predicate predicate) {
		final Map<ColumnKey, Object> fixed = new HashMap<>();
		if ( predicate instanceof GroupedPredicate grouped ) {
			return fixedColumns( grouped.getSubPredicate() );
		}
		if ( predicate instanceof Junction junction ) {
			boolean first = true;
			for ( var part : junction.getPredicates() ) {
				final var next = fixedColumns( part );
				if ( first || junction.getNature() == Junction.Nature.CONJUNCTION ) {
					fixed.putAll( next );
				}
				else {
					fixed.entrySet().removeIf( entry -> !next.containsKey( entry.getKey() ) || !Objects.equals( entry.getValue(), next.get( entry.getKey() ) ) );
				}
				first = false;
			}
		}
		else if ( predicate instanceof ComparisonPredicate comparison && comparison.getOperator() == ComparisonOperator.EQUAL ) {
			fixedColumns( comparison.getLeftHandExpression(), comparison.getRightHandExpression(), fixed );
			fixedColumns( comparison.getRightHandExpression(), comparison.getLeftHandExpression(), fixed );
		}
		else if ( predicate instanceof InListPredicate inList && !inList.isNegated() ) {
			boolean first = true;
			for ( var value : inList.getListExpressions() ) {
				final Map<ColumnKey, Object> next = new HashMap<>();
				fixedColumns( inList.getTestExpression(), value, next );
				if ( first ) {
					fixed.putAll( next );
				}
				else {
					fixed.entrySet().removeIf( entry -> !next.containsKey( entry.getKey() ) || !Objects.equals( entry.getValue(), next.get( entry.getKey() ) ) );
				}
				first = false;
			}
		}
		return fixed;
	}

	private static void fixedColumns(Expression left, Expression right, Map<ColumnKey, Object> fixed) {
		final var leftParts = flatten( left );
		final var rightParts = flatten( right );
		if ( leftParts.size() == rightParts.size() ) {
			for ( int i = 0; i < leftParts.size(); i++ ) {
				final var column = plainColumn( leftParts.get( i ) );
				final var value = unwrap( rightParts.get( i ) );
				if ( column != null && (value instanceof Literal || value instanceof JdbcParameter) ) {
					fixed.put( key( column ), value instanceof Literal literal ? literal.getLiteralValue() : value );
				}
			}
		}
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
		final List<Expression> expressions = new ArrayList<>();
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

	private static boolean hasResultInitializer(DomainResult<?> result) {
		if ( result instanceof ArgumentDomainResult<?> argument ) {
			return hasResultInitializer( argument.getDomainResult() );
		}
		if ( result instanceof DynamicInstantiationResultImpl<?> instantiation ) {
			return instantiation.getArgumentResults().stream().anyMatch( CollectionFetchScrollValidator::hasResultInitializer );
		}
		return !(result instanceof BasicResult<?>);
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
