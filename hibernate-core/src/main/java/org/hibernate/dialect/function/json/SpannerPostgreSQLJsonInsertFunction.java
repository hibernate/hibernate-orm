package org.hibernate.dialect.function.json;

import java.util.List;

import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.sql.ast.spi.query.SqlAstTreeHelper.isNullLiteral;

/**
 * Spanner PostgreSQL {@code json_insert} function implemented via {@code #>} and {@code jsonb_insert}.
 */
public class SpannerPostgreSQLJsonInsertFunction extends AbstractJsonInsertFunction {

	public SpannerPostgreSQLJsonInsertFunction(TypeConfiguration typeConfiguration) {
		super( typeConfiguration );
	}

	@Override
	public void render(
			SqlAppender sqlAppender,
			List<? extends SqlAstNode> arguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> translator) {
		final Expression json = (Expression) arguments.get( 0 );
		final Expression jsonPath = (Expression) arguments.get( 1 );
		final SqlAstNode value = arguments.get( 2 );
		final List<JsonPathHelper.JsonPathElement> jsonPathElements =
				SpannerPostgreSQLJsonPathSupport.parseSimpleJsonPath( jsonPath, translator );

		sqlAppender.appendSql( "(select case when (t.d)#>t.p is not null then t.d else jsonb_insert(t.d,t.p," );
		if ( isNullLiteral( value ) ) {
			sqlAppender.appendSql( "'null'::jsonb" );
		}
		else {
			sqlAppender.appendSql( "coalesce(to_jsonb(" );
			value.accept( translator );
			if ( value instanceof Literal literal && literal.getJdbcMapping().getJdbcType().isString() ) {
				sqlAppender.appendSql( "::text" );
			}
			sqlAppender.appendSql( "),'null'::jsonb)" );
		}
		sqlAppender.appendSql( ",true) end from (select " );
		SpannerPostgreSQLJsonPathSupport.appendJsonbDocument(
				sqlAppender,
				json,
				SpannerPostgreSQLJsonPathSupport.isJsonType( json ),
				translator
		);
		sqlAppender.appendSql( " as d," );
		SpannerPostgreSQLJsonPathSupport.appendPathArray( sqlAppender, jsonPathElements, null, translator );
		sqlAppender.appendSql( " as p) t)" );
	}
}
