package org.hibernate.dialect.function.array;

import java.util.List;

import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.spi.TypeConfiguration;

/**
 * Array intersects function that uses the PostgreSQL {@code &&} operator.
 */
public class ArrayIntersectsOperatorFunction extends ArrayIntersectsUnnestFunction {

	public ArrayIntersectsOperatorFunction(boolean nullable, TypeConfiguration typeConfiguration) {
		super( nullable, typeConfiguration );
	}

	@Override
	public void render(
			SqlAppender sqlAppender,
			List<? extends SqlAstNode> sqlAstArguments,
			ReturnableType<?> returnType, SqlAstTranslator<?> walker) {
		if ( nullable ) {
			super.render( sqlAppender, sqlAstArguments, returnType, walker );
		}
		else {
			final Expression haystackExpression = (Expression) sqlAstArguments.get( 0 );
			final Expression needleExpression = (Expression) sqlAstArguments.get( 1 );
			ArrayHelper.renderEnumArrayLiteral( sqlAppender, haystackExpression, walker, false,
					SqlAstNodeRenderingMode.DEFAULT );
			sqlAppender.append( "&&" );
			ArrayHelper.renderEnumArrayLiteral( sqlAppender, needleExpression, walker, false,
					SqlAstNodeRenderingMode.DEFAULT );
		}
	}
}
