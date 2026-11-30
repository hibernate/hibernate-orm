package org.hibernate.sql.results.internal;

import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.BasicType;

/**
 * A hidden JDBC selection identifying the original query row, before collection fetching.
 */
public class ResultRowIdentifierSelection extends SqlSelectionImpl {
	public ResultRowIdentifierSelection(
			int jdbcPosition, int valuesArrayPosition, Expression expression, BasicType<?> type) {
		super( jdbcPosition, valuesArrayPosition, expression, null, false, type.getJdbcValueExtractor() );
	}

	@Override
	public boolean isResultRowIdentifier() {
		return true;
	}
}
