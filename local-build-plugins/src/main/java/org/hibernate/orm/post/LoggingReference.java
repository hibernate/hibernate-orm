package org.hibernate.orm.post;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.hibernate.orm.post.LoggingDiagnostic.Cause;
import org.hibernate.orm.post.LoggingModel.Declaration;
import org.hibernate.orm.post.LoggingModel.Message;
import org.hibernate.orm.post.LoggingModel.Range;

/// Builds the generated parts of the logging reference from the validated
/// model of every module and the tracked investigations which link to it.
///
/// The published reference describes categories.  Message ids and methods
/// are left to the allocation table, which is written for contributors.
///
/// @author Steve Ebersole
public final class LoggingReference {
	/// Prefix of the anchors of the authored investigations.
	public static final String QUESTION_PREFIX = "question-";

	private static final Pattern ANCHOR = Pattern.compile( "\\[\\[([A-Za-z_][\\w.-]*)(?:,[^\\]]*)?\\]\\]|\\[#([A-Za-z_][\\w.-]*)\\]" );
	private static final Pattern LINK = Pattern.compile( "<<([^,>]+)(?:,[^>]*)?>>|xref:([A-Za-z_][\\w.-]*)\\[" );
	private static final Pattern HEADING = Pattern.compile( "^(=+) +(.+)$" );

	private final Map<String, Category> categories = new TreeMap<>();
	private final Map<String, List<Question>> questionsByAnchor = new TreeMap<>();
	private final List<LoggingDiagnostic> diagnostics = new ArrayList<>();
	private final String projectCode;
	private final List<Declaration> declarations;

	/// @param model the declarations of all modules
	/// @param prose the tracked documents by file name, which link to the generated entries
	public LoggingReference(LoggingModel model, Map<String, String> prose) {
		declarations = new ArrayList<>( model.getDeclarations() );
		declarations.sort( Comparator.comparing( Declaration::getArtifact ).thenComparing( Declaration::getTypeName ) );

		String code = null;
		for ( Declaration declaration : declarations ) {
			if ( code == null ) {
				code = declaration.getProjectCode();
			}
			if ( declaration.getCategory() != null ) {
				categories.computeIfAbsent( declaration.getCategory(), Category::new ).declarations.add( declaration );
			}
		}
		projectCode = code == null ? "" : code;

		// a name beneath the base which declares nothing still filters the categories beneath it
		for ( String name : new ArrayList<>( categories.keySet() ) ) {
			String parent = dottedParent( name );
			while ( parent != null && parent.startsWith( LoggingValidator.BASE + "." ) ) {
				categories.computeIfAbsent( parent, Category::new );
				parent = dottedParent( parent );
			}
		}
		for ( Category category : categories.values() ) {
			String parent = dottedParent( category.name );
			while ( parent != null && !categories.containsKey( parent ) ) {
				parent = dottedParent( parent );
			}
			if ( parent != null ) {
				category.parent = categories.get( parent );
				category.parent.children.add( category );
			}
		}

		readProse( prose );
	}

	/// The anchor of the entry for a category.  Existing published anchors are preserved.
	public static String anchor(String category) {
		final String baseName;
		if ( category.startsWith( "org.hibernate.orm." ) ) {
			baseName = category.substring( "org.hibernate.orm.".length() );
		}
		else if ( category.startsWith( "org.hibernate." ) ) {
			baseName = category.substring( "org.hibernate.".length() );
		}
		else {
			baseName = category;
		}
		return baseName.replace( '.', '_' );
	}

	/// Duplicate anchors and links which name no anchor.
	public List<LoggingDiagnostic> getDiagnostics() {
		return diagnostics;
	}

	/// The hierarchical index of categories with their descriptions.
	public String renderIndex() {
		final StringBuilder text = new StringBuilder();
		for ( Category category : categories.values() ) {
			if ( category.parent == null ) {
				renderIndexEntry( category, 1, text );
			}
		}
		return text.toString();
	}

	private void renderIndexEntry(Category category, int depth, StringBuilder text) {
		text.append( "*".repeat( depth ) ).append( ' ' ).append( link( category ) );
		final String description = category.description();
		if ( description != null ) {
			text.append( " - " ).append( literal( description ) );
		}
		text.append( '\n' );
		for ( Category child : category.children ) {
			renderIndexEntry( child, depth + 1, text );
		}
	}

