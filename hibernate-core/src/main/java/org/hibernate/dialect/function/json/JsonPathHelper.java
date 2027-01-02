package org.hibernate.dialect.function.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hibernate.QueryException;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JsonPathPassingClause;

public class JsonPathHelper {

	public static List<JsonPathElement> parseJsonPathElements(String jsonPath) {
		if ( jsonPath.isEmpty() || jsonPath.charAt( 0 ) != '$' ) {
			throw new QueryException( "Json path expression expression emulation only supports absolute paths i.e. must start with a '$' but got: " + jsonPath, (String) null );
		}
		final var jsonPathElements = new ArrayList<JsonPathElement>();
		int startIndex;
		int dotIndex;

		if ( jsonPath.length() > 1 ) {
			if ( jsonPath.charAt( 1 ) == '.' ) {
				startIndex = 2;
			}
			else {
				final int bracketEndIndex = jsonPath.indexOf( ']' );
				parseBracket( jsonPath, 1, bracketEndIndex, jsonPathElements );
				startIndex = bracketEndIndex + 2;
			}

			try {
				while ( ( dotIndex = jsonPath.indexOf( '.', startIndex ) ) != -1 ) {
					parseAttribute( jsonPath, startIndex, dotIndex, jsonPathElements );
					startIndex = dotIndex + 1;
				}
				if ( startIndex < jsonPath.length() ) {
					parseAttribute( jsonPath, startIndex, jsonPath.length(), jsonPathElements );
				}
			}
			catch (Exception ex) {
				throw new QueryException( "Can't emulate non-simple json path expression: " + jsonPath, null, ex );
			}
		}
		return jsonPathElements;
	}

	public static void appendJsonPathConcatPassingClause(
			SqlAppender sqlAppender,
			Expression jsonPathExpression,
			JsonPathPassingClause passingClause, SqlAstTranslator<?> walker) {
		appendJsonPathConcatenatedPassingClause( sqlAppender, jsonPathExpression, passingClause, walker, "concat", "," );
	}

	public static void appendJsonPathDoublePipePassingClause(
			SqlAppender sqlAppender,
			Expression jsonPathExpression,
			JsonPathPassingClause passingClause,
			SqlAstTranslator<?> walker) {
		appendJsonPathConcatenatedPassingClause( sqlAppender, jsonPathExpression, passingClause, walker, "", "||" );
	}

	public static String inlinedJsonPathIncludingPassingClause(
			Expression jsonPathExpression,
			JsonPathPassingClause passingClause,
			SqlAstTranslator<?> walker) {
		return inlinedJsonPathIncludingPassingClause(
				walker.<String>getLiteralValue( jsonPathExpression ),
				passingClause,
				walker
		);
	}

	public static String inlinedJsonPathIncludingPassingClause(
			String jsonPath,
			JsonPathPassingClause passingClause,
			SqlAstTranslator<?> walker) {
		// The result is a plain JSON path, not SQL, so no SQL escaping must happen here.
		// Callers are responsible for rendering the result as SQL string literal.
		for ( Map.Entry<String, Expression> entry : passingClause.getPassingExpressions().entrySet() ) {
			jsonPath = jsonPath.replace(
					"$" + entry.getKey(),
					String.valueOf( walker.<Object>getLiteralValue( entry.getValue() ) )
			);
		}
		return jsonPath;
	}

	public static void appendInlinedJsonPathIncludingPassingClause(
			SqlAppender sqlAppender,
			String prefix,
			Expression jsonPathExpression,
			JsonPathPassingClause passingClause,
			SqlAstTranslator<?> walker) {
		final String jsonPath = walker.getLiteralValue( jsonPathExpression );
		final String[] parts = StringHelper.split( "$", jsonPath );
		sqlAppender.appendSql( '\'' );
		sqlAppender.appendSql( prefix );
		final int start;
		if ( jsonPath.charAt( 0 ) == '$' ) {
			start = 1;
			sqlAppender.appendSql( '$' );
			sqlAppender.appendLiteralContent( parts[0] );
		}
		else {
			start = 0;
		}
		for ( int i = start; i < parts.length; i++ ) {
			final String part = parts[i];

			final int parameterNameEndIndex = indexOfNonIdentifier( part, 0 );
			final String parameterName = part.substring( 0, parameterNameEndIndex );
			final Expression expression = passingClause.getPassingExpressions().get( parameterName );
			if ( expression == null ) {
				throw new QueryException( "JSON path [" + jsonPath + "] uses parameter [" + parameterName + "] that is not passed", (String) null );
			}
			appendJsonPassingLiteralValue( sqlAppender, walker.getLiteralValue( expression ) );
			sqlAppender.appendLiteralContent( part.substring( parameterNameEndIndex ) );
		}
		sqlAppender.appendSql( '\'' );
	}

