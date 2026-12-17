package org.hibernate.sql.ast.spi.query.expression;

import java.util.List;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;

/// A SQL template with an expression for each unquoted parameter marker.
/// The translator renders the arguments in place, in JDBC parameter order.
public record ParameterizedSqlExpression(
		String template,
		List<? extends Expression> arguments,
		JdbcMappingContainer expressionType
) implements SelfRenderingExpression {
	@Override
	public JdbcMappingContainer getExpressionType() {
		return expressionType;
	}

	@Override
	public void renderToSql(
			SqlAppender appender,
			SqlAstTranslator<?> walker,
			SessionFactoryImplementor factory
	) {
		int start = 0;
		for ( var argument : arguments ) {
			final int marker = indexOfParameter( template, start );
			if ( marker < 0 ) {
				throw new IllegalArgumentException( "Missing parameter in SQL template: " + template );
			}
			appender.append( template, start, marker );
			argument.accept( walker );
			start = marker + 1;
		}
		appender.append( template, start, template.length() );
	}

	/// Locate the next JDBC parameter, skipping quoted literals and identifiers.
	public static int indexOfParameter(String fragment, int start) {
		char quote = 0;
		for ( int i = start; i < fragment.length(); i++ ) {
			final char c = fragment.charAt( i );
			if ( quote != 0 ) {
				if ( c == quote ) {
					quote = 0;
				}
			}
			else if ( c == '\'' || c == '"' ) {
				quote = c;
			}
			else if ( c == '?' ) {
				return i;
			}
		}
		return -1;
	}
}
