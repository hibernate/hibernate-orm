package org.hibernate.dialect.function.json;

import java.util.List;

import org.hibernate.QueryException;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.query.expression.JsonValueEmptyBehavior;
import org.hibernate.sql.ast.spi.query.expression.JsonValueErrorBehavior;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.spi.TypeConfiguration;

/**
 * Spanner PostgreSQL {@code json_value} function implemented via {@code #>>}.
 */
public class SpannerPostgreSQLJsonValueFunction extends JsonValueFunction {

	public SpannerPostgreSQLJsonValueFunction(TypeConfiguration typeConfiguration) {
		super( typeConfiguration, true, false );
	}

	@Override
	protected void render(
			SqlAppender sqlAppender,
			JsonValueArguments arguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		if ( arguments.errorBehavior() != null && arguments.errorBehavior() != JsonValueErrorBehavior.ERROR ) {
			throw new QueryException( "Can't emulate on error clause on Spanner PostgreSQL", (String) null );
		}
		if ( arguments.emptyBehavior() != null && arguments.emptyBehavior() != JsonValueEmptyBehavior.NULL ) {
			throw new QueryException( "Can't emulate on empty clause on Spanner PostgreSQL", (String) null );
		}

		final CastTarget returningType = arguments.returningType();
		if ( returningType != null && returningType.getJdbcMapping().getJdbcType().isBinary() ) {
			throw new QueryException( "Can't emulate returning binary clause on Spanner PostgreSQL", (String) null );
		}

		final List<JsonPathHelper.JsonPathElement> jsonPathElements =
				SpannerPostgreSQLJsonPathSupport.parseSimpleJsonPath( arguments.jsonPath(), walker );

		if ( returningType != null ) {
			sqlAppender.appendSql( "cast(" );
		}
		SpannerPostgreSQLJsonPathSupport.appendJsonbDocument(
				sqlAppender,
				arguments.jsonDocument(),
				arguments.isJsonType(),
				walker
		);
		sqlAppender.appendSql( "#>>" );
		SpannerPostgreSQLJsonPathSupport.appendPathArray(
				sqlAppender,
				jsonPathElements,
				arguments.passingClause(),
				walker
		);
		if ( returningType != null ) {
			sqlAppender.appendSql( " as " );
			returningType.accept( walker );
			sqlAppender.appendSql( ')' );
		}
	}
}