	public static void appendJsonPassingLiteralValue(SqlAppender sqlAppender, Object literalValue) {
		sqlAppender.appendLiteralContent( String.valueOf( literalValue ) );
	}

	private static void appendJsonPathConcatenatedPassingClause(
			SqlAppender sqlAppender,
			Expression jsonPathExpression,
			JsonPathPassingClause passingClause,
			SqlAstTranslator<?> walker,
			String concatStart,
			String concatCombine) {
		final String jsonPath = walker.getLiteralValue( jsonPathExpression );
		final String[] parts = StringHelper.split( "$", jsonPath );
		sqlAppender.appendSql( concatStart );
		final int start;
		String separator = "(";
		if ( jsonPath.charAt( 0 ) == '$' ) {
			start = 1;
			sqlAppender.appendSql( separator );
			sqlAppender.appendSql( "'$'" );
			sqlAppender.appendSql( concatCombine );
			sqlAppender.appendLiteral( parts[0] );
			separator = concatCombine;
		}
		else {
			start = 0;
		}
		for ( int i = start; i < parts.length; i++ ) {
			final String part = parts[i];
			sqlAppender.appendSql( separator );

			final int parameterNameEndIndex = indexOfNonIdentifier( part, 0 );
			final String parameterName = part.substring( 0, parameterNameEndIndex );
			final Expression expression = passingClause.getPassingExpressions().get( parameterName );
			if ( expression == null ) {
				throw new QueryException( "JSON path [" + jsonPath + "] uses parameter [" + parameterName + "] that is not passed", (String) null );
			}
			expression.accept( walker );
			sqlAppender.appendSql( ',' );
			sqlAppender.appendLiteral( part.substring( parameterNameEndIndex ) );
			separator = concatCombine;
		}
		sqlAppender.appendSql( ')' );
	}

	private static void parseAttribute(String jsonPath, int startIndex, int endIndex, ArrayList<JsonPathElement> jsonPathElements) {
		final int bracketIndex = jsonPath.indexOf( '[', startIndex );
		if ( bracketIndex != -1 && bracketIndex < endIndex ) {
			jsonPathElements.add( new JsonAttribute( jsonPath.substring( startIndex, bracketIndex ) ) );
			parseBracket( jsonPath, bracketIndex, endIndex, jsonPathElements );
		}
		else {
			jsonPathElements.add( new JsonAttribute( jsonPath.substring( startIndex, endIndex ) ) );
		}
	}

	private static void parseBracket(String jsonPath, int bracketStartIndex, int endIndex, ArrayList<JsonPathElement> jsonPathElements) {
		if ( jsonPath.charAt( bracketStartIndex ) != '[' ) {
			throw new QueryException( "Can't emulate non-simple json path expression: " + jsonPath, (String) null );
		}
		final int bracketEndIndex = jsonPath.lastIndexOf( ']', endIndex );
		if ( bracketEndIndex < bracketStartIndex ) {
			throw new QueryException( "Can't emulate non-simple json path expression: " + jsonPath, (String) null );
		}
		final int contentStartIndex = indexOfNonWhitespace( jsonPath, bracketStartIndex + 1 );
		final int contentEndIndex = lastIndexOfWhitespace( jsonPath, bracketEndIndex - 1 );
		if ( jsonPath.charAt( contentStartIndex ) == '$' ) {
			jsonPathElements.add( new JsonParameterIndexAccess( jsonPath.substring( contentStartIndex + 1, contentEndIndex ) ) );
		}
		else {
			final int index = Integer.parseInt( jsonPath, contentStartIndex, contentEndIndex, 10 );
			jsonPathElements.add( new JsonIndexAccess( index ) );
		}
	}

