package org.hibernate.orm.test.bytecode.enhance.internal.bytebuddy;

import org.hibernate.bytecode.enhance.spi.PersistentFieldAccessorNames;

/// Names of the field reader and writer methods which enhancement generates.
/// They identify the class declaring the field, which may be a superclass of
/// the class the accessor is looked for on.
///
/// @author Steve Ebersole
final class EnhancedFieldAccessors {
	private EnhancedFieldAccessors() {
	}

	static String fieldReaderName(Class<?> owner, String fieldName) {
		return PersistentFieldAccessorNames.readerName( declarer( owner, fieldName ).getName(), fieldName );
	}

	static String fieldWriterName(Class<?> owner, String fieldName) {
		return PersistentFieldAccessorNames.writerName( declarer( owner, fieldName ).getName(), fieldName );
	}

	private static Class<?> declarer(Class<?> owner, String fieldName) {
		for ( Class<?> type = owner; type != null; type = type.getSuperclass() ) {
			for ( var field : type.getDeclaredFields() ) {
				if ( field.getName().equals( fieldName ) ) {
					return type;
				}
			}
		}
		throw new IllegalArgumentException( "No field '" + fieldName + "' in the hierarchy of " + owner.getName() );
	}
}
