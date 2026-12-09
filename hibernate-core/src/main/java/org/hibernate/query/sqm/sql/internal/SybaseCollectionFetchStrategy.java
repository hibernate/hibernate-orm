package org.hibernate.query.sqm.sql.internal;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.sqm.sql.spi.BaseSqmToSqlAstConverter;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;

import static org.hibernate.query.common.FetchClauseType.ROWS_ONLY;

/// Sybase executes the source query first and fetches its collections in bulk.
/// Fetch aliases referenced by the query retain their existing compatibility behavior.
public final class SybaseCollectionFetchStrategy {
	private SybaseCollectionFetchStrategy() {
	}

	public static boolean appliesTo(Dialect dialect, SqmStatement<?> statement) {
		return dialect instanceof SybaseASEDialect
				&& statement instanceof SqmSelectStatement<?> select
				&& select.getQueryPart() instanceof SqmQuerySpec<?> spec
				&& !spec.getFromClause().getRoots().isEmpty()
				&& spec.getFromClause().getRoots().stream().allMatch( root ->
						root.getReferencedPathSource() instanceof EntityDomainType<?> )
				&& ( spec.getFetchExpression() == null || spec.getFetchClauseType() == ROWS_ONLY )
				&& !spec.referencesCollectionFetches()
				&& !BaseSqmToSqlAstConverter.ordersByPluralFetchBeforeOwner( spec );
	}
}
