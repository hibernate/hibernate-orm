package org.hibernate.sql.ast.spi.query.expression;

import jakarta.annotation.Nullable;

import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.query.from.EmbeddableFunctionTableReference;

/**
 * Model a column which is relative to a base expression e.g. {@code array[1].columnName}.
 * This is needed to model column references within e.g. arrays.
 */
public class NestedColumnReference extends ColumnReference {
	private final Expression baseExpression;

	public NestedColumnReference(EmbeddableFunctionTableReference tableReference, SelectableMapping selectableMapping) {
		super( tableReference, selectableMapping );
		this.baseExpression = tableReference.getExpression();
	}

	public NestedColumnReference(Expression baseExpression, SelectableMapping selectableMapping) {
		super( (String) null, selectableMapping );
		this.baseExpression = baseExpression;
	}

	private NestedColumnReference(NestedColumnReference column, @Nullable String qualifier) {
		super(
				qualifier,
				column.getColumnExpression(),
				column.getSelectablePath(),
				false,
				null,
				column.getJdbcMapping()
		);
		this.baseExpression = column.baseExpression;
	}

	public Expression getBaseExpression() {
		return baseExpression;
	}

	@Override
	public NestedColumnReference withoutValueTransformer(@Nullable String qualifier) {
		return new NestedColumnReference( this, qualifier );
	}

	@Override
	public void accept(SqlAstWalker sqlTreeWalker) {
		sqlTreeWalker.visitNestedColumnReference( this );
	}
}
