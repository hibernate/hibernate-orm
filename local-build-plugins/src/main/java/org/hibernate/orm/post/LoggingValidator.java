package org.hibernate.orm.post;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.hibernate.orm.post.LoggingDiagnostic.Cause;
import org.hibernate.orm.post.LoggingModel.Declaration;
import org.hibernate.orm.post.LoggingModel.Message;
import org.hibernate.orm.post.LoggingModel.Range;

import static org.hibernate.orm.post.LoggingModel.INHERIT;
import static org.hibernate.orm.post.LoggingModel.NONE;

/// Applies the message id rules to a [LoggingModel].
///
/// [#validateModule] checks what a single module can establish about its own
/// declarations.  [#validateAggregate] repeats those checks and adds the ones
/// which need every module: one block per category, containment in the parent
/// category, separation of unrelated blocks and uniqueness of ids across
/// artifacts.
///
/// @author Steve Ebersole
public final class LoggingValidator {
	/// The root beneath which every dotted parent of a reserved category must itself be reserved.
	public static final String BASE = "org.hibernate.orm";

	/// The first id of the numeric layout.
	public static final int LAYOUT_MIN = 200000;
	/// The last id of the numeric layout.
	public static final int LAYOUT_MAX = 879999;
	/// Ids left unused to avoid partial matches with historical eight-digit codes.
	public static final Range LAYOUT_EXCLUDED = new Range( 800000, 809999 );

	/// Checks the declarations of one module in isolation.
	public List<LoggingDiagnostic> validateModule(LoggingModel model) {
		final List<LoggingDiagnostic> diagnostics = new ArrayList<>();
		validateDeclarations( model, diagnostics );
		validateProjectCode( model, diagnostics );
		validateUniqueIds( model, diagnostics );
		diagnostics.sort( LoggingDiagnostic.ORDERING );
		return diagnostics;
	}

	/// Checks the declarations of all modules together.
	public List<LoggingDiagnostic> validateAggregate(LoggingModel model) {
		final List<LoggingDiagnostic> diagnostics = new ArrayList<>();
		validateDeclarations( model, diagnostics );
		validateProjectCode( model, diagnostics );
		validateUniqueIds( model, diagnostics );
		final Map<String, Declaration> blockOwners = resolveBlockOwners( model, diagnostics );
		validateBlocks( blockOwners, diagnostics );
		validateDirectRanges( model, blockOwners, diagnostics );
		validateRelated( model, diagnostics );
		diagnostics.sort( LoggingDiagnostic.ORDERING );
		return diagnostics;
	}

