package org.hibernate.tool.schema.spi;

import java.util.List;

import org.hibernate.Incubating;

/// Thrown by {@linkplain org.hibernate.tool.schema.Action#VALIDATE schema validation},
/// listing every difference found between the existing database schema and the schema
/// Hibernate would generate. If there is a single difference, the message is the message
/// of that difference alone.
///
/// @since 8.1
@Incubating(since = "8.1")
public class SchemaValidationException extends SchemaManagementException {
	private final List<String> problems;

	public SchemaValidationException(List<String> problems) {
		super( buildMessage( problems ) );
		this.problems = List.copyOf( problems );
	}

	/// The differences found, one message per difference.
	public List<String> getProblems() {
		return problems;
	}

	private static String buildMessage(List<String> problems) {
		if ( problems.size() == 1 ) {
			return problems.get( 0 );
		}
		final var message = new StringBuilder( "Schema validation found " )
				.append( problems.size() )
				.append( " problems:" );
		for ( var problem : problems ) {
			message.append( "\n\t- " ).append( problem );
		}
		return message.toString();
	}
}
