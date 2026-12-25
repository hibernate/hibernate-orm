package org.hibernate.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.function.Predicate;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.identifier.spi.IdentifierSupport;
import org.hibernate.type.spi.TypeConfiguration;

import static java.lang.Boolean.parseBoolean;
import static java.lang.Character.isLetter;
import static org.hibernate.internal.util.StringHelper.WHITESPACE;
import static org.hibernate.internal.util.collections.ArrayHelper.contains;

/**
 * Parses SQL fragments specified in mapping documents. The SQL fragment
 * should be written in the native SQL dialect of the target database,
 * with the following special exceptions:
 * <ul>
 *     <li>any backtick-quoted identifier, for example {@code `hello`},
 *     is interpreted as a quoted identifier and re-quoted using the
 *     {@linkplain Dialect#quote native quoted identifier syntax} of
 *     the database, and</li>
 *     <li>the literal identifiers {@code true} and {@code false} are
 *     interpreted as literal boolean values, and replaced with
 *     {@linkplain Dialect#toBooleanValueString dialect-specific
 *     literal values}.
 *     </li>
 * </ul>
 *
 * @implNote This is based on a simple scanner-based state machine.
 *           It is NOT in any way, shape, nor form, a parser, since
 *           we simply cannot recognize the syntax of every dialect
 *           of SQL we support.
 *
 * @author Gavin King
 */
public final class Template {

	private static final Set<String> KEYWORDS = Set.of(
			"and",
			"or",
			"not",
			"like",
			"escape",
			"is",
			"in",
			"between",
			"null",
			"select",
			"distinct",
			"from",
			"join",
			"inner",
			"outer",
			"left",
			"right",
			"on",
			"where",
			"having",
			"group",
			"order",
			"by",
			"desc",
			"asc",
			"limit",
			"any",
			"some",
			"exists",
			"all",
			"union",
			"minus",
			"except",
			"intersect",
			"partition");
	private static final Set<String> BEFORE_TABLE_KEYWORDS
			= Set.of("from", "join");
	private static final Set<String> FUNCTION_KEYWORDS
			= Set.of("as", "leading", "trailing", "from", "case", "when", "then", "else", "end");
	private static final Set<String> FUNCTION_WITH_FROM_KEYWORDS
			= Set.of("extract", "trim");
	private static final Set<String> SOFT_KEYWORDS
			= Set.of("date", "time");
	private static final Set<String> LITERAL_PREFIXES
			= Set.of("n", "x", "varbyte", "bx", "bytea", "date", "time", "timestamp", "zone");
	private static final Set<String> FETCH_BIGRAMS
			= Set.of("first", "next");
	private static final Set<String> CURRENT_BIGRAMS
			= Set.of("date", "time", "timestamp");

	private static final String PUNCTUATION = "=><!+-*/()',|&`";
	// Punctuation which is usually left as part of a token, since the
	// recognition of qualified names, named parameters, and the like
	// depends on it, but which does delimit a token when we're looking
	// for references to a given list of columns
	private static final String OTHER_PUNCTUATION = ".:[]%^~?;@#{}\\";

	public static final String TEMPLATE = "{@}";

	private Template() {}

	/**
	 * Takes the custom SQL expression used to read a column and interpolates the default
	 * {@linkplain #TEMPLATE placeholder value}, which is {@value #TEMPLATE}, using it to
	 * qualify every reference to one of the given columns. No other identifier occurring
	 * in the expression is qualified.
	 * <p>
	 * An occurrence of the name of a column is not a reference to the column if it occurs
	 * in a quoted string, as part of a longer identifier, as part of a qualified name, or
	 * as the name of a function.
	 * <p>
	 * As usual, any backtick-quoted identifier is re-quoted using the native quoted
	 * identifier syntax of the database.
	 *
	 * @param fragment The SQL expression into which to interpolate the placeholder value
	 * @param dialect The dialect to apply
	 * @param columnNames The names of the columns, quoted using the native quoted
	 *                    identifier syntax of the database where necessary
	 * @return The rendered SQL fragment
	 *
	 * @since 8.1
	 */
	public static @Nonnull String renderTransformerReadFragment(
			@Nonnull String fragment,
			@Nonnull Dialect dialect,
			@Nonnull String... columnNames) {
		return renderTemplate( fragment, TEMPLATE, dialect, null, columnNames );
	}

