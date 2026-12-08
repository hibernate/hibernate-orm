package org.hibernate.batch.internal;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.query.internal.MutationQueryImpl;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.sql.exec.spi.Callback;

/// The execution context for one row of a [org.hibernate.Batch]: the context
/// of the batched statement, but with the parameter bindings of the row.
///
/// @author Steve Ebersole
final class RowContext implements DomainQueryExecutionContext {
	private final MutationQueryImpl<?> query;
	private final QueryParameterBindings bindings;

	RowContext(MutationQueryImpl<?> query, QueryParameterBindings bindings) {
		this.query = query;
		this.bindings = bindings;
	}

	@Override
	public QueryOptions getQueryOptions() {
		return query.getQueryOptions();
	}

	@Override
	public QueryParameterBindings getQueryParameterBindings() {
		return bindings;
	}

	@Override
	public Callback getCallback() {
		return query.getCallback();
	}

	@Override
	public SharedSessionContractImplementor getSession() {
		return query.getSession();
	}
}
