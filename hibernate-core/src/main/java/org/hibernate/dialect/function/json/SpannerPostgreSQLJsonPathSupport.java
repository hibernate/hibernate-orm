package org.hibernate.dialect.function.json;

import java.util.List;

import jakarta.annotation.Nullable;
import org.hibernate.QueryException;
import org.hibernate.dialect.Dialect;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JsonPathPassingClause;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;

/**
 * Shared SQL rendering helpers for Spanner PostgreSQL JSON path functions using
 * {@code #>} and {@code #>>}.
 */
final class SpannerPostgreSQLJsonPathSupport {

	private SpannerPostgreSQLJsonPathSupport() {
	}

	static List<JsonPathHelper.JsonPathElement> parseSimpleJsonPath(
			SqlAstNode jsonPathNode,
			SqlAstTranslator<?> walker) {
		final String jsonPath;
		try {
			if ( !( jsonPathNode instanceof Expression jsonPathExpression ) ) {
				throw new QueryException(
						"Can't emulate non-simple json path expression: " + jsonPathNode,
						(String) null
				);
			}
			jsonPath = walker.getLiteralValue( jsonPathExpression );
		}
		catch (Exception ex) {
			throw new QueryException(
					"Can't emulate non-simple json path expression: " + jsonPathNode,
					null,
					ex
			);
		}
		if ( jsonPath == null || jsonPath.isEmpty() ) {
			throw new QueryException(
					"Can't emulate non-simple json path expression: " + jsonPath,
					(String) null
			);
		}
		return JsonPathHelper.parseJsonPathElements( jsonPath );
	}

	static boolean isJsonType(Expression expression) {
		final JdbcMappingContainer expressionType = expression.getExpressionType();
		return expressionType != null && expressionType.getSingleJdbcMapping().getJdbcType().isJson();
	}

	static void appendJsonbDocument(
			SqlAppender sqlAppender,
			Expression jsonDocument,
			boolean isJsonType,
			SqlAstTranslator<?> walker) {
		if ( !isJsonType ) {
			sqlAppender.appendSql( "cast(" );
			jsonDocument.accept( walker );
			sqlAppender.appendSql( " as jsonb)" );
		}
		else {
			sqlAppender.appendSql( '(' );
			jsonDocument.accept( walker );
			sqlAppender.appendSql( ')' );
		}
	}

	static void appendPathArray(
			SqlAppender sqlAppender,
			List<JsonPathHelper.JsonPathElement> jsonPathElements,
			@Nullable JsonPathPassingClause passingClause,
			SqlAstTranslator<?> walker) {
		if ( jsonPathElements.isEmpty() ) {
			sqlAppender.appendSql( "'{}'::text[]" );
			return;
		}
		final Dialect dialect = walker.getSessionFactory().getJdbcServices().getDialect();
		sqlAppender.appendSql( "array[" );
		char separator = 0;
		for ( JsonPathHelper.JsonPathElement element : jsonPathElements ) {
			if ( separator != 0 ) {
				sqlAppender.appendSql( separator );
			}
			if ( element instanceof JsonPathHelper.JsonAttribute attribute ) {
				dialect.getLiteralSupport().appendLiteral( sqlAppender, attribute.attribute() );
			}
			else if ( element instanceof JsonPathHelper.JsonParameterIndexAccess parameterIndexAccess ) {
				if ( passingClause == null ) {
					throw new QueryException(
							"JSON path [" + JsonPathHelper.toJsonPath( jsonPathElements )
									+ "] uses parameter [" + parameterIndexAccess.parameterName()
									+ "] that is not passed",
							(String) null
					);
				}
				final Expression expression = passingClause.getPassingExpressions()
						.get( parameterIndexAccess.parameterName() );
				if ( expression == null ) {
					throw new QueryException(
							"JSON path [" + JsonPathHelper.toJsonPath( jsonPathElements )
									+ "] uses parameter [" + parameterIndexAccess.parameterName()
									+ "] that is not passed",
							(String) null
					);
				}
				sqlAppender.appendSql( "cast(" );
				expression.accept( walker );
				sqlAppender.appendSql( " as text)" );
			}
			else {
				sqlAppender.appendSql( '\'' );
				sqlAppender.appendSql( ( (JsonPathHelper.JsonIndexAccess) element ).index() );
				sqlAppender.appendSql( '\'' );
			}
			separator = ',';
		}
		sqlAppender.appendSql( "]::text[]" );
	}
}
