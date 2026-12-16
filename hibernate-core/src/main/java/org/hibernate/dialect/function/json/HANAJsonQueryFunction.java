package org.hibernate.dialect.function.json;

import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.spi.TypeConfiguration;

/// HANA json_query function.
///
/// @author Steve Ebersole
public class HANAJsonQueryFunction extends JsonQueryFunction {

	public HANAJsonQueryFunction(TypeConfiguration typeConfiguration) {
		// HANA requires the JSON path to be a literal
		super( typeConfiguration, false, false );
	}

	@Override
	protected void render(
			SqlAppender sqlAppender,
			JsonQueryArguments arguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		super.render(
				sqlAppender,
				new JsonQueryArguments(
						arguments.jsonDocument(),
						HANAJsonPathHelper.toHANAJsonPath( arguments.jsonPath(), walker ),
						arguments.isJsonType(),
						arguments.passingClause(),
						arguments.wrapMode(),
						arguments.errorBehavior(),
						arguments.emptyBehavior()
				),
				returnType,
				walker
		);
	}
}