	/**
	 * @deprecated Use {@link #renderTransformerReadFragment(String, Dialect, String...)},
	 *             since this operation replaces every occurrence of the name of a column,
	 *             even in a quoted string, or as part of a longer identifier.
	 */
	@Deprecated(since = "8.1", forRemoval = true)
	public static String renderTransformerReadFragment(
			String fragment,
			String... columnNames) {
		for ( String columnName : columnNames ) {
			fragment = fragment.replace( columnName, TEMPLATE + '.' + columnName );
		}
		return fragment;
	}

	/**
	 * Takes the SQL fragment provided in the mapping attribute and interpolates the default
	 * {@linkplain #TEMPLATE placeholder value}, which is {@value #TEMPLATE}, using it to
	 * qualify every unqualified column name.
	 * <p>
	 * Handles subselects, quoted identifiers, quoted strings, expressions, SQL functions,
	 * named parameters, literals.
	 *
	 * @param sql The SQL string into which to interpolate the placeholder value
	 * @param dialect The dialect to apply
	 * @return The rendered SQL fragment
	 */
	public static String renderWhereStringTemplate(
			String sql,
			Dialect dialect,
			TypeConfiguration typeConfiguration) {
		return renderWhereStringTemplate( sql, TEMPLATE, dialect, typeConfiguration );
	}

	/**
	 * Takes the SQL fragment provided in the mapping attribute and interpolates the given
	 * alias, using it to qualify every unqualified column name.
	 * <p>
	 * Handles subselects, quoted identifiers, quoted strings, expressions, SQL functions,
	 * named parameters, literals.
	 *
	 * @param sql The SQL string into which to interpolate the alias value
	 * @param alias The alias to be interpolated into the SQL
	 * @param dialect The dialect to apply
	 * @return The rendered SQL fragment
	 */
	public static String renderWhereStringTemplate(
			String sql,
			String alias,
			Dialect dialect,
			TypeConfiguration typeConfiguration) {
		return renderTemplate( sql, alias, dialect, typeConfiguration, null );
	}

