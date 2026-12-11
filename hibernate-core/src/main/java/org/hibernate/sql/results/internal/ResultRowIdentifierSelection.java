package org.hibernate.sql.results.internal;

import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.type.BasicType;

/**
 * A hidden JDBC selection identifying the original query row, before collection fetching.
 */
public class ResultRowIdentifierSelection extends SqlSelectionImpl {
	public ResultRowIdentifierSelection(
			int jdbcPosition, int valuesArrayPosition, Expression expression, BasicType<?> type) {
		super( jdbcPosition, valuesArrayPosition, expression, null, false, type.getJdbcValueExtractor() );
	}

	/**
	 * Marks a selection which the query makes anyway as identifying the original query row.
	 */
	public ResultRowIdentifierSelection(SqlSelection selection) {
		super(
				selection.getJdbcResultSetIndex(),
				selection.getValuesArrayPosition(),
				selection.getExpression(),
				selection.getJdbcJavaType(),
				false,
				selection.getJdbcValueExtractor()
		);
	}

	@Override
	public boolean isResultRowIdentifier() {
		return true;
	}
}
