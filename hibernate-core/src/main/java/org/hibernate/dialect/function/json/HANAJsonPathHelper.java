package org.hibernate.dialect.function.json;

import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;

/// Adapts JSON paths to the syntax which HANA supports.
///
/// HANA does not support quoted member names after a dot, i.e. `$."a b"`, and silently
/// finds no match for such a path. It does support the equivalent bracket notation `$["a b"]`.
///
/// @author Steve Ebersole
public final class HANAJsonPathHelper {

	private HANAJsonPathHelper() {
	}

	/// Returns the given path expression, or a literal with the adapted path if the path has to be adapted.
	static Expression toHANAJsonPath(Expression jsonPathExpression, SqlAstTranslator<?> walker) {
		final String jsonPath = walker.getLiteralValue( jsonPathExpression );
		final String hanaJsonPath = toHANAJsonPath( jsonPath );
		return hanaJsonPath.equals( jsonPath )
				? jsonPathExpression
				: new QueryLiteral<>(
						hanaJsonPath,
						walker.getSessionFactory().getTypeConfiguration().getBasicTypeForJavaType( String.class )
				);
	}

	/// Replaces quoted member names after a dot with the equivalent bracket notation.
	public static String toHANAJsonPath(String jsonPath) {
		if ( !jsonPath.contains( ".\"" ) ) {
			return jsonPath;
		}
		final var result = new StringBuilder( jsonPath.length() + 2 );
		int index = 0;
		while ( index < jsonPath.length() ) {
			final char c = jsonPath.charAt( index );
			final boolean quotedMember = jsonPath.startsWith( ".\"", index );
			if ( quotedMember || c == '"' || c == '\'' ) {
				final int quoteStart = quotedMember ? index + 1 : index;
				final int quoteEnd = findClosingQuote( jsonPath, quoteStart );
				if ( quoteEnd == -1 ) {
					// Leave it up to the database to report the malformed path
					return jsonPath;
				}
				if ( quotedMember ) {
					result.append( '[' );
				}
				result.append( jsonPath, quoteStart, quoteEnd + 1 );
				if ( quotedMember ) {
					result.append( ']' );
				}
				index = quoteEnd + 1;
			}
			else {
				result.append( c );
				index++;
			}
		}
		return result.toString();
	}

	private static int findClosingQuote(String jsonPath, int quoteStart) {
		final char quote = jsonPath.charAt( quoteStart );
		for ( int i = quoteStart + 1; i < jsonPath.length(); i++ ) {
			final char c = jsonPath.charAt( i );
			if ( c == '\\' ) {
				// Skip the escaped character
				i++;
			}
			else if ( c == quote ) {
				return i;
			}
		}
		return -1;
	}
}
