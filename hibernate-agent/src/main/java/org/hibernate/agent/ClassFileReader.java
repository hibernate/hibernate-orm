package org.hibernate.agent;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/// Reads from the bytes of a class file the two things which tell the agent
/// whether a class might need enhancement, without any bytecode library and
/// without loading a class.
///
/// @author Steve Ebersole
final class ClassFileReader {
	private static final byte[] ANNOTATION_PREFIX = ascii( "Ljakarta/persistence/" );
	private static final byte[][] ANNOTATION_NAMES = {
			ascii( "Entity;" ),
			ascii( "Embeddable;" ),
			ascii( "MappedSuperclass;" )
	};

	private ClassFileReader() {
	}

	/// Whether the class file mentions one of the annotations which mark a managed
	/// class. It may say yes for a class which is not managed; Hibernate decides precisely.
	static boolean mentionsManagedAnnotation(byte[] bytes) {
		final int last = bytes.length - ANNOTATION_PREFIX.length;
		for ( int i = 0; i <= last; i++ ) {
			if ( bytes[i] == ANNOTATION_PREFIX[0] && matchesAt( bytes, i, ANNOTATION_PREFIX ) ) {
				final int next = i + ANNOTATION_PREFIX.length;
				for ( var name : ANNOTATION_NAMES ) {
					if ( matchesAt( bytes, next, name ) ) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean matchesAt(byte[] bytes, int offset, byte[] expected) {
		if ( offset + expected.length > bytes.length ) {
			return false;
		}
		for ( int i = 0; i < expected.length; i++ ) {
			if ( bytes[offset + i] != expected[i] ) {
				return false;
			}
		}
		return true;
	}

	private static byte[] ascii(String text) {
		return text.getBytes( StandardCharsets.US_ASCII );
	}

	/// The classes, other than the class itself, to whose fields the class refers,
	/// as binary names. These are the classes whose fields its code may access
	/// directly. Read from the constant pool alone.
	///
	/// @return the names; empty if there are none, or if the bytes are not
	///         understood, in which case nothing can be said about the class
	static Set<String> fieldOwners(byte[] bytes) {
		try {
			return readFieldOwners( bytes );
		}
		catch (RuntimeException e) {
			return Set.of();
		}
	}

	private static Set<String> readFieldOwners(byte[] bytes) {
		final int count = u2( bytes, 8 );
		final int[] offsets = new int[count];
		int[] fieldReferences = new int[8];
		int fieldReferenceCount = 0;
		int position = 10;
		for ( int index = 1; index < count; index++ ) {
			offsets[index] = position;
			final int tag = bytes[position] & 0xFF;
			switch ( tag ) {
				// Utf8
				case 1 -> position += 3 + u2( bytes, position + 1 );
				// Integer, Float, NameAndType, Dynamic, InvokeDynamic
				case 3, 4, 12, 17, 18 -> position += 5;
				// Long and Double take two entries
				case 5, 6 -> {
					position += 9;
					index++;
				}
				// Class, String, MethodType, Module, Package
				case 7, 8, 16, 19, 20 -> position += 3;
				// Fieldref
				case 9 -> {
					if ( fieldReferenceCount == fieldReferences.length ) {
						fieldReferences = Arrays.copyOf( fieldReferences, fieldReferenceCount * 2 );
					}
					fieldReferences[fieldReferenceCount++] = position;
					position += 5;
				}
				// Methodref, InterfaceMethodref
				case 10, 11 -> position += 5;
				// MethodHandle
				case 15 -> position += 4;
				default -> {
					return Set.of();
				}
			}
		}
		if ( fieldReferenceCount == 0 ) {
			return Set.of();
		}
		// after the constant pool: access flags, then the index of this class
		final int self = u2( bytes, position + 2 );
		final var owners = new HashSet<String>();
		for ( int i = 0; i < fieldReferenceCount; i++ ) {
			final int owner = u2( bytes, fieldReferences[i] + 1 );
			if ( owner != self ) {
				final int name = offsets[u2( bytes, offsets[owner] + 1 )];
				owners.add( new String( bytes, name + 3, u2( bytes, name + 1 ), StandardCharsets.UTF_8 ).replace( '/', '.' ) );
			}
		}
		return owners;
	}

	private static int u2(byte[] bytes, int offset) {
		return ( ( bytes[offset] & 0xFF ) << 8 ) | ( bytes[offset + 1] & 0xFF );
	}
}
