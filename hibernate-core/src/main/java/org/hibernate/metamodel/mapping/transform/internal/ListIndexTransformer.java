package org.hibernate.metamodel.mapping.transform.internal;

import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.type.BasicType;

import static org.hibernate.query.sqm.BinaryArithmeticOperator.ADD;
import static org.hibernate.query.sqm.BinaryArithmeticOperator.SUBTRACT;

/// The order column stores the Java list or array index plus the
/// [base][org.hibernate.annotations.ListIndexBase] of the collection.
public record ListIndexTransformer(int base, @Nonnull BasicType<Integer> type) implements SqlColumnValueTransformer {
	@Override
	public @Nonnull Expression read(@Nonnull ColumnReference column) {
		return new BinaryArithmeticExpression( column, SUBTRACT, baseExpression(), type );
	}

	@Override
	public boolean hasParameterizedRead() {
		return false;
	}

	@Override
	public @Nonnull Expression write(@Nonnull Expression value) {
		return new BinaryArithmeticExpression( value, ADD, baseExpression(), type );
	}

	private @Nonnull Expression baseExpression() {
		// Subtracting a negative literal would otherwise start a SQL line comment.
		return base < 0
				? new SelfRenderingSqlFragmentExpression( "(" + base + ")", type )
				: new QueryLiteral<>( base, type );
	}

	@Override
	public @Nonnull Equality getEqualityComparison() {
		// Leave the order column bare so the database can use its index.
		return value -> List.of( write( value ) );
	}
}
