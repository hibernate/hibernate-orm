package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer;
import org.hibernate.query.sqm.sql.internal.EntityValuedPathInterpretation;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.sql.ast.spi.AbstractSqlAstWalker;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.FunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.entity.AbstractEntityResultGraphNode;
import org.hibernate.sql.results.graph.entity.EntityResult;
import org.hibernate.sql.results.graph.instantiation.internal.ArgumentDomainResult;
import org.hibernate.sql.results.graph.instantiation.internal.DynamicInstantiationResultImpl;
import org.hibernate.sql.results.internal.ResultRowIdentifierSelection;

import static org.hibernate.query.SortDirection.ASCENDING;
import static org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer.fetchedCollectionAliases;
import static org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer.isSameColumn;
import static org.hibernate.query.sqm.sql.internal.ResultRowIdentifierQueryTransformer.referencesAnyAlias;

/**
 * Prepares incremental collection fetching, returning false when list execution is needed.
 */
final class CollectionFetchScrollValidator {
	private CollectionFetchScrollValidator() {
	}

	static boolean prepare(SelectStatement statement, SqmSelectStatement<?> sqm) {
		final var results = statement.getDomainResultDescriptors();
		if ( results.stream().noneMatch( CollectionFetchScrollValidator::hasCollectionFetches ) ) {
			return true;
		}
		final var part = statement.getQueryPart();
		final var query = sqm.getQueryPart();
		// SQM already checks that the operands of a set operation have
		// the same arity, selection types, and fetches.
		if ( ( query instanceof SqmQueryGroup<?> || sqm.usesDistinct() )
				&& ( results.size() != 1 || !( results.get( 0 ) instanceof EntityResult<?> ) ) ) {
			return false;
		}

		if ( query instanceof SqmQuerySpec<?> spec && spec.isDistinct() && !spec.ordersByStateOfSelectedEntity() ) {
			// Different rows of a join may produce the same result. If they
			// have different sort keys, they need not be consecutive.
			return false;
		}

		final var selections = part.getFirstQuerySpec().getSelectClause().getSqlSelections();
		final var identifiers = new ArrayList<SqlSelection>();
		for ( var selection : selections ) {
			if ( selection.isResultRowIdentifier() ) {
				identifiers.add( selection );
			}
		}
		if ( identifiers.isEmpty() ) {
			// The selected entities identify the result, even when they are arguments
			// of a constructor, or the result is packaged by a tuple transformer.
			final var positions = new BitSet();
			for ( var result : results ) {
				if ( !collectIdentifiers( result, positions ) ) {
					return false;
				}
			}
			if ( positions.isEmpty() ) {
				return false;
			}
			for ( int i = positions.nextSetBit( 0 ); i >= 0; i = positions.nextSetBit( i + 1 ) ) {
				final var selection = selections.get( i );
				if ( selection.isVirtual() ) {
					return false;
				}
				final var identifier = new ResultRowIdentifierSelection( selection );
				selections.set( i, identifier );
				identifiers.add( identifier );
			}
		}
		return orderRows( part, query, identifiers );
	}

	private static boolean collectIdentifiers(DomainResult<?> result, BitSet positions) {
		if ( result instanceof ArgumentDomainResult<?> argument ) {
			return collectIdentifiers( argument.getDomainResult(), positions );
		}
		if ( result instanceof DynamicInstantiationResultImpl<?> instantiation ) {
			for ( var argument : instantiation.getArgumentResults() ) {
				if ( !collectIdentifiers( argument, positions ) ) {
					return false;
				}
			}
		}
		else if ( result instanceof EntityResult<?> ) {
			if ( !( result instanceof AbstractEntityResultGraphNode entity ) || entity.getIdentifierFetch() == null ) {
				return false;
			}
			entity.getIdentifierFetch().collectValueIndexesToCache( positions );
		}
		return true;
	}