	public static int indexOfNonIdentifier(String jsonPath, int i) {
		while ( i < jsonPath.length() && Character.isJavaIdentifierPart( jsonPath.charAt( i ) ) ) {
			i++;
		}
		return i;
	}

	private static int indexOfNonWhitespace(String jsonPath, int i) {
		while ( i < jsonPath.length() && Character.isWhitespace( jsonPath.charAt( i ) ) ) {
			i++;
		}
		return i;
	}

	private static int lastIndexOfWhitespace(String jsonPath, int i) {
		while ( i > 0 && Character.isWhitespace( jsonPath.charAt( i ) ) ) {
			i--;
		}
		return i + 1;
	}

	public static void inlinePassingClause(
			List<JsonPathElement> jsonPathElements,
			JsonPathPassingClause passingClause,
			SqlAstTranslator<?> walker) {
		for ( int i = 0; i < jsonPathElements.size(); i++ ) {
			final JsonPathElement jsonPathElement = jsonPathElements.get( i );
			if ( jsonPathElement instanceof JsonParameterIndexAccess parameterIndexAccess ) {
				final Expression expression = passingClause.getPassingExpressions()
						.get( parameterIndexAccess.parameterName() );
				if ( expression == null ) {
					throw new QueryException( "JSON path [" + toJsonPath( jsonPathElements ) + "] uses parameter [" + parameterIndexAccess.parameterName() + "] that is not passed", (String) null );
				}
				final Object literalValue = walker.getLiteralValue( expression );
				jsonPathElements.set(
						i,
						new JsonIndexAccess( toArrayIndex( jsonPathElements, parameterIndexAccess, literalValue ) )
				);
			}
		}
	}

	private static int toArrayIndex(
			List<JsonPathElement> jsonPathElements,
			JsonParameterIndexAccess parameterIndexAccess,
			Object literalValue) {
		if ( literalValue instanceof Integer || literalValue instanceof Short || literalValue instanceof Byte ) {
			return ( (Number) literalValue ).intValue();
		}
		else if ( literalValue instanceof Long longValue && longValue == longValue.intValue() ) {
			return longValue.intValue();
		}
		else {
			throw new QueryException(
					"Can't emulate non-simple json path expression: " + toJsonPath( jsonPathElements )
					+ " (value [" + literalValue + "] passed as parameter [" + parameterIndexAccess.parameterName()
					+ "] is not a valid array index)"
			);
		}
	}

	public static String toJsonPath(List<JsonPathElement> pathElements) {
		return toJsonPath( pathElements, 0, pathElements.size() );
	}

	public static String toJsonPath(List<JsonPathElement> pathElements, int start, int end) {
		final var jsonPath = new StringBuilder();
		jsonPath.append( "$" );
		for ( int i = start; i < end; i++ ) {
			final JsonPathElement jsonPathElement = pathElements.get( i );
			if ( jsonPathElement instanceof JsonAttribute pathAttribute ) {
				jsonPath.append( '.' );
				jsonPath.append( pathAttribute.attribute() );
			}
			else if ( jsonPathElement instanceof JsonParameterIndexAccess parameterIndexAccess ) {
				jsonPath.append( "[$" );
				jsonPath.append( parameterIndexAccess.parameterName() );
				jsonPath.append( "]" );
			}
			else {
				assert jsonPathElement instanceof JsonIndexAccess;
				jsonPath.append( "[" );
				jsonPath.append( ( (JsonIndexAccess) jsonPathElement ).index() );
				jsonPath.append( "]" );
			}
		}
		return jsonPath.toString();
	}

	public sealed interface JsonPathElement {}
	public record JsonAttribute(String attribute) implements JsonPathElement {}
	public record JsonIndexAccess(int index) implements JsonPathElement {}
	public record JsonParameterIndexAccess(String parameterName) implements JsonPathElement {}
}