	/**
	 * @param columnNames The names of the columns to qualify, or {@code null} if
	 *                    every unqualified column name should be qualified
	 */
	private static @Nonnull String renderTemplate(
			@Nonnull String sql,
			@Nonnull String alias,
			@Nonnull Dialect dialect,
			@Nullable TypeConfiguration typeConfiguration,
			@Nullable String[] columnNames) {

		// IMPL NOTE: The basic process here is to tokenize the incoming string and to iterate over each token
		//		in turn. As we process each token, we set a series of flags used to indicate the type of context in
		// 		which the tokens occur. Depending on the state of those flags, we decide whether we need to qualify
		//		identifier references.

		// WARNING TO MAINTAINERS: This is a simple scanner-based state machine. Please don't attempt to turn it into
		//      a parser for SQL, no matter how "special" your case is. What I mean by this is: don't write code which
		//      attempts to recognize the grammar of SQL, not even little bits of SQL. Previous "enhancements" to this
		//      function did not respect this concept and resulted in code which was fragile and unmaintainable. If
		//      lookahead is truly necessary, use lookPastBlankTokens() with the pre-tokenized list.

		final var identifierSupport = dialect.getIdentifierSupport();
		// When we're given the names of the columns to qualify, every
		// punctuation character delimits a token, and so an unquoted
		// identifier is always a token by itself
		final String symbols = PUNCTUATION + WHITESPACE
				+ identifierSupport.openQuote() + identifierSupport.closeQuote()
				+ ( columnNames == null ? "" : OTHER_PUNCTUATION );

		// Tokenize the entire SQL string once into a list so that lookahead is O(1) indexed
		// access rather than the O(N) re-scan that StringTokenizer.countTokens() performs.
		final var raw = new StringTokenizer( sql, symbols, true );
		final var tokens = new ArrayList<String>();
		while ( raw.hasMoreTokens() ) {
			tokens.add( raw.nextToken() );
		}
		final int tokenCount = tokens.size();
		final var result = new StringBuilder();

		boolean quoted = false;
		boolean quotedIdentifier = false;
		boolean beforeTable = false;
		boolean inFromClause = false;
		boolean afterFromTable = false;
		boolean afterCastAs = false;
		boolean afterFetch = false;
		boolean afterCurrent = false;
		int inExtractOrTrim = -1;
		int inCast = -1;
		int nestingLevel = 0;

		String previousToken = null;
		for ( int i = 0; i < tokenCount; i++ ) {
			String token = tokens.get(i);
			String lcToken = token.toLowerCase(Locale.ROOT);
			final int nextIndex = i + 1;
			final String nextToken = nextIndex < tokenCount ? tokens.get(nextIndex) : null;

			boolean isQuoteCharacter = false;

			if ( !quotedIdentifier && "'".equals(token) ) {
				quoted = !quoted;
				isQuoteCharacter = true;
			}

			if ( !quoted ) {
				final boolean isOpenQuote;
				if ( "`".equals(token) ) {
					isOpenQuote = !quotedIdentifier;
					token = lcToken = isOpenQuote
							? Character.toString( identifierSupport.openQuote() )
							: Character.toString( identifierSupport.closeQuote() );
					quotedIdentifier = isOpenQuote;
					isQuoteCharacter = true;
				}
				else if ( !quotedIdentifier && identifierSupport.openQuote()==token.charAt(0) ) {
					isOpenQuote = true;
					quotedIdentifier = true;
					isQuoteCharacter = true;
				}
				else if ( quotedIdentifier && identifierSupport.closeQuote()==token.charAt(0) ) {
					quotedIdentifier = false;
					isQuoteCharacter = true;
					isOpenQuote = false;
				}
				else {
					isOpenQuote = false;
				}
				if ( isOpenQuote
						&& !inFromClause // don't want to append alias to tokens inside the FROM clause
						&& !endsWithDot( previousToken )
						&& ( columnNames == null
								|| isQuotedColumn( tokens, i, identifierSupport, columnNames ) ) ) {
					result.append( alias ).append( '.' );
				}
			}

			final boolean isWhitespace = token.isBlank();

			// handle bigrams here
			final boolean wasAfterFetch = afterFetch;
			afterFetch = afterFetch && isWhitespace;
			final boolean wasAfterCurrent = afterCurrent;
			afterCurrent = afterCurrent && isWhitespace;

			final String processedToken;
			final boolean isQuoted =
					quoted || quotedIdentifier || isQuoteCharacter;
			if ( isQuoted || isWhitespace ) {
				processedToken = token;
			}
			else if ( columnNames != null ) {
				// we were given the names of the columns to qualify,
				// so there's no need to guess which tokens are columns
				final boolean isColumn =
						contains( columnNames, token )
							// not part of a qualified name
							&& !endsWithDot( previousToken )
							// not the name of a function
							&& !isFunctionCall( nextToken, tokens, nextIndex );
				processedToken = isColumn ? alias + '.' + token : token;
			}
			else if ( beforeTable ) {
				processedToken = token;
				beforeTable = false;
				afterFromTable = true;
			}
			else if ( afterFromTable ) {
				afterFromTable = "as".equals(lcToken);
				processedToken = token;
			}
			else if ( "(".equals(lcToken) ) {
				nestingLevel ++;
				processedToken = token;
			}
			else if ( ")".equals(lcToken) ) {
				nestingLevel --;
				if ( nestingLevel == inExtractOrTrim ) {
					inExtractOrTrim = -1;
				}
				if ( nestingLevel == inCast ) {
					inCast = -1;
					afterCastAs = false;
				}
				processedToken = token;
			}
			else if ( ",".equals(lcToken) ) {
				if ( inFromClause ) {
					beforeTable = true;
				}
				processedToken = token;
			}
			else if ( lcToken.length()==1 && symbols.contains(lcToken) ) {
				processedToken = token;
			}
			else if ( BEFORE_TABLE_KEYWORDS.contains(lcToken) ) {
				if ( inExtractOrTrim == -1 ) {
					beforeTable = true;
					inFromClause = true;
				}
				processedToken = token;
			}
			else if ( inFromClause || afterCastAs ) {
				// Don't want to append alias to:
				// 1. tokens inside the FROM clause
				// 2. type names after 'CAST(expression AS'
				processedToken = token;
			}
			else if ( isNamedParameter(token) ) {
				processedToken = token;
			}
			else if ( "as".equals( lcToken ) ) {
				processedToken = token;
				afterCastAs = inCast>-1;
			}
			else if ( isFetch( dialect, lcToken ) ) {
				processedToken = token;
				afterFetch = true;
			}
			else if ( wasAfterFetch && FETCH_BIGRAMS.contains( lcToken ) ) {
				processedToken = token;
			}
			else if ( isCurrent( lcToken, nextToken, tokens, nextIndex ) ) {
				processedToken = token;
				afterCurrent = true;
			}
			else if ( isBoolean( lcToken ) ) {
				processedToken = dialect.getLiteralSupport().toBooleanValueString( parseBoolean( token ) );
			}
			else if ( isFunctionCall( nextToken, tokens, nextIndex ) ) {
				if ( FUNCTION_WITH_FROM_KEYWORDS.contains( lcToken ) ) {
					inExtractOrTrim = nestingLevel;
				}
				if ( "cast".equals( lcToken ) ) {
					inCast = nestingLevel;
				}
				processedToken = token;
			}
			else if ( isAliasableIdentifier( token, lcToken, nextToken, tokens, nextIndex,
							wasAfterCurrent, dialect, typeConfiguration ) ) {
				processedToken = alias + '.' +  dialect.quote(token);
			}
			else {
				processedToken = token;
			}

			result.append( processedToken );

			//Yuck:
			if ( inFromClause
					&& KEYWORDS.contains( lcToken ) // "as" is not in KEYWORDS
					&& !BEFORE_TABLE_KEYWORDS.contains( lcToken ) ) {
				inFromClause = false;
			}

			previousToken = token;
		}

		return result.toString();
	}