	/**
	 * Keep the order of the query, breaking ties by the complete result key
	 * before applying the ordering specified by a collection mapping.
	 */
	private static boolean orderRows(
			QueryPart part,
			SqmQueryPart<?> query,
			List<SqlSelection> identifiers
	) {
		final var collectionOrder = new ArrayList<SortSpecification>();
		if ( part.hasSortSpecifications() ) {
			final var fetchedAliases = fetchedCollectionAliases( part.getFirstQuerySpec() );
			CollectionFetchPaginationQueryTransformer.flattenSortSpecifications( part );
			final var sorts = part.getSortSpecifications().listIterator();
			while ( sorts.hasNext() ) {
				final var sort = sorts.next();
				final var expression = unwrap( sort.getSortExpression(), part );
				if ( sort.isCollectionOrder() ) {
					collectionOrder.add( sort );
					sorts.remove();
				}
				else if ( referencesAnyAlias( expression, fetchedAliases ) ) {
					if ( sort.getSortExpression() instanceof SqlSelectionExpression ) {
						// Ordering by the position of an entity expands to all its
						// selections, including the columns of the fetched collection.
						collectionOrder.add( sort );
						sorts.remove();
					}
					else if ( !identifiers.isEmpty() || !allowsCollectionOrdering( query ) ) {
						return false;
					}
				}
				else if ( !identifiers.isEmpty() && containsRandomFunction( expression ) ) {
					return false;
				}
				else if ( !sort.isIgnoreCase() ) {
					identifiers.removeIf( id -> isSameColumn( expression, id.getExpression() ) );
				}
			}
		}
		for ( var id : identifiers ) {
			final var expression = part instanceof QueryGroup
					? new SqlSelectionExpression( id )
					: id.getExpression();
			part.addSortSpecification( new SortSpecification( expression, ASCENDING ) );
		}
		collectionOrder.forEach( part::addSortSpecification );
		return true;
	}

	// A database may evaluate a random ordering expression separately
	// for each fetched element, even if it is projected by a derived table.
	private static boolean containsRandomFunction(Expression expression) {
		class Walker extends AbstractSqlAstWalker {
			boolean found;

			@Override
			public void visitSelfRenderingExpression(SelfRenderingExpression expression) {
				if ( expression instanceof FunctionExpression function
						&& ( "rand".equalsIgnoreCase( function.getFunctionName() )
							|| "random".equalsIgnoreCase( function.getFunctionName() ) ) ) {
					found = true;
				}
				else {
					super.visitSelfRenderingExpression( expression );
				}
			}
		}
		final var walker = new Walker();
		expression.accept( walker );
		return walker.found;
	}

	private static Expression unwrap(Expression expression, QueryPart part) {
		if ( expression instanceof EntityValuedPathInterpretation<?> entity ) {
			return entity.getSqlExpression();
		}
		if ( expression instanceof SqlSelectionExpression selection ) {
			// A set operation only refers to its selections by position.
			return part.getFirstQuerySpec().getSelectClause().getSqlSelections()
					.get( selection.getSelection().getValuesArrayPosition() ).getExpression();
		}
		return expression;
	}

	private static boolean allowsCollectionOrdering(SqmQueryPart<?> query) {
		final var spec = query.getFirstQuerySpec();
		final var root = spec.getSelectedRoot();
		return root != null && spec.getFromClause().getNumberOfRoots() == 1 && onlySingularJoinsOrFetches( root );
	}

	private static boolean onlySingularJoinsOrFetches(SqmFrom<?, ?> from) {
		for ( var join : from.getSqmJoins() ) {
			if ( !( join instanceof SqmAttributeJoin<?, ?> attribute ) ) {
				return false;
			}
			if ( !attribute.isFetched() && ( attribute.getAttribute().isCollection()
					|| join.getSqmJoinType() != SqmJoinType.INNER && join.getSqmJoinType() != SqmJoinType.LEFT ) ) {
				return false;
			}
			if ( !onlySingularJoinsOrFetches( join ) ) {
				return false;
			}
		}
		return from.getSqmTreats().stream().allMatch( CollectionFetchScrollValidator::onlySingularJoinsOrFetches );
	}

	static boolean hasCollectionFetches(DomainResult<?> result) {
		if ( result instanceof ArgumentDomainResult<?> argument ) {
			return hasCollectionFetches( argument.getDomainResult() );
		}
		if ( result instanceof DynamicInstantiationResultImpl<?> instantiation ) {
			return instantiation.getArgumentResults().stream().anyMatch( CollectionFetchScrollValidator::hasCollectionFetches );
		}
		final var parent = result.asFetchParent();
		return parent != null && parent.containsCollectionFetches();
	}
}