	private static void validateDeclarations(LoggingModel model, List<LoggingDiagnostic> diagnostics) {
		for ( Declaration declaration : model.getDeclarations() ) {
			final String owner = declaration.describe();
			final boolean reserves = declaration.getBlock() != null || !declaration.getDirectRanges().isEmpty();
			if ( declaration.getCategory() == null && ( reserves || declaration.isMessageLogger() ) ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.MISSING_CATEGORY,
						owner,
						"Declares message ids or a reservation without @SubSystemLogging"
				) );
			}
			if ( declaration.getCategory() != null ) {
				if ( declaration.getCategory().isBlank()
						|| declaration.getDescription() == null
						|| declaration.getDescription().isBlank() ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.BLANK_METADATA,
							owner,
							"@SubSystemLogging requires a name and a description"
					) );
				}
				final Set<String> related = new HashSet<>();
				for ( String target : declaration.getRelated() ) {
					if ( target.equals( declaration.getCategory() ) ) {
						diagnostics.add( new LoggingDiagnostic(
								Cause.INVALID_RELATED,
								owner,
								"Names its own category " + target + " as related"
						) );
					}
					else if ( !related.add( target ) ) {
						diagnostics.add( new LoggingDiagnostic(
								Cause.INVALID_RELATED,
								owner,
								"Names the related category " + target + " more than once"
						) );
					}
				}
			}
			if ( declaration.isMessageLogger() ) {
				if ( declaration.getDirectRanges().isEmpty() ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.MISSING_DIRECT_RANGE,
							owner,
							"Message logger has no @ValidIdRange"
					) );
				}
			}
			else {
				if ( !declaration.getMessages().isEmpty() ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.INVALID_HOLDER,
							owner,
							"Declares @Message methods without @MessageLogger"
					) );
				}
				if ( !declaration.getDirectRanges().isEmpty() ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.INVALID_HOLDER,
							owner,
							"Declares @ValidIdRange without @MessageLogger"
					) );
				}
			}

			if ( declaration.getBlock() != null ) {
				validateRange( "block", declaration.getBlock(), owner, diagnostics );
			}
			for ( Range directRange : declaration.getDirectRanges() ) {
				validateRange( "direct range", directRange, owner, diagnostics );
				if ( declaration.getBlock() != null && !declaration.getBlock().contains( directRange ) ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.DIRECT_RANGE_OUTSIDE_BLOCK,
							owner,
							"Direct range " + directRange + " is outside block " + declaration.getBlock()
					) );
				}
			}
			final List<Range> directRanges = declaration.getDirectRanges();
			for ( int i = 0; i < directRanges.size(); i++ ) {
				for ( int j = i + 1; j < directRanges.size(); j++ ) {
					if ( directRanges.get( i ).overlaps( directRanges.get( j ) ) ) {
						diagnostics.add( new LoggingDiagnostic(
								Cause.OVERLAPPING_DIRECT_RANGES,
								owner,
								"Direct ranges " + directRanges.get( i ) + " and " + directRanges.get( j ) + " overlap"
						) );
					}
				}
			}

			validateMessages( declaration, diagnostics );
		}
	}

	private static void validateRelated(LoggingModel model, List<LoggingDiagnostic> diagnostics) {
		final Set<String> categories = new HashSet<>();
		for ( Declaration declaration : model.getDeclarations() ) {
			if ( declaration.getCategory() != null ) {
				categories.add( declaration.getCategory() );
			}
		}
		for ( Declaration declaration : model.getDeclarations() ) {
			for ( String target : declaration.getRelated() ) {
				if ( !categories.contains( target ) ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.INVALID_RELATED,
							declaration.describe(),
							"Names the related category " + target + ", which no type declares"
					) );
				}
			}
		}
	}

	private static void validateRange(String kind, Range range, String owner, List<LoggingDiagnostic> diagnostics) {
		if ( range.getMin() > range.getMax() ) {
			diagnostics.add( new LoggingDiagnostic(
					Cause.INVALID_RANGE,
					owner,
					"The " + kind + " " + range + " has a minimum greater than its maximum"
			) );
			return;
		}
		if ( range.getMin() < LAYOUT_MIN || range.getMax() > LAYOUT_MAX || range.overlaps( LAYOUT_EXCLUDED ) ) {
			diagnostics.add( new LoggingDiagnostic(
					Cause.OUTSIDE_LAYOUT,
					owner,
					"The " + kind + " " + range + " is outside the layout " + describeLayout()
			) );
		}
	}

	private static String describeLayout() {
		return LAYOUT_MIN + "-" + LAYOUT_MAX + " excluding " + LAYOUT_EXCLUDED;
	}

	private static void validateMessages(Declaration declaration, List<LoggingDiagnostic> diagnostics) {
		final String owner = declaration.describe();
		final Map<String, List<Message>> families = new TreeMap<>();
		for ( Message message : declaration.getMessages() ) {
			families.computeIfAbsent( message.getMethodName(), (name) -> new ArrayList<>() ).add( message );
			final Integer id = message.getId();
			if ( id == null ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.OMITTED_ID,
						owner,
						message.getSignature() + " omits the id; state a number, Message.NONE or Message.INHERIT"
				) );
			}
			else if ( id < INHERIT ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.UNSUPPORTED_ID,
						owner,
						message.getSignature() + " declares unsupported id " + id
				) );
			}
			else if ( id > 0 ) {
				if ( id < LAYOUT_MIN || id > LAYOUT_MAX || LAYOUT_EXCLUDED.contains( id ) ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.OUTSIDE_LAYOUT,
							owner,
							message.getSignature() + " declares id " + id + " outside the layout " + describeLayout()
					) );
				}
				else if ( !declaration.getDirectRanges().isEmpty() && !isWithinAny( id, declaration.getDirectRanges() ) ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.MISPLACED_ID,
							owner,
							message.getSignature() + " declares id " + id + " outside the direct range "
									+ declaration.getDirectRanges()
					) );
				}
			}
		}

		families.forEach( (methodName, messages) -> {
			int numbered = 0;
			int inherited = 0;
			int unnumbered = 0;
			for ( Message message : messages ) {
				final Integer id = message.getId();
				if ( id == null ) {
					continue;
				}
				if ( id > 0 ) {
					numbered++;
				}
				else if ( id == INHERIT ) {
					inherited++;
				}
				else if ( id == NONE ) {
					unnumbered++;
				}
			}
			if ( numbered > 1 ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.INVALID_OVERLOAD_FAMILY,
						owner,
						methodName + " has " + numbered + " numbered overloads; number one and use Message.INHERIT on the others"
				) );
			}
			if ( inherited > 0 && numbered == 0 ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.INVALID_OVERLOAD_FAMILY,
						owner,
						methodName + " uses Message.INHERIT but no overload declares a number"
				) );
			}
			if ( unnumbered > 0 && ( numbered > 0 || inherited > 0 ) ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.INVALID_OVERLOAD_FAMILY,
						owner,
						methodName + " mixes numbered and Message.NONE overloads"
				) );
			}
		} );
	}

	private static boolean isWithinAny(int id, List<Range> ranges) {
		for ( Range range : ranges ) {
			if ( range.contains( id ) ) {
				return true;
			}
		}
		return false;
	}

	private static void validateProjectCode(LoggingModel model, List<LoggingDiagnostic> diagnostics) {
		final Map<String, Integer> counts = new TreeMap<>();
		for ( Declaration declaration : model.getDeclarations() ) {
			if ( declaration.isMessageLogger() ) {
				counts.merge( declaration.getProjectCode(), 1, Integer::sum );
			}
		}
		if ( counts.size() < 2 ) {
			return;
		}
		String prevailing = null;
		for ( Map.Entry<String, Integer> entry : counts.entrySet() ) {
			if ( prevailing == null || entry.getValue() > counts.get( prevailing ) ) {
				prevailing = entry.getKey();
			}
		}
		for ( Declaration declaration : model.getDeclarations() ) {
			if ( declaration.isMessageLogger() && !declaration.getProjectCode().equals( prevailing ) ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.PROJECT_CODE_MISMATCH,
						declaration.describe(),
						"Uses project code '" + declaration.getProjectCode() + "' but other message loggers use '"
								+ prevailing + "'"
				) );
			}
		}
	}

	private static void validateUniqueIds(LoggingModel model, List<LoggingDiagnostic> diagnostics) {
		final Map<String, List<String>> sources = new TreeMap<>();
		for ( Declaration declaration : model.getDeclarations() ) {
			for ( Message message : declaration.getMessages() ) {
				if ( message.isNumbered() ) {
					final String code = String.format( "%s%06d", declaration.getProjectCode(), message.getId() );
					sources.computeIfAbsent( code, (key) -> new ArrayList<>() )
							.add( declaration.describe() + "#" + message.getSignature() );
				}
			}
		}
		sources.forEach( (code, declarations) -> {
			if ( declarations.size() > 1 ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.DUPLICATE_ID,
						code,
						"Declared " + declarations.size() + " times: " + String.join( ", ", declarations )
				) );
			}
		} );
	}

	private static Map<String, Declaration> resolveBlockOwners(LoggingModel model, List<LoggingDiagnostic> diagnostics) {
		final Map<String, Declaration> owners = new TreeMap<>();
		for ( Declaration declaration : model.getDeclarations() ) {
			if ( declaration.getBlock() == null || declaration.getCategory() == null ) {
				continue;
			}
			final Declaration existing = owners.putIfAbsent( declaration.getCategory(), declaration );
			if ( existing != null ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.DUPLICATE_BLOCK,
						declaration.getCategory(),
						"Block declared by both " + existing.describe() + " and " + declaration.describe()
				) );
			}
		}
		return owners;
	}

	private static void validateBlocks(Map<String, Declaration> blockOwners, List<LoggingDiagnostic> diagnostics) {
		final List<String> categories = new ArrayList<>( blockOwners.keySet() );
		for ( String category : categories ) {
			final Declaration owner = blockOwners.get( category );
			final String parent = parentOf( category );
			if ( parent == null ) {
				continue;
			}
			final Declaration parentOwner = blockOwners.get( parent );
			if ( parentOwner == null ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.MISSING_BLOCK,
						parent,
						"No block is declared although " + category + " reserves " + owner.getBlock()
								+ " in " + owner.describe()
				) );
			}
			else if ( isOrdered( owner.getBlock() )
					&& isOrdered( parentOwner.getBlock() )
					&& !parentOwner.getBlock().contains( owner.getBlock() ) ) {
				diagnostics.add( new LoggingDiagnostic(
						Cause.BLOCK_OUTSIDE_PARENT,
						category,
						"Block " + owner.getBlock() + " in " + owner.describe() + " is outside block "
								+ parentOwner.getBlock() + " of " + parent + " in " + parentOwner.describe()
				) );
			}
		}

		for ( int i = 0; i < categories.size(); i++ ) {
			for ( int j = i + 1; j < categories.size(); j++ ) {
				final String first = categories.get( i );
				final String second = categories.get( j );
				if ( isAncestor( first, second ) || isAncestor( second, first ) ) {
					continue;
				}
				final Declaration firstOwner = blockOwners.get( first );
				final Declaration secondOwner = blockOwners.get( second );
				if ( isOrdered( firstOwner.getBlock() )
						&& isOrdered( secondOwner.getBlock() )
						&& firstOwner.getBlock().overlaps( secondOwner.getBlock() ) ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.OVERLAPPING_BLOCKS,
							first,
							"Block " + firstOwner.getBlock() + " in " + firstOwner.describe() + " overlaps block "
									+ secondOwner.getBlock() + " of " + second + " in " + secondOwner.describe()
					) );
				}
			}
		}
	}

	private static void validateDirectRanges(
			LoggingModel model,
			Map<String, Declaration> blockOwners,
			List<LoggingDiagnostic> diagnostics) {
		final List<Declaration> owners = new ArrayList<>();
		final List<Range> ranges = new ArrayList<>();
		for ( Declaration declaration : model.getDeclarations() ) {
			if ( declaration.getCategory() == null ) {
				continue;
			}
			for ( Range directRange : declaration.getDirectRanges() ) {
				if ( !isOrdered( directRange ) ) {
					continue;
				}
				owners.add( declaration );
				ranges.add( directRange );

				final String category = declaration.getCategory();
				final Declaration blockOwner = blockOwners.get( category );
				if ( blockOwner == null ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.MISSING_BLOCK,
							category,
							"No block is declared although " + declaration.describe() + " reserves direct range "
									+ directRange
					) );
					continue;
				}
				if ( blockOwner != declaration
						&& isOrdered( blockOwner.getBlock() )
						&& !blockOwner.getBlock().contains( directRange ) ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.DIRECT_RANGE_OUTSIDE_BLOCK,
							declaration.describe(),
							"Direct range " + directRange + " is outside block " + blockOwner.getBlock() + " of "
									+ category + " in " + blockOwner.describe()
					) );
				}
				blockOwners.forEach( (other, otherOwner) -> {
					if ( isAncestor( category, other )
							&& isOrdered( otherOwner.getBlock() )
							&& otherOwner.getBlock().overlaps( directRange ) ) {
						diagnostics.add( new LoggingDiagnostic(
								Cause.DIRECT_RANGE_OVERLAPS_CHILD,
								declaration.describe(),
								"Direct range " + directRange + " overlaps block " + otherOwner.getBlock() + " of "
										+ other + " in " + otherOwner.describe()
						) );
					}
				} );
			}
		}

		for ( int i = 0; i < ranges.size(); i++ ) {
			for ( int j = i + 1; j < ranges.size(); j++ ) {
				if ( owners.get( i ) != owners.get( j ) && ranges.get( i ).overlaps( ranges.get( j ) ) ) {
					diagnostics.add( new LoggingDiagnostic(
							Cause.OVERLAPPING_DIRECT_RANGES,
							owners.get( i ).describe(),
							"Direct range " + ranges.get( i ) + " overlaps direct range " + ranges.get( j ) + " in "
									+ owners.get( j ).describe()
					) );
				}
			}
		}
	}

	private static boolean isOrdered(Range range) {
		return range.getMin() <= range.getMax();
	}

	/// The dotted parent which must also be reserved, or `null` for a root.
	/// A category outside [#BASE] is its own root.
	static String parentOf(String category) {
		if ( !category.startsWith( BASE + "." ) ) {
			return null;
		}
		final String parent = category.substring( 0, category.lastIndexOf( '.' ) );
		return parent.equals( BASE ) ? null : parent;
	}

	/// Whether `ancestor` is a proper dotted prefix of `category`, comparing whole segments.
	static boolean isAncestor(String ancestor, String category) {
		return category.length() > ancestor.length()
				&& category.startsWith( ancestor )
				&& category.charAt( ancestor.length() ) == '.';
	}
}
