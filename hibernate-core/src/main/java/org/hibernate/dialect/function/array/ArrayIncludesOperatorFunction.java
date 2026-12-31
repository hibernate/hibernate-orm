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
 * Special array includes implementation that uses the PostgreSQL {@code @>} operator.
 */
public class ArrayIncludesOperatorFunction extends ArrayIncludesUnnestFunction {

	public ArrayIncludesOperatorFunction(boolean nullable, TypeConfiguration typeConfiguration) {
		super( nullable, typeConfiguration );
	}

	@Override
	public void render(
			SqlAppender sqlAppender,
			List<? extends SqlAstNode> sqlAstArguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		final Expression haystackExpression = (Expression) sqlAstArguments.get( 0 );
		final Expression needleExpression = (Expression) sqlAstArguments.get( 1 );
		if ( nullable ) {
			super.render( sqlAppender, sqlAstArguments, returnType, walker );
		}
		else {
			ArrayHelper.renderEnumArrayLiteral( sqlAppender, haystackExpression, walker, false,
					SqlAstNodeRenderingMode.DEFAULT );
			sqlAppender.append( "@>" );
			ArrayHelper.renderEnumArrayLiteral( sqlAppender, needleExpression, walker, false,
					SqlAstNodeRenderingMode.DEFAULT );
		}
	}
}
