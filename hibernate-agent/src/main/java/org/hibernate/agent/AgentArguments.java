package org.hibernate.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// The arguments given to the agent, as described by [HibernateAgent].
///
/// @author Steve Ebersole
final class AgentArguments {
	static final String INCLUDE = "include";
	static final String EXCLUDE = "exclude";
	static final String CLIENT = "client";
	static final String ON_ERROR = "onError";

	private static final Set<String> KEYS = Set.of( INCLUDE, EXCLUDE, CLIENT, ON_ERROR );
	private static final Set<String> ON_ERROR_VALUES = Set.of( "fail", "log" );
	private static final Set<String> FLAG_VALUES = Set.of( "true", "false" );

	private final Map<String, String> values;
	private final String[] include;
	private final String[] exclude;
	private final boolean client;

	private AgentArguments(Map<String, String> values) {
		this.values = Map.copyOf( values );
		include = prefixes( values.get( INCLUDE ) );
		exclude = prefixes( values.get( EXCLUDE ) );
		client = "true".equals( values.get( CLIENT ) );
	}

	/// @param text the text following `=` in the `-javaagent` option, or null
	/// @throws IllegalArgumentException if the text is not valid
	static AgentArguments parse(String text) {
		final var values = new LinkedHashMap<String, String>();
		if ( text != null && !text.isBlank() ) {
			for ( var argument : text.split( ";", -1 ) ) {
				final int separator = argument.indexOf( '=' );
				if ( separator < 0 ) {
					throw invalid( "'" + argument.trim() + "' is not of the form key=value" );
				}
				final var key = argument.substring( 0, separator ).trim();
				final var value = argument.substring( separator + 1 ).trim();
				if ( !KEYS.contains( key ) ) {
					throw invalid( "unknown key '" + key + "'; expected one of include, exclude, client, onError" );
				}
				if ( value.isEmpty() ) {
					throw invalid( "'" + key + "' has no value" );
				}
				if ( ON_ERROR.equals( key ) ) {
					if ( !ON_ERROR_VALUES.contains( value ) ) {
						throw invalid( "'onError' must be 'fail' or 'log', but was '" + value + "'" );
					}
				}
				else if ( CLIENT.equals( key ) ) {
					if ( !FLAG_VALUES.contains( value ) ) {
						throw invalid( "'client' must be 'true' or 'false', but was '" + value + "'" );
					}
				}
				else {
					items( key, value );
				}
				if ( values.put( key, value ) != null ) {
					throw invalid( "'" + key + "' is given more than once" );
				}
			}
		}
		return new AgentArguments( values );
	}

	private static List<String> items(String key, String value) {
		final var items = new ArrayList<String>();
		for ( var item : value.split( ",", -1 ) ) {
			final var trimmed = item.trim();
			if ( trimmed.isEmpty() ) {
				throw invalid( "'" + key + "' has an empty item" );
			}
			items.add( trimmed );
		}
		return items;
	}

	private static String[] prefixes(String value) {
		if ( value == null ) {
			return new String[0];
		}
		final var items = items( "", value );
		final var prefixes = new String[items.size()];
		for ( int i = 0; i < prefixes.length; i++ ) {
			prefixes[i] = items.get( i ) + '.';
		}
		return prefixes;
	}

	private static IllegalArgumentException invalid(String problem) {
		return new IllegalArgumentException( "Invalid Hibernate agent arguments: " + problem );
	}

	/// The arguments as given, by key, for the Hibernate which performs the enhancement.
	Map<String, String> asMap() {
		return values;
	}

	/// Whether a class is within the packages the agent was told to consider.
	/// Every option of the agent applies to these classes, and to no others.
	///
	/// @param className a binary class name
	boolean isInScope(String className) {
		return ( include.length == 0 || matches( include, className ) ) && !matches( exclude, className );
	}

	/// Whether classes in scope get client enhancement.
	boolean client() {
		return client;
	}

	private static boolean matches(String[] prefixes, String className) {
		for ( var prefix : prefixes ) {
			if ( className.startsWith( prefix ) ) {
				return true;
			}
		}
		return false;
	}
}
