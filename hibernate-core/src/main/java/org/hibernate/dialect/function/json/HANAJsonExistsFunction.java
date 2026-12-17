package org.hibernate.dialect.function.json;

import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JsonExistsErrorBehavior;
import org.hibernate.sql.ast.spi.query.expression.JsonPathPassingClause;
import org.hibernate.type.spi.TypeConfiguration;

/**
 * SAP HANA json_exists function.
 */
public class HANAJsonExistsFunction extends JsonExistsFunction {

	public HANAJsonExistsFunction(TypeConfiguration typeConfiguration) {
		// HANA requires the JSON path to be a literal
		super( typeConfiguration, false, false );
	}

	@Override
	protected void render(
			SqlAppender sqlAppender,
			JsonExistsArguments arguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		sqlAppender.appendSql( "json_query(" );
		arguments.jsonDocument().accept( walker );
		sqlAppender.appendSql( ',' );
		final Expression jsonPath = HANAJsonPathHelper.toHANAJsonPath( arguments.jsonPath(), walker );
		final JsonPathPassingClause passingClause = arguments.passingClause();
		if ( passingClause == null ) {
			sqlAppender.appendLiteral( walker.getLiteralValue( jsonPath ) );
		}
		else {
			JsonPathHelper.appendInlinedJsonPathIncludingPassingClause(
					sqlAppender,
					"",
					jsonPath,
					passingClause,
					walker
			);
		}

		final JsonExistsErrorBehavior errorBehavior = arguments.errorBehavior();
		if ( errorBehavior != null && errorBehavior != JsonExistsErrorBehavior.FALSE ) {
			if ( errorBehavior == JsonExistsErrorBehavior.TRUE ) {
				sqlAppender.appendSql( " empty object on error" );
			}
			else {
				sqlAppender.appendSql( " error on error" );
			}
		}
		sqlAppender.appendSql( ") is not null" );
	}
}
