package org.hibernate.query.sqm.internal;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.Limit;
import org.hibernate.query.sqm.tree.spi.expression.SqmExpression;
import org.hibernate.query.sqm.tree.spi.expression.SqmLiteral;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;

/// Evaluates the requested page against assembled results. Query options replace
/// both pagination clauses of the SQM, as they do during SQL translation.
final class SqmResultPage {
	private SqmResultPage() {
	}

	static Limit limit(
			SqmSelectStatement<?> statement,
			DomainParameterXref parameters,
			DomainQueryExecutionContext context,
			int resultCount
	) {
		final var part = statement.getQueryPart();
		final var options = context.getQueryOptions().peekOriginalLimit();
		final var outer = options.isEmpty() ? limit( part, parameters, context, resultCount ) : options;
		final var nested = CollectionFetchPaginationHelper.nestedPage( part );
		if ( nested == null ) {
			return outer;
		}
		final var inner = limit( nested, parameters, context, resultCount );
		final int skip = outer.getFirstRowJpa();
		final long offset = (long) inner.getFirstRowJpa() + skip;
		final var page = new Limit( (int) Math.min( offset, Integer.MAX_VALUE ), outer.getMaxRows() );
		if ( inner.getMaxRows() != null ) {
			page.setMaxRows( Math.min( outer.getMaxRowsJpa(), Math.max( 0, inner.getMaxRows() - skip ) ) );
		}
		return page;
	}

	private static Limit limit(
			SqmQueryPart<?> part,
			DomainParameterXref parameters,
			DomainQueryExecutionContext context,
			int resultCount
	) {
		final var offset = value( part.getOffsetExpression(), parameters, context );
		final var fetch = value( part.getFetchExpression(), parameters, context );
		final Integer maxRows = fetch == null ? null : switch ( part.getFetchClauseType() ) {
			case ROWS_ONLY, ROWS_WITH_TIES -> fetch.intValue();
			case PERCENT_ONLY, PERCENT_WITH_TIES -> (int) Math.ceil( resultCount * fetch.doubleValue() / 100d );
		};
		return new Limit( offset == null ? null : offset.intValue(), maxRows );
	}

	static boolean requiresResultCount(SqmSelectStatement<?> statement, DomainQueryExecutionContext context) {
		return context.getQueryOptions().peekOriginalLimit().isEmpty()
				&& statement.getFetch() != null
				&& switch ( statement.getFetchClauseType() ) {
					case PERCENT_ONLY, PERCENT_WITH_TIES -> true;
					default -> false;
				};
	}

	static <R> List<R> slice(List<R> results, Limit limit) {
		final int first = Math.min( limit.getFirstRowJpa(), results.size() );
		final int last = limit.getMaxRows() == null
				? results.size()
				: (int) Math.min( (long) first + limit.getMaxRows(), results.size() );
		return new ArrayList<>( results.subList( first, last ) );
	}

	private static Number value(
			SqmExpression<? extends Number> expression,
			DomainParameterXref parameters,
			DomainQueryExecutionContext context
	) {
		if ( expression == null ) {
			return null;
		}
		else if ( expression instanceof SqmLiteral<? extends Number> literal ) {
			return literal.getLiteralValue();
		}
		else if ( expression instanceof SqmParameter<? extends Number> parameter ) {
			return (Number) context.getQueryParameterBindings()
					.getBinding( parameters.getQueryParameter( parameter ) ).getBindValue();
		}
		else {
			throw new IllegalArgumentException( "Not a literal or parameter: " + expression );
		}
	}
}