	/// One entry per category.
	public String renderEntries() {
		final StringBuilder text = new StringBuilder();
		for ( Category category : categories.values() ) {
			text.append( "[[" ).append( anchor( category.name ) ).append( "]]\n" );
			text.append( "[discrete]\n" );
			text.append( "=== `" ).append( category.name ).append( "`\n\n" );

			final Declaration owner = category.owner();
			if ( owner == null ) {
				text.append( "Nothing is logged with this name itself. " )
						.append( "As a filter it covers the categories beneath it.\n\n" );
				for ( Category child : category.children ) {
					renderIndexEntry( child, 1, text );
				}
				text.append( '\n' );
			}
			else {
				text.append( literal( owner.getDescription() ) ).append( "\n\n" );
			}

			for ( Declaration declaration : category.declarations ) {
				if ( declaration.getUsage() != null ) {
					text.append( declaration == owner ? "Usage" : "Usage in `" + declaration.getArtifact() + "`" )
							.append( ":: " ).append( literal( declaration.getUsage() ) ).append( '\n' );
				}
			}
			if ( category.parent != null ) {
				text.append( "Parent:: " ).append( link( category.parent ) ).append( '\n' );
			}
			if ( owner != null && !category.children.isEmpty() ) {
				text.append( "Children:: " ).append( links( category.children ) ).append( '\n' );
			}
			final List<Category> related = new ArrayList<>();
			for ( Declaration declaration : category.declarations ) {
				for ( String target : declaration.getRelated() ) {
					final Category relatedCategory = categories.get( target );
					if ( relatedCategory != null && !related.contains( relatedCategory ) ) {
						related.add( relatedCategory );
					}
				}
			}
			if ( !related.isEmpty() ) {
				text.append( "Related:: " ).append( links( related ) ).append( '\n' );
			}
			final TreeSet<String> artifacts = new TreeSet<>();
			for ( Declaration declaration : category.declarations ) {
				artifacts.add( "`" + declaration.getArtifact() + "`" );
			}
			if ( !artifacts.isEmpty() ) {
				text.append( "Declared by:: " ).append( String.join( ", ", artifacts ) ).append( '\n' );
			}
			final List<Question> questions = questionsByAnchor.get( anchor( category.name ) );
			if ( questions != null ) {
				final List<String> questionLinks = new ArrayList<>();
				for ( Question question : questions ) {
					questionLinks.add( "<<" + question.anchor + "," + question.title + ">>" );
				}
				text.append( "Investigations:: " ).append( String.join( "; ", questionLinks ) ).append( '\n' );
			}
			text.append( '\n' );
		}
		return text.toString();
	}

	/// The allocation of message ids, for contributors.
	public String renderAllocation() {
		final List<Declaration> reserving = new ArrayList<>();
		for ( Declaration declaration : declarations ) {
			if ( declaration.getCategory() != null
					&& ( declaration.getBlock() != null || !declaration.getDirectRanges().isEmpty() ) ) {
				reserving.add( declaration );
			}
		}
		reserving.sort(
				Comparator.comparingInt( LoggingReference::firstNumber )
						.thenComparing( Declaration::getCategory )
						.thenComparing( Declaration::getArtifact )
		);

		final StringBuilder text = new StringBuilder();
		text.append( "[cols=\"4,2,2,4,1,1\",options=\"header\"]\n|===\n" );
		text.append( "|Category |Block |Direct range |Declared by |Active |Retired\n" );
		for ( Declaration declaration : reserving ) {
			final TreeSet<Integer> active = new TreeSet<>();
			final TreeSet<Integer> retired = new TreeSet<>();
			for ( Message message : declaration.getMessages() ) {
				if ( message.isNumbered() ) {
					( message.isRetired() ? retired : active ).add( message.getId() );
				}
			}
			retired.removeAll( active );
			final List<String> ranges = new ArrayList<>();
			for ( Range range : declaration.getDirectRanges() ) {
				ranges.add( code( range.getMin() ) + " - " + code( range.getMax() ) );
			}
			final Range block = declaration.getBlock();
			text.append( "|`" ).append( declaration.getCategory() ).append( "`\n" );
			text.append( "|" ).append( block == null ? "" : code( block.getMin() ) + " - " + code( block.getMax() ) ).append( '\n' );
			text.append( "|" ).append( String.join( ", ", ranges ) ).append( '\n' );
			text.append( "|`" ).append( simpleName( declaration.getTypeName() ) ).append( "` (`" )
					.append( declaration.getArtifact() ).append( "`)\n" );
			text.append( "|" ).append( declaration.isMessageLogger() ? Integer.toString( active.size() ) : "" ).append( '\n' );
			text.append( "|" ).append( declaration.isMessageLogger() ? Integer.toString( retired.size() ) : "" ).append( "\n\n" );
		}
		text.append( "|===\n" );
		return text.toString();
	}