	private static boolean isAliasableIdentifier(
			String token, String lcToken, String nextToken,
			List<String> tokens, int nextIndex,
			boolean wasAfterCurrent,
			Dialect dialect, TypeConfiguration typeConfiguration) {
		return isUnqualifiedIdentifier( token )
			&& !isKeyword( lcToken, wasAfterCurrent, dialect, typeConfiguration )
			&& !dialect.getKeywordSupport().isBareFunction( lcToken )
			&& !isLiteral( lcToken, nextToken, tokens, nextIndex );
	}

	/**
	 * Is the quoted identifier beginning at the given index one of the given column names?
	 *
	 * @param tokens the full pre-tokenized list
	 * @param openQuoteIndex the index of the token which opens the quoted identifier
	 * @param columnNames the column names, quoted using the given quote characters
	 */
	private static boolean isQuotedColumn(
			@Nonnull List<String> tokens, int openQuoteIndex,
			@Nonnull IdentifierSupport identifierSupport,
			@Nonnull String[] columnNames) {
		final char closeQuote = identifierSupport.closeQuote();
		final boolean backtick = "`".equals( tokens.get( openQuoteIndex ) );
		final var quotedName = new StringBuilder().append( identifierSupport.openQuote() );
		for ( int i = openQuoteIndex + 1; i < tokens.size(); i++ ) {
			final String token = tokens.get( i );
			if ( backtick ? "`".equals( token ) : closeQuote == token.charAt( 0 ) ) {
				quotedName.append( closeQuote );
				for ( String columnName : columnNames ) {
					if ( columnName.contentEquals( quotedName ) ) {
						return true;
					}
				}
				return false;
			}
			else {
				quotedName.append( token );
			}
		}
		return false;
	}

	private static boolean isFunctionCall(String nextToken, List<String> tokens, int nextIndex) {
		if ( nextToken == null ) {
			return false;
		}
		else {
			return nextToken.isBlank()
					? lookPastBlankTokens( tokens, nextIndex, "("::equals )
					: "(".equals( nextToken );
		}
	}

	private static boolean isCurrent(
			String lcToken, String nextToken,
			List<String> tokens, int nextIndex) {
		return "current".equals( lcToken )
			&& nextToken != null
			&& nextToken.isBlank()
			&& lookPastBlankTokens( tokens, nextIndex, CURRENT_BIGRAMS::contains );
	}

