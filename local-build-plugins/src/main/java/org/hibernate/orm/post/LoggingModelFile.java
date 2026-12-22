package org.hibernate.orm.post;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.orm.post.LoggingModel.Declaration;
import org.hibernate.orm.post.LoggingModel.Message;
import org.hibernate.orm.post.LoggingModel.Range;

/// Stores a [LoggingModel] as text so the aggregate check can combine the
/// models of all modules without their class files.
///
/// One record per line, with tab-separated fields.  `D` starts a declaration,
/// `R` adds a direct range to it and `M` adds a message.  An absent value is
/// written as `-`.
///
/// @author Steve Ebersole
public final class LoggingModelFile {
	private static final String ABSENT = "-";
	private static final String RETIRED = "retired";

	private LoggingModelFile() {
	}

	public static void write(LoggingModel model, File file) throws IOException {
		final List<String> lines = new ArrayList<>();
		for ( Declaration declaration : model.getDeclarations() ) {
			final Range block = declaration.getBlock();
			lines.add( String.join(
					"\t",
					"D",
					declaration.getArtifact(),
					declaration.getTypeName(),
					orAbsent( declaration.getCategory() ),
					orAbsent( declaration.getProjectCode() ),
					block == null ? ABSENT : Integer.toString( block.getMin() ),
					block == null ? ABSENT : Integer.toString( block.getMax() ),
					declaration.getDescription() == null ? ABSENT : escape( declaration.getDescription() )
			) );
			if ( declaration.getUsage() != null ) {
				lines.add( "U\t" + escape( declaration.getUsage() ) );
			}
			for ( String related : declaration.getRelated() ) {
				lines.add( "L\t" + escape( related ) );
			}
			for ( Range range : declaration.getDirectRanges() ) {
				lines.add( "R\t" + range.getMin() + "\t" + range.getMax() );
			}
			for ( Message message : declaration.getMessages() ) {
				lines.add( String.join(
						"\t",
						"M",
						message.getMethodName(),
						message.getSignature(),
						message.getId() == null ? ABSENT : message.getId().toString(),
						message.isRetired() ? RETIRED : ABSENT
				) );
			}
		}
		Files.createDirectories( file.getParentFile().toPath() );
		Files.write( file.toPath(), lines, StandardCharsets.UTF_8 );
	}

	public static LoggingModel read(File file) throws IOException {
		final List<Declaration> declarations = new ArrayList<>();
		String[] current = null;
		List<Range> ranges = new ArrayList<>();
		List<Message> messages = new ArrayList<>();
		String usage = null;
		List<String> related = new ArrayList<>();
		for ( String line : Files.readAllLines( file.toPath(), StandardCharsets.UTF_8 ) ) {
			if ( line.isEmpty() ) {
				continue;
			}
			final String[] fields = line.split( "\t", -1 );
			switch ( fields[0] ) {
				case "D":
					if ( current != null ) {
						declarations.add( declaration( current, ranges, messages, usage, related ) );
					}
					current = fields;
					ranges = new ArrayList<>();
					messages = new ArrayList<>();
					usage = null;
					related = new ArrayList<>();
					break;
				case "U":
					usage = unescape( fields[1] );
					break;
				case "L":
					related.add( unescape( fields[1] ) );
					break;
				case "R":
					ranges.add( new Range( Integer.parseInt( fields[1] ), Integer.parseInt( fields[2] ) ) );
					break;
				case "M":
					messages.add( new Message(
							fields[1],
							fields[2],
							ABSENT.equals( fields[3] ) ? null : Integer.valueOf( fields[3] ),
							fields.length > 4 && RETIRED.equals( fields[4] )
					) );
					break;
				default:
					throw new IOException( "Unrecognized record in " + file + ": " + line );
			}
		}
		if ( current != null ) {
			declarations.add( declaration( current, ranges, messages, usage, related ) );
		}
		return new LoggingModel( declarations );
	}

	private static Declaration declaration(
			String[] fields,
			List<Range> ranges,
			List<Message> messages,
			String usage,
			List<String> related) {
		return new Declaration(
				fields[1],
				fields[2],
				orNull( fields[3] ),
				ABSENT.equals( fields[7] ) ? null : unescape( fields[7] ),
				orNull( fields[4] ),
				ABSENT.equals( fields[5] )
						? null
						: new Range( Integer.parseInt( fields[5] ), Integer.parseInt( fields[6] ) ),
				ranges,
				messages,
				usage,
				related
		);
	}

	private static String orAbsent(String value) {
		return value == null ? ABSENT : value;
	}

	private static String orNull(String value) {
		return ABSENT.equals( value ) ? null : value;
	}

	private static String escape(String value) {
		// a leading backslash also keeps a literal "-" distinct from the absent marker
		final String escaped = value.replace( "\\", "\\\\" ).replace( "\t", "\\t" ).replace( "\n", "\\n" ).replace( "\r", "\\r" );
		return ABSENT.equals( escaped ) ? "\\-" : escaped;
	}

	private static String unescape(String value) {
		final StringBuilder result = new StringBuilder( value.length() );
		for ( int i = 0; i < value.length(); i++ ) {
			final char c = value.charAt( i );
			if ( c != '\\' || i + 1 == value.length() ) {
				result.append( c );
				continue;
			}
			final char next = value.charAt( ++i );
			switch ( next ) {
				case 't':
					result.append( '\t' );
					break;
				case 'n':
					result.append( '\n' );
					break;
				case 'r':
					result.append( '\r' );
					break;
				default:
					result.append( next );
			}
		}
		return result.toString();
	}
}
