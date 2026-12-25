package org.hibernate.dialect.function.array;

import java.util.Collection;

import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.FunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.BasicPluralType;

public class ArrayHelper {
	public static boolean isNullable(Expression expression) {
		if ( expression instanceof FunctionExpression functionExpression ) {
			// An array function literal is never null
			return !"array".equals( functionExpression.getFunctionName() );
		}
		return true;
	}

	static void renderEnumArrayLiteral(
			SqlAppender sqlAppender,
			Expression expression,
			SqlAstTranslator<?> walker,
			boolean emptyOnly,
			SqlAstNodeRenderingMode renderingMode) {
		if ( expression instanceof Literal literal
				&& literal.getJdbcMapping() instanceof BasicPluralType<?, ?> pluralType
				&& pluralType.getElementType().getJavaTypeDescriptor().getJavaTypeClass().isEnum()
				&& ( !emptyOnly || isEmpty( literal.getLiteralValue() ) ) ) {
			sqlAppender.append( "cast(" );
			render( expression, walker, renderingMode );
			sqlAppender.append( " as " );
			sqlAppender.append( DdlTypeHelper.getCastTypeName(
					pluralType,
					walker.getSessionFactory().getTypeConfiguration()
			) );
			sqlAppender.append( ')' );
		}
		else {
			render( expression, walker, renderingMode );
		}
	}

	private static void render(
			Expression expression,
			SqlAstTranslator<?> walker,
			SqlAstNodeRenderingMode renderingMode) {
		if ( renderingMode == SqlAstNodeRenderingMode.DEFAULT ) {
			expression.accept( walker );
		}
		else {
			walker.render( expression, renderingMode );
		}
	}

	private static boolean isEmpty(Object value) {
		return value instanceof Collection<?> collection && collection.isEmpty()
				|| value instanceof Object[] array && array.length == 0;
	}
}
