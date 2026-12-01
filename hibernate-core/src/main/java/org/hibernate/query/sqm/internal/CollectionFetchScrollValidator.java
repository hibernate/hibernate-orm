package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.results.graph.entity.EntityResult;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.instantiation.internal.ArgumentDomainResult;
import org.hibernate.sql.results.graph.instantiation.internal.DynamicInstantiationResultImpl;
import org.hibernate.sql.results.internal.ResultRowIdentifierSelection;

import static org.hibernate.sql.Template.TEMPLATE;

/**
 * Detect collection-first ordering, which can interleave the rows consumed by
 * FetchingScrollableResultsImpl. This is deliberately not a general proof of
 * grouping: unrecognized query shapes retain their existing behavior.
 */
final class CollectionFetchScrollValidator {
	private CollectionFetchScrollValidator() {
	}

	static void validate(SelectStatement statement, String hql, boolean explicitlyOrdered) {
		if ( !(statement.getQueryPart() instanceof QuerySpec querySpec) ) {
			return;
		}
		for ( var selection : querySpec.getSelectClause().getSqlSelections() ) {
			if ( selection instanceof ResultRowIdentifierSelection ) {
				// The fetch-profile transformation supplies its own logical row grouping.
				return;
			}
		}
		final var results = statement.getDomainResultDescriptors();
		if ( !results.isEmpty() && results.get( 0 ) instanceof DynamicInstantiationResultImpl<?> instantiation
				&& hasCollectionFetches( instantiation ) ) {
			throw new IllegalQueryOperationException(
					"Cannot stream or scroll a constructor projection with a collection fetch because "
							+ "its result has no entity key for grouping rows. Use getResultList()",
					hql,
					null
			);
		}
		if ( explicitlyOrdered && hasCollectionFirstOrdering( statement, querySpec ) ) {
			throw new IllegalQueryOperationException(
					"Cannot stream or scroll this query because ordering first by a fetched collection column "
							+ "can interleave rows for different owners. Order by the owner's complete identifier first, "
							+ "or use getResultList()",
					hql,
					null
			);
		}
	}

	private static boolean hasCollectionFirstOrdering(SelectStatement statement, QuerySpec querySpec) {
		final var results = statement.getDomainResultDescriptors();
		if ( !querySpec.hasSortSpecifications() || results.isEmpty()
				|| !(results.get( 0 ) instanceof EntityResult<?> entityResult)
				|| !entityResult.containsCollectionFetches() ) {
			return false;
		}
		final var tableGroup = querySpec.getFromClause().findTableGroup( entityResult.getNavigablePath() );
		if ( tableGroup == null ) {
			return false;
		}
		final Set<ColumnKey> fixedColumns = new HashSet<>();
		final Set<ColumnKey> identifierColumns = new HashSet<>();
		final var identifier = entityResult.getReferencedMappingContainer().getIdentifierMapping();
		identifier.forEachSelectable( (index, selectable) -> {
			final var table = tableGroup.getTableReference( selectable.getContainingTableExpression() );
			if ( table != null ) {
				identifierColumns.add( new ColumnKey( table.getIdentificationVariable(), selectable.getSelectionExpression() ) );
			}
		} );
		// Other restrictions may themselves guarantee grouping or a single owner,
		// for example a unique natural key. Do not reject shapes we do not analyze.
		if ( !collectFixedIdentifierColumns( querySpec.getWhereClauseRestrictions(), identifierColumns, fixedColumns ) ) {
			return false;
		}
		if ( identifierColumns.size() == identifier.getJdbcTypeCount() && fixedColumns.containsAll( identifierColumns ) ) {
			// A single owner cannot be interleaved with another owner.
			return false;
		}
		final Set<String> collectionAliases = new HashSet<>();
		final Set<ColumnKey> collectionKeys = new HashSet<>();
		collectCollectionTables( tableGroup, collectionAliases, collectionKeys );
		for ( var sort : querySpec.getSortSpecifications() ) {
			final List<Expression> expressions = new ArrayList<>();
			collectExpressions( sort.getSortExpression(), expressions );
			for ( var expression : expressions ) {
				final var column = expression.getColumnReference();
				if ( column == null || column.isColumnExpressionFormula()
						|| column.getReadExpression() != null
								&& !column.getReadExpression().equals( TEMPLATE + '.' + column.getColumnExpression() ) ) {
					return false;
				}
				final var key = new ColumnKey( column );
				if ( !fixedColumns.contains( key ) ) {
					// Only reject a leading collection value. An earlier owner expression
					// might already group the rows, for example a unique natural key.
					// Collection foreign keys themselves also group rows by owner.
					return collectionAliases.contains( column.getQualifier() ) && !collectionKeys.contains( key );
				}
			}
		}
		return false;
	}

