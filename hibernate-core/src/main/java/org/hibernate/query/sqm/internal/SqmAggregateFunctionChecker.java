package org.hibernate.query.sqm.internal;

import org.hibernate.query.sqm.spi.BaseSemanticQueryWalker;
import org.hibernate.query.sqm.tree.spi.SqmVisitableNode;
import org.hibernate.query.sqm.tree.spi.expression.SqmAggregateFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.spi.expression.SqmFunction;
import org.hibernate.query.sqm.tree.spi.expression.SqmOver;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSubQuery;

/// Detects aggregates belonging to the current query, including aggregates nested
/// inside expressions, but excluding aggregates in scalar subqueries and the
/// aggregate function of a window expression itself.
public final class SqmAggregateFunctionChecker extends BaseSemanticQueryWalker {
	private boolean aggregate;

	private SqmAggregateFunctionChecker() {
	}

	public static boolean hasAggregateFunctions(SqmQuerySpec<?> querySpec) {
		final var checker = new SqmAggregateFunctionChecker();
		checker.visitSelectClause( querySpec.getSelectClause() );
		for ( var sort : querySpec.getSortSpecifications() ) {
			if ( !( sort.getSortExpression() instanceof SqmAliasedNodeRef ) ) {
				checker.visitSortSpecification( sort );
			}
		}
		return checker.aggregate;
	}

	public static boolean hasAggregateFunctions(SqmVisitableNode node) {
		if ( node instanceof SqmAliasedNodeRef ) {
			return false;
		}
		final var checker = new SqmAggregateFunctionChecker();
		node.accept( checker );
		return checker.aggregate;
	}

	@Override
	public Object visitFunction(SqmFunction<?> function) {
		if ( function instanceof SqmAggregateFunction<?> ) {
			aggregate = true;
			return function;
		}
		return super.visitFunction( function );
	}

	@Override
	public Object visitSubQueryExpression(SqmSubQuery<?> subquery) {
		return subquery;
	}

	@Override
	public Object visitOver(SqmOver<?> over) {
		if ( over.getExpression() instanceof SqmFunction<?> function ) {
			// A window aggregate does not form a group, but its arguments might.
			super.visitFunction( function );
		}
		else {
			over.getExpression().accept( this );
		}
		over.getWindow().accept( this );
		return over;
	}
}
