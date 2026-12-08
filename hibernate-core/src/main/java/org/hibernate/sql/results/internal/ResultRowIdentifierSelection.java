package org.hibernate.sql.results.internal;

import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.BasicType;

/**
 * A hidden JDBC selection identifying the original query row, before collection fetching.
 */
public class ResultRowIdentifierSelection extends SqlSelectionImpl {
	private final boolean incrementalResults;

	public ResultRowIdentifierSelection(
			int jdbcPosition, int valuesArrayPosition, Expression expression, BasicType<?> type) {
		this( jdbcPosition, valuesArrayPosition, expression, type, true );
	}

	public ResultRowIdentifierSelection(
			int jdbcPosition,
			int valuesArrayPosition,
			Expression expression,
			BasicType<?> type,
			boolean incrementalResults
	) {
		super( jdbcPosition, valuesArrayPosition, expression, null, false, type.getJdbcValueExtractor() );
		this.incrementalResults = incrementalResults;
	}

	/**
	 * Whether the existing incremental result policy applies to this numbered
	 * projection. Numbering introduced for collection assembly does not expand
	 * the set of tuple or constructor queries which may stream.
	 */
	public boolean supportsIncrementalResults() {
		return incrementalResults;
	}

	@Override
	public boolean isResultRowIdentifier() {
		return true;
	}
}
