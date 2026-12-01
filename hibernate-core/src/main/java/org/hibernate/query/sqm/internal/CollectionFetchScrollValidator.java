package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.entity.EntityResult;
import org.hibernate.sql.results.graph.instantiation.internal.ArgumentDomainResult;
import org.hibernate.sql.results.graph.instantiation.internal.DynamicInstantiationResultImpl;
import org.hibernate.sql.results.internal.ResultRowIdentifierSelection;

import static org.hibernate.sql.Template.TEMPLATE;

/**
 * Collection-fetch scrolling finishes a collection when the result key changes.
 * Only accept orderings which keep all rows for that key together.
 */
final class CollectionFetchScrollValidator {
	private CollectionFetchScrollValidator() {
	}

	static void validate(SelectStatement statement, String hql) {
		if ( !hasCollectionFetches( statement ) ) {
			return;
		}
		if ( statement.getQueryPart() instanceof QuerySpec querySpec && isGrouped( statement, querySpec ) ) {
			return;
		}
		throw new IllegalQueryOperationException(
				"Cannot stream or scroll this query because its collection fetch requires rows grouped by owner. "
						+ "Select a single entity and order by its complete identifier before collection attributes, "
						+ "or use getResultList()",
				hql,
				null
		);
	}

	private static boolean hasCollectionFetches(SelectStatement statement) {
		for ( var result : statement.getDomainResultDescriptors() ) {
			if ( hasCollectionFetches( result ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasCollectionFetches(DomainResult<?> result) {
		if ( result instanceof ArgumentDomainResult<?> argument ) {
			return hasCollectionFetches( argument.getDomainResult() );
		}
		if ( result instanceof DynamicInstantiationResultImpl<?> instantiation ) {
			return instantiation.getArgumentResults().stream()
					.anyMatch( CollectionFetchScrollValidator::hasCollectionFetches );
		}
		final var fetchParent = result.asFetchParent();
		return fetchParent != null && fetchParent.containsCollectionFetches();
	}

	private static boolean isGrouped(SelectStatement statement, QuerySpec querySpec) {
		final Set<ColumnReference> keyColumns = new HashSet<>();
		final Set<ColumnReference> ownerColumns = new HashSet<>();
		String numberedRowAlias = null;
		// Fetch-profile transformations may preserve query rows with a synthetic key
		// instead of grouping by the entity identifier.
		for ( var selection : querySpec.getSelectClause().getSqlSelections() ) {
			if ( selection instanceof ResultRowIdentifierSelection
					&& selection.getExpression() instanceof ColumnReference column ) {
				keyColumns.add( column );
				numberedRowAlias = column.getQualifier();
				break;
			}
		}
		if ( keyColumns.isEmpty() ) {
			final var results = statement.getDomainResultDescriptors();
			// Multiple results may vary independently of the first entity, which is
			// the key used by FetchingScrollableResultsImpl. Do not silently drop them.
			if ( results.size() != 1 || !(results.get( 0 ) instanceof EntityResult<?> entityResult) ) {
				return false;
			}
			final var tableGroup = querySpec.getFromClause().findTableGroup( entityResult.getNavigablePath() );
			if ( tableGroup == null ) {
				return false;
			}
			final var entityMapping = entityResult.getReferencedMappingContainer();
			final var identifier = entityMapping.getIdentifierMapping();
			identifier.forEachSelectable( (index, selectable) -> {
				final var table = tableGroup.getTableReference( selectable.getContainingTableExpression() );
				if ( table != null ) {
					keyColumns.add( new ColumnReference( table, selectable ) );
				}
			} );
			if ( keyColumns.size() != identifier.getJdbcTypeCount() ) {
				return false;
			}
			ownerColumns.addAll( keyColumns );
			// These values are constant for an owner, so they may precede its key.
			// Do not accept every column of a derived table: it may also project
			// values from a non-fetch join which vary for the same owner.
			entityMapping.forEachAttributeMapping( attribute -> {
				if ( attribute instanceof BasicValuedModelPart basic ) {
					final var table = tableGroup.getTableReference( basic.getContainingTableExpression() );
					if ( table != null ) {
						ownerColumns.add( new ColumnReference( table, basic ) );
					}
				}
			} );
		}
		if ( keyColumns.isEmpty() || !querySpec.hasSortSpecifications() ) {
			return false;
		}
		for ( var sort : querySpec.getSortSpecifications() ) {
			if ( sort.isIgnoreCase() ) {
				return false;
			}
			final List<Expression> expressions = new ArrayList<>();
			collectSortExpressions( sort.getSortExpression(), expressions );
			for ( var expression : expressions ) {
				if ( !(expression instanceof ColumnReference column)
						|| column.isColumnExpressionFormula()
						|| column.getReadExpression() != null
								&& !column.getReadExpression().equals( TEMPLATE + '.' + column.getColumnExpression() ) ) {
					return false;
				}
				if ( !keyColumns.remove( column ) && !ownerColumns.contains( column )
						&& (numberedRowAlias == null || !numberedRowAlias.equals( column.getQualifier() )) ) {
					return false;
				}
				if ( keyColumns.isEmpty() ) {
					return true;
				}
			}
		}
		return false;
	}

	private static void collectSortExpressions(Expression expression, List<Expression> expressions) {
		if ( expression instanceof SqlSelectionExpression selection ) {
			collectSortExpressions( selection.getSelection().getExpression(), expressions );
		}
		else if ( SqlTupleContainer.getSqlTuple( expression ) != null ) {
			final var tuple = SqlTupleContainer.getSqlTuple( expression );
			for ( var element : tuple.getExpressions() ) {
				collectSortExpressions( element, expressions );
			}
		}
		else {
			final var column = expression.getColumnReference();
			expressions.add( column == null ? expression : column );
		}
	}
}
