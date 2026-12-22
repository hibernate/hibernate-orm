package org.hibernate.orm.post;

import java.util.Comparator;

/// One violation of the message id rules found by [LoggingValidator].
///
/// @author Steve Ebersole
public final class LoggingDiagnostic {
	static final Comparator<LoggingDiagnostic> ORDERING = Comparator
			.comparing( (LoggingDiagnostic diagnostic) -> diagnostic.cause.name() )
			.thenComparing( LoggingDiagnostic::getOwner )
			.thenComparing( LoggingDiagnostic::getMessage );

	/// The rule which was violated.
	public enum Cause {
		/// `@MessageIdBlock` or `@ValidIdRange` without `@SubSystemLogging`.
		MISSING_CATEGORY,
		/// A message logger without `@ValidIdRange`.
		MISSING_DIRECT_RANGE,
		/// A type which is not a message logger declares `@Message` methods or a direct range.
		INVALID_HOLDER,
		/// A range whose minimum exceeds its maximum.
		INVALID_RANGE,
		/// A block endpoint, direct range endpoint or id outside the numeric layout.
		OUTSIDE_LAYOUT,
		/// An id outside the direct ranges of its logger.
		MISPLACED_ID,
		/// A direct range outside the block of its category.
		DIRECT_RANGE_OUTSIDE_BLOCK,
		/// A direct range which overlaps the block of a child category.
		DIRECT_RANGE_OVERLAPS_CHILD,
		/// Two direct ranges which overlap.
		OVERLAPPING_DIRECT_RANGES,
		/// A `@Message` whose `id` member was omitted.
		OMITTED_ID,
		/// An id which is neither positive, `Message.NONE` nor `Message.INHERIT`.
		UNSUPPORTED_ID,
		/// An overloaded method whose forms do not share exactly one numeric declaration.
		INVALID_OVERLOAD_FAMILY,
		/// The same id declared more than once.
		DUPLICATE_ID,
		/// A category declared twice in one module.
		DUPLICATE_CATEGORY,
		/// A message logger using a different project code from SubSystemLogging.
		PROJECT_CODE_MISMATCH,
		/// A category whose block is declared more than once.
		DUPLICATE_BLOCK,
		/// A category with a direct range, or beneath a reserved category, which has no block.
		MISSING_BLOCK,
		/// A block which is not contained in the block of its parent category.
		BLOCK_OUTSIDE_PARENT,
		/// Blocks of unrelated categories which overlap.
		OVERLAPPING_BLOCKS,
		/// A module which declares logging metadata but is absent from the aggregate inputs.
		MISSING_MODULE,
		/// A category with a blank name or description.
		BLANK_METADATA,
		/// A related category which is repeated, names its own category or names no declared category.
		INVALID_RELATED,
		/// An anchor defined more than once in the logging reference.
		DUPLICATE_ANCHOR,
		/// A link in the logging reference which names no anchor.
		BROKEN_LINK
	}

	private final Cause cause;
	private final String owner;
	private final String message;

	LoggingDiagnostic(Cause cause, String owner, String message) {
		this.cause = cause;
		this.owner = owner;
		this.message = message;
	}

	public Cause getCause() {
		return cause;
	}

	/// The category or declaring type the diagnostic is reported against.
	public String getOwner() {
		return owner;
	}

	public String getMessage() {
		return message;
	}

	@Override
	public String toString() {
		return cause + " [" + owner + "] " + message;
	}
}
