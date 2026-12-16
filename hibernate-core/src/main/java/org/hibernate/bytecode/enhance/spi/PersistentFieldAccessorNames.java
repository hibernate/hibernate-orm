package org.hibernate.bytecode.enhance.spi;

import static org.hibernate.bytecode.enhance.spi.EnhancerConstants.PERSISTENT_FIELD_READER_PREFIX;
import static org.hibernate.bytecode.enhance.spi.EnhancerConstants.PERSISTENT_FIELD_RAW_WRITER_PREFIX;
import static org.hibernate.bytecode.enhance.spi.EnhancerConstants.PERSISTENT_FIELD_WRITER_PREFIX;

/// Names of the reader and writer methods which enhancement generates for a
/// persistent field.
///
/// A name identifies the declaration of the field, and so includes the name of
/// the declaring class, less its package. A field of a subclass with the same
/// name therefore gets accessors of its own instead of overriding those of its
/// superclass.
///
/// @since 9.0
/// @author Steve Ebersole
public final class PersistentFieldAccessorNames {
	private PersistentFieldAccessorNames() {
	}

	/// The name of the reader method generated for a persistent field.
	///
	/// @param declaringClassName The binary or internal name of the class declaring the field
	/// @param fieldName The name of the field
	public static String readerName(String declaringClassName, String fieldName) {
		return PERSISTENT_FIELD_READER_PREFIX + unqualified( declaringClassName ) + '$' + fieldName;
	}

	/// The name of the writer method generated for a persistent field.
	///
	/// @param declaringClassName The binary or internal name of the class declaring the field
	/// @param fieldName The name of the field
	public static String writerName(String declaringClassName, String fieldName) {
		return PERSISTENT_FIELD_WRITER_PREFIX + unqualified( declaringClassName ) + '$' + fieldName;
	}

	/// The internal writer used to initialize a lazy final field.
	public static String rawWriterName(String declaringClassName, String fieldName) {
		return PERSISTENT_FIELD_RAW_WRITER_PREFIX + unqualified( declaringClassName ) + '$' + fieldName;
	}

	private static String unqualified(String className) {
		return className.substring( Math.max( className.lastIndexOf( '.' ), className.lastIndexOf( '/' ) ) + 1 );
	}
}