	private static boolean isFetch(Dialect dialect, String lcToken) {
		return "fetch".equals( lcToken )
			&& dialect.getKeywords().contains( "fetch" );
	}

	private static boolean endsWithDot(String token) {
		return token != null && token.endsWith( "." );
	}

	private static boolean isLiteral(
			String lcToken, String next,
			List<String> tokens, int nextIndex) {
		if ( next == null ) {
			return false;
		}
		else if ( LITERAL_PREFIXES.contains( lcToken ) ) {
			if ( next.isBlank() ) {
				// we need to look ahead in the token stream
				// to find the first non-blank token
				return lookPastBlankTokens( tokens, nextIndex,
						nextToken -> "'".equals(nextToken)
								|| lcToken.equals("time") && "with".equals(nextToken)
								|| lcToken.equals("timestamp") && "with".equals(nextToken)
								|| lcToken.equals("time") && "zone".equals(nextToken) );
			}
			else {
				return "'".equals(next);
			}
		}
		else {
			return false;
		}
	}

	/**
	 * Scan forward from {@code startIndex} in the pre-tokenized list, skipping blank tokens,
	 * and apply {@code check} to the first non-blank token found. Returns {@code false} if the
	 * end of the list is reached before a non-blank token is found.
	 *
	 * @param tokens the full pre-tokenized list
	 * @param startIndex the index to begin scanning from (inclusive)
	 * @param check the predicate to apply to the first non-blank token
	 */
	private static boolean lookPastBlankTokens(
			List<String> tokens, int startIndex, Predicate<String> check) {
		int i = startIndex;
		while ( i < tokens.size() && tokens.get(i).isBlank() ) {
			i++;
		}
		return i < tokens.size() && check.test( tokens.get(i).toLowerCase(Locale.ROOT) );
	}

	public static List<String> collectColumnNames(String sql, Dialect dialect, TypeConfiguration typeConfiguration) {
		return collectColumnNames( renderWhereStringTemplate( sql, dialect, typeConfiguration ) );
	}

	public static List<String> collectColumnNames(String template) {
		final List<String> names = new ArrayList<>();
		int begin = 0;
		int match;
		while ( ( match = template.indexOf(TEMPLATE, begin) ) >= 0 ) {
			final int start = match + TEMPLATE.length() + 1;
			for ( int loc = start;; loc++ ) {
				if ( loc == template.length() - 1 ) {
					names.add( template.substring( start ) );
					begin = template.length();
					break;
				}
				else {
					final char ch = template.charAt( loc );
					if ( PUNCTUATION.indexOf(ch) >= 0 || WHITESPACE.indexOf(ch) >= 0 ) {
						names.add( template.substring( start, loc ) );
						begin = loc;
						break;
					}
				}
			}
		}
		return names;
	}

	private static boolean isNamedParameter(String token) {
		return token.charAt(0) == ':';
	}

	private static boolean isKeyword(
			String lcToken,
			boolean afterCurrent,
			Dialect dialect,
			TypeConfiguration typeConfiguration) {
		if ( SOFT_KEYWORDS.contains( lcToken ) ) {
			// these can be column names on some databases
			// but treat 'current date', 'current time' bigrams as keywords
			return afterCurrent;
		}
		else {
			return KEYWORDS.contains( lcToken )
				|| isType( lcToken, typeConfiguration )
				|| dialect.getKeywords().contains( lcToken )
				|| FUNCTION_KEYWORDS.contains( lcToken );
		}
	}

	private static boolean isType(String lcToken, TypeConfiguration typeConfiguration) {
		return typeConfiguration.getDdlTypeRegistry().isTypeNameRegistered( lcToken );
	}

	private static boolean isUnqualifiedIdentifier(String token) {
		final char initialChar = token.charAt( 0 );
		return initialChar == '`'             // allow any identifier quoted with backtick
			|| isLetter( initialChar )        // only recognizes identifiers beginning with a letter
				&& token.indexOf( '.' ) < 0;  // don't qualify already-qualified identifiers
	}

	private static boolean isBoolean(String lcToken) {
		return switch ( lcToken ) {
			case "true", "false" -> true;
			default -> false;
		};
	}
}