	private static int firstNumber(Declaration declaration) {
		return declaration.getBlock() != null
				? declaration.getBlock().getMin()
				: declaration.getDirectRanges().get( 0 ).getMin();
	}

	private String code(int number) {
		return String.format( "%s%06d", projectCode, number );
	}

	private static String simpleName(String typeName) {
		return typeName.substring( typeName.lastIndexOf( '.' ) + 1 ).replace( '$', '.' );
	}

	private void readProse(Map<String, String> prose) {
		final Map<String, String> anchors = new LinkedHashMap<>();
		for ( Category category : categories.values() ) {
			final String anchor = anchor( category.name );
			final String previous = anchors.put( anchor, category.name );
			if ( previous != null ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.DUPLICATE_ANCHOR,
						category.name,
						"Shares the anchor " + anchor + " with " + previous
				) );
			}
		}
		final Map<String, String> sortedProse = new TreeMap<>( prose );
		sortedProse.forEach( (file, content) -> {
			final Matcher matcher = ANCHOR.matcher( content );
			while ( matcher.find() ) {
				final String anchor = matcher.group( 1 ) != null ? matcher.group( 1 ) : matcher.group( 2 );
				final String previous = anchors.put( anchor, file );
				if ( previous != null ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.DUPLICATE_ANCHOR,
							file,
							"Defines the anchor " + anchor + ", which " + previous + " also defines"
					) );
				}
			}
		} );

		sortedProse.forEach( (file, content) -> {
			Question current = null;
			String pendingAnchor = null;
			for ( String line : content.split( "\n" ) ) {
				final Matcher heading = HEADING.matcher( line );
				if ( heading.matches() ) {
					final int level = heading.group( 1 ).length();
					if ( pendingAnchor != null ) {
						current = new Question( pendingAnchor, heading.group( 2 ).trim(), level );
					}
					else if ( current != null && level <= current.level ) {
						current = null;
					}
					pendingAnchor = null;
					continue;
				}
				final Matcher anchor = ANCHOR.matcher( line );
				if ( anchor.matches() && anchor.group( 1 ) != null && anchor.group( 1 ).startsWith( QUESTION_PREFIX ) ) {
					pendingAnchor = anchor.group( 1 );
					continue;
				}
				final Matcher link = LINK.matcher( line );
				while ( link.find() ) {
					final String target = ( link.group( 1 ) != null ? link.group( 1 ) : link.group( 2 ) ).trim();
					final String normalized = target.startsWith( "#" ) ? target.substring( 1 ) : target;
					if ( !anchors.containsKey( normalized ) ) {
						diagnostics.add( new LoggingDiagnostic(
								Cause.BROKEN_LINK,
								file,
								"Links to " + target + ", which is neither a category nor an anchor of the reference"
						) );
					}
					else if ( current != null && categories.containsKey( anchors.get( normalized ) ) ) {
						final List<Question> questions =
								questionsByAnchor.computeIfAbsent( normalized, (key) -> new ArrayList<>() );
						if ( !questions.contains( current ) ) {
							questions.add( current );
						}
					}
				}
			}
		} );
		diagnostics.sort( LoggingDiagnostic.ORDERING );
	}

	private static String dottedParent(String name) {
		final int dot = name.lastIndexOf( '.' );
		return dot < 0 ? null : name.substring( 0, dot );
	}

	private static String link(Category category) {
		return "<<" + anchor( category.name ) + ",`" + category.name + "`>>";
	}

	private static String links(List<Category> categories) {
		final List<String> links = new ArrayList<>();
		for ( Category category : categories ) {
			links.add( link( category ) );
		}
		return String.join( ", ", links );
	}

	/// Descriptions are plain text, so nothing in them is interpreted as markup.
	private static String literal(String text) {
		return "pass:c[" + text.replace( "]", "\\]" ).replace( '\n', ' ' ) + "]";
	}

	private static final class Category {
		private final String name;
		private final List<Declaration> declarations = new ArrayList<>();
		private final List<Category> children = new ArrayList<>();
		private Category parent;

		private Category(String name) {
			this.name = name;
		}

		/// The declaration which describes the category - the one which reserves
		/// its block, or otherwise the first.
		private Declaration owner() {
			for ( Declaration declaration : declarations ) {
				if ( declaration.getBlock() != null ) {
					return declaration;
				}
			}
			return declarations.isEmpty() ? null : declarations.get( 0 );
		}

		private String description() {
			final Declaration owner = owner();
			return owner == null ? null : owner.getDescription();
		}
	}

	private static final class Question {
		private final String anchor;
		private final String title;
		private final int level;

		private Question(String anchor, String title, int level) {
			this.anchor = anchor;
			this.title = title;
			this.level = level;
		}
	}
}
