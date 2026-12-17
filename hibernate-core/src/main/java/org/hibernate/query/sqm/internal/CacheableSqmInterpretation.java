package org.hibernate.query.sqm.internal;

import jakarta.annotation.Nullable;

import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.sql.spi.SqmPagination;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.exec.spi.JdbcParametersList;

import java.util.List;
import java.util.Map;

/**
 * @since 7.1
 */
public record CacheableSqmInterpretation<S extends Statement, J extends JdbcOperation>(
		S statement,
		J jdbcOperation,
		Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref,
		Map<SqmParameter<?>, MappingModelExpressible<?>> sqmParameterMappingModelTypes,
		@Nullable DomainParameterXref domainParameterXref,
		boolean requiresListForScroll,
		SqmPagination pagination,
		boolean hasQueryOptionsLimit
) {

	public CacheableSqmInterpretation(
			S statement,
			J jdbcOperation,
			Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref,
			Map<SqmParameter<?>, MappingModelExpressible<?>> sqmParameterMappingModelTypes,
			@Nullable DomainParameterXref domainParameterXref,
			boolean requiresListForScroll
	) {
		this(
				statement,
				jdbcOperation,
				jdbcParamsXref,
				sqmParameterMappingModelTypes,
				domainParameterXref,
				requiresListForScroll,
				SqmPagination.QUERY,
				false
		);
	}

	/**
	 * A limit in the query options replaces the pagination clauses of the SQM even
	 * when it is hidden from the SQL translator. Its values are bound for each
	 * execution, but adding or removing it requires a new interpretation.
	 */
	public boolean matchesLimit(QueryOptions options) {
		return hasQueryOptionsLimit == !options.peekOriginalLimit().isEmpty();
	}

	public CacheableSqmInterpretation(
			S statement,
			J jdbcOperation,
			Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref,
			Map<SqmParameter<?>, MappingModelExpressible<?>> sqmParameterMappingModelTypes,
			@Nullable DomainParameterXref domainParameterXref
	) {
		this(
				statement,
				jdbcOperation,
				jdbcParamsXref,
				sqmParameterMappingModelTypes,
				domainParameterXref,
				false
		);
	}

	public CacheableSqmInterpretation(
			S statement, J jdbcOperation,
			Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref,
			Map<SqmParameter<?>, MappingModelExpressible<?>> sqmParameterMappingModelTypes) {
		this( statement, jdbcOperation, jdbcParamsXref, sqmParameterMappingModelTypes, null );
	}

	public DomainParameterXref parameterXrefOr(DomainParameterXref fallback) {
		return domainParameterXref == null ? fallback : domainParameterXref;
	}

	public boolean matches(QueryParameterBindings bindings) {
		return domainParameterXref == null || domainParameterXref.matches( bindings );
	}
}
