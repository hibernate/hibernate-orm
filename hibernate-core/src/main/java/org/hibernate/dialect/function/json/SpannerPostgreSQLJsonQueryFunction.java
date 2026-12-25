package org.hibernate.dialect.function.json;

import java.util.List;

import org.hibernate.QueryException;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.query.expression.JsonQueryEmptyBehavior;
import org.hibernate.sql.ast.spi.query.expression.JsonQueryErrorBehavior;
import org.hibernate.sql.ast.spi.query.expression.JsonQueryWrapMode;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.spi.TypeConfiguration;

/**
 * Spanner PostgreSQL {@code json_query} function implemented via {@code #>}.
 */
public class SpannerPostgreSQLJsonQueryFunction extends JsonQueryFunction {

	public SpannerPostgreSQLJsonQueryFunction(TypeConfiguration typeConfiguration) {
		super( typeConfiguration, true, false );
	}

	@Override
	protected void render(
			SqlAppender sqlAppender,
			JsonQueryArguments arguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		if ( arguments.errorBehavior() != null && arguments.errorBehavior() != JsonQueryErrorBehavior.ERROR ) {
			throw new QueryException( "Can't emulate on error clause on Spanner PostgreSQL", (String) null );
		}
		if ( arguments.emptyBehavior() != null && arguments.emptyBehavior() != JsonQueryEmptyBehavior.NULL ) {
			throw new QueryException( "Can't emulate on empty clause on Spanner PostgreSQL", (String) null );
		}

		final List<JsonPathHelper.JsonPathElement> jsonPathElements =
				SpannerPostgreSQLJsonPathSupport.parseSimpleJsonPath( arguments.jsonPath(), walker );

		final JsonQueryWrapMode wrapMode = arguments.wrapMode();
		if ( wrapMode == JsonQueryWrapMode.WITH_WRAPPER ) {
			sqlAppender.appendSql( "(select case when t.v is not null then jsonb_build_array(t.v) end from (select " );
			appendDocumentExtraction( sqlAppender, arguments, jsonPathElements, walker );
			sqlAppender.appendSql( " as v) t)" );
		}
		else if ( wrapMode == JsonQueryWrapMode.WITH_CONDITIONAL_WRAPPER ) {
			sqlAppender.appendSql( "(select case when t.v is null then null::jsonb when jsonb_typeof(t.v) in ('object','array') then t.v else jsonb_build_array(t.v) end from (select " );
			appendDocumentExtraction( sqlAppender, arguments, jsonPathElements, walker );
			sqlAppender.appendSql( " as v) t)" );
		}
		else {
			appendDocumentExtraction( sqlAppender, arguments, jsonPathElements, walker );
		}
	}

	private static void appendDocumentExtraction(
			SqlAppender sqlAppender,
			JsonQueryArguments arguments,
			List<JsonPathHelper.JsonPathElement> jsonPathElements,
			SqlAstTranslator<?> walker) {
		SpannerPostgreSQLJsonPathSupport.appendJsonbDocument(
				sqlAppender,
				arguments.jsonDocument(),
				arguments.isJsonType(),
				walker
		);
		if ( !jsonPathElements.isEmpty() ) {
			sqlAppender.appendSql( "#>" );
			SpannerPostgreSQLJsonPathSupport.appendPathArray(
					sqlAppender,
					jsonPathElements,
					arguments.passingClause(),
					walker
			);
		}
	}
}