	private static void collectCollectionTables(TableGroup group, Set<String> aliases, Set<ColumnKey> keys) {
		if ( !group.isInitialized() ) {
			return;
		}
		if ( group instanceof PluralTableGroup plural && group.isFetched() ) {
			addTableAliases( group, aliases );
			if ( plural.getElementTableGroup() != null ) {
				addTableAliases( plural.getElementTableGroup(), aliases );
			}
			if ( plural.getIndexTableGroup() != null ) {
				addTableAliases( plural.getIndexTableGroup(), aliases );
			}
			plural.getModelPart().getKeyDescriptor().getKeyPart().forEachSelectable( (index, selectable) -> {
				final var table = group.getTableReference( selectable.getContainingTableExpression() );
				if ( table != null ) {
					keys.add( new ColumnKey( table.getIdentificationVariable(), selectable.getSelectionExpression() ) );
				}
			} );
		}
		group.getTableGroupJoins().forEach( join -> collectCollectionTables( join.getJoinedGroup(), aliases, keys ) );
		group.getNestedTableGroupJoins().forEach( join -> collectCollectionTables( join.getJoinedGroup(), aliases, keys ) );
	}

	private static void addTableAliases(TableGroup group, Set<String> aliases) {
		aliases.add( group.getPrimaryTableReference().getIdentificationVariable() );
		group.getTableReferenceJoins().forEach( join -> aliases.add( join.getJoinedTableReference().getIdentificationVariable() ) );
	}

	private static boolean collectFixedIdentifierColumns(Predicate predicate, Set<ColumnKey> identifier, Set<ColumnKey> fixed) {
		if ( predicate == null ) {
			return true;
		}
		if ( predicate instanceof GroupedPredicate grouped ) {
			return collectFixedIdentifierColumns( grouped.getSubPredicate(), identifier, fixed );
		}
		if ( predicate instanceof Junction junction && junction.getNature() == Junction.Nature.CONJUNCTION ) {
			return junction.getPredicates().stream()
					.allMatch( part -> collectFixedIdentifierColumns( part, identifier, fixed ) );
		}
		if ( predicate instanceof ComparisonPredicate comparison && comparison.getOperator() == ComparisonOperator.EQUAL ) {
			return collectFixedIdentifierColumns( comparison.getLeftHandExpression(), comparison.getRightHandExpression(), identifier, fixed )
					|| collectFixedIdentifierColumns( comparison.getRightHandExpression(), comparison.getLeftHandExpression(), identifier, fixed );
		}
		if ( predicate instanceof InListPredicate inList && !inList.isNegated() && inList.getListExpressions().size() == 1 ) {
			return collectFixedIdentifierColumns( inList.getTestExpression(), inList.getListExpressions().get( 0 ), identifier, fixed );
		}
		return false;
	}

	private static boolean collectFixedIdentifierColumns(Expression left, Expression right, Set<ColumnKey> identifier, Set<ColumnKey> fixed) {
		final List<Expression> leftParts = new ArrayList<>();
		final List<Expression> rightParts = new ArrayList<>();
		collectExpressions( left, leftParts );
		collectExpressions( right, rightParts );
		if ( leftParts.size() != rightParts.size() ) {
			return false;
		}
		for ( int i = 0; i < leftParts.size(); i++ ) {
			final var column = leftParts.get( i ).getColumnReference();
			final var value = rightParts.get( i );
			if ( column == null || !identifier.contains( new ColumnKey( column ) )
					|| !(value instanceof Literal || value instanceof JdbcParameter) ) {
				return false;
			}
			fixed.add( new ColumnKey( column ) );
		}
		return true;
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

	private static void collectExpressions(Expression expression, List<Expression> expressions) {
		if ( expression instanceof SqlSelectionExpression selection ) {
			collectExpressions( selection.getSelection().getExpression(), expressions );
		}
		else if ( expression instanceof SqmParameterInterpretation parameter ) {
			collectExpressions( parameter.getResolvedExpression(), expressions );
		}
		else if ( SqlTupleContainer.getSqlTuple( expression ) != null ) {
			for ( var element : SqlTupleContainer.getSqlTuple( expression ).getExpressions() ) {
				collectExpressions( element, expressions );
			}
		}
		else {
			expressions.add( expression );
		}
	}

	private record ColumnKey(String qualifier, String column) {
		ColumnKey(ColumnReference reference) {
			this( reference.getQualifier(), reference.getColumnExpression() );
		}
	}
}
