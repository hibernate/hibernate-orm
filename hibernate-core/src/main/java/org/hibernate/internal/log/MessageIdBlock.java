package org.hibernate.internal.log;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/// Reserves an inclusive block of message ids for a logging category and
/// every category beneath it.
///
/// The category is the [name][SubSystemLogging#name()] of the
/// [SubSystemLogging] declared on the same type.  Exactly one type declares
/// the block for a given category.  A typed logger additionally declares the
/// ids it may assign directly with `@ValidIdRange`.  A category which only
/// groups other categories declares its block on a holder type with no
/// message methods.
///
/// The build verifies that each block lies within the block of the nearest
/// parent category and that unrelated blocks do not overlap.
///
/// @see SubSystemLogging
///
/// @since 9.0
///
/// @author Steve Ebersole
@Target(TYPE)
@Retention(RUNTIME)
public @interface MessageIdBlock {
	/// The first id of the block, inclusive.
	int min();

	/// The last id of the block, inclusive.
	int max();
}
